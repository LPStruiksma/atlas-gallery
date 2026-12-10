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
}
