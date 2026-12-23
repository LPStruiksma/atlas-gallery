package nl.atlas.gallery

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
}
