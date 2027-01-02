package nl.atlas.gallery.featureperf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** SPEED-TEST-4 (#2156): cadence and janky-stage split from FrameMetrics alone. */
class FrameAttributionTest {
    private fun frame(i: Int, gapMs: Double, total: Double, deadline: Double, layout: Double = 0.0, draw: Double = 0.0) =
        FrameSample((i * gapMs * 1e6).toLong(), total, deadline,
            doubleArrayOf(0.0, 0.0, layout, draw, 0.0, 0.0, 0.0, 0.0, 0.0))

    @Test fun sixtyHzCadenceOnAHundredTwentyHzDisplayIsNamed() {
        val frames = (0 until 50).map { frame(it, 16.667, 5.0, 8.3) }
        assertEquals("display 120 Hz reported, frames every 16.7 ms (60 Hz)",
            FrameAttribution.describe(frames, 120f))
    }

    @Test fun theDisplayModeFollowsTheReportedRate() {
        val frames = (0 until 50).map { frame(it, 8.333, 5.0, 8.3) }
        assertEquals("display 120 Hz reported, mode 2 of 3: 1080x2340 at 120 Hz, frames every 8.3 ms (120 Hz)",
            FrameAttribution.describe(frames, 120f, "2 of 3: 1080x2340 at 120 Hz"))
    }

    @Test fun jankyFramesAreSplitByStageLargestFirst() {
        val frames = (0 until 10).map { frame(it, 8.333, 30.0, 8.3, layout = 20.0, draw = 5.0) } +
            (10 until 20).map { frame(it, 8.333, 4.0, 8.3, layout = 1.0, draw = 1.0) }
        assertEquals("frames every 8.3 ms (120 Hz) · janky frames: layout 80 %, draw 20 % · " +
            "a normal frame: layout 10.5 ms, draw 3.0 ms", FrameAttribution.describe(frames, null))
    }

    /** #2689: 37 % late because every frame was heavy, and heavy only while the window stood in HDR. */
    @Test fun aNormalFrameIsSplitToo_andFramesInHdrStandApart() {
        val frames = List(5) { frame(it, 8.333, 6.0, 8.3, draw = 2.0) } +
            List(6) { frame(5 + it, 8.333, 7.5, 8.3, draw = 3.0).copy(hdr = true) }
        assertEquals("frames every 8.3 ms (120 Hz) · a normal frame: draw 3.0 ms · " +
            "6 of 11 frames in HDR: p50 7.5 ms, the others 6.0 ms", FrameAttribution.describe(frames, null))
    }

    @Test fun pausesAndMissingStagesSayNothingFalse() {
        val frames = listOf(FrameSample(0, 30.0, 8.3), FrameSample(200_000_000, 30.0, 8.3))
        assertNull(FrameAttribution.describe(frames, null))
        assertEquals(emptyList<Pair<String, Double>>(), FrameAttribution.jankyStages(frames))
    }
}
