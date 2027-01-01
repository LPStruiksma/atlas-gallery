package nl.atlas.gallery.featuresearch

import org.junit.Assert.assertEquals
import org.junit.Test

/** #2400 (FIND-3B3): which earlier searches stand under a field while typing. Invented searches only. */
class RecentSearchRowsTest {
    /** Newest first, as the history keeps them. */
    private fun kept(vararg texts: String) = texts.map { SearchHistoryEntry(it) }
    private fun rows(typed: String, vararg texts: String) = matchingRecentSearches(kept(*texts), typed).map { it.text }

    @Test fun everyTypedWordBeginsAWordOfTheSearch() {
        assertEquals(listOf("harbour sunset"), rows("har", "harbour sunset", "red bicycle"))
        assertEquals("a later word too", listOf("harbour sunset"), rows("sun", "harbour sunset", "red bicycle"))
        assertEquals("in any order", listOf("harbour sunset"), rows("sun har", "harbour sunset", "harbour rain"))
        assertEquals("not from the middle of a word", emptyList<String>(), rows("arb", "harbour sunset"))
        assertEquals("every word", emptyList<String>(), rows("har rain", "harbour sunset"))
        assertEquals("nothing typed", emptyList<String>(), rows("  ", "harbour sunset"))
    }

    @Test fun lettersMatchAsTheSearchReadsThem() {
        assertEquals(listOf("Café Noord"), rows("CAFE", "Café Noord"))
        assertEquals("after punctuation", listOf("O'Neil", "IMG_2019"), rows("neil", "O'Neil") + rows("2019", "IMG_2019"))
        assertEquals("a later start in the same word", listOf("bar-harbour"), rows("har", "bar-harbour"))
        assertEquals("more words than a search may have", emptyList<String>(),
            rows((1..MAX_SEARCH_QUERY_TERMS + 1).joinToString(" ") { "h" }, "harbour"))
    }

    @Test fun theTwoNewestInTheirOrder() {
        assertEquals(listOf("harbour rain", "old harbour"),
            rows("har", "harbour rain", "red bicycle", "old harbour", "harbour sunset"))
    }

    @Test fun theSearchInTheFieldIsLeftOutAndTakesNoPlace() {
        assertEquals(listOf("harbour rain", "harbour sunset"),
            rows(" Harbour ", "harbour", "harbour rain", "harbour sunset"))
        assertEquals("the same search in other letters shows once", listOf("Café noord", "cafe zuid"),
            rows("caf", "Café noord", "cafe  noord", "cafe zuid"))
    }

    @Test fun anOlderSearchThanThePillsShowIsStillFound() {
        val texts = (1..30).map { "walk $it" } + "harbour sunset"
        assertEquals(listOf("harbour sunset"), rows("harb", *texts.toTypedArray()))
    }
}
