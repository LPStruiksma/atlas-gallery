package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class SearchStartPlannerTest {
    private val zone = TimeZone.getTimeZone("UTC")
    private val now = Calendar.getInstance(zone).apply {
        clear(); set(2026, Calendar.DECEMBER, 9)
    }.timeInMillis

    private fun item(id: Long, video: Boolean = false, path: String = "DCIM/Camera/",
        size: Long = 10L, favourite: Boolean = false, known: Boolean = true,
        date: Long = now): MediaRecord = MediaRecord(id,
        "content://media/external/images/media/$id", "sample$id.jpg", path,
        size, date, video, isFavorite = favourite, favoriteKnown = known)

    @Test fun optionsUseOnlyPositiveEvidenceFromAccessibleCatalogue() {
        val older = Calendar.getInstance(zone).apply {
            clear(); set(2024, Calendar.DECEMBER, 2)
        }.timeInMillis
        val rows = listOf(
            item(1, video = true),
            item(2, path = "Pictures/Screenshots/"),
            item(3, favourite = true),
            item(4, date = older),
            item(5, favourite = true, known = false))
        val planned = planSearchStart(rows, now, zone)
        assertEquals(SearchStartChoice.entries.toSet(), planned.available)
        assertEquals(10L, planned.largestFileFloorBytes)
        assertEquals(emptySet<SearchStartChoice>(), planSearchStart(emptyList(), now, zone).available)
        assertFalse(SearchStartChoice.FAVOURITES in planSearchStart(
            listOf(rows.last()), now, zone).available)
    }

    @Test fun quickPredicatesNeverBroadenResults() {
        val photo = item(1)
        val favourite = item(2, favourite = true)
        val screenshot = item(3, path = "Pictures/Screenshots/")
        val video = item(4, video = true)
        val rows = listOf(photo, favourite, screenshot, video)
        assertEquals(listOf(favourite), searchWithFacets(rows, emptyList(),
            LocalSearchFacets(quickFacet = SearchQuickFacet.FAVOURITES)))
        assertEquals(listOf(screenshot), searchWithFacets(rows, emptyList(),
            LocalSearchFacets(quickFacet = SearchQuickFacet.SCREENSHOTS)))
        assertTrue(searchWithFacets(rows, emptyList(),
            LocalSearchFacets(quickFacet = SearchQuickFacet.LARGEST_FILES)).isEmpty())
        assertEquals(rows, searchWithFacets(rows, emptyList(), LocalSearchFacets()))
    }

    @Test fun largestFloorUsesPositiveSizeAndRetainsTies() {
        val rows = (1L..102L).map { item(it, size = it) }
        val plan = planSearchStart(rows, now, zone)
        assertEquals(3L, plan.largestFileFloorBytes)
        assertEquals(100, searchWithFacets(rows, emptyList(),
            LocalSearchFacets(quickFacet = SearchQuickFacet.LARGEST_FILES),
            largestFileFloorBytes = plan.largestFileFloorBytes).size)
    }
    @Test fun peopleRankingUsesCountThenNormalizedNameThenStableKey() {
        val people = listOf(
            SearchPerson("e", "Sophie"), SearchPerson("z", "No photos"),
            SearchPerson("b", "Émile"), SearchPerson("a", "Emile"),
            SearchPerson("c", "Ada"), SearchPerson("d", "Zoe"))
        val counts = mapOf("e" to 4, "z" to 0, "b" to 7, "a" to 7,
            "c" to 3, "d" to 2)
        assertEquals(listOf("a", "b", "e", "c", "d"),
            rankSearchStartPeople(people, counts).map { it.key })
        assertTrue(rankSearchStartPeople(people, emptyMap()).isEmpty())
    }

}
