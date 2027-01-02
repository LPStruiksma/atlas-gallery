package nl.atlas.gallery.featuregrid

import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasResultClearance
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.LocalAtlasResultClearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #1441: "Select precisely" while a list or a size is still being laid out. Invented records only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PrecisionWhilePlanningJvmTest {
    @get:Rule val compose = createComposeRule()

    private fun photo(i: Int) = MediaRecord(i.toLong(), "content://atlas.test/precise/$i", "Precise $i",
        "DCIM/ATLAS-TEST/", 1_000L - i, Instant.parse("2026-12-21T12:00:00Z").toEpochMilli() - i * 1_000L,
        isVideo = false, providerVersion = "synthetic-precise", generationModified = 1L,
        widthPixels = 1000, heightPixels = 1000)

    /** While closed, planning (off the main thread) waits at a photo, like a huge library. */
    @Volatile private var gate = CountDownLatch(0)
    private inner class Photos(private val list: List<MediaRecord>) : AbstractList<MediaRecord>() {
        override val size get() = list.size
        override fun get(index: Int): MediaRecord {
            if (Looper.myLooper() != Looper.getMainLooper())
                check(gate.await(20, TimeUnit.SECONDS)) { "the test never let planning finish" }
            return list[index]
        }
    }

    private var items by mutableStateOf<List<MediaRecord>>(Photos((1..3_000).map(::photo)))
    private var epoch by mutableStateOf(1L)
    private var selected by mutableStateOf<Set<String>?>(null)

    private var bar by mutableStateOf(0.dp)
    private val cards = AtlasResultClearance()

    private fun show(level: GridDensity) = compose.setContent {
        MaterialTheme {
            CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch,
                LocalAtlasBottomChrome provides bar, LocalAtlasResultClearance provides cards) {
                Box(Modifier.size(360.dp, 640.dp)) {
                    AtlasTimelineGallery(items = items, sort = TimelineSort.NEWEST, gridState = rememberLazyGridState(),
                        onOpen = {}, modifier = Modifier.fillMaxSize(), viewKey = "precise-jvm-$level",
                        catalogueEpoch = epoch, selectedMediaUris = selected, onSelectionChange = { selected = it },
                        onMediaToggle = {}, entryDensity = level)
                }
            }
        }
    }

    private fun nodes(of: SemanticsMatcher): List<SemanticsNode> =
        compose.onAllNodes(of, useUnmergedTree = true).fetchSemanticsNodes()
    private fun await(what: String, of: SemanticsMatcher) = compose.waitUntil(what, 20_000L) { nodes(of).isNotEmpty() }

    @Test fun thereIsNoButtonWhileANewListIsLaidOut() {
        show(GridDensity.MONTH)
        await("the button", PILL and isEnabled())
        gate = CountDownLatch(1)
        try {
            compose.runOnIdle { items = Photos((0..3_000).map(::photo)); epoch++ }
            compose.waitForIdle()
            assertTrue("no photos yet", nodes(TILE).isEmpty())
            assertTrue("a button that does nothing", nodes(PILL and isEnabled()).isEmpty())
        } finally { gate.countDown() }
        await("the button again", PILL and isEnabled())
        compose.onNode(PILL, useUnmergedTree = true).performClick()
        await("the way back", RETURN)
    }

    /** From 28 columns the seven are not laid out before the button is pressed: no picture of them to measure by. */
    @Test fun aPhotoAtTheFootLandsAboveTheButtonAlsoFromTheYear() {
        show(GridDensity.YEAR)
        await("the button", PILL and isEnabled())
        val button = nodes(PILL).single().boundsInRoot
        val low = nodes(TILE).last { it.boundsInRoot.center.y < button.center.y && it.boundsInRoot.left > button.right }
        val tag = low.config[SemanticsProperties.TestTag]
        compose.onNode(hasTestTag(tag), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertEquals(1, selected?.size)
        compose.onNode(PILL, useUnmergedTree = true).performClick()
        await("the way back", RETURN)
        await("the photo", hasTestTag(PRECISION_FOCUS_TAG))
        compose.waitForIdle()
        val edge = nodes(hasTestTag(PRECISION_FOCUS_TAG)).single().boundsInRoot
        assertTrue("it is the pressed one", edge.contains(nodes(hasTestTag(tag)).single().boundsInRoot.center))
        val top = nodes(RETURN).single().boundsInRoot.top
        assertTrue("$edge ends above the button at $top", edge.bottom <= top)
        assertFalse(edge.isEmpty)
    }

    /** The grid draws on behind the bar at the foot, which nobody can see through. */
    @Test fun aPressedPhotoThatIsNowBehindTheBarIsNotTheOneItOpensOn() {
        bar = 120.dp
        show(GridDensity.MONTH)
        await("the button", PILL and isEnabled())
        val barTop = compose.onRoot().fetchSemanticsNode().boundsInRoot.bottom - with(compose.density) { bar.toPx() }
        val hidden = nodes(TILE).first { it.boundsInRoot.top >= barTop + 1f }.config[SemanticsProperties.TestTag]
        compose.onNode(hasTestTag(hidden), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertEquals(1, selected?.size)
        val middle = nodes(TILE).minBy { abs(it.boundsInRoot.center.y - barTop / 2f) }.boundsInRoot.center.y
        val row = nodes(TILE).filter { abs(it.boundsInRoot.center.y - middle) < 2f }.map { it.config[SemanticsProperties.TestTag] }
        compose.onNode(PILL, useUnmergedTree = true).performClick()
        await("the way back", RETURN)
        await("the photo", hasTestTag(PRECISION_FOCUS_TAG))
        compose.waitForIdle()
        val edge = nodes(hasTestTag(PRECISION_FOCUS_TAG)).single().boundsInRoot
        val opened = nodes(TILE).single { edge.contains(it.boundsInRoot.center) }.config[SemanticsProperties.TestTag]
        assertTrue("$opened is in the middle row $row of what can be seen", opened in row)
    }

    /** "Hold and drag to select more" comes with the first selection and lifts the button. */
    @Test fun aPhotoAtTheFootLandsAboveTheButtonWithAGestureTipUnderIt() {
        bar = 80.dp
        show(GridDensity.MONTH)
        await("the button", PILL and isEnabled())
        val button = nodes(PILL).single().boundsInRoot
        val low = nodes(TILE).last { it.boundsInRoot.center.y < button.center.y && it.boundsInRoot.left > button.right }
        val tag = low.config[SemanticsProperties.TestTag]
        compose.onNode(hasTestTag(tag), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnLongClick)
        val tip = with(compose.density) { 96.dp.roundToPx() }
        compose.runOnIdle { cards.report(tip, 0) }
        compose.waitForIdle()
        assertEquals("the button moved up", button.top - tip, nodes(PILL).single().boundsInRoot.top, 1f)
        compose.onNode(PILL, useUnmergedTree = true).performClick()
        await("the way back", RETURN)
        await("the photo", hasTestTag(PRECISION_FOCUS_TAG))
        compose.waitForIdle()
        val edge = nodes(hasTestTag(PRECISION_FOCUS_TAG)).single().boundsInRoot
        assertTrue("it is the pressed one", edge.contains(nodes(hasTestTag(tag)).single().boundsInRoot.center))
        val top = nodes(RETURN).single().boundsInRoot.top
        assertTrue("$edge ends above the button at $top", edge.bottom <= top)
    }

    private companion object {
        val TILE = SemanticsMatcher("a photo") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("atlas-timeline-media-") == true
        }
        val BUTTON = hasTestTag(PRECISION_PILL_TAG)
        val RETURN = BUTTON and SemanticsMatcher("goes back") {
            it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { words -> words.startsWith("Back to") } == true
        }
        val PILL = BUTTON and SemanticsMatcher("goes in") {
            it.config.getOrNull(SemanticsProperties.ContentDescription) == null
        }
    }
}
