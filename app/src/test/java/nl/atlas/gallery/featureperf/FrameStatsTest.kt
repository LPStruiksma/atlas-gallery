package nl.atlas.gallery.featureperf

import nl.atlas.gallery.SpeedTestReport
import nl.atlas.gallery.SpeedTestSteps
import nl.atlas.gallery.featuremedia.WorkOverlap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FEEL-1-PHONE (#1861): the Speed test's smoothness rows and skip reasons. */
class FrameStatsTest {
    @Test fun onlyWorkInsideTheCaptureCountsEvenAcrossBothEdges() {
        var time = 0L
        val log = WorkOverlap { time }
        log.start(WorkOverlap.SIZING)
        log.stepped(WorkOverlap.SIZING) {
            time = 20_000_000L
            val start = log.snapshot()
            log.start(WorkOverlap.REFRESH)
            time += 4_000_000L
            log.finish(WorkOverlap.REFRESH)
            time += 6_000_000L
            val report = log.describe(start)
            assertTrue(report, "walking 10 ms" in report)
            assertTrue(report, "1 began in capture, 1 finished in capture, open 4 ms" in report)
        }
        log.finish(WorkOverlap.SIZING)
    }

    @Test fun jankyIsTotalOverItsOwnDeadline() {
        // 120 Hz frames (8.3 ms deadline): 2 of 10 pass it; one is exactly on it and is not janky.
        val totals = doubleArrayOf(4.0, 5.0, 6.0, 7.0, 8.3, 9.0, 5.0, 6.0, 7.0, 30.0)
        val s = FrameStats.of(totals, DoubleArray(totals.size) { 8.3 })!!
        assertEquals(10, s.frames)
        assertEquals(2, s.jankyFrames)
        assertEquals(20.0, s.jankyPct, 1e-9)
        assertEquals(8.3, s.deadlineMs, 1e-9)
        assertTrue(s.overBudget)
    }

    @Test fun eachFrameKeepsItsOwnDeadline() {
        // A 60 Hz frame of 12 ms is on time; the same 12 ms at 120 Hz is late.
        val s = FrameStats.of(doubleArrayOf(12.0, 12.0), doubleArrayOf(16.7, 8.3))!!
        assertEquals(1, s.jankyFrames)
    }

    @Test fun percentilesInterpolateBetweenRanks() {
        val sorted = DoubleArray(101) { it.toDouble() }
        assertEquals(50.0, FrameStats.percentile(sorted, 50.0), 1e-9)
        assertEquals(90.0, FrameStats.percentile(sorted, 90.0), 1e-9)
        assertEquals(99.0, FrameStats.percentile(sorted, 99.0), 1e-9)
        assertEquals(2.5, FrameStats.percentile(doubleArrayOf(1.0, 4.0), 50.0), 1e-9)
        assertEquals(7.0, FrameStats.percentile(doubleArrayOf(7.0), 99.0), 1e-9)
    }

    @Test fun noFramesIsNoRowNeverZeros() {
        assertNull(FrameStats.of(DoubleArray(0), DoubleArray(0)))
    }

    @Test fun fivePercentIsInsideTheBudget() {
        val totals = DoubleArray(100) { if (it < 5) 20.0 else 5.0 }
        val s = FrameStats.of(totals, DoubleArray(100) { 8.3 })!!
        assertEquals(5.0, s.jankyPct, 1e-9)
        assertFalse(s.overBudget)
    }

    @Test fun reportRowIsNumbersOnly() {
        val totals = DoubleArray(200) { if (it < 13) 21.4 else 6.1 }
        val s = FrameStats.of(totals, DoubleArray(200) { 8.3 })!!
        val row = SpeedTestReport.line(SpeedTestReport.Result(SpeedTestSteps.FEEL_GRID_FLING,
            SpeedTestSteps.labels.getValue(SpeedTestSteps.FEEL_GRID_FLING), emptyList(), frames = s))
        assertEquals("feel_grid_fling · Smoothness: fling the Pictures grid: 200 frames · 6.5 % janky " +
            "(13 over the 8.3 ms deadline) · p50 6.1 ms · p90 6.1 ms · p99 21.4 ms · over the 5 % budget", row)
        val fine = FrameStats.of(doubleArrayOf(6.0, 7.0), doubleArrayOf(8.3, 8.3))!!
        assertFalse(FrameStats.line(fine).contains("budget"))
    }

    @Test fun aJourneyNoteFollowsItsNumbers() {
        val s = FrameStats.of(doubleArrayOf(6.0, 7.0), doubleArrayOf(8.3, 8.3))!!
        val row = SpeedTestReport.line(SpeedTestReport.Result(SpeedTestSteps.FEEL_DETAILS, "Details",
            emptyList(), frames = s, note = "swipe down left details open; closed with Back"))
        assertTrue(row, row.endsWith("p99 7.0 ms · swipe down left details open; closed with Back"))
    }

    @Test fun skippedJourneyCarriesItsReason() {
        val row = SpeedTestReport.line(SpeedTestReport.Result(SpeedTestSteps.FEEL_VIEWER_SWIPE,
            SpeedTestSteps.labels.getValue(SpeedTestSteps.FEEL_VIEWER_SWIPE), emptyList(),
            skipped = "too few photos (1, needs 2)"))
        assertEquals("feel_viewer_swipe · Smoothness: swipe to the next 10 photos: skipped (too few photos (1, needs 2))", row)
        assertFalse(row.contains("0 frames"))
    }

    @Test fun failedJourneyKeepsTheWholeRecordInProblems() {
        val trace = IllegalStateException("pager gone").stackTraceToString()
        val r = SpeedTestReport.Result(SpeedTestSteps.FEEL_DETAILS,
            SpeedTestSteps.labels.getValue(SpeedTestSteps.FEEL_DETAILS), emptyList(), failed = trace)
        assertTrue(SpeedTestReport.line(r).contains("stopped: java.lang.IllegalStateException: pager gone"))
        assertTrue(SpeedTestReport.problems(listOf(r))!!.contains(trace.trimEnd()))
    }

    @Test fun theFiveJourneysRunFirstInFeel1Order() {
        val ids = SpeedTestSteps.labels.keys.toList()
        assertEquals(SpeedTestSteps.feelSteps, ids.take(19))
        // The original five keep their place and order; the open sheet (#142), the v4 screens (#2156) and v5 (#2689) follow.
        assertEquals(listOf("feel_grid_fling", "feel_grid_pinch", "feel_viewer_swipe", "feel_details",
            "feel_filmstrip", "feel_viewer_sheet", "people_tab_open", "person_page_scroll", "stories_open",
            "feel_viewer_back", "feel_quick_swipes", "feel_quick_back", "feel_zoom", "feel_video", "feel_editor",
            "feel_date_scrub", "feel_search", "feel_albums", "feel_pages"), SpeedTestSteps.feelSteps)
    }

    @Test fun journeyWindowIsByVsyncNotByArrival() {
        // Delivered in this order: a setup frame that arrives after begin, the journey frames
        // out of order, and a frame from after end that arrives before the snapshot.
        val delivered = listOf(
            FrameSample(vsyncNs = 900, totalMs = 50.0, deadlineMs = 8.3),   // setup frame, reported late
            FrameSample(vsyncNs = 1_200, totalMs = 7.0, deadlineMs = 8.3),
            FrameSample(vsyncNs = 1_100, totalMs = 6.0, deadlineMs = 8.3),  // arrives after a later frame
            FrameSample(vsyncNs = 2_000, totalMs = 12.0, deadlineMs = 8.3), // the last journey frame, on the edge
            FrameSample(vsyncNs = 2_100, totalMs = 40.0, deadlineMs = 8.3)  // after end
        )
        val inside = FrameSample.window(delivered, beginNs = 1_000, endNs = 2_000)
        assertEquals(listOf(1_100L, 1_200L, 2_000L), inside.map { it.vsyncNs })
        val s = FrameStats.of(inside.map { it.totalMs }.toDoubleArray(), inside.map { it.deadlineMs }.toDoubleArray())!!
        assertEquals(3, s.frames)
        assertEquals(1, s.jankyFrames)
    }
}
