package nl.atlas.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.LocalSearchControls
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchHistoryEntry
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.SearchSuggestionKind
import nl.atlas.gallery.featuresearch.SearchSuggestionSource
import nl.atlas.gallery.featuresearch.describeSearchDateWindow
import nl.atlas.gallery.featuresearch.searchWithFacets
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #182 (FIND-3) at Galaxy S24+ size, on the Search tab's own controls and search: typed letters offer
 * an earlier search, then people and albums, then the months and one file name of this library, and a
 * tap finds those photos. Light, dark, 200% text and no match. Invented people and photos, drawn here.
 */
@RunWith(AndroidJUnit4::class)
class SearchTabRowsEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(compose)

    private fun photo(id: Long, date: String, name: String) = MediaRecord(id,
        "content://media/external/images/media/$id", name, "Pictures/June walk/", 100,
        LocalDate.parse(date).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), false)

    private val june2021 = (1L..9L).map { photo(it, "2021-06-0$it", "IMG_2021060${it}_100000.jpg") }
    private val june2019 = (11L..17L).map { photo(it, "2019-06-04", "June_2019_$it.jpg") }
    private val rain = (21L..24L).map { photo(it, "2018-10-02", "june rain $it.jpg") }
    private val library = june2021 + june2019 + rain
    private val juna = SearchPerson("juna", "Juna Vermeer")
    private val album = SearchSuggestionSource(SearchSuggestionKind.ALBUM, "June walk",
        albumRelativePath = "Pictures/June walk/", albumVolume = "external")
    private var filters by mutableStateOf(LocalSearchFacets())
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)

    private fun found() = searchWithFacets(library, emptyList(), filters, mediaVolumeOf = { it.volumeName },
        nativePersonUris = mapOf("juna" to june2019.map { it.uri }.toSet()))
    private fun save(name: String) {
        compose.waitForIdle()
        saveUiEvidence("search-tab-rows-182-$name.png")
    }
    private fun type(words: String) {
        compose.runOnIdle { filters = LocalSearchFacets() }
        compose.typeText(FIELD, words, KeyboardAfter.Shown)
    }

    @Test fun rowsWhileTyping() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Scaffold(containerColor = MaterialTheme.colorScheme.background, bottomBar = {
                        AtlasGalleryNavigation(AtlasDestination.SEARCH, onSelect = {})
                    }) { padding ->
                        val active = filters != LocalSearchFacets()
                        val results = remember(filters) { if (active) found() else emptyList() }
                        LazyVerticalGrid(GridCells.Fixed(4), Modifier.fillMaxSize().padding(padding)
                            // As in the app: the keyboard covers the bar, so its height counts once.
                            .consumeWindowInsets(padding).imePadding(),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Column(Modifier.padding(top = 12.dp)) {
                                    LocalSearchControls(filters = filters, people = emptyList(),
                                        history = EphemeralSearchHistory(permissionEpoch = "synthetic"),
                                        onlyTheseFacesAvailable = false, onFiltersChange = { filters = it },
                                        onSubmittedQuery = {}, onClearHistory = {},
                                        suggestionSources = if (filters.text.isBlank()) emptyList() else listOf(album),
                                        currentPermissionEpoch = "synthetic", hasResults = results.isNotEmpty(),
                                        namedPeople = listOf(juna),
                                        personAvatar = { Box(Modifier.fillMaxSize().background(picture(3))) },
                                        recentSearches = listOf(SearchHistoryEntry("june rain"),
                                            SearchHistoryEntry("2019", listOf("juna")), SearchHistoryEntry("red bicycle")),
                                        photos = library)
                                    if (active && results.isEmpty()) Text("No results for “${filters.text.trim()}”",
                                        Modifier.padding(16.dp))
                                }
                            }
                            items(results, key = { it.id }) { Box(Modifier.aspectRatio(1f).background(picture(it.id))) }
                        }
                    }
                }
            }
        }

        type("jun")
        compose.awaitThat("the rows") {
            compose.exists(EARLIER) && compose.exists(MONTH) && compose.exists(hasContentDescription("Date June 2019, add as filter"))
        }
        save("rows")
        compose.runOnIdle { dark = true }
        save("rows-dark")
        compose.runOnIdle { fontScale = 2f }
        save("rows-200")
        compose.onNode(MONTH).performScrollTo()
        save("rows-200-months")
        compose.runOnIdle { dark = false; fontScale = 1f }
        compose.onNode(EARLIER).performScrollTo()

        // An earlier search, by its words: its photos again.
        compose.tap(EARLIER)
        compose.awaitThat("the words in the field") { compose.runOnIdle { filters.text } == "june rain" }
        assertEquals(rain.toSet(), compose.runOnIdle { found() }.toSet())

        // A month: the date as a chip, and its photos.
        type("jun")
        compose.awaitThat("the month") { compose.exists(MONTH) }
        compose.hideKeyboard()
        compose.tap(MONTH)
        compose.awaitThat("the date") { compose.runOnIdle { filters.dateWindow } != null }
        compose.runOnIdle {
            assertEquals("June 2021", describeSearchDateWindow(checkNotNull(filters.dateWindow)))
            assertEquals(june2021.toSet(), found().toSet())
        }
        save("month-chosen")

        // A file name.
        type("IMG_2021")
        compose.awaitThat("the file name") { compose.exists(NAME) }
        save("file-name")
        compose.hideKeyboard()
        compose.tap(NAME)
        // The row offers the start that the photos of one day share, so it finds that day.
        compose.awaitThat("its words are searched") { compose.runOnIdle { filters.text } == "IMG_20210601" }
        assertEquals(june2021.take(1).toSet(), compose.runOnIdle { found() }.toSet())

        type("zzz")
        compose.awaitThat("nothing matches") { compose.exists(hasText("No results for “zzz”")) }
        compose.waitForIdle()
        listOf("atlas-search-recent-row", "atlas-search-month-row", "atlas-search-name-row").forEach {
            assertEquals(false, compose.exists(hasTestTag(it)))
        }
        save("no-match")
    }

    private companion object {
        val FIELD = hasTestTag("atlas-search-field")
        val EARLIER = hasContentDescription("Recent search june rain, search again")
        val MONTH = hasContentDescription("Date June 2021, add as filter")
        val NAME = hasTestTag("atlas-search-name-row")

        /** An invented picture: a sky and a ground in its own hue. Never a real photo. */
        fun picture(id: Long): Brush {
            val hue = id * 47f % 360f
            return Brush.verticalGradient(0f to Color.hsv(hue, 0.18f, 0.93f), 0.55f to Color.hsv(hue, 0.35f, 0.78f),
                0.56f to Color.hsv((hue + 140f) % 360f, 0.35f, 0.5f), 1f to Color.hsv((hue + 140f) % 360f, 0.45f, 0.35f))
        }
    }
}
