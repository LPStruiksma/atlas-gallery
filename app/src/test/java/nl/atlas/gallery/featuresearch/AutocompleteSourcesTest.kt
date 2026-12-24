package nl.atlas.gallery.featuresearch

import java.util.TimeZone
import java.util.concurrent.CancellationException
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.*
import org.junit.Test

class AutocompleteSourcesTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun rec(id: Long, name: String, folder: String = "Pictures/Trip/", taken: Long = 0L,
                    volume: String = "external") =
        MediaRecord(id, "content://media/external/images/media/$id", name, folder, 1, taken, false,
            volumeName = volume)
    private fun millis(zone: String, y: Int, m: Int, d: Int, h: Int = 12) =
        java.time.ZonedDateTime.of(y, m, d, h, 0, 0, 0, java.time.ZoneId.of(zone)).toInstant().toEpochMilli()

    @Test fun albumsPerVolumeAndFolderBlankLeftOut() {
        val s = autocompleteSources(listOf(
            rec(1, "a.jpg", "DCIM/Camera/"), rec(2, "b.jpg", "DCIM/Camera/"),
            rec(3, "c.jpg", "DCIM/Camera/", volume = "sd1"), rec(4, "d.jpg", ""),
            rec(5, "e.jpg", "  ")), utc)
        assertEquals(listOf(AutocompleteAlbum("external", "DCIM/Camera/", "Camera"),
            AutocompleteAlbum("sd1", "DCIM/Camera/", "Camera")), s.albums)
    }

    @Test fun datesByMonthInZoneAndUnknownCountsNowhere() {
        val edge = millis("UTC", 2019, 12, 31, 23)
        val s = autocompleteSources(listOf(rec(1, "a.jpg", taken = edge),
            rec(2, "b.jpg", taken = millis("UTC", 2020, 1, 15)), rec(3, "c.jpg", taken = 0L),
            rec(4, "d.jpg", taken = -5L)), utc)
        assertEquals(listOf(AutocompleteDate(2020, 1, 1), AutocompleteDate(2019, 12, 1)), s.dates)
        val tokyo = autocompleteSources(listOf(rec(1, "a.jpg", taken = edge)),
            TimeZone.getTimeZone("Asia/Tokyo"))
        assertEquals(listOf(AutocompleteDate(2020, 1, 1)), tokyo.dates)
        val la = autocompleteSources(listOf(rec(1, "a.jpg", taken = edge)),
            TimeZone.getTimeZone("America/Los_Angeles"))
        assertEquals(listOf(AutocompleteDate(2019, 12, 1)), la.dates)
    }

    @Test fun prefixesFromKnownNameShapes() {
        assertEquals("IMG_20190304", autocompleteFilePrefix("IMG_20190304_120301.jpg"))
        assertEquals("PXL_20240101", autocompleteFilePrefix("PXL_20240101_123456789.jpg"))
        assertEquals("Screenshot_2019-03-04-12-03", autocompleteFilePrefix("Screenshot_2019-03-04-12-03-01.png"))
        assertEquals("IMG-20190304", autocompleteFilePrefix("IMG-20190304-WA0001.jpg"))
        assertNull(autocompleteFilePrefix("holiday.jpg"))
        assertNull(autocompleteFilePrefix("holiday_photo.jpg"))
        assertNull(autocompleteFilePrefix("IMG1234.jpg"))
        assertNull(autocompleteFilePrefix("ab_12.jpg"))
        assertNull(autocompleteFilePrefix("20190304.jpg"))
    }

    @Test fun prefixOrderAndCap() {
        val rows = ArrayList<MediaRecord>()
        var id = 1L
        repeat(2) { rows += rec(id++, "zeta_$it.jpg") }
        repeat(2) { rows += rec(id++, "Alpha_$it.jpg") }
        rows += rec(id++, "popular_1.jpg"); rows += rec(id++, "popular_2.jpg"); rows += rec(id++, "popular_3.jpg")
        assertEquals(listOf("popular", "Alpha", "zeta"), autocompleteSources(rows, utc).filePrefixes)
        val many = (1..2_500).map { rec(it.toLong(), "name%04d_1.jpg".format(it)) }
        val p = autocompleteSources(many, utc).filePrefixes
        assertEquals(2_000, p.size)
        assertEquals("name0001", p.first())
        assertEquals("name2000", p.last())
    }

    @Test fun cancellationThrowsAndCheckpointIsFrequent() {
        val rows = (1..2_000).map { rec(it.toLong(), "IMG_2019_$it.jpg") }
        var calls = 0
        autocompleteSources(rows, utc) { calls++ }
        assertTrue(calls >= 2_000 / 512)
        var seen = 0
        try {
            autocompleteSources(rows, utc) { if (++seen == 2) throw CancellationException() }
            fail("expected cancellation")
        } catch (_: CancellationException) {}
        val empty = autocompleteSources(emptyList(), utc)
        assertTrue(empty.albums.isEmpty() && empty.dates.isEmpty() && empty.filePrefixes.isEmpty())
    }

    @Test fun feedsTheIndexForThisPageOnly() {
        val s = autocompleteSources(listOf(
            rec(1, "IMG_20190304_120301.jpg", "DCIM/Camera/", millis("UTC", 2019, 3, 4))), utc)
        val index = AutocompleteCandidateIndex(SearchHistoryScope.ALBUM, albums = s.albums,
            dates = s.dates, filePrefixes = s.filePrefixes)
        assertEquals(listOf("Camera"), index.search("cam").map { it.display })
        assertEquals(listOf("March 2019"), index.search("march").map { it.display })
        assertEquals(listOf("IMG_20190304"), index.search("img").map { it.display })
        assertTrue(index.search("other").isEmpty())
    }

    @Test fun scaleReport() {
        val rows = (1..250_000).map { rec(it.toLong(), "IMG_${it % 3000}_$it.jpg", "DCIM/f${it % 50}/",
            1_500_000_000_000L + it * 100_000L) }
        val t = System.nanoTime()
        val s = autocompleteSources(rows, utc)
        println("autocompleteSources 250000: ${(System.nanoTime() - t) / 1_000_000} ms, prefixes=${s.filePrefixes.size}")
    }
}
