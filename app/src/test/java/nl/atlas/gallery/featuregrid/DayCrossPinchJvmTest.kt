package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.pow

/**
 * PINCH-FLOW-1 (#1912) on the JVM, invented records only: a pinch between
 * Pictures' day stops draws the entering stop as a cross layer mid-pinch and
 * settles on it, without the "Arranging" page.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS)
class DayCrossPinchJvmTest {
    @get:Rule val compose = createComposeRule()

    private val ratios = floatArrayOf(1.5f, 0.75f, 1.0f, 0.56f, 1.33f, 1.78f, 0.8f, 2.4f)
    private val items = (0 until 600).map { i ->
        val r = ratios[i % ratios.size]
        MediaRecord(i.toLong(), "content://atlas.test/1912/$i", "Day $i", "DCIM/ATLAS-TEST/", 1_000L + i,
            1_700_000_000_000L - (i / 9) * 86_400_000L, isVideo = false,
            providerVersion = "synthetic-1912", generationModified = 1L,
            widthPixels = (1000 * r).toInt(), heightPixels = 1000)
    }
    private var stop by mutableStateOf(GalleryZoomStop.LARGE)

    private fun crossLayerShown() = compose.onAllNodes(SemanticsMatcher.expectValue(
        SemanticsProperties.TestTag, "atlas-pinch-cross-layer"), useUnmergedTree = true)
        .fetchSemanticsNodes().isNotEmpty()

    private fun awaitPlanned() {
        compose.waitUntil(20_000L) {
            compose.mainClock.advanceTimeBy(200L)
            compose.onAllNodes(SemanticsMatcher("planned") {
                it.config.getOrNull(CrossNeighboursPlanned) == true &&
                    it.config.getOrNull(SemanticsProperties.StateDescription) == dayStopDescription(stop)
            }).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun pinchInDrawsTheEnteringStopAndSettlesOnIt() {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 1912L) {
                    AtlasRatioGallery(items = items, aspectRatioOf = { it.widthPixels!! / it.heightPixels!!.toFloat() },
                        onOpen = {}, modifier = Modifier.fillMaxSize(), state = rememberLazyListState(),
                        catalogueEpoch = 1912L, onCompactGridRequested = {}, dayStop = stop,
                        onDayStopChange = { stop = it }, dateMillisOf = { it.takenAtMillis })
                }
            }
        }
        awaitPlanned()
        val list = compose.onNodeWithTag("atlas-ratio-gallery")
        val size = list.fetchSemanticsNode().size
        val c = Offset(size.width * .6f, size.height * .5f)
        // Fingers one above the other, far enough apart to pass the touch slop early.
        val from = 400f
        list.performTouchInput { down(0, c - Offset(0f, from)); down(1, c + Offset(0f, from)) }
        var shownMid = false
        for (i in 1..16) {
            val s = from * 1.5f.pow(-.75f * i / 16)
            list.performTouchInput { moveTo(0, c - Offset(0f, s)); moveTo(1, c + Offset(0f, s)) }
            compose.waitForIdle()
            if (i == 11) shownMid = crossLayerShown()
        }
        assertTrue("the entering day stop is drawn mid-pinch", shownMid)
        list.performTouchInput { up(0); up(1) }
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
        assertEquals(GalleryZoomStop.MEDIUM, stop)
        assertTrue("layers gone after the settle", !crossLayerShown())
    }

    @Test fun aSmallSpreadDrawsBothStopsThenSettlesBack() {
        stop = GalleryZoomStop.MEDIUM
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 1912L) {
                    AtlasRatioGallery(items = items, aspectRatioOf = { it.widthPixels!! / it.heightPixels!!.toFloat() },
                        onOpen = {}, modifier = Modifier.fillMaxSize(), state = rememberLazyListState(),
                        catalogueEpoch = 1912L, onCompactGridRequested = {}, dayStop = stop,
                        onDayStopChange = { stop = it }, dateMillisOf = { it.takenAtMillis })
                }
            }
        }
        awaitPlanned()
        val list = compose.onNodeWithTag("atlas-ratio-gallery")
        val size = list.fetchSemanticsNode().size
        val c = Offset(size.width / 2f, size.height / 2f)
        // Same spread as the emulator journey: 19 % of a step, below the 0.2 rule.
        val from = 650f
        list.performTouchInput { down(0, c - Offset(0f, from)); down(1, c + Offset(0f, from)) }
        for (i in 1..8) {
            val s = from * 1.5f.pow(.19f * i / 8)
            list.performTouchInput { moveTo(0, c - Offset(0f, s)); moveTo(1, c + Offset(0f, s)) }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        assertTrue("the spread drew both day stops", crossLayerShown())
        list.performTouchInput { up(0); up(1) }
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
        assertEquals(GalleryZoomStop.MEDIUM, stop)
        assertTrue("layers gone after settling back", !crossLayerShown())
    }
}
