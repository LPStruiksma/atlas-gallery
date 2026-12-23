package nl.atlas.gallery.featuregrid

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.CompletableDeferred
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** #1681: when the Pictures page goes on with the photos it shows, and when it may not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PicturesKeeperTest {
    @get:Rule val compose = createComposeRule()

    private class Library(val items: List<MediaRecord>, val epoch: Long, val access: Any? = "all photos",
        val pending: Boolean = false)

    private fun photos(count: Int) = List(count) { MediaRecord(it.toLong(), "content://atlas.test/1681/$it",
        "Photo $it", "DCIM/ATLAS-TEST/", 1L, 1_700_000_000_000L - it, isVideo = false) }

    private val old = Library(photos(3), 1L)
    private var library by mutableStateOf(old)
    private var busy by mutableStateOf(false)
    private var laidOut = CompletableDeferred<Unit>()
    private val prepared = ArrayList<Long>()
    private lateinit var shown: PicturesShown
    private val keeper = PicturesKeeper()

    private fun open() {
        compose.setContent {
            val now = library
            shown = keeper.show(now.items, now.epoch, now.epoch, now.access, now.pending)
            CompositionLocalProvider(LocalPicturesKeeper provides keeper) {
                KeepPictures(busy = { busy }) { next -> prepared += next.publicationEpoch; laidOut.await() }
            }
        }
        compose.waitForIdle()
        assertSame(old.items, shown.items)
    }

    private fun publish(next: Library) { library = next; compose.waitForIdle() }

    @Test fun newerPhotosAreShownOnceTheyAreLaidOut() {
        open()
        publish(Library(emptyList(), 2L, pending = true))
        assertSame("still being put in order", old.items, shown.items)
        assertEquals("with the pictures they have in memory", 1L, shown.publicationEpoch)
        val newer = Library(photos(4), 2L)
        publish(newer)
        assertSame("being laid out", old.items, shown.items)
        assertEquals(listOf(2L), prepared)
        laidOut.complete(Unit)
        compose.waitForIdle()
        assertSame(newer.items, shown.items)
        assertEquals(2L, shown.publicationEpoch)
    }

    @Test fun nothingChangesUnderTheFingers() {
        open()
        busy = true
        laidOut.complete(Unit)
        val newer = Library(photos(4), 2L)
        publish(newer)
        assertSame(old.items, shown.items)
        assertEquals("not laid out during the pinch either", emptyList<Long>(), prepared)
        busy = false
        compose.waitForIdle()
        assertSame(newer.items, shown.items)
    }

    @Test fun aPinchThatBeginsMeanwhileGoesFirst() {
        open()
        val newer = Library(photos(4), 2L)
        publish(newer)
        busy = true
        laidOut.complete(Unit)
        compose.waitForIdle()
        assertSame(old.items, shown.items)
        busy = false
        compose.waitForIdle()
        assertSame(newer.items, shown.items)
        assertEquals("laid out again where the pinch left the page", listOf(2L, 2L), prepared)
    }

    @Test fun aLibraryThatKeepsChangingIsShownInTheEnd() {
        open()
        for (epoch in 2L..11L) {
            publish(Library(photos(3 + epoch.toInt()), epoch))
            assertSame("never laid out in time", old.items, shown.items)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        }
        val last = Library(photos(20), 12L)
        publish(last)
        assertSame(last.items, shown.items)
    }

    @Test fun anotherAccessCountsAtOnce() {
        open()
        busy = true
        publish(Library(emptyList(), 2L, access = "selected photos", pending = true))
        assertEquals(emptyList<MediaRecord>(), shown.items)
        assertEquals(2L, shown.publicationEpoch)
        val selected = Library(photos(1), 2L, access = "selected photos")
        publish(selected)
        assertSame(selected.items, shown.items)
    }

    @Test fun anEmptiedLibraryIsEmptyAtOnce() {
        open()
        publish(Library(emptyList(), 2L))
        assertEquals(emptyList<MediaRecord>(), shown.items)
    }

    @Test fun anAlbumShowsItsOwnPhotosAtOnce() {
        open()
        val album = Library(photos(2), 1L, access = null)
        publish(album)
        assertSame(album.items, shown.items)
        publish(old)
        assertSame("and Pictures its own again", old.items, shown.items)
    }

    @Test fun onlyTheSameAccessAndHiddenPhotosAreKept() {
        val all = GalleryMediaGrant(images = true, videos = true, selected = true)
        val scanned = GalleryPublishedInventory(1L, old.items, all)
        val kept = keepPicturesFor(scanned, all, "newest first", setOf("hidden"))
        assertEquals(kept, keepPicturesFor(GalleryPublishedInventory(2L, photos(4), all), all, "newest first", setOf("hidden")))
        assertNotEquals("hiding a photo counts at once", kept, keepPicturesFor(scanned, all, "newest first", setOf("hidden", "photo 2")))
        val picked = GalleryMediaGrant(images = false, videos = false, selected = true)
        assertNull("picked photos can be taken back unseen", keepPicturesFor(GalleryPublishedInventory(2L, old.items, picked), picked))
        val none = GalleryMediaGrant(images = false, videos = false, selected = false)
        assertNull("access taken away", keepPicturesFor(scanned, none))
        assertNull("nothing scanned since access was taken away", keepPicturesFor(GalleryPublishedInventory(2L, emptyList(), null), all))
    }
}
