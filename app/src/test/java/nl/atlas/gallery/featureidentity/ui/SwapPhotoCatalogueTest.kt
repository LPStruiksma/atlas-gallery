package nl.atlas.gallery.featureidentity.ui

import java.io.File
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.SortDirection
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** #1202: the photos behind "Choose photos", and the files of a choice. Synthetic records only. */
class SwapPhotoCatalogueTest {
    @get:Rule val folder = TemporaryFolder()

    private fun record(id: Long, taken: Long, video: Boolean = false, volume: String = "external_primary",
                       path: String = "DCIM/Camera/", name: String = "IMG_$id.jpg", size: Long = id) =
        MediaRecord(id, "content://media/$volume/${if (video) "video" else "images"}/media/$id", name, path, size, taken, video,
            volumeName = volume)

    @Test fun everyStillPhotoOnceNewestFirst() {
        val media = listOf(record(1, 10), record(2, 30), record(3, 20, video = true), record(4, 20), record(2, 30),
            // Another card has the same numbers for other photos.
            record(1, 25, volume = "1234-5678"), record(1, 25, volume = "1234-5678"), record(4, 5, volume = "1234-5678"))
        val photos = SwapPhotoCatalogue.of(media)
        assertEquals(listOf(30L, 25L, 20L, 10L, 5L), photos.records.map { it.takenAtMillis })
        assertEquals(5, photos.records.map { it.uri }.toSet().size)
        assertTrue(photos.records.none { it.isVideo })
        assertSame("the gallery's own records", media[1], photos.records[0])
        assertEquals(media[1].uri, photos[0].id)
        assertTrue("faces are looked for after a tap", photos[0].faces.isEmpty())
        assertTrue(SwapPhotoCatalogue.of(emptyList()).isEmpty())
    }

    /** The first chooser ended at 120 looked at and 36 shown; the list has no such edge anywhere. */
    @Test fun noEdgeAtTheOldLimits() {
        val photos = SwapPhotoCatalogue.of(List(5_000) { record(it + 1L, 1_000_000L - it) }.shuffled(java.util.Random(7)))
        assertEquals(5_000, photos.size)
        for (at in listOf(0, 35, 36, 119, 120, 121, 4_999)) assertEquals(at + 1L, photos[at].media.id)
    }

    @Test fun whatIsGone() {
        val photos = SwapPhotoCatalogue.of(List(10) { record(it + 1L, it.toLong()) })
        val there = record(3, 0).uri
        val otherCard = record(3, 0, volume = "1234-5678").uri
        assertEquals(setOf(otherCard, "synthetic"), photos.missing(listOf(there, otherCard, "synthetic")))
        assertEquals(emptySet<String>(), photos.missing(emptyList()))
    }

    @Test fun anAlbumIsOneFolderOfOneVolumeInTheSameOrder() {
        val photos = SwapPhotoCatalogue.of(listOf(record(1, 1), record(2, 2, path = "Pictures/"), record(3, 3),
            record(4, 4, volume = "1234-5678"), record(5, 5, path = "DCIM/Camera/Sub/")))
        val album = AlbumRoute("DCIM/Camera/", AlbumMediaFilter.ALL, "external_primary")
        assertEquals(listOf(3L, 1L), swapAlbumPhotos(photos.records, album).map { it.id })
        val oldest = swapChooserOrder(photos.records, MediaSort(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING))
        assertEquals(listOf(1L, 3L), swapAlbumPhotos(oldest, album).map { it.id })
    }

    @Test fun theOrders() {
        val photos = SwapPhotoCatalogue.of(listOf(record(1, 3, name = "b.jpg", size = 5), record(2, 2, name = "c.jpg", size = 9),
            record(3, 1, name = "a.jpg", size = 7)))
        fun order(key: MediaSortKey, direction: SortDirection) = swapChooserOrder(photos.records, MediaSort(key, direction)).map { it.id }
        assertSame("newest first needs no second list", photos.records, swapChooserOrder(photos.records, MediaSort.default))
        assertEquals(listOf(3L, 2L, 1L), order(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING))
        assertEquals(listOf(2L, 3L, 1L), order(MediaSortKey.SIZE, SortDirection.DESCENDING))
        assertEquals(listOf(3L, 1L, 2L), order(MediaSortKey.FILE_NAME, SortDirection.ASCENDING))
    }

