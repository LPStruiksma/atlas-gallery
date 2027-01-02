package nl.atlas.gallery.featuresearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1756: standalone group/relationship label matching (no search screen wiring yet). */
class GroupLabelSearchTest {
    private val labels = listOf("Family", "University of Amsterdam", "Université de Paris", "family")

    @Test fun wordPrefixAccentAndCaseInsensitive() {
        assertEquals(
            listOf("Université de Paris", "University of Amsterdam"),
            matchGroupLabels(labels, "univ").map { it.label }
        )
        assertEquals(
            listOf("Université de Paris"),
            matchGroupLabels(labels, "UNIVERSITE").map { it.label }
        )
        assertEquals(
            listOf("University of Amsterdam"),
            matchGroupLabels(labels, "amst").map { it.label }
        )
    }

    @Test fun caseOnlyDuplicatesCollapseAndRemainderKeepsTheYear() {
        val match = matchGroupLabels(labels, "fam 2019").single()
        assertEquals("Family", match.label)
        assertEquals("2019", match.remainder)
        assertFalse(match.exact)
    }

    @Test fun exactMatchMarksExactAndRespectsLimit() {
        val exact = matchGroupLabels(labels, "family").single()
        assertEquals("Family", exact.label)
        assertEquals("", exact.remainder)
        assertTrue(exact.exact)

        val limited = matchGroupLabels(labels, "univ", limit = 1)
        assertEquals(listOf("Université de Paris"), limited.map { it.label })
    }

    @Test fun noTypedTextBlankLabelsOrNoMatchOffersNothing() {
        assertTrue(matchGroupLabels(labels, "").isEmpty())
        assertTrue(matchGroupLabels(labels, "zzz").isEmpty())
        assertTrue(matchGroupLabels(emptyList(), "fam").isEmpty())
        assertEquals(
            listOf("Family"),
            matchGroupLabels(listOf("", "   ", "Family"), "fam").map { it.label }
        )
    }
}
