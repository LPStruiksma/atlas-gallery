package nl.atlas.gallery

import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** DETAILS-TAPS rev 2 (#1653) / DETAILS-PEOPLE (#1802): the Details layer stack. */
class DetailsLayersTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0) =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()
    private fun record(id: Long, taken: Long) = MediaRecord(
        id = id, uri = "content://media/external/images/media/$id", name = "IMG_$id.jpg",
        relativePath = "DCIM/Camera/", sizeBytes = 1L, takenAtMillis = taken, isVideo = false)

    private val folder = DetailsLayer.Folder(AlbumRoute("DCIM/Camera/", AlbumMediaFilter.ALL))
    private val ada = NativePersonAlbumRequest(PersonKey("native-ada"), "Ada")

    @Test fun backPopsOneLayerAtATimeAndEndsOnThePhoto() {
        val photo = DetailsLayer.Photo(listOf(record(1, 1L)), "content://media/external/images/media/1")
        var stack = emptyList<DetailsLayer>()
            .pushDetailsLayer(folder)
            .pushDetailsLayer(photo)
            .pushDetailsLayer(DetailsLayer.Person(ada))
        assertEquals(3, stack.size)
        stack = stack.popDetailsLayer()
        assertEquals(photo, stack.last())
        stack = stack.popDetailsLayer().popDetailsLayer()
        assertTrue("empty stack = back on the original photo", stack.isEmpty())
        assertTrue(stack.popDetailsLayer().isEmpty())
    }

    @Test fun aDoubleTapOnTheSamePlaceOpensItOnce() {
        val once = listOf<DetailsLayer>(folder)
        assertEquals(once, once.pushDetailsLayer(folder))
        val person = listOf<DetailsLayer>(DetailsLayer.Person(ada))
        // A new NativePersonAlbumRequest has a new opening, but it is the same person.
        assertEquals(person, person.pushDetailsLayer(
            DetailsLayer.Person(NativePersonAlbumRequest(PersonKey("native-ada"), "Ada"))))
        // The same folder again further up is a new layer (reached from another photo).
        val deeper = once + DetailsLayer.Day(1L)
        assertEquals(3, deeper.pushDetailsLayer(folder).size)
    }

    @Test fun aRetargetedPersonKeepsItsLayerIdentity() {
        val stack = listOf(folder, DetailsLayer.Person(ada))
        val merged = ada.retargeted(ada.target, "Ada B.")
        val after = stack.retargetTopPerson(merged)
        assertEquals(2, after.size)
        assertEquals("Ada B.", (after.last() as DetailsLayer.Person).request.name)
        assertEquals(stack.last().stableKey, after.last().stableKey)
        assertEquals("no person on top: nothing changes",
            listOf<DetailsLayer>(folder), listOf<DetailsLayer>(folder).retargetTopPerson(merged))
    }

    @Test fun barsAreDarkWhileAViewerIsOnTop() {
        val photo = DetailsLayer.Photo(emptyList(), "u")
        assertFalse(listOf<DetailsLayer>(folder).detailsBarsDark(phoneDark = false))
        assertTrue(listOf(folder, photo).detailsBarsDark(phoneDark = false))
        assertFalse(listOf(folder, photo, DetailsLayer.Person(ada)).detailsBarsDark(phoneDark = false))
        assertTrue(listOf<DetailsLayer>(folder).detailsBarsDark(phoneDark = true))
    }

    @Test fun theDayPageHoldsEveryItemTakenThatLocalDayInGalleryOrder() {
        val late = record(1, at(2025, 12, 6, 23, 59))
        val early = record(2, at(2025, 12, 6, 0, 1))
        val nextDay = record(3, at(2025, 12, 7, 0, 0))
        val noDate = record(4, 0L)
        val sorted = listOf(nextDay, late, early, noDate)
        val day = requireNotNull(detailsCaptureDay(late, zone))
        assertEquals(day, detailsCaptureDay(early, zone))
        assertNull("no capture time: no day to open", detailsCaptureDay(noDate, zone))
        assertEquals(listOf(late, early), mediaOnDay(sorted, day, zone))
        assertEquals(listOf(nextDay), mediaOnDay(sorted, day + 1, zone))
        var checks = 0
        mediaOnDay(sorted, day, zone) { checks++ }
        assertTrue("cancellable", checks >= 1)
    }

    @Test fun theDayTitleIsTheFullLocalDate() {
        val day = java.time.LocalDate.of(2025, 12, 6).toEpochDay()
        assertEquals("Saturday, December 6, 2025", detailsDayTitle(day, Locale.US))
    }

    @Test fun theDayLedeCountsPhotosAndVideosPlainly() {
        fun r(id: Long, video: Boolean) = MediaRecord(id, "content://m/$id", "x", "D/", 1L, 1L, video)
        assertEquals("31 photos and 2 videos",
            detailsDayCountLine(List(31) { r(it.toLong(), false) } + List(2) { r(100L + it, true) }, Locale.US))
        assertEquals("1 photo", detailsDayCountLine(listOf(r(1, false)), Locale.US))
        assertEquals("2 videos", detailsDayCountLine(listOf(r(1, true), r(2, true)), Locale.US))
        val parts = detailsDayParts(java.time.LocalDate.of(2025, 12, 6).toEpochDay(), Locale.US)
        assertEquals(DetailsDayParts("6", "Saturday", "December", "2025"), parts)
    }

    // KEEP-1 (#2181): what keeps an opened Details place open.
    private val full = GalleryMediaGrant(images = true, videos = true, selected = false)
    private val picked = GalleryMediaGrant(images = false, videos = false, selected = true)

    @Test fun aNewPublicationOnTheSameGrantKeepsDetailsPlaces() {
        assertTrue(detailsAccessHolds(full, 7L, full, 7L, showable = true))
        assertTrue(detailsAccessHolds(full, 7L, full, 8L, showable = true))
        assertTrue(detailsAccessHolds(full, 7L, full, 900L, showable = true))
        // Android 14 reports the selected flag beside full access; that is still full access.
        val both = full.copy(selected = true)
        assertTrue(detailsAccessHolds(both, 7L, both, 8L, showable = true))
    }

    @Test fun aChangedOrLostGrantClosesDetailsPlacesWhateverThePublication() {
        val none = GalleryMediaGrant(images = false, videos = false, selected = false)
        for (now in listOf(full.copy(videos = false), full.copy(images = false), picked, none)) {
            assertFalse("$now", detailsAccessHolds(full, 7L, now, 7L, showable = true))
            assertFalse("$now", detailsAccessHolds(full, 7L, now, 8L, showable = true))
        }
        // A wider grant is a changed grant too.
        assertFalse(detailsAccessHolds(full.copy(videos = false), 7L, full, 8L, showable = true))
        assertFalse(detailsAccessHolds(none, 7L, none, 7L, showable = true))
        assertFalse(detailsAccessHolds(full, 7L, full, 8L, showable = false))
        assertFalse(detailsAccessHolds(null, 7L, full, 7L, showable = true))
        assertFalse(detailsAccessHolds(full, -1L, full, 7L, showable = true))
        assertFalse(detailsAccessHolds(full, 7L, full, 6L, showable = true))
    }

    @Test fun aPickedSelectionNeedsTheVeryPublicationBecauseItsFlagsHideAChange() {
        assertTrue(detailsAccessHolds(picked, 7L, picked, 7L, showable = true))
        assertFalse(detailsAccessHolds(picked, 7L, picked, 8L, showable = true))
        val photosAndPicked = full.copy(videos = false, selected = true)
        assertFalse(detailsAccessHolds(photosAndPicked, 7L, photosAndPicked, 8L, showable = true))
    }

    @Test fun onlyPhotosThatLeftTheLibraryLeaveAnOpenPage() {
        val items = (1L..4L).map { record(it, it) }
        val added = listOf(record(9, 9L)) + items.map { it.copy(isFavorite = true) }
        assertTrue("an unrelated change keeps the same list", stillInLibrary(items, added) === items)
        assertEquals(listOf(1L, 3L, 4L), stillInLibrary(items, added.filterNot { it.id == 2L }).map { it.id })
        assertTrue(stillInLibrary(items, emptyList()).isEmpty())
        assertTrue(items.toList().sameOr(items) === items)
        assertEquals(added, added.sameOr(items))
    }

    @Test fun aNestedViewerDropsADeletedNeighbourAndEndsOnlyWhenItsOwnPhotoIsGone() {
        val items = (1L..3L).map { record(it, it) }
        val live = LiveDetailsPhotos(DetailsLayer.Photo(items, items[0].uri), checkFirst = false)
        val opened = live.shown
        assertFalse(live.apply(items))
        assertTrue("nothing is rebuilt for an unrelated change", live.shown === opened)
        live.focusedUri = items[1].uri // swiped to the second photo
        assertFalse(live.apply(items - items[0]))
        assertEquals(items[1].uri, live.shown?.startUri)
        assertEquals(listOf(items[1], items[2]), live.shown?.items)
        assertTrue(live.apply(listOf(items[2])))
        assertNull("the deleted photo is not drawn", live.shown)
    }

    @Test fun aRestoredNestedViewerDrawsNothingBeforeItsFirstCheck() {
        val items = (1L..2L).map { record(it, it) }
        val live = LiveDetailsPhotos(DetailsLayer.Photo(items, items[0].uri), checkFirst = true)
        assertNull(live.shown)
        assertFalse(live.apply(items))
        assertTrue(live.shown?.items === items)
    }
}
