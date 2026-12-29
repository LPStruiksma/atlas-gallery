package nl.atlas.gallery.featureperf

import nl.atlas.gallery.PerformanceAggregates
import nl.atlas.gallery.gridFrameOverBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PERF-FLING-2 (#2158): the passive grid counter's budget rule at 60, 90 and
 * 120 Hz. The owner's v3 run saw 17 ms intervals on all 256 samples and "100%
 * over budget" while FrameMetrics said the frames were on a 16.6 ms deadline:
 * the counter judged a 60 Hz scroll by the panel's 120 Hz mode.
 */
class GridFrameBudgetTest {
    private fun timelines(periodNs: Long, n: Int = 3) = LongArray(n) { 1_000_000_000L + it * periodNs }

    @Test fun theAppsOwnVsyncPeriodSetsTheBudgetAt60_90And120Hz() {
        for ((hz, period) in listOf(60 to 16_666_667L, 90 to 11_111_111L, 120 to 8_333_333L)) {
            val budget = gridFrameBudgetMs(timelines(period), displayRefreshHz = 120.0)
            assertEquals("$hz Hz", period / 1e6, budget, 1e-6)
            // One on-time interval at that rate is within budget; a dropped frame is not.
            assertFalse("$hz Hz on time", gridFrameOverBudget(period / 1e6, budget))
            assertTrue("$hz Hz dropped", gridFrameOverBudget(2 * period / 1e6, budget))
        }
    }

    @Test fun aSixtyHertzScrollOnAOneTwentyHertzPanelIsNotAllOverBudget() {
        // The v3 case: display mode 120 Hz, frames paced every 16.7 ms.
        val old = 1000.0 / 120.0
        val new = gridFrameBudgetMs(timelines(16_666_667L), displayRefreshHz = 120.0)
        val intervals = List(256) { 16.667 }
        assertEquals(256, intervals.count { gridFrameOverBudget(it, old) })
        assertEquals(0, intervals.count { gridFrameOverBudget(it, new) })
    }

    @Test fun withoutTimelinesTheDisplayRateThenSixtyHertzIsUsed() {
        assertEquals(1000.0 / 90.0, gridFrameBudgetMs(null, 90.0), 1e-9)
        assertEquals(1000.0 / 120.0, gridFrameBudgetMs(LongArray(1) { 5L }, 120.0), 1e-9)
        assertEquals(1000.0 / 60.0, gridFrameBudgetMs(null, null), 1e-9)
        assertEquals(1000.0 / 60.0, gridFrameBudgetMs(null, 0.0), 1e-9)
        // A nonsense timeline spacing falls back instead of setting a 0 or 1 s budget.
        assertEquals(1000.0 / 60.0, gridFrameBudgetMs(longArrayOf(10L, 10L), null), 1e-9)
        assertEquals(1000.0 / 60.0, gridFrameBudgetMs(longArrayOf(0L, 1_000_000_000L), null), 1e-9)
    }

    @Test fun theBudgetUsedIsKeptBesideTheFrames() {
        val p = PerformanceAggregates()
        repeat(10) { p.recordGridFrame(16.667, gridFrameBudgetMs(timelines(16_666_667L), 120.0)) }
        assertEquals(0.0, p.positiveFraction("grid_frame_over_budget")!!, 0.0)
        assertEquals(16.666667, p.snapshot("grid_frame_budget_ms").p50!!, 1e-6)
    }

    @Test fun nestedDecodeAndHeaderLayoutAreTracedSeparatelyFromComposition() {
        val parts = mutableListOf<String>()
        GridFramePath.sink = { part, _ -> parts += part }
        val totals: GridFramePath.Totals
        GridFramePath.begin()
        try {
            GridFramePath.measure(GridFramePath.MICRO_READ) {
                GridFramePath.measure(GridFramePath.DECODE) { }
            }
            GridFramePath.measure(GridFramePath.HEADER_LAYOUT) { }
            GridFramePath.measureComposition(GridFramePath.HEADER) { }
        } finally {
            GridFramePath.sink = null
            totals = GridFramePath.end()
        }
        assertEquals(1, totals.headers)
        assertEquals(listOf(GridFramePath.DECODE, GridFramePath.MICRO_READ,
            GridFramePath.HEADER_LAYOUT, GridFramePath.HEADER), parts)
    }

    @Test fun framePathPartsCountOnlyWhileAGridScrolls() {
        GridFramePath.measure(GridFramePath.TILE) { }
        GridFramePath.begin()
        repeat(3) { GridFramePath.measureComposition(GridFramePath.TILE) { Thread.sleep(1) } }
        GridFramePath.measure(GridFramePath.HEADER) { }
        repeat(2) { GridFramePath.measure(GridFramePath.PREFETCH) { Thread.sleep(1) } }
        GridFramePath.measure(GridFramePath.MICRO_READ) { }
        val totals = GridFramePath.end()
        assertEquals(3, totals.tiles)
        assertEquals(1, totals.headers)
        assertTrue(totals.tileMs >= 3.0)
        assertEquals(2, totals.prefetches)
        assertTrue(totals.prefetchMs >= 2.0)
        GridFramePath.measure(GridFramePath.TILE) { }
        GridFramePath.begin()
        assertEquals(0, GridFramePath.end().tiles)
    }
}
