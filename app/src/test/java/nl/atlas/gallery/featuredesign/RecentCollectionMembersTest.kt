package nl.atlas.gallery.featuredesign

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentCollectionMembersTest {
    private data class Member(val name: String, val date: Long?)

    @Test fun recentPreviewFindsLaterRosterEntriesWithoutReorderingSource() {
        val roster = (1..500).map { Member("Person $it", it.toLong()) }
        assertEquals(listOf("Person 500", "Person 499", "Person 498", "Person 497"),
            recentCollectionMembers(roster, 4) { it.date }.map { it.name })
        assertEquals("Person 1", roster.first().name)
    }

    @Test fun combinedPeoplePreviewUsesDatesRatherThanSourcePriority() {
        val imported = listOf(Member("Imported older", 2), Member("Imported recent", 100))
        val native = listOf(Member("Native newest", 101), Member("Native older", 3))
        assertEquals(listOf("Native newest", "Imported recent"),
            recentCollectionMembers(imported + native, 2) { it.date }.map { it.name })
    }

    @Test fun unknownDatesComeLastAndTiesKeepInputOrder() {
        val roster = listOf(Member("Missing", null), Member("Zero", 0),
            Member("A", 10), Member("B", 10), Member("Negative", -1))
        assertEquals(listOf("A", "B", "Missing", "Zero", "Negative"),
            recentCollectionMembers(roster, 5) { it.date }.map { it.name })
        assertEquals(emptyList<Member>(), recentCollectionMembers(roster, 0) { it.date })
        assertEquals(emptyList<Member>(), recentCollectionMembers(emptyList<Member>(), 4) { it.date })
    }
}
