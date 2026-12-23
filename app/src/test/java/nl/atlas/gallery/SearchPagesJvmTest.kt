package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.Density
import nl.atlas.gallery.SearchPagesShell.Page
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.hasScopedChips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * FIND-COMBO-3 (#1920): the shared chips on Pictures, an album page and the
 * People tab, in the header search and in the bar under the thumb.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SearchPagesJvmTest {
    @get:Rule(order = -2) val drain = DrainMainLooperRule()
    @get:Rule val compose = createComposeRule()
    private val shell = SearchPagesShell()

    private fun show(page: Page) {
        shell.page = page
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
                AtlasGalleryTheme(dark = false) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { shell.Content() }
                }
            }
        }
        compose.waitForIdle()
    }

    private val field get() = compose.onNodeWithTag("atlas-scoped-search-field")
    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    /** A timeout also says what was on screen, and what the page's search held. */
    private fun await(what: String, condition: () -> Boolean) = try {
        compose.waitUntil(what, 10_000L, condition)
    } catch (timeout: Throwable) {
        throw AssertionError("$what; words '${shell.search.query}', chips ${shell.search.facets}, bar open " +
            "${shell.bar.open}; on screen:\n${compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE)}", timeout)
    }
    private fun awaitNode(matcher: SemanticsMatcher) = await(matcher.description) { exists(matcher) }

    private fun openInHeader() = compose.onNodeWithTag("atlas-search-expand").performClick()
    private fun openInBar() {
        compose.runOnIdle { assertTrue(shell.bar.requestOpen()) }
        compose.waitForIdle()
    }

    private fun pick(typed: String, chip: String) {
        field.performTextInput(typed)
        awaitNode(hasContentDescription("$chip, add as filter"))
        compose.onNode(hasContentDescription("$chip, add as filter")).performScrollTo().performClick()
        awaitNode(hasContentDescription("$chip, remove filter"))
        compose.waitForIdle()
        assertEquals("the words that found it are used up", "", shell.search.query)
    }

    private fun photos() = compose.onAllNodes(SemanticsMatcher("a photo tile") { node ->
        node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { null }
            ?.startsWith("photo-") == true
    }).fetchSemanticsNodes().map { it.config[androidx.compose.ui.semantics.SemanticsProperties.TestTag] }
    private fun awaitPhotos(expected: List<MediaRecord>) {
        val tags = expected.map { "photo-${it.id}" }
        await("photos ${expected.map { it.id }}") { photos() == tags }
    }
    private fun ada(inPage: List<MediaRecord>) =
        shell.named.photoUris("ada")!!.let { uris -> inPage.filter { it.uri in uris } }

    private fun peopleShown() = listOf("Ada", "Bo", "Mila", "Daan").filter { exists(hasText(it)) }

    @Test fun anAlbumPagesHeaderSearchTakesAPersonChipAndStaysInTheAlbum() {
        show(Page.ALBUM)
        openInHeader()
        awaitNode(hasContentDescription("Inside Harbour"))
        field.performTextInput("ad")
        awaitNode(hasText("Inside Harbour, also matching"))
        // Counted on this page only, not in the library.
        awaitNode(hasText("Person, 3 photos"))
        compose.onNodeWithTag("atlas-search-clear").performClick()
        // The album itself, and people and albums that are not in it, are never offered.
        for (elsewhere in listOf("harbour", "hills", "bo", "daan")) {
            field.performTextInput(elsewhere)
            compose.waitForIdle()
            compose.onAllNodesWithTag("atlas-scoped-suggestion").assertCountEquals(0)
            compose.onNodeWithTag("atlas-search-clear").performClick()
        }
        pick("ada", "Person Ada")
        awaitPhotos(ada(shell.harbour))
        compose.onNode(hasContentDescription("Person Ada, remove filter")).performClick()
        awaitPhotos(shell.harbour)
        awaitNode(hasContentDescription("Inside Harbour"))
    }

    @Test fun picturesBarUnderTheThumbTakesAlbumAndPersonChips() {
        show(Page.PICTURES)
        openInBar()
        field.assertIsFocused()
        pick("hill", "Album Hills")
        awaitPhotos(shell.hills)
        pick("ad", "Person Ada")
        awaitPhotos(ada(shell.hills))
        compose.onAllNodesWithTag("atlas-search-bar").assertCountEquals(0)
        compose.onNode(hasContentDescription("Album Hills, remove filter")).performScrollTo().performClick()
        awaitPhotos(ada(shell.library))
        // Close is the end of this search: words and chips.
        compose.onNodeWithTag("atlas-search-close").performClick()
        awaitPhotos(shell.library)
        assertFalse(shell.search.active)
    }

    /** Tall enough for all four people: the list only composes what is in view. */
    @Config(sdk = [35], qualifiers = "w360dp-h1600dp-480dpi")
    @Test fun thePeopleTabKeepsWhoIsInTheAlbumsPhotosAndNamesStillFilter() {
        show(Page.PEOPLE)
        assertEquals(listOf("Ada", "Bo", "Mila", "Daan"), peopleShown())
        openInHeader()
        field.performTextInput("harb")
        awaitNode(hasText("Inside People, also matching"))
        awaitNode(hasText("Album, 2 people"))
        compose.onNodeWithTag("atlas-search-clear").performClick()
        pick("harb", "Album Harbour")
        await("only Harbour's people") { peopleShown() == listOf("Ada", "Mila") }
        field.performTextInput("mi")
        await("both combine") { peopleShown() == listOf("Mila") }
        compose.onNodeWithTag("atlas-search-clear").performClick()
        compose.onNode(hasContentDescription("Album Harbour, remove filter")).performClick()
        await("everybody again") { peopleShown() == listOf("Ada", "Bo", "Mila", "Daan") }
    }

    @Test fun backAndRotationKeepWordsAndChipsInTheHeader() {
        show(Page.ALBUM)
        openInHeader()
        pick("ada", "Person Ada")
        field.performTextInput("p2")
        val both = shell.harbour.filter { it.name == "p2.jpg" }
        awaitPhotos(both)
        compose.runOnIdle { shell.activity++ }
        awaitPhotos(both)
        field.assertIsNotFocused()
        compose.onNode(hasContentDescription("Person Ada, remove filter")).assertExists()
        compose.onNodeWithTag("atlas-search-bar").assertExists()
        assertFalse(shell.bar.open)
    }

    @Test fun aPhotoAndBackKeepAChipWithoutWordsInSight() {
        for (inBar in listOf(false, true)) {
            if (!inBar) {
                show(Page.ALBUM)
                openInHeader()
            } else {
                // A search the page itself drops takes its field along (#1174).
                compose.runOnIdle { shell.search.clear() }
                compose.waitForIdle()
                compose.onAllNodesWithTag("atlas-search-bar").assertCountEquals(0)
                openInBar()
            }
            pick("ada", "Person Ada")
            compose.runOnIdle { shell.photoOpen = true }
            awaitNode(hasText("A photo"))
            compose.runOnIdle { shell.photoOpen = false }
            awaitPhotos(ada(shell.harbour))
            // #1174: a filter is never on while its field is out of sight.
            compose.onNode(hasContentDescription("Person Ada, remove filter")).assertExists()
            field.assertIsNotFocused()
            assertEquals(inBar, shell.bar.open)
        }
    }

    @Test fun backAndRotationKeepWordsAndChipsInTheBar() {
        show(Page.PEOPLE)
        openInBar()
        pick("harb", "Album Harbour")
        await("only Harbour's people") { peopleShown() == listOf("Ada", "Mila") }
        compose.runOnIdle { shell.page = Page.PERSON }
        compose.waitForIdle()
        assertFalse("the person's page has its own search", shell.bar.open)
        assertFalse(shell.search.active)
        compose.runOnIdle { shell.page = Page.PEOPLE }
        await("Back to Harbour's people") { peopleShown() == listOf("Ada", "Mila") }
        assertTrue("the bar that shows the chip is back", shell.bar.open)
        compose.onNodeWithTag("atlas-bottom-search").assertExists()
        field.assertIsNotFocused()
        compose.runOnIdle { shell.activity++ }
        await("the same after a rotation") { peopleShown() == listOf("Ada", "Mila") }
        assertTrue(shell.bar.open)
        assertTrue(shell.search.facets.hasScopedChips())
        compose.onAllNodesWithTag("atlas-search-bar").assertCountEquals(0)
    }

    @Test fun noResultsSayTheSearchDidItAndWholeLibraryEndsThePagesSearch() {
        show(Page.ALBUM)
        openInBar()
        pick("ada", "Person Ada")
        field.performTextInput("zzz")
        awaitNode(hasText("No pictures match “zzz”"))
        awaitNode(hasText("No matching pictures"))
        assertEquals(emptyList<String>(), photos())
        compose.onNodeWithTag("atlas-bottom-search-whole-library").performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse("nothing narrows the album when Back returns to it", shell.search.active)
    }

    @Test fun leavingThroughTheBarsOtherSearchesDropsTheChips() {
        show(Page.PICTURES)
        openInBar()
        pick("hill", "Album Hills")
        compose.onNodeWithTag("atlas-bottom-search-faces").performClick()
        compose.waitForIdle()
        assertFalse(shell.bar.open)
        assertFalse(shell.search.active)
        awaitPhotos(shell.library)
    }
}
