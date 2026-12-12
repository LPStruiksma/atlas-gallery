package nl.atlas.gallery.featuregrid

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * #1912, review on #1914: ratios learned from decoded previews never re-plan
 * the day rows under a held pinch; they apply once it has settled.
 */
class RelearnWhenIdleTest {
    @Test fun learnedRatiosWaitForThePinchToSettle() = runTest {
        val sizes = MutableStateFlow(0)
        val idle = MutableStateFlow(true)
        val applied = ArrayList<Int>()
        val job = launch { relearnWhenIdle(sizes, idle) { applied += it } }
        runCurrent()

        sizes.value = 3
        advanceTimeBy(RATIO_RELEARN_BATCH_MS + 1); runCurrent()
        assertEquals("idle: one batch applies", listOf(3), applied)

        idle.value = false // a day-stop pinch starts
        sizes.value = 9
        advanceTimeBy(5_000L); runCurrent()
        assertEquals("nothing re-plans under the pinch", listOf(3), applied)

        idle.value = true // settled
        runCurrent()
        assertEquals("the learned ratios land after the settle", listOf(3, 9), applied)
        job.cancel()
    }

    @Test fun noLearnedRatiosMeansNoReplan() = runTest {
        val applied = ArrayList<Int>()
        val job = launch { relearnWhenIdle(MutableStateFlow(0), MutableStateFlow(true)) { applied += it } }
        advanceTimeBy(1_000L); runCurrent()
        assertEquals(emptyList<Int>(), applied)
        job.cancel()
    }
}
