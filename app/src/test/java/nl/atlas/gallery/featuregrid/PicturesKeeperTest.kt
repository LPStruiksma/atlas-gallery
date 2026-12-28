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
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import nl.atlas.gallery.featureorganization.resolveBatchSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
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
    private var place = 0
    private var selection by mutableStateOf<GalleryBatchSelection?>(null)
    private var laidOut = CompletableDeferred<Unit>()
    private val prepared = ArrayList<Long>()
    /** Where the page was when it was told to open newer photos there. */
    private val opened = ArrayList<Int>()
    private var onScreen by mutableStateOf(true)
    private lateinit var shown: PicturesShown
    private var keeper = PicturesKeeper()

    private fun open() {
        compose.setContent {
            val now = library
            shown = keeper.show(now.items, now.epoch, now.epoch, now.access, now.pending, order = null) { selection }
            CompositionLocalProvider(LocalPicturesKeeper provides keeper) {
                if (onScreen) KeepPictures(busy = { busy }, place = { place }) { next ->
                    prepared += next.publicationEpoch
                    val at = place
                    laidOut.await()
                    return@KeepPictures { opened += at }
                }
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

    /** A short scroll or pinch, over before the newer photos are laid out for where the page was. */
    @Test fun aScrollThatCameAndWentMeanwhileCounts() = laidOutAgainAfter {
        busy = true
        compose.waitForIdle()
        busy = false
    }

    /** To the top at once, say: nothing scrolls, the page is just somewhere else. */
    @Test fun aJumpMeanwhileCounts() = laidOutAgainAfter { place = 7 }

    private fun laidOutAgainAfter(move: () -> Unit) {
        open()
        val newer = Library(photos(4), 2L)
        publish(newer)
        move()
        compose.waitForIdle()
        val first = laidOut
        laidOut = CompletableDeferred()
        first.complete(Unit)
        compose.waitForIdle()
        assertSame("laid out for where the page no longer is", old.items, shown.items)
        assertEquals("laid out again where the page is now", listOf(2L, 2L), prepared)
        assertEquals("nobody is sent to where it was", emptyList<Int>(), opened)
        laidOut.complete(Unit)
        compose.waitForIdle()
        assertSame(newer.items, shown.items)
        assertEquals(listOf(place), opened)
    }

    /** A tap opens a photo: Pictures goes, and comes back under it with the newer photos, where the user left it. */
    @Test fun aPageThatIsLeftMeanwhileSendsNobodyToWhereItWas() {
        open()
        val newer = Library(photos(4), 2L)
        publish(newer)
        place = 7
        onScreen = false
        compose.waitForIdle()
        laidOut.complete(Unit)
        compose.waitForIdle()
        assertSame(newer.items, shown.items)
        onScreen = true
        compose.waitForIdle()
        assertEquals(emptyList<Int>(), opened)
    }

    /** Else the marks and the count are gone until it has come over. */
    @Test fun theSelectionComesOverBeforeTheNewerPhotosAreShown() {
        open()
        laidOut.complete(Unit)
        val selected = GalleryBatchSelection.start(old.items, 1L, old.items[1])!!
        selection = selected
        val newer = Library(photos(4), 2L)
        publish(newer)
        assertSame("still selected on the photos on screen", old.items, shown.items)
        selection = selected.rebasedOnto(newer.items, 2L)
        compose.waitForIdle()
        assertSame(newer.items, shown.items)
    }

    @Test fun aTapOpensThePhotoOrNothing() {
        val drawn = PicturesShown(old.items, 1L, 1L)
        val gone = old.items[1]
        val newer = photos(5).filter { it.uri != gone.uri }
        val kept = old.items[2].uri
        assertSame("nothing newer", old.items, drawn.viewerPhotosFor(gone.uri, old.items, old.items))
        assertSame("in the newest photos", newer, drawn.viewerPhotosFor(kept, newer, newer))
        assertNull("gone: not another photo", drawn.viewerPhotosFor(gone.uri, newer, newer))
        assertSame("while they are put in order", old.items, drawn.viewerPhotosFor(kept, emptyList(), newer))
        assertNull(drawn.viewerPhotosFor(gone.uri, emptyList(), newer))
    }

    @Test fun aSelectionGoesOnOnThePhotosOnScreen() {
        val drawn = PicturesShown(old.items, 1L, 1L)
        val (first, gone, last) = old.items
        fun here(selection: GalleryBatchSelection?, newest: List<MediaRecord>, epoch: Long = 2L, access: Boolean = true) =
            drawn.selectionHere(selection, newest, epoch, access, samePage = true)
        val selection = checkNotNull(GalleryBatchSelection.of(old.items, 1L, setOf(first.uri, gone.uri)))
        assertSame("nothing newer", selection, here(selection, old.items, 1L))
        assertSame("while the newer ones are put in order", selection, here(selection, emptyList()))
        // MainActivity's effect has brought it over to the newer photos.
        val newer = photos(5).filter { it.uri != gone.uri }
        val moved = selection.rebasedOnto(newer, 2L)
        assertEquals("the photo that is gone is not selected", setOf(first.uri), moved.uris)
        assertEquals(setOf(first.uri), here(moved, newer)?.uris)
        // The next tap, also on the photo that is only still drawn.
        val tapped = checkNotNull(here(moved, newer)).toggledKeepingMode(gone).toggledKeepingMode(last)
        assertEquals(setOf(first.uri, gone.uri, last.uri), here(tapped, newer)?.uris)
        assertFalse("never shared or deleted like this", tapped.isCurrentFor(newer, 2L, true))
        assertNull(resolveBatchSelection(tapped, newer))
        val again = tapped.rebasedOnto(newer, 2L)
        assertTrue(again.isCurrentFor(newer, 2L, true))
        assertEquals("only what is still there", setOf(first.uri, last.uri),
            resolveBatchSelection(again, newer)?.map { it.uri }?.toSet())
        assertNull("no access", here(selection, newer, access = false))
    }

    /** The newer photos are drawn the moment a finger lets go; MainActivity's effect comes a little later. */
    @Test fun aSelectionStaysMarkedOnNewerPhotosUntilItIsBroughtOver() {
        val (first, gone, last) = old.items
        val newer = photos(5).filter { it.uri != gone.uri }
        val drawn = PicturesShown(newer, 2L, 2L)
        val selection = checkNotNull(GalleryBatchSelection.of(old.items, 1L, setOf(first.uri, gone.uri)))
        fun here(selection: GalleryBatchSelection, samePage: Boolean = true, access: Boolean = true) =
            drawn.selectionHere(selection, newer, 2L, access, samePage)
        assertSame(selection, here(selection))
        assertSame("the same library, put in order again", selection,
            PicturesShown(newer, 1L, 1L).selectionHere(selection, newer, 1L, true, samePage = true))
        val tapped = checkNotNull(here(selection)).toggledKeepingMode(last)
        assertFalse("still to be checked", tapped.isCurrentFor(newer, 2L, true))
        assertEquals("the tap counts, the photo that is gone does not", setOf(first.uri, last.uri),
            tapped.rebasedOnto(newer, 2L).uris)
        assertNull("another page's selection", here(selection, samePage = false))
        assertNull("no access", here(selection, access = false))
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

    /** A long drag over photos while more are found: shown as they came, the page was empty for a moment. */
    @Test fun afterALongTouchTheNewerPhotosAreStillLaidOutFirst() = laidOutAfterATouch { }

    @Test fun soTheyAreWhenTheFingerCameWhileTheyWereBeingLaidOut() = laidOutAfterATouch {
        publish(Library(photos(4), 2L))
        assertEquals(listOf(2L), prepared)
        prepared.clear()
    }

    private fun laidOutAfterATouch(before: () -> Unit) {
        open()
        before()
        busy = true
        compose.waitForIdle()
        for (epoch in 3L..14L) {
            publish(Library(photos(3 + epoch.toInt()), epoch))
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        }
        busy = false
        compose.waitForIdle()
        assertEquals("laid out where the finger left the page", listOf(14L), prepared)
        assertSame("and not shown before that", old.items, shown.items)
        laidOut.complete(Unit)
        compose.waitForIdle()
        assertSame(library.items, shown.items)
    }

    /** Whatever keeps a screen busy: a library that changed may not stay hidden behind it. */
    @Test fun aPageThatNeverRestsShowsTheNewerPhotosInTheEnd() {
        keeper = PicturesKeeper(restMaxMs = 400L)
        open()
        busy = true
        val newer = Library(photos(4), 2L)
        publish(newer)
        assertSame("not at once", old.items, shown.items)
        compose.waitUntil("the newer photos, with the screen still busy", 20_000L) { shown.items === newer.items }
        assertEquals("shown as they are", emptyList<Long>(), prepared)
        assertTrue("and the log says why", ShadowLog.getLogsForTag("ATLAS_HOLD").any {
            it.msg.endsWith("never at rest: 1 of 1 screens busy, selection ready true") })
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
