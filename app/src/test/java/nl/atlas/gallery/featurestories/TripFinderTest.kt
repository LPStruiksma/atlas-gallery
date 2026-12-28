package nl.atlas.gallery.featurestories

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

/** TRIP-ROUTE (#1786): the interim trip finder on synthetic GPS libraries. */
class TripFinderTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private var next = 0
    private val home = 52.37 to 4.90
    private val utrecht = 52.09 to 5.12      // ~35 km: a commute, not a trip
    private val reykjavik = 64.14 to -21.94
    private val vik = 63.42 to -19.01

    private fun day(date: LocalDate, where: Pair<Double, Double>?, n: Int = 3) = (0 until n).map {
        StoryMedia("content://atlas/images/${++next}", date.atTime(10 + it, 0).atZone(zone).toInstant().toEpochMilli(),
            latitude = where?.first, longitude = where?.second)
    }
    private val start = LocalDate.of(2025, 3, 1)
    private fun homeDays(from: LocalDate, count: Int) = (0 until count).flatMap { day(from.plusDays(it.toLong()), home) }
    private fun dates(trip: List<StoryMedia>) = trip.map {
        java.time.Instant.ofEpochMilli(it.takenAtMillis).atZone(zone).toLocalDate() }.distinct()

    @Test fun findsAnAwayRunBetweenHomeDays() {
        val trip = (6L..9L).flatMap { day(start.plusDays(it), if (it % 2 == 0L) reykjavik else vik) }
        val media = homeDays(start, 6) + trip + homeDays(start.plusDays(10), 5)
        val found = TripFinder.find(media, zone).single()
        assertEquals((6L..9L).map { start.plusDays(it) }, dates(found))
    }

    @Test fun noHomeMeansNoTrips() {
        val media = (0L..3L).flatMap { day(start.plusDays(it), reykjavik) }
        assertTrue(TripFinder.find(media, zone).isEmpty())
    }

    @Test fun commuteDistanceIsNotATrip() {
        val media = homeDays(start, 6) + (6L..8L).flatMap { day(start.plusDays(it), utrecht) } + homeDays(start.plusDays(9), 3)
        assertTrue(TripFinder.find(media, zone).isEmpty())
    }

    @Test fun oneAwayDayIsNotATrip() {
        val media = homeDays(start, 6) + day(start.plusDays(6), reykjavik) + homeDays(start.plusDays(7), 3)
        assertTrue(TripFinder.find(media, zone).isEmpty())
    }

    @Test fun unlocatedDaysInsideARunStayInTheTrip() {
        val media = homeDays(start, 6) + day(start.plusDays(6), reykjavik) + day(start.plusDays(7), null) +
            day(start.plusDays(8), null) + day(start.plusDays(9), null) + day(start.plusDays(10), vik) +
            homeDays(start.plusDays(11), 3)
        assertEquals((6L..10L).map { start.plusDays(it) }, dates(TripFinder.find(media, zone).single()))
    }

    @Test fun unlocatedDaysAfterTheLastAwayDayAreNotAdded() {
        val media = homeDays(start, 6) + day(start.plusDays(6), reykjavik) + day(start.plusDays(7), vik) +
            day(start.plusDays(8), null) + homeDays(start.plusDays(9), 3)
        assertEquals(listOf(start.plusDays(6), start.plusDays(7)), dates(TripFinder.find(media, zone).single()))
    }

    @Test fun aLongEmptyGapSplitsTwoTrips() {
        val media = homeDays(start, 6) + day(start.plusDays(6), reykjavik) + day(start.plusDays(7), vik) +
            day(start.plusDays(20), reykjavik) + day(start.plusDays(21), vik)
        val found = TripFinder.find(media, zone)
        assertEquals(2, found.size)
        assertEquals(start.plusDays(20), dates(found[0]).first()) // newest first
    }

    @Test fun tooFewItemsIsNotATrip() {
        val media = homeDays(start, 6) + day(start.plusDays(6), reykjavik, 1) + day(start.plusDays(7), vik, 1)
        assertTrue(TripFinder.find(media, zone).isEmpty())
    }

    @Test fun homeTieGoesToTheSmallerCellSoTheAnswerIsStable() {
        val a = (0 until 5).map { TripCoordinate.of(52.37, 4.90)!! }
        val b = (0 until 5).map { TripCoordinate.of(64.14, -21.94)!! }
        assertEquals(TripFinder.homeOf(a + b), TripFinder.homeOf(b + a))
        assertNull(TripFinder.homeOf(a.take(4)))
    }
}
