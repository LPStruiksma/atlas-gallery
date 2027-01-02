package nl.atlas.gallery.featurealbums

import nl.atlas.gallery.featurepeopleui.PeopleSortChoice
import nl.atlas.gallery.featurepeopleui.PeopleSortEntry
import nl.atlas.gallery.featurepeopleui.PeopleSortKey
import nl.atlas.gallery.featurepeopleui.PeopleSortStats
import nl.atlas.gallery.featurepeopleui.orderPeopleEntries
import nl.atlas.gallery.featuresearch.scopedNameMatches
import org.junit.Assert.assertEquals
import org.junit.Test

class CollectionsRosterTest {
    @Test fun fiveHundredNamesAreSearchableInCountAndRecentOrderWithoutMedia() {
        val roster = (1..500).map { id ->
            PeopleSortEntry(id, "Synthetic member $id",
                PeopleSortStats(id, 1L, (501 - id).toLong()))
        }
        val count = orderPeopleEntries(roster,
            PeopleSortChoice(PeopleSortKey.MEDIA_COUNT, true))
        val recent = orderPeopleEntries(roster,
            PeopleSortChoice(PeopleSortKey.MOST_RECENT, true))
        assertEquals((500 downTo 1).toList(), count.map { it.id })
        assertEquals((1..500).toList(), recent.map { it.id })
        for (ordered in listOf(count, recent)) {
            assertEquals(listOf(487), ordered.filter {
                scopedNameMatches(it.name, "synthetic member 487")
            }.map { it.id })
            assertEquals(emptyList<Int>(), ordered.filter {
                scopedNameMatches(it.name, "unlisted person")
            }.map { it.id })
        }
    }
}
