package nl.atlas.gallery.featureshare

import org.junit.Assert.assertEquals
import org.junit.Test

class PerPersonSharePlanTest {
    @Test fun emptySelectionReturnsEmptyPlan() {
        assertEquals(SharePlan(emptyList(), emptyList()), PerPersonSharePlan.plan(emptyList()))
    }

    @Test fun onePersonGetsTheirPhotosInSelectionOrder() {
        val selection = listOf(photo("second", "person"), photo("first", "person"))

        assertEquals(
            SharePlan(listOf(PersonShare("person", listOf("second", "first"))), emptyList()),
            PerPersonSharePlan.plan(selection),
        )
    }

    @Test fun photoSharedByTwoPeopleAppearsInBothLists() {
        val plan = PerPersonSharePlan.plan(
            listOf(
                photo("shared", "alice", "bob"),
                photo("alice-only", "alice"),
            ),
        )

        assertEquals(
            listOf(
                PersonShare("alice", listOf("shared", "alice-only")),
                PersonShare("bob", listOf("shared")),
            ),
            plan.perPerson,
        )
    }

    @Test fun photosWithoutReviewedPersonAreKeptInSelectionOrder() {
        val plan = PerPersonSharePlan.plan(
            listOf(
                SharePhoto("unassigned-2", emptySet()),
                photo("assigned", "person"),
                SharePhoto("unassigned-1", emptySet()),
            ),
        )

        assertEquals(listOf("unassigned-2", "unassigned-1"), plan.withoutReviewedPerson)
    }

    @Test fun duplicateMediaKeysCountOnce() {
        val plan = PerPersonSharePlan.plan(
            listOf(
                photo("duplicate", "person"),
                photo("duplicate", "person"),
                SharePhoto("unassigned", emptySet()),
                SharePhoto("unassigned", emptySet()),
            ),
        )

        assertEquals(listOf(PersonShare("person", listOf("duplicate"))), plan.perPerson)
        assertEquals(listOf("unassigned"), plan.withoutReviewedPerson)
    }

    @Test fun equalPhotoCountsAreSortedByPersonId() {
        val plan = PerPersonSharePlan.plan(listOf(photo("z-photo", "zebra"), photo("a-photo", "alice")))

        assertEquals(listOf("alice", "zebra"), plan.perPerson.map(PersonShare::personId))
    }

    @Test fun plansFiveThousandPhotosAcrossFortyPeople() {
        val selection = (0 until 5_000).map { index ->
            photo("media-$index", "person-${index % 40}", "person-${(index + 1) % 40}")
        }

        val plan = PerPersonSharePlan.plan(selection)

        assertEquals(40, plan.perPerson.size)
        assertEquals(250, plan.perPerson.first().mediaKeys.size)
        assertEquals((0 until 40).map { "person-$it" }.sorted(), plan.perPerson.map(PersonShare::personId))
        assertEquals(5_000, plan.perPerson.flatMap(PersonShare::mediaKeys).toSet().size)
    }

    private fun photo(mediaKey: String, vararg personIds: String) = SharePhoto(mediaKey, personIds.toSet())
}
