package nl.atlas.gallery.featurepeopleui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ONE-6A (#1806, ONE_ATLAS §2.4): the "Help Atlas get people right" card's rows. */
class PeopleHelpRowsTest {
    private val open = {}

    @Test fun allThreeQueuesInFixedOrderWithCounts() {
        val rows = peopleHelpRows(
            PeopleHelpQueues(samePersonCount = 4, onSamePerson = open,
                newFaces = 12, mixedUpGroups = 2, onMixedUpGroups = open),
            unknownFaces = 99, onReview = open)
        assertEquals(listOf("Same person?", "New faces to name", "Mixed-up groups"),
            rows.map { it.label })
        assertEquals(listOf(4, 12, 2), rows.map { it.count })
        assertEquals(listOf("atlas-people-same-open", "atlas-people-review",
            "atlas-people-needs-splitting-open"), rows.map { it.tag })
    }

    @Test fun zeroRowsAreHiddenAndNoQueuesMeansNoCard() {
        assertTrue(peopleHelpRows(PeopleHelpQueues(onSamePerson = open,
            onMixedUpGroups = open), unknownFaces = 0, onReview = open).isEmpty())
        val onlyMixed = peopleHelpRows(PeopleHelpQueues(samePersonCount = 0,
            onSamePerson = open, mixedUpGroups = 1, onMixedUpGroups = open),
            unknownFaces = 0, onReview = open)
        assertEquals(listOf("Mixed-up groups"), onlyMixed.map { it.label })
    }

    @Test fun unscoredSamePersonShowsWithoutANumber() {
        val row = peopleHelpRows(PeopleHelpQueues(samePersonCount = null,
            onSamePerson = open), unknownFaces = 0, onReview = null).single()
        assertEquals("Same person?", row.label)
        assertNull(row.count)
    }

    @Test fun newFacesFallsBackToTheScanCountAndNeedsARealReviewAction() {
        assertEquals(7, peopleHelpRows(PeopleHelpQueues(), unknownFaces = 7,
            onReview = open).single().count)
        assertTrue(peopleHelpRows(PeopleHelpQueues(), unknownFaces = 7,
            onReview = null).isEmpty())
        assertTrue(peopleHelpRows(PeopleHelpQueues(onSamePerson = null, samePersonCount = null),
            unknownFaces = 0, onReview = open).isEmpty())
    }
}
