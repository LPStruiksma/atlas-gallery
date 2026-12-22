package nl.atlas.gallery.featureperf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SPEED-TEST-4 (#2156): which named app sections ran during the janky frames. */
class AppTraceSpansTest {
    private fun frame(vsyncMs: Long, totalMs: Double, deadlineMs: Double = 8.3) =
        FrameSample(vsyncMs * 1_000_000, totalMs, deadlineMs)
    private fun span(name: String, fromMs: Long, toMs: Long) =
        AppTraceSpans.Span(name, fromMs * 1_000_000, toMs * 1_000_000)

    @Test fun ranksSectionsByTheirTimeInsideJankyFramesOnly() {
        val frames = listOf(
            frame(0, 5.0),        // on time: does not count
            frame(10, 20.0),      // janky, 10..30 ms
            frame(40, 4.0),       // on time
            frame(50, 12.0))      // janky, 50..62 ms
        val spans = listOf(
            span("atlas_grid_tile", 0, 8),       // only in the on-time frame
            span("atlas_grid_tile", 12, 20),     // 8 ms janky
            span("atlas_grid_tile", 52, 54),     // 2 ms janky
            span("atlas_video_seek_frame", 25, 45), // 5 ms janky (25..30)
            span("atlas_grid_header", 28, 61),   // 2 + 11 = 13 ms janky
            span("atlas_video_player_swap", 41, 42)) // none
        assertEquals(listOf("atlas_grid_header" to 13.0, "atlas_grid_tile" to 10.0, "atlas_video_seek_frame" to 5.0),
            AppTraceSpans.jankyOverlap(spans, frames))
        assertEquals("app sections in janky frames: atlas_grid_header 13.0 ms, atlas_grid_tile 10.0 ms",
            AppTraceSpans.describe(spans, 0, frames, top = 2))
    }

    @Test fun saysWhenNoNamedSectionRanAndStaysQuietWithoutJank() {
        val janky = listOf(frame(0, 30.0))
        assertEquals("app sections in janky frames: none of the named sections ran",
            AppTraceSpans.describe(emptyList(), 0, janky))
        assertTrue(AppTraceSpans.describe(emptyList(), 12, janky)!!.endsWith("(12 earliest sections not kept)"))
        assertNull(AppTraceSpans.describe(listOf(span("x", 0, 5)), 0, listOf(frame(0, 2.0))))
    }

    @Test fun keepsSpansOnlyWhileRecordingAndBoundsTheBuffer() {
        AppTraceSpans.record("before", 0, 1)
        AppTraceSpans.start()
        repeat(AppTraceSpans.CAPACITY + 3) { AppTraceSpans.record("s$it", it.toLong(), it + 1L) }
        AppTraceSpans.record("backwards", 5, 4)
        val (spans, dropped) = AppTraceSpans.stop()
        assertEquals(AppTraceSpans.CAPACITY, spans.size)
        assertEquals(3, dropped)
        assertEquals("s3", spans.first().name)
        AppTraceSpans.record("after", 0, 1)
        AppTraceSpans.start()
        assertTrue(AppTraceSpans.stop().first.isEmpty())
    }
}