    /** What grows with the library, at 150,000 photos: the lists hold the gallery's own records. Times are printed, not judged. */
    @Test fun aHundredAndFiftyThousandPhotos() {
        val media = List(150_000) { record(it + 1L, 1_790_000_000_000L - it * 60_000L, video = it % 10 == 9,
            path = if (it % 50 == 0) "Pictures/Harbour/" else "DCIM/Camera/") }.shuffled(java.util.Random(1202))
        fun <T> timed(name: String, work: () -> T): T {
            val from = System.nanoTime()
            return work().also { println("ATLAS_SCALE 1202-jvm $name ${(System.nanoTime() - from) / 1_000_000} ms") }
        }
        val photos = timed("catalogue") { SwapPhotoCatalogue.of(media) }
        assertEquals(135_000, photos.size)
        val own = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<MediaRecord, Boolean>()).apply { addAll(media) }
        fun ownRecords(list: List<MediaRecord>) = assertTrue("no record is copied", list.all { it in own })
        ownRecords(photos.records)
        for (key in listOf(MediaSortKey.DATE_CREATED, MediaSortKey.SIZE, MediaSortKey.FILE_NAME)) {
            val ordered = timed("order $key") { swapChooserOrder(photos.records, MediaSort(key, SortDirection.ASCENDING)) }
            assertEquals(photos.size, ordered.size)
            ownRecords(ordered)
        }
        val album = timed("album") { swapAlbumPhotos(photos.records, AlbumRoute("Pictures/Harbour/", AlbumMediaFilter.ALL, "external_primary")) }
        assertEquals(3_000, album.size)
        val found = timed("search") { scopedMediaMatches(photos.records, photos.records, emptyList(), "harbour") }
        assertEquals(album.map { it.id }, found.map { it.id })
        ownRecords(found)
        assertEquals(emptySet<String>(), timed("missing") { photos.missing(photos.records.takeLast(12).map { it.uri }) })
    }

    // ---- the files of a choice ----

    private fun SwapPickFiles<String>.write(id: String) = file(id).apply { parentFile!!.mkdirs(); writeText(id) }

    @Test fun aFileGoesWithItsPhoto() {
        val dir = File(folder.root, "session/pick")
        val files = SwapPickFiles<String>(dir)
        val round = files.round
        for (id in listOf("a", "b")) { files.write(id); assertTrue(files.keep(id, round, id)) }
        assertEquals("a", files["a"])
        files.remove("a")
        assertNull(files["a"])
        assertEquals(1, dir.list()!!.size)
        files.clear()
        assertNull(files["b"])
        assertFalse(dir.exists())
    }

    /** A photo was still being prepared when the flow closed and removed its folder. */
    @Test fun aLateFileLeavesNothingBehind() {
        val session = File(folder.root, "session")
        val files = SwapPickFiles<String>(File(session, "pick"))
        val round = files.round
        files.clear()
        session.deleteRecursively()
        files.write("late")
        assertFalse(files.keep("late", round, "late"))
        assertNull(files["late"])
        assertFalse(session.exists())
    }

    @Test fun aLateFileDoesNotTakeTheOthersAlong() {
        val session = File(folder.root, "session")
        val files = SwapPickFiles<String>(File(session, "pick"))
        val round = files.round
        files.clear()
        files.write("new"); assertTrue(files.keep("new", files.round, "new"))
        files.write("late"); assertFalse(files.keep("late", round, "late"))
        assertEquals("new", files["new"])
        assertTrue(files.file("new").isFile)
        assertFalse(files.file("late").exists())
        // Writing failed half way.
        File(files.file("half").path + SwapPickFiles.PART).writeText("half")
        files.abandon("half")
        assertEquals(1, File(session, "pick").list()!!.size)
    }
}
