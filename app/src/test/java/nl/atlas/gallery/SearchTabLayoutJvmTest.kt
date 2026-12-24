package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeWithVelocity
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuregrid.AtlasFeatureGrid
import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #1187: a finger on the Search tab of a phone on its side, 780 x 360, over controls of a known height. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w780dp-h360dp-land-mdpi")
class SearchTabLayoutJvmTest {
    @get:Rule val compose = createComposeRule()

    private val photos = List(80) { i ->
        MediaRecord(i.toLong(), "content://atlas.test/fold/$i", "Fold $i", "DCIM/ATLAS-TEST/", 1_000L + i,
            1_790_000_000_000L - i * 1_000L, isVideo = false, providerVersion = "synthetic-fold",
            generationModified = 1L, widthPixels = 1000, heightPixels = 1000)
    }
    private var words by mutableStateOf("harbour")
    private var chosen by mutableStateOf<GalleryBatchSelection?>(null)
    private val fold = SearchFold()
    private lateinit var grid: LazyGridState

    private fun show(controls: Int) {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 1L) {
                    Box(Modifier.size(780.dp, 360.dp).testTag("page")) {
                        grid = rememberLazyGridState()
                        val selection = ResultsSelection(photos, 1L, { chosen }, { true }, { chosen = it })
                        SearchTabLayout(fold, grid, words, photos.size, selection, marking = false,
                            controls = { Box(Modifier.fillMaxWidth().height(controls.dp)) },
                            orderLine = { panel, _ -> panel() }, panel = {}) {
                            AtlasFeatureGrid(photos, grid, busy = false, onOpen = {}, modifier = Modifier.fillMaxSize(),
                                viewKey = "fold", catalogueEpoch = 1L, entryDensity = GridDensity.MEDIUM,
                                // As on the Search tab: no "View as" row above the photos.
                                showViewAs = false,
                                selectedMediaUris = selection.uris, onSelectionChange = selection::select, cover = fold)
                        }
                    }
                }
            }
        }
        compose.waitUntil(20_000L) {
            compose.onAllNodes(hasTestTag(tag(0)), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        assertEquals("the photos start under the controls", controls.toFloat(), topOf(0), 0f)
    }

    private fun tag(photo: Int) = "atlas-grid-media-$photo-photo"
    private fun node(photo: Int) = compose.onNodeWithTag(tag(photo), useUnmergedTree = true).fetchSemanticsNode()
    private fun topOf(photo: Int) = node(photo).positionInRoot.y
    private fun page() = compose.onNodeWithTag("page")
    private fun barHeight() = compose.onNodeWithTag("atlas-selection-top-bar").fetchSemanticsNode().size.height.toFloat()

    /** Slow at the end: nothing flies on. */
    private fun drag(from: Float, to: Float) {
        page().performTouchInput { swipeWithVelocity(Offset(390f, from), Offset(390f, to), 0f, 600L) }
        compose.waitForIdle()
    }

    private fun hold(photo: Int): Offset {
        val at = node(photo).boundsInRoot.center
        page().performTouchInput { down(at) }
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()
        assertEquals("selected", setOf(photos[photo].uri), chosen?.uris)
        return at
    }

    private fun lift() {
        page().performTouchInput { up() }
        compose.waitForIdle()
    }

    private fun gridAtTop() = grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0

    @Test fun theControlsScrollAwayBeforeThePhotosAndComeBackAfterThem() {
        show(controls = 250)
        drag(from = 350f, to = 200f)
        val part = topOf(0)
        assertTrue("part of the controls is gone: $part", part in 60f..160f)
        assertTrue("the photos themselves are not scrolled", gridAtTop())
        drag(from = 350f, to = 50f)
        assertEquals("all of the controls is gone", 0f, fold.top, 0f)
        assertTrue("then the photos scroll", !gridAtTop())
        drag(from = 20f, to = 350f)
        drag(from = 20f, to = 350f)
        assertEquals("and back", 250f, topOf(0), 0f)
    }

    @Test fun theSamePhotosStandStillUntilTheFingerIsUp() {
        show(controls = 330)
        hold(1)
        compose.mainClock.advanceTimeBy(1_000L)
        assertEquals("under the finger", 330f, topOf(1), 0f)
        lift()
        assertTrue("a bar: ${barHeight()}", barHeight() >= 48f)
        assertEquals("right under the bar", barHeight(), topOf(1), 1f)
        chosen = null
        compose.waitForIdle()
        assertEquals("the controls are back", 330f, topOf(1), 0f)
    }

    /** The grid is as high as the window and ends below it: its own lower edge can never be reached. */
    @Test fun aDragScrollsAtTheEndThatCanBeSeen() {
        show(controls = 120)
        val at = hold(0)
        page().performTouchInput { moveTo(Offset(at.x, 300f)); moveTo(Offset(at.x, 352f)) }
        compose.mainClock.advanceTimeBy(1_500L)
        page().performTouchInput { moveBy(Offset(1f, 0f)) }
        assertTrue("the photos scroll under the finger", grid.firstVisibleItemIndex > 0)
        lift()
        val count = checkNotNull(chosen).count
        val rowsInSight = 3 * grid.layoutInfo.maxSpan
        assertTrue("$count photos chosen, more than the $rowsInSight in sight at first", count > rowsInSight)
    }

    @Test fun aSelectionThatEndsAmongScrolledPhotosLeavesThemWhereTheyAre() {
        show(controls = 250)
        hold(0)
        lift()
        drag(from = 340f, to = 100f)
        assertTrue("scrolled", !gridAtTop())
        val inSight = grid.layoutInfo.visibleItemsInfo.first { topOf(it.index) >= barHeight() }.index
        val at = topOf(inSight)
        chosen = null
        compose.waitForIdle()
        assertEquals("photo $inSight", at, topOf(inSight), 0f)
        repeat(3) { drag(from = 20f, to = 350f) }
        assertEquals("the controls are above the first photo", 250f, topOf(0), 0f)
    }

    @Test fun theControlsScrollAwayWhereTheWindowHoldsLittleText() {
        assertTrue("on its side", searchControlsFold(360, 1f))
        assertTrue("upright at 200%", searchControlsFold(780, 2f))
        assertTrue("upright at 150%", searchControlsFold(780, 1.5f))
        assertFalse("upright at 130%", searchControlsFold(780, 1.3f))
        assertFalse("upright", searchControlsFold(780, 1f))
        assertFalse("not measured yet", searchControlsFold(0, 1f))
        assertFalse("a tablet at 200%", searchControlsFold(1_280, 2f))
    }

    @Test fun anotherSearchStartsWithItsControlsInSight() {
        show(controls = 250)
        drag(from = 350f, to = 200f)
        assertTrue(topOf(0) < 250f)
        words = "hills"
        compose.waitForIdle()
        assertEquals(250f, topOf(0), 0f)
    }
}
