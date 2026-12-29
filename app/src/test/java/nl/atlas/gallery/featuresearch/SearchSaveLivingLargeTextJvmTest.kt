package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ORG-LIVE (#1788) review finding: at 200% text, "Save as living album" and
 * "Clear filters · keep search words" shared one unweighted Row, which
 * squeezed Clear filters to one letter per line. Both actions must stay inside
 * the screen and Clear filters must read as words (at most two lines tall);
 * "Clear albums" in the same view keeps one line.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS)
class SearchSaveLivingLargeTextJvmTest {
    @get:Rule val compose = createComposeRule()

    private fun render(fontScale: Float) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                MaterialTheme {
                    Column(Modifier.fillMaxSize()) {
                        LocalSearchControls(
                            filters = LocalSearchFacets(nativePersonKeys = setOf("k-daan"),
                                albumLocations = setOf(SearchAlbumLocation("external_primary", "Pictures/Beach/")),
                                kind = SearchMediaKind.PHOTOS),
                            people = emptyList(), history = EphemeralSearchHistory(), onlyTheseFacesAvailable = false,
                            onFiltersChange = {}, onSubmittedQuery = {}, onClearHistory = {},
                            namedPeople = listOf(SearchPerson("k-daan", "Daan")),
                            hasResults = true, onSaveAsLivingAlbum = {})
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertReadable(fontScale: Float) {
        render(fontScale)
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val save = compose.onNodeWithTag("atlas-search-save-living").fetchSemanticsNode().boundsInRoot
        val clear = compose.onNodeWithTag("atlas-search-clear-filters").fetchSemanticsNode().boundsInRoot
        val density = compose.density.density
        val lineDp = 20f * fontScale
        println("ORG-LIVE layout fontScale=$fontScale save=$save clear=$clear screen=$screen")
        assertTrue("Save inside the screen at $fontScale: $save", save.right <= screen.right + 0.5f && save.left >= 0f)
        assertTrue("Clear filters inside the screen at $fontScale: $clear", clear.right <= screen.right + 0.5f && clear.left >= 0f)
        assertTrue("Clear filters reads as words at $fontScale (height ${clear.height / density} dp): $clear",
            clear.height / density <= 2 * lineDp + 24f)
        assertTrue("Clear filters is wider than a letter at $fontScale: $clear", clear.width / density >= 120f)
        // The same view's "Clear albums" beside "Selected albums · any" had the same squeeze.
        val albums = compose.onNodeWithTag("atlas-search-albums-clear").fetchSemanticsNode().boundsInRoot
        println("ORG-LIVE layout fontScale=$fontScale clearAlbums=$albums")
        assertTrue("Clear albums reads as words at $fontScale: $albums",
            albums.height / density <= lineDp + 24f && albums.right <= screen.right + 0.5f)
    }

    @Test fun bothActionsStayReadableAt100() = assertReadable(1f)

    @Test fun bothActionsStayReadableAt200() = assertReadable(2f)
}
