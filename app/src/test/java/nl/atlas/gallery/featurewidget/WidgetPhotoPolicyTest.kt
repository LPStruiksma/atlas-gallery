package nl.atlas.gallery.featurewidget

import java.time.LocalDate
import java.time.ZoneId
import kotlin.system.measureTimeMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetPhotoPolicyTest {
    private val utc = ZoneId.of("UTC")

    @Test
    fun emptyCandidatesReturnNull() {
        assertNull(WidgetPhotoPolicy.pick(emptyList(), emptySet(), null, 1L))
    }

    @Test
    fun allHiddenCandidatesReturnNull() {
        val candidates = listOf(candidate("one"), candidate("two"))

        assertNull(WidgetPhotoPolicy.pick(candidates, setOf("one", "two"), null, 1L))
    }

    @Test
    fun lastShownCandidateIsAvoidedWhenAnotherCandidateExists() {
        val candidates = listOf(candidate("last"), candidate("other"))

        repeat(20) { seed ->
            assertEquals("other", WidgetPhotoPolicy.pick(candidates, emptySet(), "last", seed.toLong()))
        }
    }

    @Test
    fun selectionIsDeterministicForASeed() {
        val candidates = (1..50).map { candidate("photo-$it") }

        val first = WidgetPhotoPolicy.pick(candidates, emptySet(), null, 981_227L)
        assertEquals(first, WidgetPhotoPolicy.pick(candidates, emptySet(), null, 981_227L))
    }

    @Test
    fun refreshUsesBatteryAndChargingIntervals() {
        val hour = 60L * 60L * 1_000L
        val lastRefresh = 100L

        assertEquals(lastRefresh + 6L * hour, WidgetPhotoPolicy.nextRefreshAtMillis(1_000L, lastRefresh, true, false))
        assertEquals(lastRefresh + 3L * hour, WidgetPhotoPolicy.nextRefreshAtMillis(1_000L, lastRefresh, false, false))
    }

    @Test
    fun lowBatteryDisablesRefresh() {
        assertEquals(Long.MAX_VALUE, WidgetPhotoPolicy.nextRefreshAtMillis(10L, 5L, true, true))
    }

    @Test
    fun onThisDayReturnsEarlierYearsNewestFirst() {
        val thisYear = LocalDate.now(utc).year
        val candidates = listOf(
            datedCandidate("older", thisYear - 3, 7, 12),
            datedCandidate("current", thisYear, 7, 12),
            datedCandidate("wrong-day", thisYear - 1, 7, 13),
            datedCandidate("newer", thisYear - 1, 7, 12)
        )

        assertEquals(
            listOf("newer", "older"),
            WidgetPhotoPolicy.onThisDay(candidates, 7, 12, utc).map { it.key }
        )
    }

    @Test
    fun leapDayOnlyMatchesLeapDay() {
        val candidates = listOf(
            datedCandidate("leap", 2024, 2, 29),
            datedCandidate("feb-28", 2023, 2, 28),
            datedCandidate("march-1", 2023, 3, 1)
        )

        assertEquals(
            listOf("leap"),
            WidgetPhotoPolicy.onThisDay(candidates, 2, 29, utc).map { it.key }
        )
    }

    @Test
    fun picksFromOneHundredFiftyThousandCandidatesUnderTwoHundredMillis() {
        val candidates = List(150_000) { candidate("photo-$it") }

        val elapsed = measureTimeMillis {
            assertTrue(WidgetPhotoPolicy.pick(candidates, emptySet(), "photo-0", 42L) != null)
        }

        assertTrue("pick took ${elapsed}ms", elapsed < 200L)
    }

    private fun candidate(key: String) = WidgetCandidate(key, 0L, isFavourite = false, bestShot = false)

    private fun datedCandidate(key: String, year: Int, month: Int, day: Int) = WidgetCandidate(
        key = key,
        takenAtMillis = LocalDate.of(year, month, day).atStartOfDay(utc).toInstant().toEpochMilli(),
        isFavourite = false,
        bestShot = false
    )
}
