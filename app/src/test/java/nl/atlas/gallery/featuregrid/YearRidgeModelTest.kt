package nl.atlas.gallery.featuregrid

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.system.measureTimeMillis
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YearRidgeModelTest {
    private val utc = ZoneId.of("UTC")

    @Test fun emptyInputHasNoWeeksOrPeaks() {
        val ridge = YearRidgeModel.build(longArrayOf(), 2024, utc, emptyMap())
        assertEquals(2024, ridge.year)
        assertArrayEquals(IntArray(53), ridge.weeks)
        assertTrue(ridge.peaks.isEmpty())
    }

    @Test fun oneBusyWeekDoesNotDistortTheNonZeroMedian() {
        val input = times(2024, 3, 6, count = 5)
        val copy = input.copyOf()
        val ridge = YearRidgeModel.build(input, 2024, utc, emptyMap())
        assertEquals(5, ridge.weeks[9])
        assertTrue(ridge.peaks.isEmpty())
        assertArrayEquals(copy, input)
    }

    @Test fun findsTwoPeaksHighestFirst() {
        val input = times(2024, 1, 8, 1) + times(2024, 2, 5, 7) +
            times(2024, 4, 1, 1) + times(2024, 6, 3, 5) + times(2024, 8, 5, 1)
        val ridge = YearRidgeModel.build(input, 2024, utc, emptyMap())
        assertEquals(listOf(6 to 7, 23 to 5), ridge.peaks.map { it.week to it.count })
    }

    @Test fun plateauIsNotALocalMaximum() {
        val input = times(2024, 1, 8, 1) + times(2024, 2, 5, 4) +
            times(2024, 2, 12, 4) + times(2024, 4, 1, 1)
        assertTrue(YearRidgeModel.build(input, 2024, utc, emptyMap()).peaks.isEmpty())
    }

    @Test fun calendarYearFilteringUsesTheRequestedZone() {
        val instant = LocalDateTime.of(2024, 1, 1, 0, 30).atZone(utc).toInstant().toEpochMilli()
        assertEquals(1, YearRidgeModel.build(longArrayOf(instant), 2024, utc, emptyMap()).weeks.sum())
        assertEquals(0, YearRidgeModel.build(longArrayOf(instant), 2024, ZoneId.of("America/Los_Angeles"), emptyMap()).weeks.sum())
        assertEquals(1, YearRidgeModel.build(longArrayOf(instant), 2023, ZoneId.of("America/Los_Angeles"), emptyMap()).weeks.sum())
    }

    @Test fun supportsIsoWeek53() {
        val ridge = YearRidgeModel.build(times(2020, 12, 31, 1), 2020, utc, emptyMap())
        assertEquals(1, ridge.weeks[52])
        val withoutWeek53 = YearRidgeModel.build(times(2021, 1, 1, 1), 2021, utc, emptyMap())
        assertEquals(1, withoutWeek53.weeks[0])
        assertEquals(0, withoutWeek53.weeks[52])
    }

    @Test fun firstDaysOfJanuaryNeverShareAWeekWithTheEndOfDecember() {
        // 1 and 2 January 2022 are in ISO week 52 of 2021, 31 December 2022 in week 52 of 2022.
        val ridge = YearRidgeModel.build(times(2022, 1, 1, 3) + times(2022, 12, 31, 4), 2022, utc, emptyMap())
        assertEquals(3, ridge.weeks[0])
        assertEquals(4, ridge.weeks[51])
        assertEquals(0, ridge.weeks[52])
    }

    @Test fun lastDaysOfDecemberInWeekOneOfTheNextYearStayInDecember() {
        // 30 December 2024 is in ISO week 1 of 2025.
        val ridge = YearRidgeModel.build(times(2024, 1, 2, 3) + times(2024, 12, 30, 4), 2024, utc, emptyMap())
        assertEquals(3, ridge.weeks[0])
        assertEquals(4, ridge.weeks[51])
    }

    @Test fun everyDayOfFortyYearsLandsNearItsOwnPlaceInTheYear() {
        for (year in 1995..2035) {
            var day = java.time.LocalDate.of(year, 1, 1)
            var previous = 0
            while (day.year == year) {
                val at = day.atTime(12, 0).atZone(utc).toInstant().toEpochMilli()
                val week = YearRidgeModel.build(longArrayOf(at), year, utc, emptyMap()).weeks.indexOf(1)
                assertTrue("$day is in week ${week + 1} after ${previous + 1}", week == previous || week == previous + 1)
                previous = week
                day = day.plusDays(1)
            }
        }
    }

    @Test fun looksUpPeakLabelAndRecordsZeroBasedMonth() {
        val input = times(2024, 1, 8, 1) + times(2024, 4, 1, 1) + times(2024, 7, 1, 4)
        val peak = YearRidgeModel.build(input, 2024, utc, mapOf(27 to "Summer")).peaks.single()
        assertEquals("Summer", peak.label)
        assertEquals(6, peak.monthIndex)
    }

    @Test fun buildsOneHundredFiftyThousandTimestampsInUnderOneSecond() {
        val input = LongArray(150_000) { index ->
            LocalDateTime.of(2024, 1, 1, 12, 0).atZone(utc).toInstant().toEpochMilli() + index * 60_000L
        }
        val elapsed = measureTimeMillis { YearRidgeModel.build(input, 2024, utc, emptyMap()) }
        assertTrue("build took ${elapsed}ms", elapsed < 1_000)
    }

    private fun times(year: Int, month: Int, day: Int, count: Int): LongArray {
        val start = LocalDateTime.of(year, month, day, 12, 0).atZone(utc).toInstant().toEpochMilli()
        return LongArray(count) { start + it * 1_000L }
    }

}
