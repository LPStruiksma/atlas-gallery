package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.SortScreensRule.Companion.photo
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import nl.atlas.gallery.featuresearch.SearchResultsPage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #2353: while photos are chosen in the results of a search, the selection bar lies over the bar of a
 * header that leaves with the photos. It is on top and takes the taps, however far the page has scrolled.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xxhdpi")
class SelectionOverLeavingHeaderJvmTest {
    @get:Rule val compose = createComposeRule()

    private val photos = (1..60).map(::photo)
    private var chosen by mutableStateOf<GalleryBatchSelection?>(null)

    private fun chooseAllAfter(scrolledDp: Float) {
        val grid = LazyGridState()
        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                SearchResultsPage("Search by face", "back", {}, grid, subtitle = "60 photos",
                    selection = ResultsSelection(photos, 1L, { chosen }, { true }, { chosen = it })) { top ->
                    LazyVerticalGrid(GridCells.Fixed(3), state = grid, contentPadding = PaddingValues(top = top)) {
                        items(photos.size) { Box(Modifier.height(120.dp).testTag("photo-$it")) }
                    }
                }
            }
        }
        compose.runOnIdle { grid.dispatchRawDelta(scrolledDp * compose.density.density) }
        compose.runOnIdle { chosen = GalleryBatchSelection.of(photos, 1L, setOf(photos[9].uri)) }
        compose.waitForIdle()
        val bar = compose.onNodeWithTag("atlas-selection-top-bar").fetchSemanticsNode()
        assertEquals("at the top of the page", 0f, bar.positionInRoot.y, 1f)
        compose.onNodeWithTag("atlas-selection-all").performClick()
        compose.runOnIdle { assertEquals("All was tapped", photos.size, chosen?.count) }
    }

    @Test fun atTheTopOfThePage() = chooseAllAfter(0f)

    @Test fun withTheHeadlineHalfGone() = chooseAllAfter(40f)

    @Test fun farDownThePage() = chooseAllAfter(900f)
}
