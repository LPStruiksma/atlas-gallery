package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FIND-COMBO-4 (#1931): a recent search replays Together or Either exactly as
 * it ran; history files written before #1931 replay as Together. Synthetic only.
 */
class RecentPeopleModeTest {
    private val g = SearchHistoryScope.GLOBAL
    private val either = SearchHistoryEntry("beach", listOf("k-mila", "k-daan"), SearchPeopleMode.EITHER)
    private val together = SearchHistoryEntry("beach", listOf("k-mila", "k-daan"))
    private fun full() = SearchHistoryState().onGrant(SearchGrantLevel.FULL)

    @Test fun eitherSurvivesTheFileRoundTrip() {
        val state = full().remember(g, together).remember(g, either)
        val back = decodeSearchHistory(encodeSearchHistory(state))!!
        assertEquals(listOf(SearchPeopleMode.EITHER, SearchPeopleMode.TOGETHER),
            back.entries(g).map { it.peopleMode })
        assertEquals(state.entries(g), back.entries(g))
    }

    @Test fun togetherLinesAreByteIdenticalToTheOldFormat() {
        val text = encodeSearchHistory(full().remember(g, together))
        val line = text.lines().single { it.startsWith("e\t") }
        assertEquals(4, line.split('\t').size)
        assertTrue(encodeSearchHistory(full().remember(g, either)).contains("\teither\n"))
    }

    @Test fun oldEntriesWithoutTheFieldReplayAsTogether() {
        // A file exactly as written before #1931 (base64url "beach", "k1", "k2").
        val old = "ATLAS-SEARCH-HISTORY 1\nenabled\t1\ngrant\tFULL\ne\tglobal\tYmVhY2g\tazE,azI\n"
        val entry = decodeSearchHistory(old)!!.entries(g).single()
        assertEquals(SearchPeopleMode.TOGETHER, entry.peopleMode)
        assertEquals(listOf("k1", "k2"), entry.personKeys)
    }

    @Test fun anUnknownModeIsDroppedNotReadAsTogether() {
        val odd = "ATLAS-SEARCH-HISTORY 1\nenabled\t1\ngrant\tFULL\ne\tglobal\tYmVhY2g\tazE,azI\tsometimes\n"
        assertTrue(decodeSearchHistory(odd)!!.entries(g).isEmpty())
    }

    @Test fun togetherAndEitherAreTwoRecentsButOnePersonCannotBeEither() {
        val s = full().remember(g, together).remember(g, either).remember(g, together)
        assertEquals(2, s.entries(g).size)
        assertNotEquals(together.identity, either.identity)
        // Together's identity is unchanged from before #1931.
        assertEquals("k-daan\u0001k-mila\u0000beach", together.identity)
        val single = SearchHistoryEntry("x", listOf("k-mila"), SearchPeopleMode.EITHER)
        assertEquals(SearchPeopleMode.TOGETHER, single.effectivePeopleMode)
        assertEquals(SearchHistoryEntry("x", listOf("k-mila")).identity, single.identity)
    }

    @Test fun replayRestoresTheModeAndGivesTheSameCount() {
        val photos = (1L..12L).map {
            MediaRecord(it, "content://media/external/images/media/$it", "beach_$it.jpg", "DCIM/", 1, 1, false)
        }
        val uris = mapOf("k-mila" to photos.filter { it.id <= 6 }.map { it.uri }.toSet(),
            "k-daan" to photos.filter { it.id in 4L..9L }.map { it.uri }.toSet())
        fun count(f: LocalSearchFacets) = searchWithFacets(photos, emptyList(), f,
            nativePersonUris = uris, mediaVolumeOf = { it.volumeName }).size
        val ran = LocalSearchFacets(text = "beach", nativePersonKeys = setOf("k-mila", "k-daan"))
            .withPeopleMode(SearchPeopleMode.EITHER)
        val stored = decodeSearchHistory(encodeSearchHistory(full().remember(g, either)))!!.entries(g).single()
        val replayed = replayRecentSearch(LocalSearchFacets(), stored)
        assertEquals(SearchPeopleMode.EITHER, replayed.peopleMode)
        assertEquals(9, count(ran))
        assertEquals(count(ran), count(replayed))
        // Together replays as Together: 3 photos with both.
        assertEquals(3, count(replayRecentSearch(replayed, together)))
    }

    /** #2519: the word is kept, not who it stood for; without one the line stays as it was. */
    @Test fun aGroupSurvivesTheFileInBothModes() {
        val family = SearchHistoryEntry("beach", listOf("k-mila"), SearchPeopleMode.TOGETHER, listOf("group:label:family"))
        val or = family.copy(peopleMode = SearchPeopleMode.EITHER)
        val alone = SearchHistoryEntry("", emptyList(), groupIds = listOf("group:name:anne marie"))
        val state = full().remember(g, family).remember(g, or).remember(g, alone).remember(g, together)
        val back = decodeSearchHistory(encodeSearchHistory(state))!!.entries(g)
        assertEquals(state.entries(g), back)
        assertEquals("four different searches", 4, back.size)
        val replayed = replayRecentSearch(LocalSearchFacets(groupIds = setOf("group:label:work")), or)
        assertEquals(setOf("group:label:family"), replayed.groupIds)
        assertEquals(SearchPeopleMode.EITHER, replayed.peopleMode)
        assertEquals("a search without a group drops it", emptySet<String>(), replayRecentSearch(replayed, together).groupIds)
    }

    @Test fun pillLabelSaysWhichModeItReplays() {
        val people = listOf(SearchPerson("k-mila", "Mila"), SearchPerson("k-daan", "Daan"))
        val f = LocalSearchFacets(text = "beach", nativePersonKeys = setOf("k-mila", "k-daan"))
        assertEquals("Mila Daan beach", personSearchLabel(people, f))
        assertEquals("Mila or Daan beach",
            personSearchLabel(people, f.withPeopleMode(SearchPeopleMode.EITHER)))
        assertFalse(personSearchLabel(people, f.copy(nativePersonKeys = setOf("k-mila"),
            peopleMode = SearchPeopleMode.EITHER)).contains(" or "))
    }

    @Test fun recentPillKeepsTheModeWordInViewWithLongNames() {
        val people = listOf(SearchPerson("k-mila", "Mila Anna Josephine van der Berg-Hoekstra"),
            SearchPerson("k-daan", "Daan Willem Frederik de Vries van Amstel"))
        val keys = listOf("k-mila", "k-daan")
        assertEquals("Mila or Daan beach",
            recentPillLabel(people, SearchHistoryEntry("beach", keys, SearchPeopleMode.EITHER)))
        assertEquals("Mila Daan", recentPillLabel(people, SearchHistoryEntry("", keys)))
        // One person keeps the full name.
        assertEquals("Mila Anna Josephine van der Berg-Hoekstra",
            recentPillLabel(people, SearchHistoryEntry("", listOf("k-mila"))))
    }

    @Test fun autocompleteKeepsTheModeOfAHistoryRow() {
        val state = full().remember(g, either)
        val people = listOf(AutocompletePerson(SearchPerson("k-mila", "Mila"), 0),
            AutocompletePerson(SearchPerson("k-daan", "Daan"), 1))
        val hit = AutocompleteCandidateIndex(g, state, people).search("mila").first {
            it.identity is AutocompleteIdentity.History
        }
        assertEquals(SearchPeopleMode.EITHER, hit.historyEntry!!.peopleMode)
        assertEquals("Mila or Daan beach", hit.display)
    }

    @Test fun aPlaceIsRememberedBesideThePeople() {
        val paris = "place:2988507:Paris"
        val alone = SearchHistoryEntry("", placeIds = listOf(paris))
        val family = SearchHistoryEntry("beach", listOf("p1"), groupIds = listOf("group:label:family"), placeIds = listOf(paris))
        val state = SearchHistoryState().remember(SearchHistoryScope.GLOBAL, alone).remember(SearchHistoryScope.GLOBAL, family)
        assertEquals(listOf(family, alone), decodeSearchHistory(encodeSearchHistory(state))!!.entries(SearchHistoryScope.GLOBAL))
        assertEquals("Family in Paris beach", recentPillLabel(emptyList(), family))
        assertEquals("Paris", recentPillLabel(emptyList(), alone))
        assertEquals(setOf(paris), replayRecentSearch(LocalSearchFacets(), family).placeIds)
        assertEquals("a search without a place drops it", emptySet<String>(),
            replayRecentSearch(LocalSearchFacets(placeIds = setOf(paris)), SearchHistoryEntry("beach")).placeIds)
        assertEquals("another place is another search", false, alone.identity == SearchHistoryEntry("", placeIds = listOf("place:1:Rome")).identity)
        assertEquals("only places", false, SearchHistoryEntry("", placeIds = listOf("Paris")).admissible)
    }
}
