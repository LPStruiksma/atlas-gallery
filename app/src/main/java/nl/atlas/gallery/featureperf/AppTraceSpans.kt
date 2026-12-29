package nl.atlas.gallery.featureperf

import java.util.Locale

/**
 * SPEED-TEST-4 (#2156): the app's own named trace sections, kept in process
 * while a smoothness journey measures, so the speed test can say which ones
 * ran during the janky frames. Android's `Trace` sections are written to the
 * system trace only and cannot be read back in process, so each section that
 * should count goes through [section] (or reports itself through [record]).
 *
 * Outside a journey [recording] is false and [section] costs one volatile read
 * on top of `Trace.beginSection`. Section names are fixed code strings, never
 * user text. Times use [System.nanoTime], the clock of FrameMetrics' intended
 * vsync.
 */
internal object AppTraceSpans {
    data class Span(val name: String, val startNs: Long, val endNs: Long)

    /** Spans kept per journey; the oldest are dropped past this. */
    const val CAPACITY = 8_192

    @Volatile var recording: Boolean = false
        private set
    private val spans = ArrayDeque<Span>()
    private var dropped = 0

    @Synchronized fun start() {
        spans.clear()
        dropped = 0
        recording = true
    }

    /** Stops recording; the spans of this journey and how many were dropped for space. */
    @Synchronized fun stop(): Pair<List<Span>, Int> {
        recording = false
        val out = spans.toList() to dropped
        spans.clear()
        dropped = 0
        return out
    }

    @Synchronized fun record(name: String, startNs: Long, endNs: Long) {
        if (!recording || endNs < startNs) return
        if (spans.size >= CAPACITY) { spans.removeFirst(); dropped++ }
        spans.addLast(Span(name, startNs, endNs))
    }

    /** `Trace.beginSection(name)`, plus an in-process span while a journey records. */
    inline fun <T> section(name: String, block: () -> T): T {
        android.os.Trace.beginSection(name)
        val start = if (recording) System.nanoTime() else 0L
        try {
            return block()
        } finally {
            if (start != 0L) record(name, start, System.nanoTime())
            android.os.Trace.endSection()
        }
    }

    /**
     * Measured time of each section name overlapping the janky frames
     * (each frame from its intended vsync to vsync + its total duration),
     * largest first. Nested or parallel spans each count their own overlap.
     */
    fun jankyOverlap(spans: List<Span>, frames: List<FrameSample>): List<Pair<String, Double>> {
        val janky = frames.filter { it.totalMs > it.deadlineMs }
            .map { it.vsyncNs to it.vsyncNs + (it.totalMs * 1e6).toLong() }
            .sortedBy { it.first }
        if (janky.isEmpty() || spans.isEmpty()) return emptyList()
        val byName = LinkedHashMap<String, Double>()
        for (s in spans) {
            var overlapNs = 0L
            for ((a, b) in janky) {
                if (a >= s.endNs) break
                val lo = maxOf(a, s.startNs)
                val hi = minOf(b, s.endNs)
                if (hi > lo) overlapNs += hi - lo
            }
            if (overlapNs > 0L) byName[s.name] = (byName[s.name] ?: 0.0) + overlapNs / 1e6
        }
        return byName.entries.map { it.key to it.value }
            .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
    }

    /**
     * e.g. `app sections in janky frames: atlas_grid_tile 41.2 ms, atlas_video_page_compose 6.0 ms`,
     * or why there are none. Null when no frame was janky.
     */
    fun describe(spans: List<Span>, dropped: Int, frames: List<FrameSample>, top: Int = 3): String? {
        if (frames.none { it.totalMs > it.deadlineMs }) return null
        val ranked = jankyOverlap(spans, frames).take(top)
        val body = if (ranked.isEmpty()) "app sections in janky frames: none of the named sections ran"
            else "app sections in janky frames: " + ranked.joinToString(", ") { (name, ms) ->
                name + " " + String.format(Locale.US, "%.1f", ms) + " ms"
            }
        return body + if (dropped > 0) " ($dropped earliest sections not kept)" else ""
    }
}
