package nl.atlas.gallery.featurestories

import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

/** TRIP-ROUTE (#1786): stop clustering and path order on synthetic GPS trips. */
class TripRouteTest {
    private val zone = ZoneId.of("Atlantic/Reykjavik")
    private var next = 0

    private fun at(date: LocalDate, hour: Int, lat: Double?, lon: Double?, favorite: Boolean = false,
        video: Boolean = false, minute: Int = 0, id: Int = ++next) = StoryMedia(
        "content://atlas/images/$id", date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli(),
        isVideo = video, isFavorite = favorite, latitude = lat, longitude = lon)

    private val d1 = LocalDate.of(2025, 3, 7)

    @Test fun invalidCoordinatesAreUnknownNotNullIsland() {
        assertNull(TripCoordinate.of(0.0, 0.0))
        assertNull(TripCoordinate.of(Double.NaN, 4.0))
        assertNull(TripCoordinate.of(91.0, 4.0))
        assertNull(TripCoordinate.of(52.0, 181.0))
        assertNull(TripCoordinate.of(null, 4.0))
        assertNotNull(TripCoordinate.of(64.1, -21.9))
    }

    @Test fun daysFollowLocalCalendarAndAreNumberedInOrder() {
        // 23:30 local on day 1 and 00:30 local on day 2 land on different days, given in reverse.
        val late = at(d1, 23, 64.14, -21.94, minute = 30)
        val early = at(d1.plusDays(1), 0, 64.0, -22.5, minute = 30)
        val route = buildTripRoute(listOf(early, late), zone)!!
        assertEquals(listOf(d1, d1.plusDays(1)), route.days.map { it.date })
        assertEquals(listOf(1, 2), route.days.map { it.number })
    }

    @Test fun pathFollowsDayOrderNotInputOrder() {
        val reykjavik = (0..2).map { at(d1, 10 + it, 64.14, -21.94) }
        val vik = (0..2).map { at(d1.plusDays(2), 10 + it, 63.42, -19.01) }
        val gullfoss = (0..2).map { at(d1.plusDays(1), 10 + it, 64.33, -20.12) }
        val route = buildTripRoute((vik + reykjavik + gullfoss).shuffled(java.util.Random(4)), zone)!!
        assertEquals(listOf(-21.94, -20.12, -19.01), route.stops.map { it.stop!!.longitude })
        assertTrue(route.hasRoute)
        assertEquals(3, route.distinctStopCount)
    }

    @Test fun stopIsTheMedoidSoOneStrayPointDoesNotMoveIt() {
        val day = listOf(at(d1, 9, 64.140, -21.940), at(d1, 10, 64.141, -21.941),
            at(d1, 11, 64.142, -21.939), at(d1, 12, 63.4, -19.0))
        val stop = buildTripRoute(day, zone)!!.days.single().stop!!
        assertTrue(tripDistanceMeters(stop, TripCoordinate.of(64.141, -21.940)!!) < 200)
    }

    @Test fun duplicateUrisAndUnknownTimesAreDropped() {
        val a = at(d1, 10, 64.14, -21.94, id = 1)
        val dup = a.copy(takenAtMillis = a.takenAtMillis + 3_600_000)
        val noTime = StoryMedia("content://atlas/images/99", 0L)
        val route = buildTripRoute(listOf(a, dup, noTime), zone)!!
        assertEquals(1, route.days.single().media.size)
        assertNull(buildTripRoute(listOf(noTime), zone))
    }

    @Test fun sameTimeTiesBreakOnUriSoOrderIsStable() {
        val x = at(d1, 10, 64.14, -21.94, id = 7)
        val y = at(d1, 10, 64.14, -21.94, id = 3)
        val one = buildTripRoute(listOf(x, y), zone)!!.days.single().media
        val two = buildTripRoute(listOf(y, x), zone)!!.days.single().media
        assertEquals(one, two)
        assertEquals("content://atlas/images/3", one.first().uri)
    }

