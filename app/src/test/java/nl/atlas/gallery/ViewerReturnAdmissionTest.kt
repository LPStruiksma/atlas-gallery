package nl.atlas.gallery

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import nl.atlas.gallery.perf.threadAllocatedBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerReturnAdmissionTest {
    private val grant = GalleryMediaGrant(images = true, videos = true, selected = false)

    private fun media(id: Long) = MediaRecord(id, "content://media/$id",
        "fiction-$id.jpg", "DCIM/", 123L, 1000L, false)

    @Test fun republishedListRestoresTheEndedOnUriInItsCurrentPosition() {
        val opened = listOf(media(1), media(2), media(3))
        val current = listOf(media(3), media(1), media(2))
        val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos")
        assertEquals(2, resolveViewerReturnIndexOrNull(
            request, current, 0, grant, true, "photos"))
    }

    @Test fun removedPhotoReturnsToNextSurvivingViewerNeighbour() {
        val opened = listOf(media(1), media(2), media(3), media(4))
        val current = listOf(media(4), media(1), media(3))
        val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos")
        // The next photo in the viewer's traversal order survives at current index 2.
        assertEquals(2, resolveViewerReturnIndexOrNull(
            request, current, 0, grant, true, "photos"))
    }

    @Test fun removedPhotoFallsBackToPreviousNeighbourWhenNoLaterItemSurvives() {
        val opened = listOf(media(1), media(2), media(3))
        val current = listOf(media(1))
        val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos")
        assertEquals(0, resolveViewerReturnIndexOrNull(
            request, current, 0, grant, true, "photos"))
    }

    @Test fun changedGrantRouteOrScreenScopeRejectsTheReturn() {
        val opened = listOf(media(1), media(2))
        val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos")
        assertNull(resolveViewerReturnIndexOrNull(
            request, opened, 0, grant.copy(selected = true), true, "photos"))
        assertNull(resolveViewerReturnIndexOrNull(
            request, opened, 1, grant, true, "photos"))
        assertNull(resolveViewerReturnIndexOrNull(
            request, opened, 0, grant, true, "album:DCIM/Camera"))
        assertNull(resolveViewerReturnIndexOrNull(
            request, opened, 0, grant, false, "photos"))
    }

    @Test fun nearestPreviousNeighbourWinsOverMoreDistantNextItem() {
        val opened = listOf(media(1), media(2), media(3), media(4), media(5), media(6))
        val current = listOf(media(6), media(1))
        val request = PendingViewerReturn(opened, opened[2].uri, 0, grant, "photos")
        // Previous id 1 is two steps away; next id 6 is three steps away.
        assertEquals(1, resolveViewerReturnIndexOrNull(
            request, current, 0, grant, true, "photos"))
    }

    @Test fun noSurvivingNeighbourKeepsTheGridAtItsPriorPosition() {
        val opened = listOf(media(1), media(2))
        val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos")
        assertNull(resolveViewerReturnIndexOrNull(
            request, emptyList(), 0, grant, true, "photos"))
    }

    @Test fun largeCatalogueUsesUriLookupWithoutRequiringListIdentity() {
        val opened = (0 until 150_000).map { media(it.toLong()) }
        val current = opened.toList().toMutableList()
        val request = PendingViewerReturn(opened, opened.last().uri, 0, grant, "photos")
        assertEquals(current.lastIndex, resolveViewerReturnIndexOrNull(
            request, current, 0, grant, true, "photos"))
    }

    @Test fun measuredReturnUsesSettledUriNotOpeningTileAndRejectsInvalidBounds() {
        val source = listOf(media(1), media(2))
        val pending = PendingViewerReturn(source, source[1].uri, 0, grant, "photos", 42L)
        val bounds = androidx.compose.ui.geometry.Rect(10f, 20f, 100f, 110f)
        val target = MeasuredViewerReturn(pending)
        target.offer(source[0], 42L, bounds, 1L)
        assertTrue(target.measured == null)
        target.offer(source[1], 41L, bounds, 2L)
        assertTrue(target.measured == null)
        target.offer(source[1], 42L, androidx.compose.ui.geometry.Rect.Zero, 3L)
        assertTrue(target.measured == null)
        target.offer(source[1], 42L, bounds, 4L)
        assertTrue(target.measured?.media?.uri == source[1].uri)
        assertTrue(target.measured?.bounds == bounds)
        // The same place again keeps the same value: a new one would lay the grid out for ever.
        val first = target.measured
        target.offer(source[1], 42L, bounds.copy(), 40L)
        assertTrue(target.measured === first)
        target.offer(source[1], 42L, bounds.translate(0f, 1f), 41L)
        assertEquals(bounds.translate(0f, 1f), target.measured?.bounds)
        assertFalse(viewerReturnMatchesSamePublication(pending, source, 0, grant, false, "photos", 42L))
        assertFalse(viewerReturnMatchesSamePublication(pending, source, 1, grant, true, "photos", 42L))
        target.offer(source[1], 42L, androidx.compose.ui.geometry.Rect.Zero, 5L)
        assertTrue(target.measured == null)
        target.offer(source[1].copy(isVideo = true), 42L, bounds, 6L)
        assertTrue(target.measured == null)
        target.offer(source[1], 42L, bounds, 7L)
        target.clear()
        assertTrue(target.measured == null)
    }

    /** #1174: the tile offers its place after every layout; only a new place is a new measurement. */
    @Test fun theSamePlaceMeasuredLaterIsNotANewMeasurement() {
        val item = media(2)
        val target = MeasuredViewerReturn(PendingViewerReturn(listOf(item), item.uri, 0, grant, "photos", 42L))
        val place = androidx.compose.ui.geometry.Rect(10f, 20f, 100f, 110f)
        target.offer(item, 42L, place, 1L)
        val first = target.measured
        target.offer(item, 42L, place, 2L)
        assertTrue(target.measured === first)
        target.offer(item, 42L, place.translate(0f, 5f), 3L)
        assertEquals(place.translate(0f, 5f), target.measured?.bounds)
        target.clear()
        target.offer(item, 42L, place, 4L)
        assertEquals(place, target.measured?.bounds)
    }

    @Test fun measuredTileReturnNeedsTheSameListAndPublicationButPlainReturnDoesNot() {
        val opened = listOf(media(1), media(2))
        val republished = opened.toList()
        val pending = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos", 42L)
        assertTrue(viewerReturnMatchesSamePublication(pending, opened, 0, grant, true, "photos", 42L))
        assertFalse(viewerReturnMatchesSamePublication(pending, opened, 0, grant, true, "photos", 43L))
        assertFalse(viewerReturnMatchesSamePublication(pending, republished, 0, grant, true, "photos", 42L))
        // A plain return (no epoch) never animates, but still resolves after republication.
        val plain = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos")
        assertFalse(viewerReturnMatchesSamePublication(plain, opened, 0, grant, true, "photos", 42L))
        assertEquals(1, resolveViewerReturnIndexOrNull(plain, republished, 0, grant, true, "photos"))
    }

    // VIEW-R4 (#2310): the library is published again under the open photo.

    private val opened = listOf(media(1), media(2), media(3))
    private val republished = listOf(media(9), media(1), media(2), media(3))

    private fun follows(
        fromGrid: Boolean = true, current: List<MediaRecord> = republished, gridReady: Boolean = true,
        route: Int = 0, at: GalleryMediaGrant = grant, authorized: Boolean = true, scope: String = "photos",
        memory: ViewerReturnMemory = ViewerReturnMemory().apply { opened(opened[1].uri, fromGrid) }
    ) = memory.follows(PendingViewerReturn(opened, opened[1].uri, route, grant, "photos"),
        current, gridReady, route, at, authorized, scope)

    @Test fun thePhotoFollowsTheNewLibraryOnTheSameAccessAndPlace() {
        assertTrue(follows())
        val again = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos", 43L).on(republished)
        assertTrue(viewerReturnMatchesSamePublication(again, republished, 0, grant, true, "photos", 43L))
        assertFalse(viewerReturnMatchesSamePublication(again, opened, 0, grant, true, "photos", 43L))
        assertFalse(viewerReturnMatchesSamePublication(again, republished, 0, grant, true, "photos", 44L))
        assertEquals(2, resolveViewerReturnIndexOrNull(again, republished, 0, grant, true, "photos"))
    }

    @Test fun changedOrLostAccessKeepsThePlainReturn() {
        assertFalse(follows(at = grant.copy(selected = true)))
        assertFalse(follows(at = GalleryMediaGrant(images = false, videos = false, selected = false)))
        assertFalse(follows(authorized = false))
    }

    @Test fun anotherPlaceKeepsThePlainReturn() {
        assertFalse(follows(scope = "album:DCIM/Camera"))
        assertFalse("search results", follows(route = 1))
        assertFalse("a person album", follows(route = 2))
    }

    @Test fun aListThatIsNoGridsKeepsThePlainReturn() {
        assertFalse("a story, faces, similar, Hidden, the Trash", follows(fromGrid = false))
        assertFalse("a viewer brought back by a rotation", follows(memory = ViewerReturnMemory()))
    }

    @Test fun aGridThatDoesNotStandYetKeepsThePlainReturn() {
        assertFalse(follows(gridReady = false))
        assertFalse(follows(current = emptyList()))
    }

    @Test fun aHiddenOrDeletedPhotoAndAVideoKeepThePlainReturn() {
        fun ends(current: List<MediaRecord>) {
            val memory = ViewerReturnMemory().apply { opened(opened[1].uri, true) }
            val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos", 43L).on(current)
            val preparation = MeasuredViewerReturn(request)
            val index = resolveViewerReturnIndexOrNull(request, current, 0, grant, true, "photos")
            assertTrue(memory.lacksTile(request, current, index, preparation))
            assertTrue(preparation.lacksTile)
            assertFalse("not asked for again on this list", follows(memory = memory, current = current))
            assertTrue("a later library may have it again", follows(memory = memory, current = republished.toList()))
        }
        ends(listOf(media(9), media(1), media(3)))
        ends(listOf(media(9)))
        ends(republished.map { if (it.id == 2L) it.copy(isVideo = true) else it })
    }

    @Test fun onlyAnOpenPhotoOnANewLibraryIsAskedForItsTile() {
        val memory = ViewerReturnMemory().apply { opened(opened[1].uri, true) }
        val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos", 43L).on(republished)
        val preparation = MeasuredViewerReturn(request)
        assertFalse("it is there", memory.lacksTile(request, republished, 2, preparation))
        assertFalse("the viewer has closed", memory.lacksTile(request, republished, null, null))
        val first = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos", 42L)
        assertFalse("the library it was opened on", memory.lacksTile(first, opened, null, MeasuredViewerReturn(first)))
        assertFalse(preparation.lacksTile)
    }

    @Test fun aReturnThatDidNotReachTheNewLibraryStillFindsItsPlace() {
        val first = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos", 42L)
        val again = first.on(republished)
        assertTrue("a library waited for the travel", viewerReturnPlaceIsOpen(first, waits = true, travelled = true))
        assertTrue("no tile came in time", viewerReturnPlaceIsOpen(again, waits = false, travelled = false))
        assertFalse(viewerReturnPlaceIsOpen(again, waits = false, travelled = true))
        assertFalse("as before", viewerReturnPlaceIsOpen(first, waits = false, travelled = false))
    }

    private fun library(epoch: Long, at: GalleryMediaGrant = grant) =
        GalleryPublishedInventory(epoch, listOf(media(epoch)), at)

    @Test fun aNewLibraryWaitsForTheFingerAndForTheTravel() = runTest {
        val live = MutableStateFlow(library(1))
        val shown = ShownInventory(live)
        val following = launch { shown.follow() }
        fun publish(next: GalleryPublishedInventory) { live.value = next; testScheduler.runCurrent() }
        publish(library(2))
        assertEquals(2L, shown.value.epoch)
        shown.dragged = true
        publish(library(3))
        assertEquals("the finger holds the photo", 2L, shown.value.epoch)
        assertTrue(shown.behind)
        shown.returning = true
        shown.dragged = false
        assertEquals("the photo travels", 2L, shown.value.epoch)
        publish(library(4))
        shown.returning = false
        assertEquals("the latest, at once", 4L, shown.value.epoch)
        assertFalse(shown.behind)
        shown.dragged = true; shown.returning = true
        publish(library(5))
        shown.release()
        assertEquals(5L, shown.value.epoch)
        following.cancel()
    }

    @Test fun aLibraryUnderAnotherAccessNeverWaits() = runTest {
        val live = MutableStateFlow(library(1))
        val shown = ShownInventory(live)
        val following = launch { shown.follow() }
        testScheduler.runCurrent()
        shown.dragged = true; shown.returning = true
        live.value = library(2, grant.copy(selected = true)); testScheduler.runCurrent()
        assertEquals(2L, shown.value.epoch)
        live.value = GalleryPublishedInventory(3L, emptyList()); testScheduler.runCurrent()
        assertEquals("all access gone", 3L, shown.value.epoch)
        following.cancel()
    }

    @Test fun unmeasuredGridReturnExpiresWithoutAnOpeningTileFallback() = runBlocking {
        val candidates = MutableStateFlow<SharedPhotoOrigin?>(null)
        // The same bounded wait as the committed host; no real media or grid required.
        assertNull(awaitMeasuredViewerReturn(candidates, timeoutMillis = 30L))
    }

    @Test fun aMeasuredTargetBeforeDeadlineIsReturnedUnchanged() = runBlocking {
        val target = SharedPhotoOrigin(media(2), 42L,
            androidx.compose.ui.geometry.Rect(10f, 20f, 100f, 110f), 1L)
        val candidates = MutableStateFlow<SharedPhotoOrigin?>(null)
        var actual: SharedPhotoOrigin? = null
        val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
            actual = awaitMeasuredViewerReturn(candidates)
        }
        candidates.value = target
        waiter.join()
        assertEquals(target, actual)
    }

    @Test fun cancelledPreparationDoesNotReturnAnOriginToTheOldHost() = runBlocking {
        val candidates = MutableStateFlow<SharedPhotoOrigin?>(null)
        var completed = false
        val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitMeasuredViewerReturn(candidates)
            completed = true
        }
        waiter.cancelAndJoin()
        assertFalse(completed)
    }

    @Test fun visibleItemKeepsScrollOffsetOffscreenItemSeeks() {
        assertTrue(viewerReturnOverlapsViewport(300, 200, 0, 1000))
        assertTrue(viewerReturnOverlapsViewport(900, 200, 0, 1000))
        assertFalse(viewerReturnOverlapsViewport(1000, 200, 0, 1000))
        assertFalse(viewerReturnOverlapsViewport(-300, 200, 0, 1000))
    }

    /** #2241: original proportions show one photo as wide as the screen; a strip of the next one is not "on screen". */
    @Test fun aLargePhotoCountsAsShownFromHalfOfItOrHalfOfTheScreen() {
        assertTrue(viewerReturnShowsPhoto(500, 1000, 0, 1000))
        assertFalse(viewerReturnShowsPhoto(501, 1000, 0, 1000))
        assertTrue(viewerReturnShowsPhoto(-500, 1000, 0, 1000))
        assertFalse(viewerReturnShowsPhoto(-501, 1000, 0, 1000))
        assertFalse(viewerReturnShowsPhoto(999, 1000, 0, 1000))
        assertFalse(viewerReturnShowsPhoto(1200, 300, 0, 1000))
        // Taller than the screen: half of the screen is enough.
        assertTrue(viewerReturnShowsPhoto(500, 4000, 0, 1000))
        assertFalse(viewerReturnShowsPhoto(501, 4000, 0, 1000))
    }

    /** #2301: five seconds of planning used to lose the place; until the photos are shown there is no limit. */
    @Test fun theReturnWaitsForPhotosThatTakeLongToAppear() = runTest {
        val shown = mutableStateOf(false)
        val found = async { awaitReturnGrid(5_000L, { shown.value }) { shown.value } }
        delay(60_000L)
        assertTrue("still waiting", found.isActive)
        change { shown.value = true }
        assertTrue(found.await())
    }

    @Test fun theReturnLeavesAGridThatIsShownButNeverMatches() = runTest {
        val shown = mutableStateOf(false)
        val matches = mutableStateOf(false)
        val found = async { awaitReturnGrid(5_000L, { shown.value }) { matches.value } }
        delay(60_000L)
        change { shown.value = true }
        delay(4_900L)
        assertTrue("five seconds from the moment the photos are shown", found.isActive)
        delay(200L)
        change { matches.value = true }
        assertFalse(found.await())
    }

    /** A layout switch: the count fits before the new plan is reported as shown. */
    @Test fun theReturnGoesOnAsSoonAsTheGridMatches() = runTest {
        assertTrue(awaitReturnGrid(5_000L, { false }) { true })
        assertEquals(0L, testScheduler.currentTime)
    }

    private fun change(write: () -> Unit) {
        write()
        Snapshot.sendApplyNotifications()
    }

    /** #2592: what the return did before it stopped building a table of the whole library, said as plainly as possible. */
    @Test fun anyLibraryGivesThePhotoOrItsNearestNeighbour() {
        val random = Random(2592)
        repeat(3_000) {
            val opened = List(1 + random.nextInt(9)) { media(random.nextLong(12)) }
            val current = when (random.nextInt(4)) {
                0 -> opened
                else -> opened.filter { random.nextInt(3) > 0 }.shuffled(random) + List(random.nextInt(3)) { media(20L + it) }
            }
            val at = opened.indices.random(random)
            val first = opened.indexOfFirst { it.uri == opened[at].uri }
            val near = opened.indices.sortedWith(compareBy({ abs(it - first) }, { -it }))
                .firstOrNull { o -> current.any { it.uri == opened[o].uri } }
            assertEquals("$opened at $at in $current",
                near?.let { o -> current.indexOfFirst { it.uri == opened[o].uri } },
                resolveViewerReturnIndexOrNull(PendingViewerReturn(opened, opened[at].uri, 0, grant, "photos"),
                    current, 0, grant, true, "photos"))
        }
    }

    /** #2592: asked after every swipe. An address for every photo was 30 MB a time in a library of 270,000. */
    @Test fun aPhotoThatIsThereIsFoundWithoutAnObjectPerPhoto() {
        val opened = List(150_000) { media(it.toLong()) }
        val republished = opened.toList().toMutableList()
        val person = NativePersonViewerReturn(opened.last().uri, opened)
        fun look(current: List<MediaRecord>) {
            val request = PendingViewerReturn(opened, opened.last().uri, 0, grant, "photos")
            assertEquals(opened.lastIndex, resolveViewerReturnIndexOrNull(request, current, 0, grant, true, "photos"))
            assertEquals(opened.lastIndex, nativePersonReturnIndex(person, current))
        }
        look(republished)
        val before = threadAllocatedBytes() ?: return
        look(opened)
        look(republished)
        val used = threadAllocatedBytes()!! - before
        assertTrue("$used bytes", used < 100_000)
    }
}
