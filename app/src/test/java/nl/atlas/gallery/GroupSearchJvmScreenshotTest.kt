package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.LocalSearchControls
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.ScopedFacetPanel
import nl.atlas.gallery.featuresearch.SearchHistoryEntry
import nl.atlas.gallery.featuresearch.SearchPeople
import nl.atlas.gallery.featuresearch.SearchPeopleMode
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.SearchSuggestion
import nl.atlas.gallery.featuresearch.SearchSuggestionKind
import nl.atlas.gallery.featuresearch.SearchSuggestionSource
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** GROUPS-1C (#2519): first names, roles and associations in the search field, light and dark. Invented people. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class GroupSearchJvmScreenshotTest {
    private val people = listOf(SearchPerson("a", "Lotte de Vries"), SearchPerson("b", "Lotte Bakker"),
        SearchPerson("c", "Anne-Lotte van den Berg-Jansen"), SearchPerson("d", "Nora"), SearchPerson("e", "Daan"),
        SearchPerson("f", "Work Friend"))
    private val words = SearchPeople(people, PersonGroupState(mapOf(
        "a" to PersonGroups("Friend", setOf("University of Amsterdam")), "b" to PersonGroups("Friend", setOf("Work", "Rowing")),
        "d" to PersonGroups("Mother", setOf("Family")), "e" to PersonGroups("Brother", setOf("Family", "Rowing")))))

    private fun page(name: String, facets: LocalSearchFacets, font: Float = 1f, results: Boolean = false,
                     recents: List<SearchHistoryEntry> = emptyList()) {
        val pair = jvmScreenshot(name) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    LocalSearchControls(filters = facets, people = emptyList(), history = EphemeralSearchHistory(),
                        onlyTheseFacesAvailable = false, onFiltersChange = {}, onSubmittedQuery = {}, onClearHistory = {},
                        namedPeople = people, hasResults = results, recentSearches = recents, peopleWords = words,
                        personAvatar = { person -> Box(Modifier.fillMaxSize().background(
                            Color.hsv(people.indexOf(person) * 55f, 0.45f, 0.8f))) },
                        dateNowMillis = 1_763_000_000_000L)
                }
            }
        }
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }

    @Test fun everyoneCalledLotteAboveEachOfThem() = page("group-search-lotte", LocalSearchFacets(text = "lotte"))
    @Test fun aGroupAndAPersonWithTheSameWord() = page("group-search-same-word", LocalSearchFacets(text = "work"))
    @Test fun chips() = page("group-search-chips", LocalSearchFacets(text = "beach",
        groupIds = setOf("group:name:lotte", "group:label:rowing"), nativePersonKeys = setOf("d"),
        peopleMode = SearchPeopleMode.TOGETHER), results = true)
    @Test fun aWordThatMeansNobody() = page("group-search-nobody",
        LocalSearchFacets(groupIds = setOf("group:label:chess club")), results = true)
    @Test fun whatSearchOpensWith() = page("group-search-start", LocalSearchFacets(), recents = listOf(
        SearchHistoryEntry("beach", emptyList(), SearchPeopleMode.TOGETHER, listOf("group:label:family"))))
    @Test fun largeText() = page("group-search-lotte-200", LocalSearchFacets(text = "lotte"), font = 2f)
    @Test fun largeTextChips() = page("group-search-chips-200", LocalSearchFacets(
        groupIds = setOf("group:label:university of amsterdam", "group:name:lotte")), font = 2f, results = true)

    @Test fun insideAnAlbum() {
        val family = checkNotNull(words.group("group:label:family"))
        val pair = jvmScreenshot("group-search-scoped") {
            Box(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
                ScopedFacetPanel(LocalSearchFacets(groupIds = setOf("group:name:lotte")), emptyList(),
                    listOf(SearchSuggestion(SearchSuggestionSource(SearchSuggestionKind.PEOPLE_GROUP, family.title,
                        groupId = family.id), family.count)),
                    onFacetsChange = {}, onPick = {}, named = people, groups = words)
            }
        }
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }
}
