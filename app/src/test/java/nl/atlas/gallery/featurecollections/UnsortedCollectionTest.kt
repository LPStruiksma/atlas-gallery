package nl.atlas.gallery.featurecollections

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.FavouritesScope
import nl.atlas.gallery.featurealbums.filledPageTitle
import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import nl.atlas.gallery.featuresearch.SearchDateWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** SAVED-1C (#2401): what is in no album, and when that can be said at all. Synthetic rows only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UnsortedCollectionTest {
    @get:Rule val compose = createComposeRule()

    private val library = (1L..10L).map { photo(it, folder = if (it <= 5) "DCIM/Camera/" else "Pictures/Trip/") }

    private fun collection(id: Long, kind: CollectionKind = CollectionKind.LIST) =
        AtlasCollection(id, "uid-$id", kind, "Album $id", 1L, 1L)
    private fun album(id: Long, vararg members: MediaRecord) =
        AlbumEntry(collection(id), members.toList(), members.map { it.id }, 0)

    /** The photos 3 and 4 by their date, with a photo added by hand and one taken out. */
    private val rule = LivingRule(dateWindow = SearchDateWindow(library[2].takenAtMillis, library[3].takenAtMillis + 1))
    private fun living(id: Long, by: LivingRule? = rule, pins: List<MediaRecord> = emptyList(),
        out: List<MediaRecord> = emptyList()) = AlbumEntry(collection(id, CollectionKind.LIVING), pins, pins.map { it.id }, 0,
        LivingAlbumState(by, 1L, if (by == null) LivingAlbumState.Phase.UNAVAILABLE else LivingAlbumState.Phase.UPDATING),
        pins, out)
    private fun AlbumEntry.filled(from: List<MediaRecord> = library) = evaluateEntry(this, from, emptyMap(), { null }) {}

    private fun unsorted(from: List<MediaRecord>, vararg albums: AlbumEntry): List<Long> {
        val inAlbums = PhotosInAlbums(albums.toList())
        return from.filter(inAlbums::isUnsorted).map { it.id }
    }

    // ---- What is in it ---------------------------------------------------------

    @Test fun aPhotoInAnyAlbumIsOutWhateverItsFolder() {
        assertEquals("no album, everything", (1L..10L).toList(), unsorted(library))
        assertEquals(listOf(2L, 3L, 4L, 5L, 7L, 9L, 10L),
            unsorted(library, album(1, library[0], library[5]), album(2, library[5], library[7])))
        assertEquals("an empty album takes nothing", (1L..10L).toList(), unsorted(library, album(1)))
        assertEquals(emptyList<Long>(), unsorted(library, album(1, *library.toTypedArray())))
    }

    @Test fun aLivingAlbumIsAnAlbum() {
        val by = living(1, pins = listOf(library[8]), out = listOf(library[3])).filled()
        assertEquals("3 by its date, 9 by hand, and 4 was taken out", listOf(1L, 2L, 4L, 5L, 6L, 7L, 8L, 10L),
            unsorted(library, by))
    }

    @Test fun thePhotoOnTheCardIsAnotherThanTheOneWithItsNumberOnThePhone() {
        val card = photo(1, volume = "1234-5678")
        assertEquals(listOf(card), (library.take(1) + card).filter(PhotosInAlbums(listOf(album(1, library[0])))::isUnsorted))
    }

    @Test fun theRowCountsOnlyWhatPicturesMayShow() {
        val video = photo(11, video = true)
        // Hidden photos are not in what Pictures may show; 2 is hidden here.
        val shown = library.filter { it.id != 2L } + video
        val row = tallyUnsorted(shown, PhotosInAlbums(listOf(album(1, library[0]))))
        assertEquals(8 to 1, row.photoCount to row.videoCount)
        assertEquals("the newest four", listOf(11L, 10L, 9L, 8L), row.recent.map { it.id })
    }

    @Test fun theRowSaysItInWholeWords() {
        assertEquals("1,204 photos not in any album", unsortedCountWords(1204, 0))
        assertEquals("1 photo not in any album", unsortedCountWords(1, 0))
        assertEquals("3 photos and 1 video not in any album", unsortedCountWords(3, 1))
        assertEquals("2 videos not in any album", unsortedCountWords(0, 2))
        assertEquals("0 photos not in any album", unsortedCountWords(0, 0))
        assertEquals("Unsorted", filledPageTitle(UnsortedRoute.album))
    }

    // ---- When it can be said ---------------------------------------------------

    @Test fun nothingIsSaidUntilEveryAlbumIsKnownForThisLibrary() {
        val stored = listOf(album(1, library[0]), living(2))
        val shown = stored.map { it.filled() }
        assertEquals(AlbumsRead.KNOWN, albumsRead(stored, shown, library, current = true))
        assertEquals("the albums are of the library before", AlbumsRead.READING, albumsRead(stored, shown, library, current = false))
        assertEquals("no library yet", AlbumsRead.READING, albumsRead(stored, shown, null, current = true))
        assertEquals("the living album still fills itself", AlbumsRead.READING, albumsRead(stored, stored, library, current = true))
        assertEquals("it was filled from the library before", AlbumsRead.READING,
            albumsRead(stored, shown, library.toList() + photo(12), current = true))
        assertEquals("an album was just made", AlbumsRead.READING,
            albumsRead(stored + album(3), shown, library, current = true))
        assertEquals("an album got a photo", AlbumsRead.READING,
            albumsRead(listOf(album(1, library[0], library[1]), stored[1]), shown, library, current = true))
        assertEquals("no album at all", AlbumsRead.KNOWN, albumsRead(emptyList(), emptyList(), library, current = true))
    }

    @Test fun aRuleThatCannotBeCheckedHoldsWhatItsPageShows() {
        val unreadable = living(1, by = null, pins = listOf(library[6]))
        val newer = living(2, by = LivingRule(unsupported = listOf("{}")), pins = listOf(library[7]))
        val stored = listOf(unreadable, newer)
        val shown = stored.map { it.filled() }
        assertEquals(LivingAlbumState.Phase.UNAVAILABLE, shown[1].living?.phase)
        assertEquals(AlbumsRead.KNOWN, albumsRead(stored, shown, library, current = true))
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L, 9L, 10L), unsorted(library, *shown.toTypedArray()))
    }

    @Test fun anAlbumThatCouldNotBeReadIsSaidToBeSo() {
        val stored = listOf(living(1))
        val failed = AlbumEntry(stored[0].collection, emptyList(), emptyList(), 0,
            LivingAlbumState(rule, 1L, LivingAlbumState.Phase.FAILED, reason = "IllegalStateException: closed", library = library))
        assertEquals(AlbumsRead.FAILED, albumsRead(stored, listOf(failed), library, current = true))
    }

    // ---- The row and the page --------------------------------------------------

    @Test fun theNumberGoesWhileAnAlbumIsReadAndThePhotosOfTheRowStay() {
        val scope = FavouritesScope(GalleryMediaGrant(images = true, videos = true, selected = false), emptySet(), emptySet())
        var source by mutableStateOf<List<MediaRecord>?>(library)
        var albums by mutableStateOf(listOf(album(1, library[9])))
        var read by mutableStateOf(AlbumsRead.READING)
        var under by mutableStateOf<FavouritesScope?>(scope)
        lateinit var now: UnsortedCollection
        compose.setContent { now = rememberUnsorted(source, albums, read, under) }
        // It counts on a thread of its own: real time passes between two looks.
        fun says(words: String) {
            val until = System.nanoTime() + 10_000_000_000L
            while (compose.runOnIdle { now.countLabel } != words) {
                assertTrue("$words, but it says ${now.countLabel}", System.nanoTime() < until)
                Thread.sleep(5)
                compose.mainClock.advanceTimeByFrame()
            }
        }
        compose.waitForIdle()
        assertNull("never a number before the albums are read", now.countLabel)
        assertNull(now.inAlbums)

        compose.runOnIdle { read = AlbumsRead.KNOWN }
        says("9 photos not in any album")
        val first = now.inAlbums
        assertNotNull(first)

        compose.runOnIdle { read = AlbumsRead.READING }
        compose.runOnIdle { assertNull(now.countLabel); assertNull(now.inAlbums) }
        // The same library and albums are not counted twice.
        compose.runOnIdle { read = AlbumsRead.KNOWN }
        compose.runOnIdle { assertSame(first, now.inAlbums) }

        // Nor when the same photos come in a new list, as a living album does after its bookkeeping.
        compose.runOnIdle { albums = albums.map { AlbumEntry(it.collection, it.shown, it.shownRefIds, it.notHere) } }
        compose.runOnIdle { assertSame(first, now.inAlbums) }
        compose.runOnIdle { assertEquals("9 photos not in any album", now.countLabel); assertSame(first, now.inAlbums) }

        compose.runOnIdle { albums = listOf(album(1, library[9], library[8])) }
        compose.runOnIdle { assertNotEquals("9 photos not in any album", now.countLabel) }
        says("8 photos not in any album")

        compose.runOnIdle { read = AlbumsRead.FAILED }
        compose.runOnIdle { assertTrue(now.failed); assertNull(now.countLabel) }
        compose.runOnIdle { source = null; under = null; read = AlbumsRead.KNOWN }
        compose.runOnIdle { assertNull(now.countLabel); assertFalse(now.failed) }
    }

    @Test fun thePageWaitsForTheAlbumsAndForItsOwnPhotos() {
        val known = PhotosInAlbums(emptyList())
        val page = UnsortedCollection(known, "10 photos not in any album", emptyList(), failed = false)
        assertFalse(page.isPending(UnsortedRoute.album, library, known))
        assertFalse("nothing left is an answer too", page.isPending(UnsortedRoute.album, emptyList(), known))
        assertTrue("not ordered yet", page.isPending(UnsortedRoute.album, null, known))
        assertTrue("still by the albums before", page.isPending(UnsortedRoute.album, library, PhotosInAlbums(emptyList())))
        assertFalse("another page", page.isPending(null, null, null))
        val reading = UnsortedCollection(null, null, emptyList(), failed = false)
        assertTrue(reading.isPending(UnsortedRoute.album, library, known))
        assertFalse("failed says so itself", UnsortedCollection(null, null, emptyList(), failed = true)
            .isPending(UnsortedRoute.album, library, known))
    }

    // ---- A very large library --------------------------------------------------

    @Test fun aQuarterOfAMillionPhotosAreCountedInOnePassThatCanBeStopped() {
        val many = (1L..250_000L).map { photo(it) }
        val albums = (0 until 50).map { at ->
            val members = many.subList(at * 4_000, at * 4_000 + 4_000)
            AlbumEntry(collection(at + 1L), members, members.map { it.id }, 0)
        }
        val from = System.nanoTime()
        val row = tallyUnsorted(many, PhotosInAlbums(albums))
        println("SAVED-1C JVM synthetic 250000 photos, 50 albums of 4000: " +
            "${TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - from)} ms (not phone performance)")
        assertEquals(50_000, row.photoCount)
        var looked = 0
        assertThrows(CancellationException::class.java) {
            tallyUnsorted(many, PhotosInAlbums(albums)) { if (++looked == 3) throw CancellationException("left the page") }
        }
        assertEquals(3, looked)
    }
}
