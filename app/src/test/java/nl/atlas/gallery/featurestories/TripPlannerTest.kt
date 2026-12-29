package nl.atlas.gallery.featurestories

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

/** TRIP-ROUTE (#1786): the planner offers found trips as TRIP cards. */
class TripPlannerTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val today = LocalDate.of(2025, 4, 2)
    private val now = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private var next = 0
    private fun day(date: LocalDate, lat: Double?, lon: Double?, n: Int = 3) = (0 until n).map {
        StoryMedia("content://atlas/images/${++next}", date.atTime(10 + it, 0).atZone(zone).toInstant().toEpochMilli(),
            latitude = lat, longitude = lon)
    }
    private val start = LocalDate.of(2025, 3, 1)
    private fun home(from: Long, count: Int) = (0 until count).flatMap { day(start.plusDays(from + it), 52.37, 4.90) }
    private fun plan(items: List<StoryMedia>) = planStories(StoryCatalog("g1", "r1", items), "g1", now, zone)

    @Test fun tripWithTwoPlacesGetsARoute() {
        val items = home(0, 6) + day(start.plusDays(6), 64.14, -21.94) + day(start.plusDays(7), 63.42, -19.01) + home(8, 3)
        val trip = plan(items).cards.single { it.kind == StoryKind.TRIP }
        assertEquals("7 – 8\u00A0March", trip.title)
        assertEquals("2 days · 2 stops · 6 photos", trip.caption)
        assertNotNull(trip.route)
        assertEquals(6, trip.items.size)
    }

    @Test fun tripInOnePlaceIsAnOrdinaryStory() {
        val items = home(0, 6) + day(start.plusDays(6), 64.14, -21.94) + day(start.plusDays(7), 64.141, -21.941) + home(8, 3)
        val trip = plan(items).cards.single { it.kind == StoryKind.TRIP }
        assertNull(trip.route)
        assertEquals(6, trip.items.size)
    }

    @Test fun noGpsMeansNoTripCard() {
        val items = (0L..10L).flatMap { day(start.plusDays(it), null, null) }
        assertTrue(plan(items).cards.none { it.kind == StoryKind.TRIP })
    }
}
