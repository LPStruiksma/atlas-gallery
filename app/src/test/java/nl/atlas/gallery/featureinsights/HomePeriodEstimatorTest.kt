package nl.atlas.gallery.featureinsights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePeriodEstimatorTest {
    private val day = 24L * 60L * 60L * 1000L

    private fun city(name: String, startDay: Int, days: Int, hour: Int = 21) =
        List(days) { EveningSample((startDay + it).toLong() * day, name, hour) }

    @Test fun emptyInputHasNoPeriods() {
        assertEquals(emptyList<HomePeriod>(), HomePeriodEstimator.estimate(emptyList()))
    }

    @Test fun oneCityUnderAYearProducesOnePeriodCoveringAllData() {
        val samples = city("Utrecht", 10, 70) +
            EveningSample(0, "Utrecht", 12) + EveningSample(100 * day, "Utrecht", 12)
        assertEquals(HomePeriod("Utrecht", 0, 100 * day, 70),
            HomePeriodEstimator.estimate(samples).single())
    }

    @Test fun twoMovesAreOldestFirstAndNonOverlapping() {
        val samples = city("Utrecht", 0, 70) + city("Ghent", 400, 70) + city("Paris", 800, 70)
        val periods = HomePeriodEstimator.estimate(samples)
        assertEquals(listOf("Utrecht", "Ghent", "Paris"), periods.map { it.city })
        assertTrue(periods.zipWithNext().all { (a, b) -> a.endMillis < b.startMillis })
    }

    @Test fun movingBackCreatesASecondPeriodForTheCity() {
        val periods = HomePeriodEstimator.estimate(
            city("Utrecht", 0, 70) + city("Ghent", 200, 70) + city("Utrecht", 400, 70))
        assertEquals(listOf("Utrecht", "Ghent", "Utrecht"), periods.map { it.city })
    }

    @Test fun holidayCityDoesNotBecomeAHomePeriod() {
        val samples = city("Utrecht", 0, 70) + city("Rome", 100, 19) + city("Utrecht", 150, 70) +
            EveningSample(500 * day, "Utrecht", 12)
        assertEquals(listOf("Utrecht", "Utrecht"),
            HomePeriodEstimator.estimate(samples).map { it.city })
    }

    @Test fun shortHolidayInsideAHomePeriodDoesNotSplitIt() {
        val samples = city("Utrecht", 0, 70) + city("Rome", 70, 14) + city("Utrecht", 85, 70) +
            EveningSample(500 * day, "Utrecht", 12)
        assertEquals(
            listOf(HomePeriod("Utrecht", 0L, 154 * day, 140)),
            HomePeriodEstimator.estimate(samples)
        )
    }

    @Test fun gapsUnder45DaysDoNotSplitBut45DaysDo() {
        val joined = city("Utrecht", 0, 31) + city("Utrecht", 74, 31) +
            EveningSample(400 * day, "Elsewhere", 12)
        assertEquals(1, HomePeriodEstimator.estimate(joined).size)

        val almostSplit = city("Utrecht", 0, 31) +
            List(31) { EveningSample((75 + it).toLong() * day - 1L, "Utrecht", 21) } +
            EveningSample(400 * day, "Elsewhere", 12)
        assertEquals(1, HomePeriodEstimator.estimate(almostSplit).size)

        val split = city("Utrecht", 0, 31) + city("Utrecht", 75, 31) +
            EveningSample(400 * day, "Elsewhere", 12)
        assertTrue(HomePeriodEstimator.estimate(split).isEmpty())
    }

    @Test fun daytimeOnlyPhotosNeverQualify() {
        assertTrue(HomePeriodEstimator.estimate(city("Utrecht", 0, 400, hour = 12)).isEmpty())
    }

    @Test fun eveningHourBoundariesInclude18Through6AndExcludeDaytimeAndInvalidHours() {
        val includedHours = listOf(18, 19, 20, 21, 22, 23, 0, 1, 2, 3, 4, 5, 6)
        val valid = List(65) { i ->
            EveningSample(i.toLong() * day, "Utrecht", includedHours[i % includedHours.size])
        }
        assertEquals(
            listOf(HomePeriod("Utrecht", 0L, 64 * day, 65)),
            HomePeriodEstimator.estimate(valid)
        )

        val excludedHours = listOf(-1, 7, 10, 17, 24)
        val invalid = List(65) { i ->
            EveningSample(i.toLong() * day, "Utrecht", excludedHours[i % excludedHours.size])
        }
        assertTrue(HomePeriodEstimator.estimate(invalid).isEmpty())
    }

    @Test fun minimumCountAndSpanThresholdsAreEnforced() {
        val nineteenPhotos = List(19) { i ->
            EveningSample((i * 4).toLong() * day, "Utrecht", 21)
        }
        assertTrue(HomePeriodEstimator.estimate(nineteenPhotos).isEmpty())

        val under60Days = List(20) { i ->
            val ts = if (i == 19) 60 * day - 1L else (i * 3).toLong() * day
            EveningSample(ts, "Utrecht", 21)
        }
        assertTrue(HomePeriodEstimator.estimate(under60Days).isEmpty())

        val exactThreshold = List(20) { i ->
            val ts = if (i == 19) 60 * day else (i * 3).toLong() * day
            EveningSample(ts, "Utrecht", 21)
        }
        assertEquals(
            listOf(HomePeriod("Utrecht", 0L, 60 * day, 20)),
            HomePeriodEstimator.estimate(exactThreshold)
        )
    }

    @Test fun blankCityNamesAreIgnored() {
        val samples = city("   ", 0, 100) + city("", 100, 100) +
            EveningSample(400 * day, "Utrecht", 12)
        assertTrue(HomePeriodEstimator.estimate(samples).isEmpty())
    }

    @Test fun nestedPeriodPreservesTrailingEvidenceAndRecalculatesPhotoCounts() {
        val samples = city("Utrecht", 0, 401) + city("Ghent", 100, 71)
        val periods = HomePeriodEstimator.estimate(samples)
        assertEquals(
            listOf(
                HomePeriod("Utrecht", 0L, 99 * day, 100),
                HomePeriod("Ghent", 100 * day, 170 * day, 71),
                HomePeriod("Utrecht", 171 * day, 400 * day, 230)
            ),
            periods
        )
        assertTrue(periods.zipWithNext().all { (a, b) -> a.endMillis < b.startMillis })
    }

    @Test fun nestedPeriodDropsTooShortLeadingOuterFragmentWhileKeepingTrailingPeriod() {
        val samples = city("Utrecht", 80, 321) + city("Ghent", 100, 71) +
            EveningSample(500 * day, "Utrecht", 12)
        val periods = HomePeriodEstimator.estimate(samples)
        assertEquals(
            listOf(
                HomePeriod("Ghent", 100 * day, 170 * day, 71),
                HomePeriod("Utrecht", 171 * day, 400 * day, 230)
            ),
            periods
        )
    }

    @Test fun multipleNestedPeriodsInsideOneOuterClusterPreserveEveryQualifyingSegment() {
        val samples = city("Utrecht", 0, 601) + city("Ghent", 100, 71) + city("Paris", 300, 71)
        val periods = HomePeriodEstimator.estimate(samples)
        assertEquals(
            listOf(
                HomePeriod("Utrecht", 0L, 99 * day, 100),
                HomePeriod("Ghent", 100 * day, 170 * day, 71),
                HomePeriod("Utrecht", 171 * day, 299 * day, 129),
                HomePeriod("Paris", 300 * day, 370 * day, 71),
                HomePeriod("Utrecht", 371 * day, 600 * day, 230)
            ),
            periods
        )
    }

    @Test fun partialOverlapAwardsOverlapToLocallyDominantCityWithExactCounts() {
        val utrecht = city("Utrecht", 0, 120) +
            listOf(130, 140, 150).map { EveningSample(it.toLong() * day, "Utrecht", 21) }
        val ghent = city("Ghent", 120, 281)
        val periods = HomePeriodEstimator.estimate((utrecht + ghent).reversed())
        assertEquals(
            listOf(
                HomePeriod("Utrecht", 0L, 119 * day, 120),
                HomePeriod("Ghent", 120 * day, 400 * day, 281)
            ),
            periods
        )
    }

    @Test fun sameStartOverlapKeepsStrongerCity() {
        val utrecht = city("Utrecht", 0, 401)
        val ghent = List(40) { i -> EveningSample((i * 10).toLong() * day, "Ghent", 21) }
        val periods = HomePeriodEstimator.estimate(utrecht + ghent)
        assertEquals(
            listOf(HomePeriod("Utrecht", 0L, 400 * day, 401)),
            periods
        )
    }

    @Test fun underOneYearWithMultipleQualifyingCitiesReturnsSinglePeriodCoveringAllData() {
        val samples = city("Utrecht", 10, 100) + city("Ghent", 150, 70) +
            EveningSample(0L, "Utrecht", 12) + EveningSample(300 * day, "Ghent", 12)
        assertEquals(
            listOf(HomePeriod("Utrecht", 0L, 300 * day, 100)),
            HomePeriodEstimator.estimate(samples)
        )
    }

    @Test fun oneHundredThousandSamplesCompleteUnderOneSecond() {
        val samples = List(100_000) { i ->
            val cityName = when {
                i < 40_000 -> "Utrecht"
                i < 70_000 -> "Ghent"
                else -> "Paris"
            }
            EveningSample((100_000 - i).toLong() * day / 200L, cityName, 20)
        }
        val start = System.nanoTime()
        val periods = HomePeriodEstimator.estimate(samples)
        val elapsedMillis = (System.nanoTime() - start) / 1_000_000L
        assertEquals(listOf("Paris", "Ghent", "Utrecht"), periods.map { it.city })
        assertTrue(periods.zipWithNext().all { (a, b) -> a.endMillis < b.startMillis })
        assertTrue("Took ${elapsedMillis}ms", elapsedMillis < 1_000L)
    }
}
