package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.AtlasBottomSearchPanel
import nl.atlas.gallery.featuresearch.AtlasBottomSearchState
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.LocalAtlasBottomSearch
import nl.atlas.gallery.featuresearch.LocalSearchHistory
import nl.atlas.gallery.featuresearch.ScopedNamedPeople
import nl.atlas.gallery.featuresearch.ScopedOwn
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.SearchHistoryController
import nl.atlas.gallery.featuresearch.SearchHistoryEntry
import nl.atlas.gallery.featuresearch.SearchHistoryFile
import nl.atlas.gallery.featuresearch.SearchHistoryScope
import nl.atlas.gallery.featuresearch.SearchHistoryStore
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #2400 (FIND-3B3) at Galaxy S24+ size, on the field, history, panel and matching the pages use: typed
 * letters offer an earlier search of this page over its albums, in the header and in the bar above the
 * keyboard; a tap searches it again. Light, dark, 200% text and no match. Invented photos, drawn tiles.
 */
@RunWith(AndroidJUnit4::class)
class RecentSearchRowsEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(compose)

    private fun photo(id: Long, name: String, album: String) = MediaRecord(id,
        "content://media/external/images/media/$id", name, "Pictures/$album/", 100, 1_700_000_000_000L - id * 86_400_000L, false)

    private val sunset = (1L..7L).map { photo(it, "sunset_0$it.jpg", "Harbour") }
    private val harbour = sunset + (8L..18L).map { photo(it, "boats_0$it.jpg", "Harbour") }
    private val pictures = harbour + (21L..34L).map { photo(it, "walk_0$it.jpg", "Hills") }

    /** In memory only. */
    private val history = SearchHistoryStore(object : SearchHistoryFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
    }).apply {
        load()
        for (words in listOf("harbour sunset", "red bicycle", "harbour boats in the morning")) {
            update { it.remember(SearchHistoryScope.PHOTOS, SearchHistoryEntry(words)) }
        }
    }
    private val search = ScopedSearchState()
    private val bar = AtlasBottomSearchState()
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)

    private fun recent(words: String) = hasContentDescription("Recent search $words, search again")
    private val harbourAlbum = hasContentDescription("Album Harbour, add as filter")
    private fun type(words: String) {
        if (compose.runOnIdle { search.query.isNotEmpty() }) compose.tap(hasTestTag("atlas-search-clear"))
        compose.typeText(FIELD, words, KeyboardAfter.Shown)
    }
    private fun save(name: String) {
        compose.waitForIdle()
        saveUiEvidence("recent-search-rows-2400-$name.png")
    }

    @Test fun earlierSearchesWhileTyping() {
        compose.setContent {
            val kept = history.state.collectAsState()
            val scope = rememberCoroutineScope()
            val controller = remember { SearchHistoryController(history, kept, scope, SnackbarHostState()) { emptySet() } }
            val results = remember(search.query, search.facets) {
                scopedMediaMatches(pictures, pictures, emptyList(), search.query, facets = search.facets)
            }
            val noMatch = if (results.isEmpty()) "No pictures match ${search.described}" else null
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale),
                LocalSearchHistory provides controller, LocalAtlasBottomSearch provides bar) {
                AtlasGalleryTheme(dark = dark) {
                    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                            AtlasGalleryHeader(title = "Pictures", actions = {
                                AtlasSearch(query = search.query, onQueryChange = { search.query = it },
                                    historyScope = SearchHistoryScope.PHOTOS, kept = search,
                                    noMatchText = noMatch, onClosed = { search.clear() },
                                    scopeChip = rememberOverviewScopeChip("Pictures", null, Tile),
                                    suggestionsTool = {
                                        OverviewFacetPanel(search, "Pictures", pictures, emptyList(),
                                            ScopedNamedPeople(emptyList(), { null }), ScopedOwn(), Tile)
                                    })
                            })
                            LazyVerticalGrid(GridCells.Fixed(4), Modifier.weight(1f).padding(top = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                items(results, key = { it.id }) { Tile(it, Modifier.aspectRatio(1f)) }
                            }
                            AtlasBottomSearchPanel(bar)
                        }
                    }
                }
            }
        }

        compose.tap(hasTestTag("atlas-search-expand"))
        // Only an earlier search begins with these letters.
        type("sun")
        compose.awaitThat("the earlier search") { compose.exists(recent("harbour sunset")) }
        save("recent")
        // Two earlier searches, the newest first, over the album.
        type("har")
        compose.awaitThat("the album under them") {
            compose.exists(recent("harbour boats in the morning")) && compose.exists(recent("harbour sunset")) &&
                compose.exists(harbourAlbum)
        }
        save("recent-beside-album")
        compose.runOnIdle { dark = true }
        save("recent-dark")
        compose.runOnIdle { fontScale = 2f }
        save("recent-200")
        compose.runOnIdle { dark = false; fontScale = 1f }

        // The tap searches it again: the words in the field, its photos on the page, no row for itself.
        compose.tap(recent("harbour sunset"))
        compose.awaitThat("the words in the field") { compose.runOnIdle { search.query } == "harbour sunset" }
        compose.awaitThat("the row is gone") { !compose.exists(recent("harbour sunset")) }
        assertEquals("harbour sunset", history.state.value.entries(SearchHistoryScope.PHOTOS).first().text)
        assertEquals(sunset, compose.runOnIdle {
            scopedMediaMatches(pictures, pictures, emptyList(), search.query, facets = search.facets)
        })

        // No earlier search and nothing on this page: the sentence, as before.
        type("zzz")
        compose.awaitThat("nothing matches") { compose.exists(hasText("No pictures match “zzz”")) }
        compose.onAllNodesWithTag("atlas-search-recent-row", useUnmergedTree = true).assertCountEquals(0)
        save("no-match")

        // The same rows in the bar above the keyboard.
        compose.hideKeyboard()
        compose.runOnIdle { search.clear() }
        compose.runOnIdle { assertTrue("the page offers its search", bar.requestOpen()) }
        compose.awaitThat("the field in the bar") { compose.exists(FIELD) }
        compose.typeText(FIELD, "har", KeyboardAfter.Shown)
        compose.awaitThat("the rows in the bar") {
            compose.exists(recent("harbour sunset")) && compose.exists(harbourAlbum)
        }
        save("bar")
    }

    private companion object {
        val FIELD = hasTestTag("atlas-scoped-search-field")

        /** An invented picture: a sky and a ground in its own hue. Never a real photo. */
        val Tile: @Composable (MediaRecord, Modifier) -> Unit = { photo, modifier ->
            val hue = photo.id * 47f % 360f
            Box(modifier.background(Brush.verticalGradient(0f to Color.hsv(hue, 0.18f, 0.93f),
                0.55f to Color.hsv(hue, 0.35f, 0.78f), 0.56f to Color.hsv((hue + 140f) % 360f, 0.35f, 0.5f),
                1f to Color.hsv((hue + 140f) % 360f, 0.45f, 0.35f))).testTag("photo-${photo.id}"))
        }
    }
}