    @Test fun stopsWithinOneKilometreCountAsOnePlace() {
        val route = buildTripRoute(listOf(at(d1, 10, 64.140, -21.940),
            at(d1.plusDays(1), 10, 64.144, -21.944)), zone)!!
        assertEquals(2, route.stops.size)
        assertEquals(1, route.distinctStopCount)
        assertFalse("one place is the ordinary story, not a route", route.hasRoute)
    }

    @Test fun dayWithoutGpsHasNoStopButStaysInTheTrip() {
        val route = buildTripRoute(listOf(at(d1, 10, 64.14, -21.94),
            at(d1.plusDays(1), 10, null, null), at(d1.plusDays(2), 10, 63.42, -19.01)), zone)!!
        assertEquals(3, route.days.size)
        assertNull(route.days[1].stop)
        assertEquals(2, route.stops.size)
        assertEquals(route.days[1], route.dayOf(route.days[1].media.single().uri))
    }

    @Test fun coverPrefersFavouritePhotoThenMiddlePhoto() {
        val items = (0..4).map { at(d1, 8 + it, 64.14, -21.94, video = it == 2) } +
            at(d1, 20, 64.14, -21.94, favorite = true, video = true)
        val day = buildTripRoute(items, zone)!!.days.single()
        assertFalse(day.cover.isVideo)
        assertEquals(items[3].uri, day.cover.uri) // photos 0,1,3,4: middle is index 2 → items[3]
        val fav = at(d1, 21, 64.14, -21.94, favorite = true)
        assertEquals(fav.uri, buildTripRoute(items + fav, zone)!!.days.single().cover.uri)
    }

    @Test fun playItemsAreAtMostFourPerDayInTimeOrderWithCoverAndFavourites() {
        val day1 = (0 until 30).map { at(d1, 6 + it / 3, 64.14, -21.94, minute = it % 3 * 10, favorite = it == 17) }
        val day2 = (0 until 2).map { at(d1.plusDays(1), 10 + it, 63.42, -19.01) }
        val route = buildTripRoute(day1 + day2, zone)!!
        val play = tripPlayItems(route)
        assertEquals(6, play.size)
        val first = play.take(4)
        assertTrue(first.any { it.isFavorite })
        assertTrue(first.contains(route.days[0].cover))
        assertEquals(first.sortedBy { it.takenAtMillis }, first)
        assertEquals(day2, play.drop(4))
    }

    /** STORY-1 (#2531). */
    @Test fun aBurstPlaysAsOnePhotoAndTheCoverStandsForItsOwn() {
        val burst = (0 until 9).map { at(d1, 10, 64.14, -21.94, minute = it) }
        val later = at(d1, 15, 64.14, -21.94)
        val route = buildTripRoute(burst + later, zone)!!
        assertEquals(burst[5].uri, route.days.single().cover.uri)
        assertEquals(listOf(burst[5], later), tripPlayItems(route))
    }

    @Test fun titlesAndCountLines() {
        val en = Locale.ENGLISH
        assertEquals("7 – 12 March", tripDateTitle(d1, LocalDate.of(2025, 3, 12), en).replace("\u00A0", " "))
        assertEquals("28 February – 3 March", tripDateTitle(LocalDate.of(2025, 2, 28), LocalDate.of(2025, 3, 3), en).replace("\u00A0", " "))
        // Across new year the title keeps to day and month; the years are on the month line.
        val nye = LocalDate.of(2025, 12, 30) to LocalDate.of(2026, 1, 2)
        assertEquals("30 December – 2 January", tripDateTitle(nye.first, nye.second, en).replace("\u00A0", " "))
        assertEquals("December 2025 – January 2026", tripMonthLine(nye.first, nye.second, en).replace("\u00A0", " "))
        val route = buildTripRoute(listOf(at(d1, 10, 64.14, -21.94), at(d1, 11, 64.14, -21.94, video = true),
            at(d1.plusDays(1), 10, 63.42, -19.01)), zone)!!
        assertEquals("2 days · 2 stops · 2 photos · 1 video", tripMetaLine(route))
        assertTrue(tripDayLine(route.days[0], en).startsWith("Day 1 · "))
        assertEquals("1 day", plural(1, "day"))
    }
}
