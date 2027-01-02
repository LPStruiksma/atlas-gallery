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
import nl.atlas.gallery.featureplaces.PlaceAtlasTest
import nl.atlas.gallery.featureplaces.SameSpotCoordinate
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.LocalSearchControls
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.PlacesKnown
import nl.atlas.gallery.featuresearch.ScopedFacetPanel
import nl.atlas.gallery.featuresearch.SearchHistoryEntry
import nl.atlas.gallery.featuresearch.SearchPeople
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.SearchPlaces
import nl.atlas.gallery.featuresearch.SearchSuggestion
import nl.atlas.gallery.featuresearch.SearchSuggestionKind
import nl.atlas.gallery.featuresearch.SearchSuggestionSource
import nl.atlas.gallery.featuresearch.SuggestionInside
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** PLACE-SEARCH (#2553): places in the search field, light and dark. Invented people, trips and photos. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PlaceSearchJvmScreenshotTest {
    private val trips = listOf(Triple(300, 52.0907, 5.1214), Triple(132, 48.8584, 2.2945), Triple(48, 53.0550, 4.7970),
        Triple(1204, 52.3600, 4.8852), Triple(61, 36.4618, 25.3753), Triple(9, 33.6609, -95.5555), Triple(85, 40.7580, -73.9855))
    private val spots = trips.flatMap { (count, lat, lon) -> List(count) { SameSpotCoordinate.of(lat, lon)!! } }
    private val library = spots.indices.map { MediaRecord(it + 1L, "content://${it + 1}", "a.jpg", "DCIM/", 1, it * 86_400_000L, false) }
    private fun places(known: PlacesKnown = PlacesKnown.All) =
        SearchPlaces.of(library, PlaceAtlasTest.atlas, known) { spots[(it.id - 1).toInt()] }

    private val people = listOf(SearchPerson("d", "Nora"), SearchPerson("e", "Daan"))
    private fun words(places: SearchPlaces) = SearchPeople(people, PersonGroupState(mapOf(
        "d" to PersonGroups("Mother", setOf("Family")), "e" to PersonGroups("Brother", setOf("Family")))), places = places)

    private fun page(name: String, facets: LocalSearchFacets, font: Float = 1f, results: Boolean = false,
                     places: SearchPlaces = places(), recents: List<SearchHistoryEntry> = emptyList()) {
        val pair = jvmScreenshot(name) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    LocalSearchControls(filters = facets, people = emptyList(), history = EphemeralSearchHistory(),
                        onlyTheseFacesAvailable = false, onFiltersChange = {}, onSubmittedQuery = {}, onClearHistory = {},
                        namedPeople = people, hasResults = results, recentSearches = recents, peopleWords = words(places),
                        personAvatar = { person -> Box(Modifier.fillMaxSize().background(
                            Color.hsv(people.indexOf(person) * 55f, 0.45f, 0.8f))) },
                        dateNowMillis = 1_763_000_000_000L)
                }
            }
        }
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }
    private fun id(label: String) = places().all.first { it.label == label }.id
    private val chips get() = LocalSearchFacets(groupIds = setOf("group:label:family"), placeIds = setOf(id("Paris")))

    @Test fun whileTyping() = page("place-search-typing", LocalSearchFacets(text = "my family in par"))
    @Test fun whileTypingLarge() = page("place-search-typing-200", LocalSearchFacets(text = "my family in par"), font = 2f)
    @Test fun chips() = page("place-search-chips", chips, results = true)
    @Test fun chipsLarge() = page("place-search-chips-200", chips, results = true, font = 2f)
    @Test fun stillReading() = page("place-search-reading", chips, results = true, places = places(PlacesKnown.Reading(12_400, 54_210)))
    @Test fun whatSearchOpensWith() = page("place-search-start", LocalSearchFacets(), recents = listOf(
        SearchHistoryEntry("", groupIds = listOf("group:label:family"), placeIds = listOf(id("Paris")))))
    @Test fun noAccessAtStart() = page("place-search-start-no-access", LocalSearchFacets(), places = SearchPlaces.unknown(PlacesKnown.NoAccess))
    @Test fun noAccess() = page("place-search-no-access", LocalSearchFacets(text = "my family in Paris"), places = SearchPlaces.unknown(PlacesKnown.NoAccess))
    @Test fun noAccessLarge() = page("place-search-no-access-200", LocalSearchFacets(text = "my family in Paris"), font = 2f,
        places = SearchPlaces.unknown(PlacesKnown.NoAccess))

    @Test fun insideAnAlbum() {
        val places = places()
        val paris = checkNotNull(places.place(id("Paris")))
        val pair = jvmScreenshot("place-search-scoped") {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
                ScopedFacetPanel(LocalSearchFacets(placeIds = setOf(id("Amsterdam"))), emptyList(),
                    listOf(SearchSuggestion(SearchSuggestionSource(SearchSuggestionKind.PLACE, paris.label, placeId = paris.id),
                        paris.detail, SuggestionInside(120, 12))),
                    onFacetsChange = {}, onPick = {}, named = people, groups = words(places))
            }
        }
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }
}
