package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import nl.atlas.gallery.SearchPagesShell.Page
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** FIND-COMBO-3 (#1920): the states of the unit as JVM frames, light and dark. Record only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SearchPagesFramesJvmTest {
    @get:Rule(order = -2) val drain = DrainMainLooperRule()
    @get:Rule val compose = createComposeRule()

    private val ada = LocalSearchFacets(nativePersonKeys = setOf("ada"))
    private fun album(path: String) = LocalSearchFacets(albumLocations = setOf(SearchAlbumLocation("external", path)))

    private fun frame(
        name: String, page: Page, words: String = "", chips: LocalSearchFacets = LocalSearchFacets(),
        inBar: Boolean = false, keyboard: Boolean = false, fontScale: Float = 1f, awaitText: String,
        shell: SearchPagesShell = SearchPagesShell()
    ) {
        shell.page = page
        shell.keyboardDp = if (keyboard) 290 else 0
        shell.search.apply { query = words; facets = chips; this.inBar = inBar }
        var dark by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { shell.Content() }
                }
            }
        }
        for (mode in listOf("light", "dark")) {
            compose.runOnIdle { dark = mode == "dark" }
            try {
                compose.waitUntil(awaitText, 10_000L) {
                    compose.onAllNodes(hasText(awaitText, substring = true)).fetchSemanticsNodes().isNotEmpty()
                }
            } catch (timeout: Throwable) {
                throw AssertionError("$awaitText; words '${shell.search.query}', chips ${shell.search.facets}, bar " +
                    "open ${shell.bar.open}; on screen:\n${compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE)}", timeout)
            }
            compose.waitForIdle()
            val file = File(JVM_SCREENSHOT_DIR, "$name-$mode.png")
            check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
            compose.onRoot().captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            assertTrue("${file.name} written", file.length() > 0)
        }
    }

    @Test fun albumSuggestions() = frame("find-combo-1920-album-suggestions", Page.ALBUM, words = "a",
        awaitText = "Inside Harbour, also matching")
    @Test fun albumSuggestionsInTheBar() = frame("find-combo-1920-album-bar-keyboard", Page.ALBUM, words = "a",
        inBar = true, keyboard = true, awaitText = "Inside Harbour, also matching")
    @Test fun albumWithAPersonChip() = frame("find-combo-1920-album-person", Page.ALBUM, chips = ada, awaitText = "Ada")
    @Test fun albumWithItsChipRemoved() = frame("find-combo-1920-album-restored", Page.ALBUM, awaitText = "Harbour")
    @Test fun picturesWithAnAlbumChip() = frame("find-combo-1920-pictures-album", Page.PICTURES,
        chips = album(SearchPagesShell.HILLS), inBar = true, awaitText = "Hills")
    @Test fun picturesSuggestions() = frame("find-combo-1920-pictures-suggestions", Page.PICTURES, words = "h",
        inBar = true, keyboard = true, awaitText = "Inside Pictures, also matching")
    /** Harbour on the phone and Harbour on the card: the rows and the chips say which is which. */
    private fun twins() = SearchPagesShell().apply {
        publish(library + (41L..46L).map { photo(it, SearchPagesShell.HARBOUR, "1a2b-3c4d") })
        named = everybody
    }
    private val bothHarbours = LocalSearchFacets(albumLocations =
        listOf("external", "1a2b-3c4d").mapTo(HashSet()) { SearchAlbumLocation(it, SearchPagesShell.HARBOUR) })
    @Test fun twoAlbumsWithOneName() = frame("find-combo-1920-same-name-suggestions", Page.PICTURES,
        words = "har", awaitText = "Storage 1a2b-3c4d", shell = twins())
    @Test fun twoAlbumsWithOneNameAt200Percent() = frame("find-combo-1920-same-name-suggestions-font200",
        Page.PICTURES, words = "har", fontScale = 2f, awaitText = "Storage 1a2b-3c4d", shell = twins())
    @Test fun twoChipsWithOneName() = frame("find-combo-1920-same-name-chips", Page.PICTURES,
        chips = bothHarbours, awaitText = "Harbour · Storage 1a2b-3c4d", shell = twins())
    @Test fun twoChipsWithOneNameAt200Percent() = frame("find-combo-1920-same-name-chips-font200", Page.PICTURES,
        chips = bothHarbours, fontScale = 2f, awaitText = "Harbour · Storage 1a2b-3c4d", shell = twins())
    @Test fun peopleSuggestions() = frame("find-combo-1920-people-suggestions", Page.PEOPLE, words = "har",
        awaitText = "Inside People, also matching")
    @Test fun peopleWithAnAlbumChip() = frame("find-combo-1920-people-album", Page.PEOPLE,
        chips = album(SearchPagesShell.HARBOUR), awaitText = "Mila")
    @Test fun peopleWithAnAlbumChipInTheBar() = frame("find-combo-1920-people-album-bar", Page.PEOPLE,
        chips = album(SearchPagesShell.HARBOUR), inBar = true, awaitText = "Mila")
    @Test fun noResults() = frame("find-combo-1920-no-results", Page.PICTURES, words = "zzz",
        chips = album(SearchPagesShell.HILLS), inBar = true, keyboard = true, awaitText = "No pictures match")
    @Test fun noResultsInTheHeader() = frame("find-combo-1920-no-results-header", Page.ALBUM, words = "zzz",
        chips = ada, awaitText = "No matching pictures")

    @Test fun albumSuggestionsAt200Percent() = frame("find-combo-1920-album-suggestions-font200", Page.ALBUM,
        words = "a", fontScale = 2f, awaitText = "Inside Harbour, also matching")
    @Test fun barAt200Percent() = frame("find-combo-1920-album-bar-keyboard-font200", Page.ALBUM, words = "a",
        inBar = true, keyboard = true, fontScale = 2f, awaitText = "Inside Harbour, also matching")
    @Test fun peopleAt200Percent() = frame("find-combo-1920-people-album-font200", Page.PEOPLE,
        chips = album(SearchPagesShell.HARBOUR), fontScale = 2f, awaitText = "Mila")
    @Test fun noResultsAt200Percent() = frame("find-combo-1920-no-results-font200", Page.PICTURES, words = "zzz",
        chips = album(SearchPagesShell.HILLS), inBar = true, keyboard = true, fontScale = 2f,
        awaitText = "No pictures match")
}
