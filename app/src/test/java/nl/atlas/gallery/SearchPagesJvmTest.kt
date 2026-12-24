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
import nl.atlas.gallery.featuresearch.ScopedNamedPeople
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
        shell.everybody.photoUris("ada")!!.let { uris -> inPage.filter { it.uri in uris } }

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

    /** Time for whatever is wrongly on its way; [holds] must be true throughout. */
    private fun steady(what: String, holds: () -> Boolean) = repeat(60) {
        compose.waitForIdle()
        assertTrue("$what; on screen:\n${compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE)}", holds())
        Thread.sleep(10L)
    }

    /**
     * Each library change takes the names away until People has followed it,
     * while the tab keeps its tiles. No names is not "nobody is on these photos".
     */
    @Config(sdk = [35], qualifiers = "w360dp-h1600dp-480dpi")
    @Test fun aNewLibraryNeverEmptiesTheFilteredPeopleTab() {
        show(Page.PEOPLE)
        openInHeader()
        pick("harb", "Album Harbour")
        await("only Harbour's people") { peopleShown() == listOf("Ada", "Mila") }
        compose.runOnIdle { shell.publish() }
        steady("Ada stays while the names are read") { peopleShown() == listOf("Ada", "Mila") }
        // The names are back, and Ada's Harbour photos are gone meanwhile.
        compose.runOnIdle {
            shell.named = ScopedNamedPeople(shell.everybody.named, { key ->
                if (key == "ada") setOf(shell.hills[0].uri) else shell.everybody.photoUris(key)
            })
        }
        await("who is there now") { peopleShown() == listOf("Mila") }
        // A new Activity starts without names too: it waits for them, it does not say "nobody".
        compose.runOnIdle { shell.publish(); shell.activity++ }
        awaitNode(hasTestTag("atlas-people-chips-loading"))
        steady("still reading") { exists(hasTestTag("atlas-people-chips-loading")) }
        compose.runOnIdle { shell.named = shell.everybody }
        await("everyone in Harbour") { peopleShown() == listOf("Ada", "Mila") }
    }

    @Test fun aPersonChipKeepsItsNameWhilePeopleIsReadAndGoesWithThePerson() {
        show(Page.PICTURES)
        openInHeader()
        pick("ada", "Person Ada")
        awaitPhotos(ada(shell.library))
        val chip = hasContentDescription("Person Ada, remove filter")
        compose.runOnIdle { shell.publish() }
        steady("the chip keeps its name") { exists(chip) }
        compose.runOnIdle { shell.activity++ }
        steady("also after a rotation") { exists(chip) }
        compose.runOnIdle { shell.named = shell.everybody }
        awaitPhotos(ada(shell.library))
        // Ada was the same person as Bo: her key is in no complete list of names any more.
        compose.runOnIdle { shell.named = ScopedNamedPeople(shell.everybody.named.drop(1), shell.everybody.photoUris) }
        await("the chip of a person who is gone goes too") { !exists(chip) }
        awaitPhotos(shell.library)
        assertFalse(exists(hasTestTag("atlas-scoped-chip")))
        assertFalse(shell.search.facets.hasScopedChips())
    }

    @Test fun thePageKeepsItsPhotosWhileAChosenPersonsAreReadAgain() {
        show(Page.PICTURES)
        openInHeader()
        pick("bo", "Person Bo")
        val before = shell.hills.takeLast(4)
        awaitPhotos(before)
        // The next answer for Bo is slow to match, as in a large library.
        val ready = CountDownLatch(1)
        val asked = CountDownLatch(1)
        val slow = object : AbstractSet<String>() {
            private val now = setOf(shell.hills[0].uri)
            override val size get() = now.size
            override fun iterator() = now.iterator()
            override fun contains(element: String): Boolean {
                asked.countDown()
                ready.await(20, TimeUnit.SECONDS)
                return element in now
            }
        }
        compose.runOnIdle { shell.named = ScopedNamedPeople(shell.everybody.named, { slow }) }
        await("Bo's photos are being matched again") { asked.count == 0L }
        steady("the photos stay meanwhile") { photos() == before.map { "photo-${it.id}" } }
        ready.countDown()
        awaitPhotos(listOf(shell.hills[0]))
    }

    @Test fun aSuggestionCountsWhatTheOtherChipsLeave() {
        show(Page.PICTURES)
        openInHeader()
        field.performTextInput("hills")
        awaitNode(hasText("Album, 10 photos"))
        compose.onNodeWithTag("atlas-search-clear").performClick()
        pick("ada", "Person Ada")
        field.performTextInput("hills")
        awaitNode(hasText("Album, 2 photos"))
        compose.onNodeWithTag("atlas-search-clear").performClick()
        // Ada and Bo share no photo, so Bo would leave nothing; "bo" is also in Harbour.
        field.performTextInput("bo")
        awaitNode(hasText("Album, 3 photos"))
        steady("Bo is not offered") { !exists(hasContentDescription("Person Bo, add as filter")) }
        compose.onNodeWithTag("atlas-search-clear").performClick()
        pick("hills", "Album Hills")
        awaitPhotos(ada(shell.hills))
        // Albums add up: Harbour offers Ada's three photos there, not the none it shares with Hills.
        field.performTextInput("harb")
        awaitNode(hasText("Album, 3 photos"))
        compose.onNode(hasContentDescription("Album Harbour, add as filter")).performScrollTo().performClick()
        awaitPhotos(ada(shell.library))
    }

    @Test fun twoAlbumsWithOneNameSayWhereTheyAre() {
        show(Page.PICTURES)
        val card = listOf(shell.photo(41, SearchPagesShell.HARBOUR, "1a2b-3c4d"))
        val scans = listOf(shell.photo(51, "Documents/Harbour/"))
        compose.runOnIdle { shell.publish(shell.harbour + card + scans); shell.named = shell.everybody }
        openInHeader()
        field.performTextInput("harb")
        awaitNode(hasText("Pictures/Harbour · Storage 1a2b-3c4d"))
        awaitNode(hasText("Pictures/Harbour · Shared storage"))
        awaitNode(hasText("Documents/Harbour · Shared storage"))
        val onCard = hasContentDescription("Album Harbour, Pictures/Harbour, Storage 1a2b-3c4d, add as filter")
        compose.onNode(onCard).performScrollTo().performClick()
        awaitPhotos(card)
        // One Harbour chip says enough by itself; the next Harbour offered still says where it is.
        awaitNode(hasContentDescription("Album Harbour, remove filter"))
        field.performTextInput("harb")
        awaitNode(hasContentDescription("Album Harbour, Documents/Harbour, Shared storage, add as filter"))
        compose.onNode(hasContentDescription("Album Harbour, Pictures/Harbour, Shared storage, add as filter"))
            .performScrollTo().performClick()
        awaitPhotos(shell.harbour + card)
        awaitNode(hasContentDescription("Album Harbour, Pictures/Harbour, Storage 1a2b-3c4d, remove filter"))
        awaitNode(hasContentDescription("Album Harbour, Pictures/Harbour, Shared storage, remove filter"))
        awaitNode(hasText("Harbour · Storage 1a2b-3c4d"))
        awaitNode(hasText("Harbour · Shared storage"))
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
