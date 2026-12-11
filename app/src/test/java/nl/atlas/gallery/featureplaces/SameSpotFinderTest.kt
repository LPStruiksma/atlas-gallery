package nl.atlas.gallery.featureplaces

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SAME-SPOT (#1774): the offline finder on synthetic GPS points only. */
class SameSpotFinderTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val oia = SameSpotCoordinate.of(36.4618, 25.3753)!!
    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()
    /** A point [meters] north of [from]. */
    private fun north(from: SameSpotCoordinate, meters: Double) =
        SameSpotCoordinate.of(from.latitude + meters / 111_195.0, from.longitude)!!
    private fun c(id: Long, taken: Long, where: SameSpotCoordinate? = oia,
                  identity: String? = null, similarity: Float? = null) =
        SameSpotCandidate(id, taken, where, identity, similarity)
    private val now = at(2026, 12, 5, 18, 42)

    private fun find(candidates: List<SameSpotCandidate>, here: SameSpotCoordinate? = oia,
                     taken: Long = now, identity: String? = null) =
        SameSpotFinder.find(1L, taken, here, candidates, zone, identity)

    @Test fun threeEarlierVisitsComeBackOldestFirst() {
        val result = find(listOf(
            c(4, at(2024, 9, 29)), c(2, at(2019, 8, 14)), c(3, at(2022, 5, 3))))
        assertNotNull(result)
        assertEquals(listOf(2L, 3L, 4L), result!!.all.map { it.id })
        assertEquals(listOf(2L, 3L, 4L), result.shown.map { it.id })
        assertEquals(LocalDate.of(2019, 8, 14), result.all.first().day)
        assertEquals(3, result.count)
    }

    @Test fun twoVisits() {
        val result = find(listOf(c(2, at(2021, 7, 17)), c(3, at(2023, 6, 2))))!!
        assertEquals(listOf(2L, 3L), result.shown.map { it.id })
    }

    @Test fun noMatchGivesNull() {
        assertNull(find(emptyList()))
        assertNull("far away", find(listOf(c(2, at(2020, 1, 1), north(oia, 5_000.0)))))
    }

    @Test fun currentPhotoWithoutGpsOrDateNeverMatches() {
        assertNull(find(listOf(c(2, at(2020, 1, 1))), here = null))
        assertNull(find(listOf(c(2, at(2020, 1, 1))), taken = 0L))
    }

    @Test fun missingRedactedAndMalformedPositionsAreNoPlace() {
        assertNull("0,0 is a placeholder (redacted or no fix)", SameSpotCoordinate.of(0.0, 0.0))
        assertNull(SameSpotCoordinate.of(null, 25.0))
        assertNull(SameSpotCoordinate.of(36.0, null))
        assertNull(SameSpotCoordinate.of(Double.NaN, 25.0))
        assertNull(SameSpotCoordinate.of(36.0, Double.POSITIVE_INFINITY))
        assertNull(SameSpotCoordinate.of(91.0, 25.0))
        assertNull(SameSpotCoordinate.of(36.0, -181.0))
        assertNotNull("the equator alone is a real place", SameSpotCoordinate.of(0.0, 25.0))
        assertNull("candidates without a position are skipped",
            find(listOf(c(2, at(2020, 1, 1), where = null))))
    }

    @Test fun thresholdBoundaryIsInclusive() {
        assertNotNull(find(listOf(c(2, at(2020, 1, 1), north(oia, 149.0)))))
        assertNotNull(find(listOf(c(2, at(2020, 1, 1), north(oia, 149.99)))))
        assertNull(find(listOf(c(2, at(2020, 1, 1), north(oia, 151.0)))))
        val d = SameSpotFinder.distanceMeters(oia, north(oia, 150.0))
        assertEquals(150.0, d, 0.5)
    }

    @Test fun sameDayIsTheSameVisitAndLaterDaysAreNotBefore() {
        assertNull("earlier the same day", find(listOf(c(2, at(2026, 12, 5, 9)))))
        assertNull("just after midnight is still the same local day",
            find(listOf(c(2, at(2026, 12, 5, 0, 5)))))
        assertNull("a later day is not 'before'", find(listOf(c(2, at(2027, 1, 3)))))
        val result = find(listOf(c(2, at(2026, 12, 4, 23, 55)), c(3, at(2026, 12, 5, 8))))!!
        assertEquals("the day before counts", listOf(2L), result.all.map { it.id })
    }

    @Test fun oneStandInPerDayPicksSimilarThenClosestThenEarliest() {
        val day = at(2022, 5, 3, 10)
        val closest = find(listOf(
            c(2, day, north(oia, 120.0)), c(3, day + 60_000, north(oia, 10.0)),
            c(4, day + 120_000, north(oia, 80.0))))!!
        assertEquals(listOf(3L), closest.all.map { it.id })
        val similar = find(listOf(
            c(2, day, north(oia, 10.0)), c(3, day + 60_000, north(oia, 120.0), similarity = 0.91f),
            c(4, day + 120_000, north(oia, 80.0), similarity = 0.40f)))!!
        assertEquals("visual similarity only chooses within a day", listOf(3L), similar.all.map { it.id })
        val tie = find(listOf(c(5, day + 60_000), c(6, day)))!!
        assertEquals(listOf(6L), tie.all.map { it.id })
    }

    @Test fun lookAloneNeverMakesAMatch() {
        assertNull(find(listOf(c(2, at(2020, 1, 1), north(oia, 900.0), similarity = 0.99f))))
        assertNull(find(listOf(c(2, at(2020, 1, 1), where = null, similarity = 0.99f))))
    }

    @Test fun duplicatesOfOneFileCountOnce() {
        val taken = at(2019, 8, 14)
        val result = find(listOf(c(2, taken, identity = "IMG_1.jpg|10|$taken"),
            c(3, taken, identity = "IMG_1.jpg|10|$taken"), c(4, at(2022, 5, 3))))!!
        assertEquals(listOf(2L, 4L), result.all.map { it.id })
        assertNull("a copy of the current photo is not a visit",
            find(listOf(c(2, at(2020, 1, 1), identity = "me")), identity = "me"))
        assertNull("the current photo itself", SameSpotFinder.find(1L, now, oia,
            listOf(c(1, at(2020, 1, 1))), zone))
    }

    @Test fun moreThanThreeDaysShowEarliestMiddleAndLatestWithTheRealCount() {
        val result = find((2L..6L).map { c(it, at(2014 + it.toInt() * 2, 6, 1)) })!!
        assertEquals(5, result.count)
        assertEquals(listOf(2L, 4L, 6L), result.shown.map { it.id })
        val four = find((2L..5L).map { c(it, at(2014 + it.toInt() * 2, 6, 1)) })!!
        assertEquals(listOf(2L, 4L, 5L), four.shown.map { it.id })
    }

    @Test fun yearsAreLocalCalendarDays() {
        // 23:30 on 31 December in Amsterdam is already 1 January in Tokyo.
        val newYearsEve = at(2021, 12, 31, 23, 30)
        val result = SameSpotFinder.find(1L, now, oia, listOf(c(2, newYearsEve)), zone)!!
        assertEquals(LocalDate.of(2021, 12, 31), result.all.single().day)
        val tokyo = SameSpotFinder.find(1L, now, oia, listOf(c(2, newYearsEve)), ZoneId.of("Asia/Tokyo"))!!
        assertEquals(LocalDate.of(2022, 1, 1), tokyo.all.single().day)
    }

    @Test fun antimeridianAndPolesStayFinite() {
        val east = SameSpotCoordinate.of(-16.5, 179.9995)!!
        val west = SameSpotCoordinate.of(-16.5, -179.9995)!!
        assertTrue(SameSpotFinder.distanceMeters(east, west) < 150.0)
        val pole = SameSpotCoordinate.of(90.0, 10.0)!!
        assertTrue(SameSpotFinder.distanceMeters(pole, SameSpotCoordinate.of(90.0, -170.0)!!) < 1.0)
    }

    @Test fun checkpointRunsSoALongScanCanBeCancelled() {
        var calls = 0
        SameSpotFinder.find(1L, now, oia, (2L..2_000L).map { c(it, at(2020, 1, 1)) }, zone) { calls++ }
        assertTrue(calls >= 4)
    }
}
