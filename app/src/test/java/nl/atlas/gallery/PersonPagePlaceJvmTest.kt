package nl.atlas.gallery

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.PageFilter
import nl.atlas.gallery.featuresearch.SearchMediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A search on a person's page while the library changes: under other photo access the page shows no photos until the
 * new library is looked through, and then the same photos stand where they were. Under the same access they stay (#2729).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonPagePlaceJvmTest {
    @get:Rule val compose = createComposeRule()

    private val grid = LazyGridState()
    private val bySize = MediaSort(MediaSortKey.SIZE, MediaSort.default.direction)
    private val photos = (1..60).map { i ->
        MediaRecord(i.toLong(), "content://atlas.test/place/$i", "Still $i", "DCIM/ATLAS-TEST/", 9_000L - i,
            1_760_000_000_000L - i * 86_400_000L, isVideo = false, modifiedAtSeconds = 1_760_000_000L,
            widthPixels = 800, heightPixels = 600)
    }
    private var shown by mutableStateOf<List<MediaRecord>?>(photos)
    private var epoch by mutableStateOf(1L)
    private var rows = false

    private fun page() {
        val all = PageFilter()
        compose.setContent {
            AtlasGalleryTheme(dark = false) { Surface(color = MaterialTheme.colorScheme.background) {
                PersonPageScreen(ui = PersonPageUi("Synthetic Ada", shown.orEmpty(), hidden = false, mayHide = true),
                    gridState = grid, catalogueEpoch = epoch, searching = shown == null, narrowed = true,
                    place = personPagePlace("still", all.takeIf { shown != null }, all),
                    portrait = {}, onBack = {}, onOpen = {}, onDialog = {}, nameDialog = {}, mergePicker = {},
                    onHide = {}, selectedUris = null, onSelectionChange = {}, onRemoveSelected = null,
                    confirmMerge = {}, sort = bySize, onSort = {}, onShuffle = {},
                    view = PersonPageView(SearchMediaKind.ALL, offersKind = false, onKind = {}))
            } }
        }
        waitFor { tops().isNotEmpty() }
        if (rows) {
            compose.onNodeWithTag("atlas-person-view").performClick()
            compose.onNodeWithTag("atlas-view-original").performScrollTo().performClick()
            waitFor { compose.onAllNodesWithTag(ROWS).fetchSemanticsNodes().isNotEmpty() && tops().isNotEmpty() }
        }
        compose.onNodeWithTag(if (rows) ROWS else "atlas-timeline-grid").performScrollToIndex(if (rows) 15 else 40)
        compose.waitForIdle()
    }

    private fun waitFor(reached: () -> Boolean) = compose.waitUntil(20_000L) { compose.waitForIdle(); reached() }

    /** Where each photo on screen stands, by its number. */
    private fun tops(): Map<Long, Float> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .associate { PHOTO.find(it.config[SemanticsProperties.TestTag])!!.groupValues[1].toLong() to it.positionInRoot.y }

    private fun change(empty: () -> Unit) {
        page()
        val before = tops()
        val first = before.keys.min()
        assertTrue("further down: $before", first > 4)
        compose.runOnIdle { epoch = 2L; shown = null }
        empty()
        compose.runOnIdle { shown = photos.drop(3) }
        waitFor { tops().isNotEmpty() }
        compose.waitForIdle()
        val row = { tops: Map<Long, Float> -> tops[first] }
        assertEquals("photo $first; before $before, now ${tops()}", row(before), row(tops()))
    }

    @Test fun afterTheEmptyPageWasDrawnThePhotosStandWhereTheyWere() = change { waitFor { tops().isEmpty() } }

    @Test fun soTheyDoWhenTheAnswerComesAtOnce() = change { }

    @Test fun otherPhotosOrOtherWordsAreAnotherPlace() {
        val videos = PageFilter(kind = SearchMediaKind.VIDEOS)
        val here = personPagePlace("still", PageFilter(), PageFilter())
        assertNotEquals(here, personPagePlace("sea", null, PageFilter()))
        assertNotEquals(here, personPagePlace("still", null, videos))
        assertEquals("the old photos stay until the next are there", here, personPagePlace("still", PageFilter(), videos))
    }

    /** #2729: three photos before the ones on screen go; every frame from then on shows the page's photos. */
    private fun changedUnderTheSameAccess() {
        page()
        val before = tops()
        val first = before.keys.min()
        assertTrue("further down: $before", first > 4)
        compose.mainClock.autoAdvance = false
        fun frames(change: () -> Unit): List<Map<Long, Float>> {
            compose.runOnUiThread { change(); Snapshot.sendApplyNotifications() }
            return List(90) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(3); tops() }
        }
        val seen = frames { shown = photos.drop(3) }
        assertEquals("photo $first stays; $before, then ${seen.distinct()}", setOf(before[first]),
            seen.map { it[first] }.toSet())
        assertEquals("the others moved up to close the gap", photos.drop(3).map { it.id }.filter { it in seen.last() },
            seen.last().keys.sorted())
        assertTrue("and not only the same photos in the same places", seen.last() != before)

        // Photo access that changed: nothing of before is kept on the page, not for one frame.
        val anew = frames { epoch = 2L; shown = photos.drop(30) }
        assertTrue("$anew", anew.all { tops -> tops.keys.none { it <= 30 } })
    }

    @Test fun aChangedLibraryLeavesThePhotosOnScreen() = changedUnderTheSameAccess()

    @Test fun soItDoesInTheirOwnShapes() { rows = true; changedUnderTheSameAccess() }

    private companion object {
        const val ROWS = "atlas-ratio-gallery"
        val PHOTO = Regex("^atlas-(?:timeline|ratio)-media-(\\d+)")
        val TILE = SemanticsMatcher("a photo") { node ->
            PHOTO.containsMatchIn(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
        }
    }
}
