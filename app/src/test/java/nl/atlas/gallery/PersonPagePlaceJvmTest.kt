package nl.atlas.gallery

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
 * A search on a person's page while the library changes: the page shows no photos until the new library
 * is looked through, and then the same photos stand where they were.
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

    private fun page() {
        val all = PageFilter()
        compose.setContent {
            AtlasGalleryTheme(dark = false) { Surface(color = MaterialTheme.colorScheme.background) {
                PersonPageScreen(ui = PersonPageUi("Synthetic Ada", shown.orEmpty(), hidden = false, mayHide = true),
                    gridState = grid, catalogueEpoch = epoch, searching = shown == null, narrowed = true,
                    place = personPagePlace("still", all.takeIf { shown != null }, all),
                    portrait = {}, onBack = {}, onOpen = {}, onDialog = {}, nameDialog = {}, mergePicker = {},
                    onHide = {}, selectedUris = null, onSelectionChange = {}, onRemoveSelected = null,
                    confirmMerge = {}, sort = bySize, onSort = {}, onShuffle = {})
            } }
        }
        waitFor { tops().isNotEmpty() }
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToIndex(40)
        compose.waitForIdle()
    }

    private fun waitFor(reached: () -> Boolean) = compose.waitUntil(20_000L) { compose.waitForIdle(); reached() }

    /** Where each photo on screen stands, by its number. */
    private fun tops(): Map<Long, Float> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .associate { it.config[SemanticsProperties.TestTag].removePrefix(PREFIX).toLong() to it.positionInRoot.y }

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

    private companion object {
        const val PREFIX = "atlas-timeline-media-"
        val TILE = SemanticsMatcher("a photo") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith(PREFIX)
        }
    }
}
