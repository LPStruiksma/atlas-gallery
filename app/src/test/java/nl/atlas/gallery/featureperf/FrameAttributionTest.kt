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

    @Test fun jankyFramesAreSplitByStageLargestFirst() {
        val frames = (0 until 10).map { frame(it, 8.333, 30.0, 8.3, layout = 20.0, draw = 5.0) } +
            (10 until 20).map { frame(it, 8.333, 4.0, 8.3, layout = 1.0, draw = 1.0) }
        assertEquals("frames every 8.3 ms (120 Hz) · janky frames: layout 80 %, draw 20 %",
            FrameAttribution.describe(frames, null))
    }

    @Test fun pausesAndMissingStagesSayNothingFalse() {
        val frames = listOf(FrameSample(0, 30.0, 8.3), FrameSample(200_000_000, 30.0, 8.3))
        assertNull(FrameAttribution.describe(frames, null))
        assertEquals(emptyList<Pair<String, Double>>(), FrameAttribution.jankyStages(frames))
    }

    @Test fun traceRanksClippedTimeAcrossTheUnionOfJankyWindows() {
        val frames = listOf(frame(0, 10.0, 8.0, 8.0), frame(1, 10.0, 15.0, 8.0),
            frame(2, 10.0, 15.0, 8.0))
        fun span(key: AppSection, a: Long, b: Long) = SectionSpan(key, a * 1000000, b * 1000000)
        val spans = listOf(span(AppSection.HEADER, 0, 12), span(AppSection.TILE, 19, 28),
            span(AppSection.PAGE, 28, 50), span(AppSection.INPUT, 0, 8),
            span(AppSection.HEADER, 12, 14), span(AppSection.STRIP, 15, 16))
        assertEquals(listOf(AppSection.TILE to 9000000L, AppSection.PAGE to 7000000L,
            AppSection.HEADER to 4000000L), jankySections(frames.reversed(), spans))
        val detail = journeyDetail(frames, 120f, 4, spans)
        org.junit.Assert.assertTrue("display mode 4" in detail && "120 Hz" in detail &&
            "atlas_grid_tile 9000000 ns" in detail && "atlas_touch_dispatch" !in detail)
        org.junit.Assert.assertTrue("no samples (no janky frames)" in
            journeyDetail(frames.take(1), null, null, spans))
        org.junit.Assert.assertTrue("no overlapping instrumented sections" in
            journeyDetail(frames, 60f, 1, emptyList()))
    }
}
