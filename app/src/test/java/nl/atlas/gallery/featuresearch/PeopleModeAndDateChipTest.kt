package nl.atlas.gallery.featuresearch

import java.util.Calendar
import java.util.TimeZone
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FIND-COMBO-2 (#1919): Together / Either for picked people and one Date chip,
 * in the shared engine every search bar uses. Synthetic library only.
 */
class PeopleModeAndDateChipTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun day(y: Int, m: Int, d: Int): Long =
        Calendar.getInstance(utc).apply { clear(); set(y, m - 1, d, 12, 0, 0) }.timeInMillis

    private fun photo(id: Long, folder: String, taken: Long) =
        MediaRecord(id, "content://media/external/images/media/$id", "p$id.jpg", folder, 100, taken, false)

    // Mila and Daan: 1 both, 2 Mila only, 3 Daan only, 4 nobody. Summer 2023 = 1, 2.
    private val p1 = photo(1, "Pictures/Holiday 2023/", day(2023, 7, 10))
    private val p2 = photo(2, "Pictures/Holiday 2023/", day(2023, 8, 2))
    private val p3 = photo(3, "Pictures/Birthday/", day(2021, 3, 4))
    private val p4 = photo(4, "Pictures/Birthday/", day(2023, 7, 11))
    private val screen = listOf(p1, p2, p3, p4)
    private val mila = PersonEntry(1L, "Mila", setOf(p1.absolutePath, p2.absolutePath))
    private val daan = PersonEntry(2L, "Daan", setOf(p1.absolutePath, p3.absolutePath))
    private val people = listOf(mila, daan)
    private val both = LocalSearchFacets(confirmedPersonIds = setOf(1L, 2L))

    private fun ids(facets: LocalSearchFacets, list: List<MediaRecord> = screen) =
        scopedMediaMatches(list, list, people, facets.text, facets = facets).map { it.id }

    @Test fun togetherIsTheDefaultAndEitherShowsAnyOfThem() {
        assertEquals(SearchPeopleMode.TOGETHER, both.peopleMode)
        assertEquals(listOf(1L), ids(both))
        val either = both.withPeopleMode(SearchPeopleMode.EITHER)
        assertEquals(listOf(1L, 2L, 3L), ids(either))
        // Back to Together gives the first answer again.
        assertEquals(listOf(1L), ids(either.withPeopleMode(SearchPeopleMode.TOGETHER)))
    }

    @Test fun eitherKeepsOtherKindsAsAnd() {
        val holiday = both.copy(albumLocations = setOf(SearchAlbumLocation("external", "Pictures/Holiday 2023/")))
            .withPeopleMode(SearchPeopleMode.EITHER)
        assertEquals(listOf(1L, 2L), ids(holiday))
        val summer = both.withPeopleMode(SearchPeopleMode.EITHER)
            .copy(dateWindow = parseSearchDatePhrase("summer 2023", day(2026, 12, 11), utc)!!.window)
        assertEquals(listOf(1L, 2L), ids(summer))
        assertEquals(listOf(1L), ids(summer.withPeopleMode(SearchPeopleMode.TOGETHER)))
    }

    @Test fun nativePeopleFollowTheSameModeWithTheSameUriResolution() {
        // Native keys stay in nativePersonKeys, so callers that resolve URIs from
        // that set (the Search tab) need no change for Either.
        val uris = mapOf("k-mila" to setOf(p1.uri, p2.uri), "k-daan" to setOf(p1.uri, p3.uri))
        val facets = LocalSearchFacets(nativePersonKeys = setOf("k-mila", "k-daan"))
        fun run(f: LocalSearchFacets) = searchWithFacets(screen, emptyList(), f,
            nativePersonUris = uris, mediaVolumeOf = { it.volumeName }).map { it.id }
        assertEquals(listOf(1L), run(facets))
        assertEquals(listOf(1L, 2L, 3L), run(facets.withPeopleMode(SearchPeopleMode.EITHER)))
        // A key without resolved URIs still fails closed in Either.
        assertTrue(run(facets.copy(nativePersonKeys = setOf("k-mila", "k-gone"))
            .withPeopleMode(SearchPeopleMode.EITHER)).isEmpty())
    }

    @Test fun mixedReviewedAndNativePeopleAreOneOrInEither() {
        val uris = mapOf("k-daan" to setOf(p3.uri))
        val facets = LocalSearchFacets(confirmedPersonIds = setOf(1L), nativePersonKeys = setOf("k-daan"))
        fun run(f: LocalSearchFacets) = searchWithFacets(screen, people, f,
            nativePersonUris = uris, mediaVolumeOf = { it.volumeName }).map { it.id }
        assertTrue(run(facets).isEmpty()) // Mila AND native Daan(p3): none together
        assertEquals(listOf(1L, 2L, 3L), run(facets.withPeopleMode(SearchPeopleMode.EITHER)))
    }

    @Test fun switchShowsFromTwoPeopleAndModeResetsBelowTwo() {
        assertFalse(LocalSearchFacets(confirmedPersonIds = setOf(1L)).offersPeopleModeSwitch())
        assertTrue(both.offersPeopleModeSwitch())
        assertTrue(LocalSearchFacets(confirmedPersonIds = setOf(1L), nativePersonKeys = setOf("k"))
            .offersPeopleModeSwitch())
        val either = both.withPeopleMode(SearchPeopleMode.EITHER)
        val chips = scopedFacetChips(either, people)
        val oneLeft = chips.first { it.label == "Daan" }.remove(either)
        assertEquals(SearchPeopleMode.TOGETHER, oneLeft.peopleMode)
        assertEquals(LocalSearchFacets(), LocalSearchFacets(peopleMode = SearchPeopleMode.EITHER).normalizedPeopleMode())
    }

    @Test fun eitherDropsTheFaceCountFilterInsteadOfIgnoringIt() {
        val counted = both.copy(onlyTheseIndexedFaces = true)
        assertFalse(counted.withPeopleMode(SearchPeopleMode.EITHER).onlyTheseIndexedFaces)
        // A stale combination built by hand fails closed rather than broadening.
        assertTrue(ids(counted.copy(peopleMode = SearchPeopleMode.EITHER)).isEmpty())
    }

    @Test fun dateChipNarrowsTheScopeAndRemovesCleanly() {
        val phrase = scopedDateSuggestion(LocalSearchFacets(), "zomer 2023", day(2026, 12, 11), utc)!!
        assertEquals("", phrase.remainder)
        val dated = LocalSearchFacets().withDatePhrase(phrase)
        assertTrue(dated.hasScopedChips())
        assertEquals(listOf(1L, 2L, 4L), ids(dated))
        val chip = scopedFacetChips(dated, people, utc).single()
        assertEquals("Date", chip.kindLabel)
        assertEquals("Summer 2023", chip.label)
        assertNull(chip.remove(dated).dateWindow)
        assertFalse(chip.remove(dated).hasScopedChips())
        // The same window is not offered again; a new one replaces it.
        assertNull(scopedDateSuggestion(dated, "summer 2023", day(2026, 12, 11), utc))
        val replaced = dated.withDatePhrase(parseSearchDatePhrase("2021", day(2026, 12, 11), utc)!!)
        assertEquals(listOf(3L), ids(replaced))
    }

    @Test fun personDateAndLeftoverTextCombine() {
        val f = LocalSearchFacets(confirmedPersonIds = setOf(1L))
            .withDatePhrase(parseSearchDatePhrase("summer 2023", day(2026, 12, 11), utc)!!)
        assertEquals(listOf(1L, 2L), ids(f))
        assertEquals(listOf(2L), ids(f.copy(text = "p2")))
    }

    @Test fun unknownDatesNeverMatchADateChip() {
        val undated = photo(9, "Pictures/Holiday 2023/", 0L)
        val f = LocalSearchFacets().withDatePhrase(parseSearchDatePhrase("2023", day(2026, 12, 11), utc)!!)
        assertEquals(listOf(1L, 2L, 4L), ids(f, screen + undated))
    }

    @Test fun globalAndScopedGiveTheSameAnswerForTheSameSet() {
        val phrase = parseSearchDatePhrase("summer 2023", day(2026, 12, 11), utc)!!
        val f = both.withPeopleMode(SearchPeopleMode.EITHER).withDatePhrase(phrase)
        val global = searchWithFacets(screen, people, f, mediaVolumeOf = { it.volumeName }).map { it.id }
        assertEquals(global, ids(f))
    }

    @Test fun togetherAndEitherAt150kStayWithinTheSearchPass() {
        val start = day(2018, 1, 1)
        val big = (1L..150_000L).map { i ->
            photo(i, "Pictures/Album${i % 400}/", start + i * 3_600_000L)
        }
        val a = PersonEntry(11L, "Fictional A", big.filter { it.id % 3L == 0L }.mapTo(HashSet()) { it.absolutePath })
        val b = PersonEntry(12L, "Fictional B", big.filter { it.id % 5L == 0L }.mapTo(HashSet()) { it.absolutePath })
        val f = LocalSearchFacets(confirmedPersonIds = setOf(11L, 12L))
        fun run(x: LocalSearchFacets) = searchWithFacets(big, listOf(a, b), x, mediaVolumeOf = { it.volumeName })
        val t0 = System.nanoTime()
        val together = run(f)
        val t1 = System.nanoTime()
        val either = run(f.withPeopleMode(SearchPeopleMode.EITHER))
        val t2 = System.nanoTime()
        assertEquals(10_000, together.size)                // multiples of 15
        assertEquals(50_000 + 30_000 - 10_000, either.size) // inclusion-exclusion
        val dated = run(f.withPeopleMode(SearchPeopleMode.EITHER)
            .withDatePhrase(parseSearchDatePhrase("2019", day(2026, 12, 11), utc)!!))
        assertTrue(dated.isNotEmpty() && dated.all { it.takenAtMillis in day(2019, 1, 1) - 43_200_000L until day(2020, 1, 1) })
        // Informational: no machine-specific cutoff (checks earn their keep).
        println("150k Together ${(t1 - t0) / 1_000_000} ms, Either ${(t2 - t1) / 1_000_000} ms")
    }
}
