package nl.atlas.gallery.featuretrash

import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.MediaSortSelection
import nl.atlas.gallery.SortDirection
import nl.atlas.gallery.SortDirection.ASCENDING
import nl.atlas.gallery.SortDirection.DESCENDING
import nl.atlas.gallery.asSelection
import nl.atlas.gallery.asStandardSort
import nl.atlas.gallery.featuredesign.atlasOrderDirectionDescription
import nl.atlas.gallery.featuredesign.atlasOrderLineText
import nl.atlas.gallery.mediaComparator
import nl.atlas.gallery.mediaOrderKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** SORT-1T (#2139): Trash sorts with "Days left" plus the five Pictures keys. Synthetic items only. */
class TrashSortTest {
    private val now = 1_765_000_000L
    private val day = 86_400L

    private fun item(id: Long, name: String, taken: Long, modified: Long, size: Long, daysLeft: Long?,
        video: Boolean = false) = TrashItem(
        uri = "content://media/external_primary/${if (video) "video" else "images"}/media/$id",
        id = id, isVideo = video, expiresAtSeconds = daysLeft?.let { now + it * day - 60 },
        width = 40, height = 30, sizeBytes = size, name = name, takenAtMillis = taken,
        modifiedAtSeconds = modified)

    // As the provider lists them: the most days left first, no expiry last.
    private val trash = listOf(
        item(1, "zoo.jpg", 1_000, 20, 4_000, 30),
        item(2, "attic.jpg", 2_000, 30, 500, 30, video = true),
        item(3, "Beach_2.jpg", 3_000, 40, 9_000, 12),
        item(4, "beach_10.jpg", 4_000, 10, 2_000, 3),
        item(5, "canal.jpg", 2_500, 50, 700, null)
    )

    private fun ids(key: MediaSortKey, direction: SortDirection, seed: Long = 7L) =
        trashOrder(trash, MediaSort(key, direction), seed).map { it.id }

    @Test fun eachMediaKeyOrdersTrashAsPicturesDoes() {
        assertEquals(listOf(4L, 3L, 5L, 2L, 1L), ids(MediaSortKey.DATE_CREATED, DESCENDING))
        assertEquals(listOf(1L, 2L, 5L, 3L, 4L), ids(MediaSortKey.DATE_CREATED, ASCENDING))
        assertEquals(listOf(5L, 3L, 2L, 1L, 4L), ids(MediaSortKey.DATE_MODIFIED, DESCENDING))
        assertEquals(listOf(4L, 1L, 2L, 3L, 5L), ids(MediaSortKey.DATE_MODIFIED, ASCENDING))
        assertEquals(listOf(2L, 3L, 4L, 5L, 1L), ids(MediaSortKey.FILE_NAME, ASCENDING))
        assertEquals(listOf(1L, 5L, 4L, 3L, 2L), ids(MediaSortKey.FILE_NAME, DESCENDING))
        assertEquals(listOf(3L, 1L, 4L, 5L, 2L), ids(MediaSortKey.SIZE, DESCENDING))
        assertEquals(listOf(2L, 5L, 4L, 1L, 3L), ids(MediaSortKey.SIZE, ASCENDING))
        // The shared comparator, not a Trash copy of it: same order for every key, direction and seed.
        for (key in MediaSort.standardOptions) for (direction in SortDirection.entries) for (seed in 1L..5L) {
            val sort = MediaSort(key, direction)
            assertEquals("$sort seed $seed",
                trash.map { it.asSortRecord() }.sortedWith(mediaComparator(sort, seed)).map { it.uri },
                trashOrder(trash, sort, seed).map { it.uri })
        }
    }

    @Test fun orderingKeepsEveryItemAsItIs() {
        for (key in MediaSort.standardOptions)
            assertEquals(trash.toSet(), trashOrder(trash, MediaSort(key, DESCENDING), 3L).toSet())
        assertEquals(emptyList<TrashItem>(), trashOrder(emptyList(), MediaSort.default, 3L))
    }

    @Test fun randomIsStablePerSeedAndChangesOnShuffle() {
        assertEquals(ids(MediaSortKey.RANDOM, DESCENDING, 11L), ids(MediaSortKey.RANDOM, DESCENDING, 11L))
        assertNotEquals(1, (1L..20L).map { ids(MediaSortKey.RANDOM, DESCENDING, it) }.toSet().size)
    }

    @Test fun daysLeftIsTheDefaultAndKeepsTheCurrentSections() {
        assertEquals(MediaSortSelection(TRASH_DAYS_LEFT, DESCENDING), trashDefaultSort)
        assertNull(trashDefaultSort.asStandardSort())
        assertEquals(TrashPlan.sections(trash, { it.expiresAtSeconds }, now),
            trashSections(trash, trashDefaultSort.direction, now))
        assertEquals(listOf("Deleted for good in 30 days" to listOf(1L, 2L),
            "Deleted for good in 12 days" to listOf(3L), "Deleted for good in 3 days" to listOf(4L),
            "Deletion date unavailable" to listOf(5L)),
            trashSections(trash, DESCENDING, now).map { (title, rows) -> title to rows.map { it.id } })
    }

    @Test fun daysLeftTurnedAroundStartsWithTheSoonestAndKeepsUnknownLast() {
        assertEquals(listOf("Deleted for good in 3 days" to listOf(4L),
            "Deleted for good in 12 days" to listOf(3L), "Deleted for good in 30 days" to listOf(2L, 1L),
            "Deletion date unavailable" to listOf(5L)),
            trashSections(trash, ASCENDING, now).map { (title, rows) -> title to rows.map { it.id } })
    }

    @Test fun unknownOrMissingStoredValueFallsBackToDaysLeft() {
        assertEquals(trashDefaultSort, decodeTrashSort(null, null))
        assertEquals(trashDefaultSort, decodeTrashSort("NOT_A_KEY", "ASCENDING"))
        assertEquals(trashDefaultSort, decodeTrashSort("DAYS_LEFT", "SIDEWAYS"))
        assertEquals(MediaSortSelection(TRASH_DAYS_LEFT, ASCENDING), decodeTrashSort("DAYS_LEFT", "ASCENDING"))
        // The five media keys are stored as Pictures stores them.
        for (key in MediaSort.standardOptions) for (direction in SortDirection.entries)
            assertEquals(MediaSort(key, direction).asSelection(), decodeTrashSort(key.name, direction.name))
        // Album is an order of a person's page only (#2530).
        assertEquals(trashDefaultSort, decodeTrashSort("ALBUM", "ASCENDING"))
        assertEquals(MediaSort(MediaSortKey.SIZE, DESCENDING).asSelection(), decodeTrashSort("SIZE", null))
    }

    @Test fun theMenuOffersDaysLeftFirstThenThePicturesKeys() {
        val keys = mediaOrderKeys(trashSortOptions)
        assertEquals(listOf("Days left") + mediaOrderKeys().map { it.label }, keys.map { it.label })
        assertEquals(mediaOrderKeys(), keys.drop(1))
        assertEquals("Days left, most first", atlasOrderLineText(keys[0], descending = true))
        assertEquals("Days left, fewest first", atlasOrderLineText(keys[0], descending = false))
        assertEquals("Most first. Change to fewest first",
            atlasOrderDirectionDescription(keys[0], descending = true))
    }
}
