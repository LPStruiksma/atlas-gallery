package nl.atlas.gallery.featurepeopleui

import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1756: what the taps and the typing in the role and association sheet add up to. */
class PersonGroupsDraftTest {
    private val known = PersonGroupState(mapOf(
        "a" to PersonGroups("Neighbour", setOf("Rowing", "Family")), "b" to PersonGroups("Mother", setOf("Rowing"))))
    private fun draft(opened: PersonGroups = PersonGroups()) = PersonGroupsDraft(opened, known)

    @Test fun ownWordsInUseComeFirstAndNothingTwice() {
        assertEquals(listOf("Neighbour", "Partner", "Wife"), draft().roles.take(3))
        assertEquals(1, draft().roles.count { it == "Mother" })
        assertEquals(listOf("Rowing", "Family", "Friends", "Work"), draft().associations)
        assertEquals("their own first", listOf("Chess", "Rowing"), draft(PersonGroups(groups = setOf("Chess"))).associations.take(2))
    }

    @Test fun aFamilyRoleFillsInFamilyInSightAndOnlyThen() {
        val draft = draft()
        draft.tapRole("Mother")
        assertTrue(draft.isChosen("Family"))
        draft.tapRole("Colleague")
        assertFalse("it came with the role and goes with it", draft.isChosen("Family"))
        draft.tapRole("Wife")
        assertEquals("a wife may come from anywhere", PersonGroups("Wife"), draft.result())
        val rowing = draft(PersonGroups(groups = setOf("Rowing")))
        rowing.tapRole("Sister")
        assertEquals("what the owner chose stands", PersonGroups("Sister", setOf("Rowing")), rowing.result())
        val without = draft()
        without.tapRole("Mother")
        without.tapAssociation("Family")
        assertEquals(PersonGroups("Mother"), without.result())
    }

    @Test fun ownWordsAreChosenAlsoWhenTheKeyboardIsStillOpen() {
        val draft = draft()
        draft.typeRole("")
        draft.typeRole("  Best   man ")
        draft.typeAssociation("Cyc")
        assertNull("one field at a time", draft.ownRole)
        assertTrue(draft.isRole("best man"))
        draft.typeAssociation("Cycling")
        assertEquals(PersonGroups("Best man", setOf("Cycling")), draft.result())
    }

    @Test fun aRoleTappedAfterTypingOneIsTheRole() {
        val draft = draft()
        draft.typeRole("Nanny")
        draft.tapRole("Colleague")
        assertNull("the field is closed", draft.ownRole)
        assertEquals(PersonGroups("Colleague"), draft.result())
        assertTrue("the typed word can still be chosen", "Nanny" in draft.roles)
        draft.typeRole("Mother")
        draft.tapRole("Mother")
        assertEquals("typed and tapped is chosen once", "Mother", draft.result().relationship)
    }

    @Test fun aKnownWordInAnotherSpellingIsTheSameOne() {
        val draft = draft(PersonGroups(groups = setOf("Rowing")))
        draft.typeAssociation("rowing")
        draft.finishTyping()
        assertEquals("chosen already, not taken away", PersonGroups(groups = setOf("Rowing")), draft.result())
        draft.typeRole("MOTHER")
        assertEquals("Mother", draft.result().relationship)
        assertEquals(1, draft.roles.count { it.equals("mother", ignoreCase = true) })
        draft.tapRole("Mother")
        assertNull("a second tap takes it away", draft.result().relationship)
    }

    @Test fun nothingUsefulTypedIsNothing() {
        val draft = draft()
        draft.typeRole(" \n!? ")
        draft.typeAssociation("   ")
        assertEquals(PersonGroups(), draft.result())
        draft.typeAssociation("x".repeat(200))
        assertEquals(PersonGroupsDraft.MAX_WORDS, draft.result().groups.single().length)
    }

    @Test fun theLineUnderTheNameSaysEachWordOnce() {
        assertEquals("Mother, Family", personGroupsLine(PersonGroups("Mother", setOf("Family"))))
        assertEquals("Friend, Rowing", personGroupsLine(PersonGroups("Friend", setOf("friend", "Rowing"))))
        assertEquals("", personGroupsLine(PersonGroups()))
    }
}
