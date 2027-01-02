package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.DrainMainLooperRule
import nl.atlas.gallery.JVM_SCREENSHOT_DIR
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.SearchPagesShell
import nl.atlas.gallery.SearchPagesShell.Page
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2400 (FIND-3B3): earlier searches under a page's own search while typing, in its header and in the bar
 * above the slab, on the app's own field, panel, matching and history ([SearchPagesShell]).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class RecentSearchRowsJvmTest {
    @get:Rule(order = -2) val drain = DrainMainLooperRule()
    @get:Rule val compose = createComposeRule()
    private val shell = SearchPagesShell()
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var named by mutableStateOf(setOf("ada"))

    private val store = SearchHistoryStore(object : SearchHistoryFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
    }).apply { load() }
    private val photos = SearchHistoryScope.PHOTOS
    private fun kept(scope: SearchHistoryScope = photos) = store.state.value.entries(scope).map { it.text }
    /** Oldest first, as somebody searched them. */
    private fun searched(vararg texts: String, scope: SearchHistoryScope = photos) = texts.forEach { text ->
        store.update { it.remember(scope, SearchHistoryEntry(text)) }
    }

    private fun show(page: Page) {
        shell.page = page
        compose.setContent {
            val state = store.state.collectAsState()
            val scope = rememberCoroutineScope()
            shell.history = remember { SearchHistoryController(store, state, scope, SnackbarHostState()) { named } }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { shell.Content() }
                }
            }
        }
    }
    private fun openHeader() = compose.onNodeWithTag("atlas-search-expand").performClick()
    private fun openBar() = compose.runOnIdle { assertTrue(shell.bar.requestOpen()) }

    private val field get() = compose.onNodeWithTag("atlas-scoped-search-field")
    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun await(what: String, condition: () -> Boolean) = try {
        compose.waitUntil(what, 10_000L, condition)
    } catch (timeout: Throwable) {
        throw AssertionError("$what; words '${shell.search.query}'; on screen:\n" +
            compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE), timeout)
    }

    /** What TalkBack reads for every offered row, from the top down. */
    private fun rows(): List<String> = compose.onAllNodes(
        hasTestTag("atlas-search-recent-row") or hasTestTag("atlas-scoped-suggestion")
    ).fetchSemanticsNodes().sortedBy { it.positionInRoot.y }
        .map { it.config[SemanticsProperties.ContentDescription].single() }
    private fun awaitRows(vararg expected: String) = await("rows ${expected.toList()}") { rows() == expected.toList() }
    private fun recent(text: String) = "Recent search $text, search again"
    private val bo = "Person Bo, add as filter"
    private val ada = "Person Ada, add as filter"
    /** "bo" is in its name as well. */
    private val harbour = "Album Harbour, add as filter"

    private fun save(name: String) {
        compose.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "recent-search-rows-2400-$name.png")
        file.parentFile?.mkdirs()
        compose.onRoot().captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.length() > 0)
    }

    private fun everythingAboutTheRows(open: () -> Unit, noMatch: String?) {
        searched("harbour sunset", "adventure park", "bo at the harbour", "boat trip", "boat")
        show(Page.PICTURES)
        open()
        compose.waitForIdle()
        // Two of the three, the newest first, over the person and the album.
        field.performTextInput("bo")
        awaitRows(recent("boat"), recent("boat trip"), bo, harbour)
        compose.onNode(hasContentDescription(recent("boat"))).assertHeightIsAtLeast(48.dp)
        // The search that stands in the field gives its place to the next one.
        field.performTextReplacement("boat")
        awaitRows(recent("boat trip"))
        if (noMatch != null) assertTrue("nothing contradicts the row", !exists(hasTestTag(noMatch)))
        // No earlier search: only the person, as before.
        field.performTextReplacement("ad")
        awaitRows(recent("adventure park"), ada)
        field.performTextReplacement("ada")
        awaitRows(ada)
        field.performTextReplacement("zzz")
        awaitRows()
        if (noMatch != null) await("the sentence") { exists(hasTestTag(noMatch)) }
        // The tap of a pill: the words in the field, the newest search, submitted.
        field.performTextReplacement("sun")
        awaitRows(recent("harbour sunset"))
        compose.onNode(hasContentDescription(recent("harbour sunset"))).performScrollTo().performClick()
        await("the words in the field") { shell.search.query == "harbour sunset" }
        assertEquals("searched once, with these words", listOf("harbour sunset"), shell.submitted)
        assertEquals("harbour sunset", kept().first())
        assertEquals(5, kept().size)
        awaitRows()
    }

    @Test fun rowsInTheHeaderOfAPage() = everythingAboutTheRows(::openHeader, noMatch = null)

    @Test fun rowsInTheBarAboveTheKeyboard() = everythingAboutTheRows(::openBar, "atlas-bottom-search-no-results")

    /** A page that says it under its header; the shell's own pages say it in the bar. */
    @Test fun theHeaderSaysThatNothingMatchesOnlyWithoutARow() {
        searched("zebra crossing")
        compose.setContent {
            val state = store.state.collectAsState()
            val scope = rememberCoroutineScope()
            val history = remember { SearchHistoryController(store, state, scope, SnackbarHostState()) { named } }
            var words by remember { mutableStateOf("") }
            CompositionLocalProvider(LocalSearchHistory provides history) {
                AtlasGalleryTheme {
                    AtlasGalleryHeader(title = "Pictures", actions = {
                        AtlasSearch(query = words, onQueryChange = { words = it }, historyScope = photos,
                            noMatchText = "No pictures match “$words”")
                    })
                }
            }
        }
        openHeader()
        field.performTextInput("zeb")
        compose.waitForIdle()
        assertEquals(listOf(recent("zebra crossing")), rows())
        assertTrue("nothing contradicts the row", !exists(hasTestTag("atlas-search-no-match")))
        field.performTextReplacement("zebu")
        compose.waitForIdle()
        assertEquals(emptyList<String>(), rows())
        assertTrue("the sentence", exists(hasTestTag("atlas-search-no-match")))
    }

    @Test fun onlyThisKindOfPageItsNamedPeopleAndAHistoryThatIsOn() {
        searched("zebra album", scope = SearchHistoryScope.ALBUMS)
        searched("zebra crossing")
        store.update { it.remember(photos, SearchHistoryEntry("zebra with ada", listOf("ada"))) }
        show(Page.PICTURES)
        openHeader()
        field.performTextInput("zeb")
        awaitRows(recent("zebra with ada"), recent("zebra crossing"))
        // Ada has no name any more.
        compose.runOnIdle { named = emptySet() }
        awaitRows(recent("zebra crossing"))
        compose.runOnIdle { store.update { it.withEnabled(false) } }
        awaitRows()
        compose.runOnIdle {
            store.update { it.withEnabled(true) }
            searched("zebra crossing")
        }
        awaitRows(recent("zebra crossing"))
        compose.runOnIdle { store.update { it.clear(photos) } }
        awaitRows()
    }

    /** The Search key took these words: the page shows their photos, and no other search over them. */
    private fun noneAfterTheSearchKey(open: () -> Unit) {
        searched("harbour sunset")
        show(Page.PICTURES)
        open()
        compose.waitForIdle()
        field.performTextInput("har")
        awaitRows(recent("harbour sunset"), harbour)
        compose.runOnIdle { shell.search.submit() }
        awaitRows(harbour)
        // The next letter is typing again.
        field.performTextReplacement("harb")
        awaitRows(recent("harbour sunset"), harbour)
    }
    @Test fun noneAfterTheSearchKeyInTheHeader() = noneAfterTheSearchKey(::openHeader)
    @Test fun noneAfterTheSearchKeyInTheBar() = noneAfterTheSearchKey(::openBar)

    /** With no earlier search that matches, the other rows stand where they stood without a history. */
    @Test fun aSearchThatMatchesNothingMovesNothing() {
        show(Page.PICTURES)
        openHeader()
        field.performTextInput("bo")
        awaitRows(bo, harbour)
        fun place() = compose.onNode(hasContentDescription(bo)).fetchSemanticsNode().boundsInRoot
        val before = place()
        compose.runOnIdle { searched("red bicycle") }
        compose.waitForIdle()
        assertEquals(before, place())
    }

    @Test fun frames() {
        searched("harbour sunset", "harbour with the old boats on a grey morning in november")
        show(Page.PICTURES)
        openHeader()
        field.performTextInput("h")
        await("rows") { rows().size == 4 }
        save("header")
        compose.runOnIdle { dark = true }
        save("header-dark")
        compose.runOnIdle { fontScale = 2f }
        save("header-dark-200")
        compose.runOnIdle { dark = false; fontScale = 1f }
        openBar()
        compose.runOnIdle { shell.keyboardDp = 290 }
        await("rows in the bar") { rows().size == 4 }
        save("bar")
        compose.runOnIdle { fontScale = 2f }
        save("bar-200")
    }
}
