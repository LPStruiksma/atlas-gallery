package nl.atlas.gallery

import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** SORT-1P (#1796): a person's photos sort with the same five keys as Pictures. */
class PersonPageSortTest {
    private fun row(id: Long, name: String, taken: Long, modified: Long, size: Long) =
        MediaRecord(id, "content://fiction/$id", name, "DCIM/Synthetic/", size, taken,
            false, modifiedAtSeconds = modified)

    // A synthetic person's photos as the route delivers them: newest first.
    private val person = listOf(
        row(4, "beach_10.jpg", 4_000, 10, 2_000),
        row(3, "Beach_2.jpg", 3_000, 40, 9_000),
        row(2, "attic.jpg", 2_000, 30, 500),
        row(1, "zoo.jpg", 1_000, 20, 4_000)
    )

    private fun ids(sort: MediaSort, seed: Long = 7L) =
        personPageOrder(person, sort, seed).map { it.id }

    @Test fun defaultKeepsTheRoutesNewestFirstListWithoutCopying() {
        assertSame(person, personPageOrder(person, MediaSort.default, 7L))
        assertEquals(TimelineSort.NEWEST, MediaSort.default.timelineSort())
    }

    @Test fun dateTakenBothDirections() {
        assertEquals(listOf(1L, 2L, 3L, 4L),
            ids(MediaSort(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING)))
        assertEquals(TimelineSort.OLDEST,
            MediaSort(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING).timelineSort())
    }

    @Test fun dateModifiedBothDirections() {
        assertEquals(listOf(3L, 2L, 1L, 4L),
            ids(MediaSort(MediaSortKey.DATE_MODIFIED, SortDirection.DESCENDING)))
        assertEquals(listOf(4L, 1L, 2L, 3L),
            ids(MediaSort(MediaSortKey.DATE_MODIFIED, SortDirection.ASCENDING)))
    }

    @Test fun fileNameIsNaturalAndCaseInsensitive() {
        assertEquals(listOf(2L, 3L, 4L, 1L),
            ids(MediaSort(MediaSortKey.FILE_NAME, SortDirection.ASCENDING)))
        assertEquals(listOf(1L, 4L, 3L, 2L),
            ids(MediaSort(MediaSortKey.FILE_NAME, SortDirection.DESCENDING)))
    }

    @Test fun sizeLargestFirstAndSmallestFirst() {
        val largest = MediaSort(MediaSortKey.SIZE, SortDirection.DESCENDING)
        assertEquals(listOf(3L, 1L, 4L, 2L), ids(largest))
        assertEquals(TimelineSort.LARGEST, largest.timelineSort())
        assertEquals(listOf(2L, 4L, 1L, 3L),
            ids(MediaSort(MediaSortKey.SIZE, SortDirection.ASCENDING)))
    }

    @Test fun randomIsStablePerSeedAndChangesOnShuffle() {
        val random = MediaSort(MediaSortKey.RANDOM, SortDirection.DESCENDING)
        assertEquals(ids(random, 11L), ids(random, 11L))
        assertEquals(person.map { it.id }.sorted(), ids(random, 11L).sorted())
        val seeds = (1L..20L).map { ids(random, it) }.toSet()
        assertNotEquals(1, seeds.size)
        assertEquals(TimelineSort.RANDOM, random.timelineSort())
    }

    @Test fun onePhotoPersonSortsToItself() {
        val one = listOf(person[0])
        for (key in MediaSortKey.entries) for (direction in SortDirection.entries) {
            assertEquals(one, personPageOrder(one, MediaSort(key, direction), 3L))
        }
    }

    @Test fun choiceIsKeptPerPersonAndUnknownValuesFallBackToNewest() {
        val named = PersonPageTarget.Named(PersonKey("synthetic-a"))
        val other = PersonPageTarget.Named(PersonKey("synthetic-b"))
        val unnamed = PersonPageTarget.Unnamed(FaceClusterId(NativeFaceObservationId("0123456789abcdef0123456789abcdef")))
        assertEquals("person:synthetic-a", personSortPrefPrefix(named))
        assertNotEquals(personSortPrefPrefix(named), personSortPrefPrefix(other))
        assertEquals("person:unnamed", personSortPrefPrefix(unnamed))
        assertEquals(MediaSort(MediaSortKey.SIZE, SortDirection.DESCENDING),
            decodeMediaSort("SIZE", "DESCENDING"))
        assertEquals(MediaSort.default, decodeMediaSort(null, null))
        assertEquals(MediaSort.default, decodeMediaSort("NOT_A_KEY", "SIDEWAYS"))
    }
}
