package nl.atlas.gallery

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.FavouritesRoute
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featurealbums.MediaNumbers
import nl.atlas.gallery.featurealbums.MediaTypeAnswers
import nl.atlas.gallery.featurealbums.album
import nl.atlas.gallery.featurealbums.buildMediaTypeRows
import nl.atlas.gallery.featurealbums.filledPageTitle
import nl.atlas.gallery.featurealbums.mediaOfType
import nl.atlas.gallery.featurealbums.mediaTypeOf
import nl.atlas.gallery.featurealbums.showsMediaTypes
import nl.atlas.gallery.featuremedia.FileMarkStore
import nl.atlas.gallery.featuremedia.FileMarks
import nl.atlas.gallery.featuremedia.MARK_FRONT_CAMERA
import nl.atlas.gallery.featuremedia.MARK_PANORAMA
import nl.atlas.gallery.featuresearch.MediaTypeFacts
import nl.atlas.gallery.featuresearch.UtilityType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** COLLECT-1 (#576): a row counts exactly what its page shows, also in a very large library. Synthetic media only. */
@RunWith(RobolectricTestRunner::class)
class MediaTypeCollectionsTest {
    @get:Rule val folder = TemporaryFolder()

    private val now = 1_790_000_000_000L
    private val day = 86_400_000L

    private fun item(id: Long, taken: Long = id, video: Boolean = false, size: Long = 1_000L + id,
                     folder: String = "DCIM/Camera/", volume: String = "external_primary") = MediaRecord(
        id, "content://media/$volume/${if (video) "video" else "images"}/media/$id", "IMG_$id.jpg", folder, size, taken,
        video, volumeName = volume)

    private fun numbers(vararg rows: Pair<Long, Long>, volume: String = "external_primary") =
        MediaNumbers().apply { rows.forEach { (id, number) -> add(volume, id, number) } }

    private fun ids(records: List<MediaRecord>) = records.map { it.id }

    @Test fun aTypesPageIsAPlaceOfItsOwn() {
        assertEquals("one address each", UtilityType.entries.size, UtilityType.entries.map { it.album }.toSet().size)
        for (type in UtilityType.entries) {
            assertEquals(type, mediaTypeOf(type.album))
            assertEquals(type.label, filledPageTitle(type.album))
            // No MediaStore path holds a NUL; without a slash at the end no folder action is offered.
            assertTrue('\u0000' in type.album.relativePath && '\u0000' in type.album.volumeName)
            assertFalse(type.album.relativePath.endsWith('/'))
            val folder = AlbumRoute("Pictures/${type.label}/", AlbumMediaFilter.ALL)
            assertNotEquals(folder, type.album)
            assertNull(mediaTypeOf(folder))
            assertNull(filledPageTitle(folder))
            assertFalse("never matched as a folder", matchesAlbumRoute(item(1), type.album))
        }
        assertNull(mediaTypeOf(FavouritesRoute.album))
        assertEquals("Favourites", filledPageTitle(FavouritesRoute.album))
        assertNull(mediaTypeOf(null))
        assertNull("a type this version does not know", mediaTypeOf(AlbumRoute(
            UtilityType.VIDEO.album.relativePath + "S", AlbumMediaFilter.ALL, UtilityType.VIDEO.album.volumeName)))
    }

    /** Where the types are counted and their files read, on battery. */
    @Test fun theTypesAreSeenInCollectionsAndOnTheirPagesOnly() {
        val collections = NavPageState(tab = 1, collectionsLandingOpen = true)
        fun page(album: AlbumRoute) = collections.copy(tab = 0, album = album.relativePath, albumVolume = album.volumeName,
            albumReturnToAlbums = true)
        val selfies = page(UtilityType.SELFIE.album)
        assertTrue("Collections", collections.showsMediaTypes)
        UtilityType.entries.forEach { assertTrue(it.label, page(it.album).showsMediaTypes) }
        for ((what, elsewhere) in mapOf(
            "Pictures" to NavPageState(), "People" to NavPageState(tab = 2), "Search" to NavPageState(tab = 3),
            "Favourites" to page(FavouritesRoute.album),
            "a folder" to page(AlbumRoute("DCIM/Camera/", AlbumMediaFilter.ALL, "external_primary")),
            "Albums" to collections.copy(collectionsLandingOpen = false), "Stories" to collections.copy(storiesOpen = true),
            "Hidden" to collections.copy(hiddenOpen = true), "Settings" to collections.copy(settingsOpen = true),
            "Settings over a type" to selfies.copy(settingsOpen = true), "a person" to selfies.copy(personFilter = 7L),
            "Declutter of a type" to selfies.copy(declutterFolder = "x")))
            assertFalse(what, elsewhere.showsMediaTypes)
    }

    @Test fun aRowCountsWhatItsPageShows() {
        val library = listOf(item(1), item(2, video = true), item(3, folder = "Pictures/Screenshots/"),
            item(4, size = 200_000_000L), item(5, size = 300_000_000L, video = true), item(6), item(7), item(8))
        val facts = MediaTypeAnswers(now, photosAdded = numbers(1L to now - 3 * day, 6L to now - day, 7L to now - 40 * day),
            videosAdded = numbers(1L to now, 2L to now - 2 * day), captureFps = numbers(2L to 240L, 5L to 30L), failed = emptySet())
            .facts { when (it.id) { 7L -> MARK_FRONT_CAMERA; 8L -> MARK_PANORAMA; 6L -> 0; else -> null } }
        val rows = buildMediaTypeRows(library, facts).associateBy { it.type }
        assertEquals(UtilityType.entries, rows.keys.toList())
        val expected = mapOf(
            UtilityType.VIDEO to listOf(2L, 5L), UtilityType.SCREENSHOT to listOf(3L),
            UtilityType.RECENTLY_ADDED to listOf(6L, 2L, 1L), UtilityType.SELFIE to listOf(7L),
            UtilityType.PANORAMA to listOf(8L), UtilityType.SLOW_MOTION to listOf(2L), UtilityType.LARGE_FILE to listOf(5L, 4L))
        for ((type, page) in expected) {
            assertEquals("$type page", page, ids(mediaOfType(library, type, facts)))
            val row = rows.getValue(type)
            assertEquals("$type row", page.size, row.photoCount + row.videoCount)
            assertEquals("$type strip", page.toSet(), row.recentMedia.map { it.id }.toSet())
        }
        assertEquals("the strip in the order they came", listOf(6L, 2L, 1L),
            rows.getValue(UtilityType.RECENTLY_ADDED).recentMedia.map { it.id })
        assertEquals("and the date they came", now - day, rows.getValue(UtilityType.RECENTLY_ADDED).latestAtMillis)
        assertEquals("elsewhere the date it was taken", 5L, rows.getValue(UtilityType.VIDEO).latestAtMillis)
    }

    @Test fun aTypeWithoutAnythingHasNoRow() {
        val none = MediaTypeFacts(now, { null }, { null }, { null })
        assertEquals(emptyList<UtilityType>(), buildMediaTypeRows(listOf(item(1), item(2)), none).map { it.type })
        assertEquals(emptyList<UtilityType>(), buildMediaTypeRows(emptyList(), none).map { it.type })
        assertEquals(listOf(UtilityType.VIDEO), buildMediaTypeRows(listOf(item(1), item(2, video = true)), none).map { it.type })
    }

    @Test fun thePageFollowsPicturesOrderAndTiesStayAsTheyAre() {
        val shown = listOf(item(3), item(1), item(4), item(2)).map { it.copy(relativePath = "DCIM/Screenshots/", sizeBytes = 200_000_000L) }
        val facts = MediaTypeAnswers(now, numbers(1L to now, 2L to now - day, 3L to now - day, 4L to now), null, null, emptySet())
            .facts { null }
        assertEquals(listOf(3L, 1L, 4L, 2L), ids(mediaOfType(shown, UtilityType.SCREENSHOT, facts)))
        assertEquals("together with Pictures' order inside one moment", listOf(1L, 4L, 3L, 2L),
            ids(mediaOfType(shown, UtilityType.RECENTLY_ADDED, facts)))
        assertEquals("the same size: by id, as in every sort by size", listOf(1L, 2L, 3L, 4L),
            ids(mediaOfType(shown, UtilityType.LARGE_FILE, facts)))
    }

    @Test fun aHiddenAlbumIsInNeither() {
        val open = item(1, folder = "Pictures/Screenshots/")
        val inHidden = item(2, folder = "Pictures/Private/Screenshots/")
        val library = listOf(inHidden, open)
        val hidden = setOf(AlbumBucketKey(inHidden.volumeName, inHidden.relativePath))
        val shown = HiddenAlbumFilterSnapshot(library, hidden, HiddenAlbums.filterPhotos(library, hidden))
            .currentOrNull(library, hidden)!!
        val facts = MediaTypeFacts(now, { null }, { null }, { null })
        assertEquals(1, buildMediaTypeRows(shown, facts).single().photoCount)
        assertEquals(listOf(1L), ids(mediaOfType(shown, UtilityType.SCREENSHOT, facts)))
    }

    @Test fun aNumberBelongsToOneItemOnOneVolume() {
        val some = MediaNumbers()
        for (id in 1L..1_000L) some.add("external_primary", id * 3, id)
        some.add("0123-4567", 6L, 99L)
        assertEquals(2L, some[item(6)])
        assertEquals(1_000L, some[item(3_000)])
        assertEquals(99L, some[item(6, volume = "0123-4567")])
        assertNull(some[item(7)])
        assertNull(some[item(9, volume = "0123-4567")])
        assertNull(some[item(6, volume = "other")])
        assertNull(MediaNumbers()[item(1)])
        // A photo and a video can have the same number.
        val facts = MediaTypeAnswers(now, some, null, null, emptySet()).facts { null }
        assertEquals(2L, facts.addedAtMillis(item(6)))
        assertNull(facts.addedAtMillis(item(6, video = true)))
        // An answer in another order could be looked up wrongly: it is refused, with the numbers.
        assertEquals("id 5 after 6 on 0123-4567",
            assertThrows(IllegalStateException::class.java) { some.add("0123-4567", 5L, 1L) }.message)
    }

    /** A new phone: everything came in the last 30 days, and every photo has been read before. */
    @Test fun aQuarterOfAMillionItems() {
        val size = 250_000
        val library = List(size) { index ->
            item(index + 1L, taken = now - index * 60_000L, video = index % 10 == 0,
                size = if (index % 1_000 == 0) 150_000_000L else 3_000_000L + index,
                folder = if (index % 7 == 0) "Pictures/Screenshots/" else "DCIM/Camera/")
        }
        val file = File(folder.root, "file-marks")
        val read = java.util.concurrent.atomic.AtomicInteger()
        fun store() = FileMarkStore(file) { read.incrementAndGet(); FileMarks(if (it.id % 5 == 0L) MARK_FRONT_CAMERA else 0, null) }
        timed("read marks of $size items for the first time (the files themselves take no time here)", 60_000) {
            runBlocking { store().run { load(); readMissing(library, MutableStateFlow(true)) { _, _ -> } } }
        }
        val photos = read.getAndSet(0)
        assertEquals("camera photos, each once", library.count { !it.isVideo && "Screenshots" !in it.relativePath }, photos)
        val marks = store()
        timed("the same at the next start", 10_000) { runBlocking { marks.load(); marks.readMissing(library, MutableStateFlow(true)) { _, _ -> } } }
        assertEquals("no file is opened again", 0, read.get())
        assertTrue("${file.length()} bytes kept", file.length() < 9L * photos)

        val answers = timed("the answer to date added", 5_000) {
            val added = List(2) { MediaNumbers() }
            library.forEach { added[if (it.isVideo) 1 else 0].add(it.volumeName, it.id, now - it.id * 1_000L) }
            MediaTypeAnswers(now, added[0], added[1], numbers(1L to 240L), emptySet())
        }
        val facts = answers.facts(marks::marksOf)
        val rows = timed("count all seven rows", 5_000) { buildMediaTypeRows(library, facts) }.associateBy { it.type }
        assertEquals(size, rows.getValue(UtilityType.RECENTLY_ADDED).run { photoCount + videoCount })
        assertEquals(library.count { !it.isVideo && it.id % 5 == 0L && "Screenshots" !in it.relativePath },
            rows.getValue(UtilityType.SELFIE).photoCount)
        for (type in UtilityType.entries) {
            val page = timed("fill the page of ${type.label}", 10_000) { mediaOfType(library, type, facts) }
            assertEquals(type.label, page.size, rows[type]?.run { photoCount + videoCount } ?: 0)
        }
    }

    /** The limits are for a loop that went wrong; a phone's speed is not measured here. */
    private fun <T> timed(what: String, limitMillis: Long, work: () -> T): T {
        val start = System.nanoTime()
        val result = work()
        val millis = (System.nanoTime() - start) / 1_000_000L
        println("ATLAS media types: $what: $millis ms (JVM only)")
        assertTrue("$what took $millis ms", millis < limitMillis)
        return result
    }
}
