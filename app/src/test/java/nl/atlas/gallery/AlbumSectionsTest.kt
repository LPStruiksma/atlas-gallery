package nl.atlas.gallery

import java.time.ZoneOffset
import java.util.Locale
import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featuregrid.GridTimelineIndex
import nl.atlas.gallery.featuregrid.GridViewportGeometry
import nl.atlas.gallery.featuregrid.TimelineSlot
import nl.atlas.gallery.featuregrid.fastScrollBubbleLabel
import nl.atlas.gallery.featuregrid.planSquareStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** PERSON-ALBUMS-1 (#2530): a person's photos album by album. */
class AlbumSectionsTest {
    private val phone = "external_primary"

    /** A higher [id] is an older photo. */
    private fun photo(id: Long, folder: String, volume: String = phone) = MediaRecord(id,
        "content://media/$volume/images/media/$id", "Still $id", folder, 1_000L, 1_760_000_000_000L - id * 3_600_000L,
        isVideo = false, volumeName = volume)

    private val album = MediaSort(MediaSortKey.ALBUM, SortDirection.ASCENDING)
    private fun ordered(items: List<MediaRecord>, sort: MediaSort = album) = personPageOrder(items, sort, 0L)
    private fun GridTimelineIndex.said() = headers.map { it.header.label to it.header.detail }

    private val mixed = listOf(photo(1, "DCIM/Camera/"), photo(2, "Pictures/trip 10/"), photo(3, "Pictures/Trip 2/"),
        photo(4, "DCIM/Camera/"), photo(5, "Pictures/Écluse/"), photo(6, "Pictures/trip 10/"))

    @Test fun albumsGoAToZOrZToAAndTheNewestPhotoIsFirstInEach() {
        assertEquals(listOf(1L, 4L, 5L, 3L, 2L, 6L), ordered(mixed).map { it.id })
        assertEquals("the photos in an album do not turn around", listOf(2L, 6L, 3L, 5L, 1L, 4L),
            ordered(mixed, album.copy(direction = SortDirection.DESCENDING)).map { it.id })
        assertEquals("whatever order they came in", ordered(mixed), ordered(mixed.reversed()))
    }

    @Test fun everyAlbumHasItsNameAndNumber() {
        val index = albumTimelineIndex(ordered(mixed))
        assertEquals(listOf("Camera" to "2", "Écluse" to "1", "Trip 2" to "1", "trip 10" to "2"), index.said())
        assertEquals(mixed.size + 4, index.slots.size)
        assertEquals(listOf(0, 2, 3, 4), index.headers.map { it.header.firstMediaIndex })
        val third = index.entryForMedia(2)
        assertEquals("the photo after a heading is the album's first", TimelineSlot.Media("media:" + ordered(mixed)[2].uri, 2),
            index.slots[third])
        assertEquals("the handle names the album", "Écluse", fastScrollBubbleLabel(album, index.bubbleForEntry(third), 1L, "x.jpg", 2, 6))
    }

    @Test fun twoAlbumsOfOneNameStayApart() {
        val twins = listOf(photo(1, "DCIM/Harbour/"), photo(2, "Pictures/Harbour/"), photo(3, "DCIM/Harbour/", "1a2b-3c4d"),
            photo(4, "DCIM/Harbour/"), photo(5, ""))
        val index = albumTimelineIndex(ordered(twins))
        assertEquals(listOf("Harbour, DCIM/Harbour, Storage 1a2b-3c4d" to "1", "Harbour, DCIM/Harbour, Device storage" to "2",
            "Harbour, Pictures/Harbour" to "1", "On device" to "1"), index.said())
        assertEquals(4, index.headers.map { it.header.stableKey }.toSet().size)
    }

    @Test fun everyTileSizeHasTheAlbums() {
        val items = ordered(mixed)
        for (size in GridDensity.entries) {
            val plan = planSquareStop(items, album.timelineSort(), album, size, size.columns, GridViewportGeometry(1080, 2000, 9, 9, items.size),
                126, ZoneOffset.UTC, Locale.ROOT, mergeSparseDays = true) {}
            assertEquals(size.name, 4, plan.timeline.headers.size)
        }
        assertTrue(albumTimelineIndex(emptyList()).slots.isEmpty())
    }

    @Test fun pickingAlbumStartsAtAAndLeavingItAtTheNewest() {
        assertEquals(album, personSortAfter(MediaSort.default, MediaSort.default.copy(key = MediaSortKey.ALBUM)))
        val turned = album.copy(direction = SortDirection.DESCENDING)
        assertEquals("a tap on the direction is a choice", turned, personSortAfter(album, turned))
        assertEquals(MediaSort.default, personSortAfter(album, album.copy(key = MediaSortKey.DATE_CREATED)))
        val name = album.copy(key = MediaSortKey.FILE_NAME)
        assertEquals("A to Z stays A to Z", name, personSortAfter(album, name))
        assertEquals(listOf("Date taken", "Date modified", "Album", "File name", "Size", "Random"),
            personSortOptions.map { it.label })
    }

    @Test fun aLargeLibraryIsQuickAndCanBeStopped() {
        val many = (1L..150_000L).map { photo(it, "Pictures/Album ${it * 7919 % 400}/") }
        val from = System.nanoTime()
        val items = ordered(many)
        val index = albumTimelineIndex(items)
        val ms = (System.nanoTime() - from) / 1_000_000
        println("150,000 photos in 400 albums: $ms ms")
        assertEquals(400, index.headers.size)
        assertEquals("Album 0", index.headers.first().header.label)
        assertEquals("Album 10", index.headers[10].header.label)
        assertTrue("$ms ms", ms < 5_000)
        var asked = 0
        assertThrows(IllegalStateException::class.java) {
            personPageOrder(many, album, 0L) { check(++asked < 20) { "stopped" } }
        }
    }
}
