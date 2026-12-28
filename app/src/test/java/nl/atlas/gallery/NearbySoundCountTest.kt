package nl.atlas.gallery

import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featureplaces.PhotoLocationRead
import nl.atlas.gallery.featureplaces.SameSpotCoordinate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbySoundCountTest {
    private val here = SameSpotCoordinate.of(0.0, 1.0)!!
    private val audible = SoundVideo(true, here)

    private fun item(id: Int, time: Long, video: Boolean = false, path: String = "Camera/") =
        MediaRecord(id.toLong(), "content://private/$id", "private.jpg", path, 1L, time, video)

    @Test fun inclusiveWindowCountsPhotosOnceAndOpensOnlyCandidates() {
        val opened = mutableListOf<Long>()
        val rows = listOf(item(1, 700_000), item(2, 1_300_000), item(3, 699_999),
            item(4, 1_300_001), item(5, 1_000_000, true), item(6, 1_000_000, true),
            item(7, 1_600_002, true))
        val result = countNearbySound(rows, emptySet(), true,
            { PhotoLocationRead.Located(here) }, { opened.add(it.id); audible })
        assertEquals(listOf(5L, 6L), opened)
        assertEquals(4, result.photos)
        assertEquals(2, result.nearby)
        assertEquals(2, result.byTime)
        assertEquals(0, result.unknown)
    }

    @Test fun hundredMetresAndJustBeyond() {
        val rows = listOf(item(1, 1000), item(2, 1000), item(3, 1000, true))
        val result = countNearbySound(rows, emptySet(), true, {
            val metres = if (it.id == 1L) 100.0 else 100.01
            PhotoLocationRead.Located(SameSpotCoordinate.of(Math.toDegrees(metres / 6_371_008.8), 1.0)!!)
        }, { audible })
        assertEquals(1, result.nearby)
        assertEquals(2, result.byTime)
        assertEquals(0, result.unknown)
    }

    @Test fun hiddenAlbumsAndSilentVideo() {
        val rows = listOf(item(1, 1000), item(2, 1000, true, "Hidden/"),
            item(3, 900_000, path = "Hidden/"), item(4, 900_000, true), item(5, 1000, true))
        val result = countNearbySound(rows, setOf(AlbumBucketKey("external", "Hidden/")), true,
            { error("silent") }, { assertEquals(5L, it.id); SoundVideo(false, null) })
        assertEquals(1, result.photos)
        assertEquals(1, result.candidates)
        assertEquals(0, result.byTime)
        assertEquals(0, result.unknown)
    }

    @Test fun missingPlacesAndUnreadableVideoStayUnknownUnlessAnotherVideoMatches() {
        val rows = (1..4).flatMap {
            listOf(item(it, it * 900_000L), item(it + 10, it * 900_000L, true))
        } + item(15, 3_600_000, true)
        val result = countNearbySound(rows, emptySet(), true,
            { if (it.id == 1L) PhotoLocationRead.NoLocation else PhotoLocationRead.Located(here) },
            { when (it.id) {
                12L -> SoundVideo(true, null)
                13L, 14L -> null
                else -> audible
            } })
        assertEquals(1, result.nearby)
        assertEquals(3, result.byTime)
        assertEquals(3, result.unknown)
        assertEquals(1, result.timeUnknown)
        assertEquals(1, result.photosWithoutPlace)
        assertEquals(1, result.videosWithoutPlace)
        assertEquals(2, result.unreadable)
        val line = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(nearbySound = result))
            .lineSequence().single { it.startsWith("Nearby sound") }
        assertTrue(line.contains("1/4") && line.contains("time_only=3") && !line.contains("private"))
    }

    @Test fun noLocationPermissionStillCountsAudioByTime() {
        val result = countNearbySound(listOf(item(1, 1), item(2, 1, true)), emptySet(), false,
            { error("no permission") }, { SoundVideo(true, null) })
        assertEquals(1, result.byTime)
        assertEquals(1, result.unknown)
        assertEquals(0, result.videosWithoutPlace)
        assertTrue(result.noPermission)
    }

    @Test fun deadlineLeavesUnexaminedWindowsUnknown() {
        var now = 0L
        val rows = listOf(item(1, 1), item(2, 1, true), item(3, 900_000), item(4, 900_000, true))
        val result = countNearbySound(rows, emptySet(), true,
            { now = 20_000L; PhotoLocationRead.Located(here) }, { audible }, { now })
        assertEquals(1, result.read)
        assertEquals(2, result.candidates)
        assertEquals(1, result.unknown)
        assertEquals(1, result.timeUnknown)
        assertTrue(result.timedOut)
    }

    @Test fun videoCoordinatesAcceptSignedDegreesAndRejectRedactedOrInvalidLocations() {
        assertEquals(SameSpotCoordinate.of(-32.5, 5.2), videoPlace("-32.500+005.200+10.0/"))
        assertEquals(SameSpotCoordinate.of(52.4, -123.5), videoPlace("+52.4-123.5/"))
        assertEquals(null, videoPlace("+00.000+000.000/"))
        assertEquals(null, videoPlace("+91.000+005.000/"))
        assertEquals(null, videoPlace("unavailable"))
    }

    @Test fun deadlineDuringOverlappingWindowsKeepsKnownTimeMatches() {
        var now = 0L
        val rows = listOf(item(1, 1), item(2, 2), item(3, 1, true), item(4, 2, true))
        val result = countNearbySound(rows, emptySet(), true,
            { error("deadline") }, { now = 20_000L; audible }, { now })
        assertEquals(1, result.read)
        assertEquals(2, result.byTime)
        assertEquals(0, result.timeUnknown)
        assertEquals(2, result.unknown)
        assertTrue(result.timedOut)
    }

    @Test fun largeLibrary() {
        val rows = List(265_000) { item(it, (it + 1) * 600_001L) } +
            List(7_000) { item(it + 265_000, (it + 1) * 600_001L, true) }
        val start = System.nanoTime()
        val result = countNearbySound(rows, emptySet(), true,
            { PhotoLocationRead.Located(here) }, { audible })
        println("265000 photos, 7000 videos in ${(System.nanoTime() - start) / 1_000_000} ms")
        assertEquals(7_000, result.nearby)
        assertEquals(7_000, result.read)
    }
}
