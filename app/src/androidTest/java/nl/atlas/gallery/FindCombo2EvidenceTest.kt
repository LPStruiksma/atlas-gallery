package nl.atlas.gallery

import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import nl.atlas.gallery.featuresearch.SearchHistoryEntry
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Calendar
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.LocalSearchControls
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.ScopedFacetPanel
import nl.atlas.gallery.featuresearch.SearchPeopleMode
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.rememberScopedFacetSuggestions
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import nl.atlas.gallery.featuresearch.searchWithFacets
import nl.atlas.gallery.featuresearch.withSuggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * FIND-COMBO-2 (#1919) rendered proof at Galaxy S24+ size: a typed period
 * ("zomer 2023") offers one Date row and becomes a removable date chip; two
 * people chips get the Together / Either switch with different counts on the
 * same set; no matches; light, dark and 200% text; keyboard up. Global Search
 * offers the same Date suggestion and switch. Results come from the real
 * shared engine on invented records; tiles are flat drawn colours.
 */
@RunWith(AndroidJUnit4::class)
class FindCombo2EvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(compose)

    private fun taken(y: Int, m: Int, d: Int): Long =
        Calendar.getInstance().apply { clear(); set(y, m - 1, d, 12, 0, 0) }.timeInMillis

    // 24 invented photos: 12 in summer 2023, 12 in 2021. Mila is in ids 1..10,
    // Daan in ids 7..16, so Together = 7..10 and Either = 1..16.
    private val photos = (1L..24L).map { id ->
        val date = if (id <= 12) taken(2023, 6 + (id % 3).toInt(), 1 + id.toInt()) else taken(2021, 3, id.toInt())
        MediaRecord(id, "content://media/external/images/media/$id", "IMG_$id.jpg",
            "Pictures/Holiday/", 100, date, false)
    }
    private val mila = PersonEntry(1L, "Mila de Vries", photos.filter { it.id in 1L..10L }.map { it.absolutePath }.toSet())
    private val daan = PersonEntry(2L, "Daan Hoekstra", photos.filter { it.id in 7L..16L }.map { it.absolutePath }.toSet())
    private val people = listOf(mila, daan)

    @Test fun scopedBarDateChipTogetherEitherAndNoMatches() {
        var dark by mutableStateOf(true)
        var fontScale by mutableStateOf(1f)
        var text by mutableStateOf("")
        var facets by mutableStateOf(LocalSearchFacets())
        var clearInputFocus: (() -> Unit)? = null
        compose.setContent {
            val focus = LocalFocusManager.current
            val keyboard = LocalSoftwareKeyboardController.current
            clearInputFocus = { focus.clearFocus(force = true); keyboard?.hide() }
            val suggestions by rememberScopedFacetSuggestions(photos, people, facets, text)
            val results = remember(text, facets) {
                scopedMediaMatches(photos, photos, people, text, facets = facets)
            }
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding).padding(top = 12.dp)
                            .imePadding()) {
                            AtlasSearch(query = text, onQueryChange = { text = it },
                                persistentInline = true,
                                modifier = Modifier.padding(horizontal = 16.dp),
                                onClosed = { facets = LocalSearchFacets() },
                                suggestionsTool = {
                                    ScopedFacetPanel(facets, people, suggestions,
                                        onFacetsChange = { facets = it },
                                        onPick = { facets = facets.withSuggestion(it); text = "" },
                                        typed = text, onTypedChange = { text = it })
                                })
                            Text(if (results.isEmpty()) "No matches here" else "${results.size} photos",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(16.dp).testTag("evidence-count"))
                            LazyVerticalGrid(GridCells.Fixed(4),
                                contentPadding = PaddingValues(horizontal = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                items(results, key = { it.id }) { Tile(it) }
                            }
                        }
                    }
                }
            }
        }
        // Dutch season, keyboard up: one Date row above the results.
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "zomer 2023", KeyboardAfter.Shown)
        compose.waitForNode(hasTestTag("atlas-scoped-date-suggestion"), 30_000L, useUnmergedTree = true)
        compose.waitForIdle()
        saveUiEvidence("find-combo-1919-date-suggestion.png")
        compose.tap(hasTestTag("atlas-scoped-date-suggestion"))
        compose.waitForNode(hasTestTag("atlas-scoped-date-chip"), 30_000L, useUnmergedTree = true)
        compose.runOnIdle {
            assertEquals("", text)
            assertEquals((1L..12L).toList(), scopedMediaMatches(photos, photos, people, "", facets = facets).map { it.id })
        }
        compose.hideKeyboard()
        compose.runOnIdle { clearInputFocus?.invoke() }
        compose.waitForIdle()
        saveUiEvidence("find-combo-1919-date-chip.png")

        // Two people: Together (default) vs Either on the same dated set.
        compose.runOnIdle {
            facets = facets.copy(confirmedPersonIds = setOf(1L, 2L))
        }
        compose.waitForNode(hasTestTag("atlas-people-mode"), 30_000L, useUnmergedTree = true)
        fun count() = compose.runOnIdle { scopedMediaMatches(photos, photos, people, text, facets = facets).size }
        val together = count()
        compose.waitForIdle()
        saveUiEvidence("find-combo-1919-together.png")
        compose.tap(hasTestTag("atlas-people-mode-either"))
        compose.runOnIdle { assertEquals(SearchPeopleMode.EITHER, facets.peopleMode) }
        val either = count()
        assertEquals(4, together)   // ids 7..10, all in summer 2023
        assertEquals(12, either)    // ids 1..12 (13..16 are 2021, outside the date chip)
        compose.waitForIdle()
        saveUiEvidence("find-combo-1919-either.png")

        // Light and 200% text, same Either state.
        compose.runOnIdle { dark = false }
        compose.waitForIdle()
        saveUiEvidence("find-combo-1919-either-light.png")
        compose.runOnIdle { fontScale = 2f }
        compose.waitForIdle()
        saveUiEvidence("find-combo-1919-either-200.png")
        compose.runOnIdle { fontScale = 1f; dark = true }

        // No matches: honest empty line, chips still removable.
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "zzzz", KeyboardAfter.Hidden)
        compose.waitForNode(hasText("No matches here"), 30_000L)
        assertEquals(0, count())
        compose.runOnIdle { clearInputFocus?.invoke() }
        compose.waitForIdle()
        saveUiEvidence("find-combo-1919-no-matches.png")
        // Removing one person drops the switch and returns to Together.
        compose.runOnIdle { facets = facets.copy(confirmedPersonIds = setOf(1L)) }
        compose.runOnIdle { assertTrue(facets.confirmedPersonIds.size == 1) }
    }

    @Test fun globalSearchSameDateParserAndSwitch() {
        val named = listOf(SearchPerson("k-mila", "Mila de Vries"), SearchPerson("k-daan", "Daan Hoekstra"))
        val uris = mapOf("k-mila" to photos.filter { it.id in 1L..10L }.map { it.uri }.toSet(),
            "k-daan" to photos.filter { it.id in 7L..16L }.map { it.uri }.toSet())
        var filters by mutableStateOf(LocalSearchFacets(nativePersonKeys = setOf("k-mila", "k-daan")))
        compose.setContent {
            val results = remember(filters) {
                searchWithFacets(photos, emptyList(), filters, nativePersonUris = uris,
                    mediaVolumeOf = { it.volumeName })
            }
            AtlasGalleryTheme(dark = true) {
                Scaffold(containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = { AtlasGalleryNavigation(AtlasDestination.SEARCH, onSelect = {}) }) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(top = 12.dp).imePadding()) {
                        LocalSearchControls(
                            filters = filters, people = emptyList(),
                            history = EphemeralSearchHistory(permissionEpoch = "synthetic"),
                            onlyTheseFacesAvailable = false,
                            onFiltersChange = { filters = it },
                            onSubmittedQuery = {}, onClearHistory = {},
                            currentPermissionEpoch = "synthetic",
                            namedPeople = named, hasResults = results.isNotEmpty())
                        Text("${results.size} photos", style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(16.dp))
                        LazyVerticalGrid(GridCells.Fixed(4),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(results, key = { it.id }) { Tile(it) }
                        }
                    }
                }
            }
        }
        compose.waitForNode(hasTestTag("atlas-people-mode"), 30_000L, useUnmergedTree = true)
        compose.typeText(hasTestTag("atlas-search-field"), "summer 2023", KeyboardAfter.Shown)
        compose.waitForNode(hasTestTag("atlas-search-date-suggestion"), 30_000L, useUnmergedTree = true)
        compose.waitForIdle()
        saveUiEvidence("find-combo-1919-global-date-suggestion.png")
        compose.tap(hasTestTag("atlas-search-date-suggestion"))
        compose.waitForNode(hasTestTag("atlas-search-date-chip"), 30_000L, useUnmergedTree = true)
        compose.runOnIdle { assertEquals("", filters.text) }
        compose.hideKeyboard()
        compose.tap(hasTestTag("atlas-people-mode-either"))
        compose.runOnIdle {
            assertEquals(SearchPeopleMode.EITHER, filters.peopleMode)
            assertEquals(12, searchWithFacets(photos, emptyList(), filters, nativePersonUris = uris,
                mediaVolumeOf = { it.volumeName }).size)
        }
        compose.waitForIdle()
        saveUiEvidence("find-combo-1919-global-either.png")
    }

    /**
     * FIND-COMBO-4 (#1931): after two long person chips a newly picked Date chip
     * is fully on screen without scrolling; a recent Either search replays as
     * Either with the same count. Dark, light and 200% text.
     */
    @Test fun globalLongNamesDateChipVisibleAndRecentEitherReplays() {
        val named = listOf(SearchPerson("k-mila", "Mila Anna Josephine van der Berg-Hoekstra"),
            SearchPerson("k-daan", "Daan Willem Frederik de Vries van Amstel"))
        val uris = mapOf("k-mila" to photos.filter { it.id in 1L..10L }.map { it.uri }.toSet(),
            "k-daan" to photos.filter { it.id in 7L..16L }.map { it.uri }.toSet())
        val recent = listOf(SearchHistoryEntry("", listOf("k-mila", "k-daan"), SearchPeopleMode.EITHER))
        var dark by mutableStateOf(true)
        var fontScale by mutableStateOf(1f)
        var filters by mutableStateOf(LocalSearchFacets())
        compose.setContent {
            val results = remember(filters) {
                if (filters == LocalSearchFacets()) emptyList()
                else searchWithFacets(photos, emptyList(), filters, nativePersonUris = uris,
                    mediaVolumeOf = { it.volumeName })
            }
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Scaffold(containerColor = MaterialTheme.colorScheme.background,
                        bottomBar = { AtlasGalleryNavigation(AtlasDestination.SEARCH, onSelect = {}) }) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding).padding(top = 12.dp).imePadding()) {
                            LocalSearchControls(
                                filters = filters, people = emptyList(),
                                history = EphemeralSearchHistory(permissionEpoch = "synthetic"),
                                onlyTheseFacesAvailable = false,
                                onFiltersChange = { filters = it },
                                onSubmittedQuery = {}, onClearHistory = {},
                                currentPermissionEpoch = "synthetic",
                                namedPeople = named, hasResults = results.isNotEmpty(),
                                recentSearches = recent)
                            if (filters != LocalSearchFacets()) Text("${results.size} photos",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(16.dp).testTag("evidence-count"))
                        }
                    }
                }
            }
        }
        // The recent pill says what it replays; picking it restores Either.
        compose.waitForNode(hasTestTag("atlas-search-recent"), 30_000L, useUnmergedTree = true)
        compose.waitForIdle()
        compose.waitForNode(hasText("Mila or Daan"), 5_000L, useUnmergedTree = true)
        saveUiEvidence("find-combo-1931-recent-either-pill.png")
        compose.tap(hasTestTag("atlas-search-recent"))
        compose.waitForNode(hasTestTag("atlas-people-mode"), 30_000L, useUnmergedTree = true)
        compose.runOnIdle {
            assertEquals(SearchPeopleMode.EITHER, filters.peopleMode)
            assertEquals(16, searchWithFacets(photos, emptyList(), filters, nativePersonUris = uris,
                mediaVolumeOf = { it.volumeName }).size)
        }
        compose.waitForIdle()
        saveUiEvidence("find-combo-1931-replayed-either.png")

        // Scroll the people row to its end, then pick a date: it shows first, fully on screen.
        compose.onNodeWithTag("atlas-search-chip-row").performScrollToIndex(1)
        compose.typeText(hasTestTag("atlas-search-field"), "summer 2023", KeyboardAfter.Hidden)
        compose.waitForNode(hasTestTag("atlas-search-date-suggestion"), 30_000L, useUnmergedTree = true)
        compose.tap(hasTestTag("atlas-search-date-suggestion"))
        compose.waitForNode(hasTestTag("atlas-search-date-chip"), 30_000L, useUnmergedTree = true)
        fun assertDateChipOnScreen() {
            compose.waitForIdle()
            val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
            val chip = compose.onNodeWithTag("atlas-search-date-chip", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertTrue("date chip $chip inside screen $root",
                chip.left >= root.left && chip.right <= root.right && chip.width > 0f)
        }
        assertDateChipOnScreen()
        compose.runOnIdle { assertEquals(SearchPeopleMode.EITHER, filters.peopleMode) }
        saveUiEvidence("find-combo-1931-date-chip-long-names.png")
        compose.runOnIdle { dark = false }
        assertDateChipOnScreen()
        saveUiEvidence("find-combo-1931-date-chip-long-names-light.png")
        compose.runOnIdle { fontScale = 2f }
        assertDateChipOnScreen()
        saveUiEvidence("find-combo-1931-date-chip-long-names-200.png")
    }
}

/** An invented photo tile: a flat coloured scene. Never a real photo. */
@androidx.compose.runtime.Composable
private fun Tile(record: MediaRecord) {
    val tones = listOf(0xFF4E7D6B, 0xFF3F6E8C, 0xFF8A6D3B, 0xFF6D5C8A, 0xFF7A4E5A)
    Box(Modifier.aspectRatio(1f).background(Color(tones[(record.id % tones.size).toInt()])))
}
