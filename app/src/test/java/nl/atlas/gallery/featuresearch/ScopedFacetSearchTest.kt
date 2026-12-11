package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** FIND-COMBO (#1757): the in-screen suggestion -> chip -> narrowed list flow, synthetic data only. */
class ScopedFacetSearchTest {
    private fun photo(id: Long, folder: String) =
        MediaRecord(id, "content://media/external/images/media/$id", "p$id.jpg", folder, 100, 42, false)

    // Mila's page: her photos are in Holiday 2024 and Birthday. Daan also appears in some.
    private val h1 = photo(1, "Pictures/Holiday 2024/")
    private val h2 = photo(2, "Pictures/Holiday 2024/")
    private val b1 = photo(3, "Pictures/Birthday/")
    private val screen = listOf(b1, h2, h1)
    private val elsewhere = photo(9, "Pictures/Holiday 2024/") // not Mila's: never on her page
    private val library = screen + elsewhere
    private val daan = PersonEntry(7L, "Daan", setOf(h1.absolutePath, b1.absolutePath, elsewhere.absolutePath))
    private val noOne = PersonEntry(8L, "Nobody Here", setOf("/storage/emulated/0/Pictures/Other/x.jpg"))
    private val people = listOf(daan, noOne)

    @Test fun suggestionsOnlyOfferAlbumsAndPeopleThatExistInThisScreen() {
        val album = scopedFacetSuggestions(screen, people, LocalSearchFacets(), "holiday")
        assertEquals(listOf(SearchSuggestionKind.ALBUM), album.map { it.source.kind })
        assertEquals("Pictures/Holiday 2024/", album.single().source.albumRelativePath)
        // A person with no photo on this screen is never offered, whatever the library holds.
        assertTrue(scopedFacetSuggestions(screen, people, LocalSearchFacets(), "nobody").isEmpty())
        assertEquals(listOf(7L), scopedFacetSuggestions(screen, people, LocalSearchFacets(), "daa")
            .map { it.source.personId })
        assertTrue(scopedFacetSuggestions(screen, people, LocalSearchFacets(), "  ").isEmpty())
    }

    @Test fun pickingAnAlbumChipNarrowsAndNeverLeaksTheLibrary() {
        val holiday = scopedFacetSuggestions(screen, people, LocalSearchFacets(), "holiday")
            .single().source
        val facets = LocalSearchFacets().withSuggestion(holiday)
        assertEquals(listOf(h2, h1), scopedMediaMatches(screen, library, people, "", facets = facets))
        // Chosen chips are not offered again.
        assertTrue(scopedFacetSuggestions(screen, people, facets, "holiday").isEmpty())
    }

    @Test fun personAndAlbumChipsAndTogether() {
        val facets = LocalSearchFacets()
            .withSuggestion(scopedFacetSuggestions(screen, people, LocalSearchFacets(), "holiday").single().source)
            .withSuggestion(scopedFacetSuggestions(screen, people, LocalSearchFacets(), "daan").single().source)
        assertEquals(listOf(h1), scopedMediaMatches(screen, library, people, "", facets = facets))
        assertEquals("Holiday 2024 + Daan", scopedFacetChips(facets, people).joinToString(" + ") { it.label })
    }

    @Test fun removingAChipRestoresThePriorScopedSet() {
        val facets = LocalSearchFacets()
            .withSuggestion(scopedFacetSuggestions(screen, people, LocalSearchFacets(), "holiday").single().source)
            .withSuggestion(scopedFacetSuggestions(screen, people, LocalSearchFacets(), "daan").single().source)
        val chips = scopedFacetChips(facets, people)
        val withoutPerson = chips.first { it.kindLabel == "Person" }.remove(facets)
        assertEquals(listOf(h2, h1), scopedMediaMatches(screen, library, people, "", facets = withoutPerson))
        val none = scopedFacetChips(withoutPerson, people).single().remove(withoutPerson)
        assertFalse(none.hasScopedChips())
        assertEquals(screen, scopedMediaMatches(screen, library, people, "", facets = none))
    }

    @Test fun chipsComposeWithLeftoverTextInsideTheScope() {
        val facets = LocalSearchFacets().withSuggestion(
            scopedFacetSuggestions(screen, people, LocalSearchFacets(), "holiday").single().source)
        assertEquals(listOf(h2), scopedMediaMatches(screen, library, people, "p2", facets = facets))
        assertTrue(scopedMediaMatches(screen, library, people, "p9", facets = facets).isEmpty())
    }

    @Test fun suggestionPlanningIsFastAt150kRows() {
        val big = (1L..150_000L).map { photo(it, "Pictures/Album${it % 400}/") }
        val start = System.nanoTime()
        val out = scopedFacetSuggestions(big, emptyList(), LocalSearchFacets(), "album12")
        assertTrue(out.isNotEmpty() && out.size <= 6)
        // Informational only: no machine-specific cutoff (R-CHECKS earn their keep).
        println("scopedFacetSuggestions 150k rows: ${(System.nanoTime() - start) / 1_000_000} ms")
    }
}
