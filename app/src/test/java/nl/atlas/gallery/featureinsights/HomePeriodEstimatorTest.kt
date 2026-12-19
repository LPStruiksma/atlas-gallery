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

    @Test fun gapsUnder45DaysDoNotSplitBut45DaysDo() {
        val joined = city("Utrecht", 0, 31) + city("Utrecht", 74, 31) +
            EveningSample(400 * day, "Elsewhere", 12)
        assertEquals(1, HomePeriodEstimator.estimate(joined).size)

        val split = city("Utrecht", 0, 31) + city("Utrecht", 75, 31) +
            EveningSample(400 * day, "Elsewhere", 12)
        assertTrue(HomePeriodEstimator.estimate(split).isEmpty())
    }

    @Test fun daytimeOnlyPhotosNeverQualify() {
        assertTrue(HomePeriodEstimator.estimate(city("Utrecht", 0, 400, hour = 12)).isEmpty())
    }

    @Test fun oneHundredThousandSamplesCompleteUnderOneSecond() {
        val samples = List(100_000) {
            EveningSample(it.toLong() * day / 200L, "Utrecht", 20)
        }
        val start = System.nanoTime()
        assertEquals(1, HomePeriodEstimator.estimate(samples).size)
        val elapsedMillis = (System.nanoTime() - start) / 1_000_000L
        assertTrue("Took ${elapsedMillis}ms", elapsedMillis < 1_000L)
    }
}
