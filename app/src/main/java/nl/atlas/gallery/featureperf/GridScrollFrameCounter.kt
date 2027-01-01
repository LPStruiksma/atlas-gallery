package nl.atlas.gallery.featureperf

import android.os.Build
import android.os.Debug
import android.view.Choreographer
import android.view.Display
import androidx.annotation.RequiresApi

/**
 * PERF-FLING-2 (#2158): the budget one grid frame interval is judged against.
 *
 * The passive grid counter used `1000 / Display.refreshRate`. On an adaptive
 * panel that is the display MODE's rate (120 Hz on the owner's S24+), while
 * the app's frames can be paced at a lower rate (60 Hz during the speed test's
 * fling: FrameMetrics deadlines were 16.6 ms). Every 16.7 ms interval then
 * counted as over an 8.3 ms budget: "100% over budget" with nothing late.
 *
 * The rule: the app's own vsync period, read from the frame's timelines
 * (consecutive expected presentation times are one app vsync apart, API 33+).
 * Without timelines, the display's reported rate, else 60 Hz.
 */
internal fun gridFrameBudgetMs(timelinePresentationNs: LongArray?, displayRefreshHz: Double?): Double {
    if (timelinePresentationNs != null && timelinePresentationNs.size >= 2) {
        val period = timelinePresentationNs[1] - timelinePresentationNs[0]
        if (period in MIN_PERIOD_NS..MAX_PERIOD_NS) return period / 1_000_000.0
    }
    val hz = displayRefreshHz?.takeIf { it.isFinite() && it >= 1.0 } ?: 60.0
    return 1000.0 / hz
}

/** 500 Hz to 10 Hz: anything outside is a bad reading, not a display. */
private const val MIN_PERIOD_NS = 2_000_000L
private const val MAX_PERIOD_NS = 100_000_000L

/**
 * PERF-FLING-2 (#2158): named parts of the grid frame path, timed only while a
 * grid scrolls (one `System.nanoTime` pair per tile composition), plus a
 * systrace section of the same name. Per scroll the totals go to the
 * performance aggregates, so a long frame has a named suspect. Numbers only.
 */
internal object GridFramePath {
    const val TILE = "atlas_grid_tile"
    const val HEADER = "atlas_grid_header"

    const val HEADER_LAYOUT = "atlas_grid_header_layout"
    const val DECODE = "atlas_grid_decode"

    /** Main thread: choosing and starting the thumbnails to warm ahead of the scroll. */
    const val PREFETCH = "atlas_grid_prefetch"

    /** Worker threads: reading or making one micro thumbnail. Trace and test sink only. */
    const val MICRO_READ = "atlas_grid_micro_read"
    const val MICRO_MAKE = "atlas_grid_micro_make"

    @Volatile var active: Boolean = false
        private set
    private var tileNs = 0L
    private var tiles = 0
    private var headerNs = 0L
    private var headers = 0
    private var prefetchNs = 0L
    private var prefetches = 0

    /** Test sink (benchmarks): each timed part's wall time. Null in production. */
    @Volatile var sink: ((part: String, wallNanos: Long) -> Unit)? = null

    /** Benchmark only. Observe the actual active-scroll samples without starting another clock. */
    @Volatile var intervalSink: ((startNs: Long, intervalMs: Double, budgetMs: Double, modeHz: Float?) -> Unit)? = null

    inline fun <T> measure(part: String, block: () -> T): T {
        if (!active && sink == null) return block()
        android.os.Trace.beginSection(part)
        val start = System.nanoTime()
        try {
            return block()
        } finally {
            val wall = System.nanoTime() - start
            android.os.Trace.endSection()
            if (part == PREFETCH || part == TILE || part == HEADER) add(part, wall)
            sink?.invoke(part, wall)
        }
    }

    /**
     * The same timing for a composable part, without try/finally (Compose does
     * not allow composable calls inside one). A part that throws is not counted.
     */
    inline fun <T> measureComposition(part: String, block: () -> T): T {
        if (!active && sink == null) return block()
        android.os.Trace.beginSection(part)
        val start = System.nanoTime()
        val result = block()
        val wall = System.nanoTime() - start
        android.os.Trace.endSection()
        add(part, wall)
        sink?.invoke(part, wall)
        return result
    }

    @Synchronized fun add(part: String, wallNanos: Long) {
        if (!active) return
        when (part) {
            TILE -> { tileNs += wallNanos; tiles++ }
            HEADER -> { headerNs += wallNanos; headers++ }
            PREFETCH -> { prefetchNs += wallNanos; prefetches++ }
        }
    }

    data class Totals(val tileMs: Double, val tiles: Int, val headerMs: Double, val headers: Int,
        val prefetchMs: Double = 0.0, val prefetches: Int = 0)

    @Synchronized fun begin() {
        tileNs = 0L; tiles = 0; headerNs = 0L; headers = 0; prefetchNs = 0L; prefetches = 0
        active = true
    }

    @Synchronized fun end(): Totals {
        active = false
        return Totals(tileNs / 1e6, tiles, headerNs / 1e6, headers, prefetchNs / 1e6, prefetches)
    }
}

/** ART's blocking-GC counters (ms and count); null where the runtime has none. */
internal data class BlockingGc(val count: Long, val timeMs: Long) {
    /** What came after [before]; null when that is unknown or nothing did. */
    fun since(before: BlockingGc?): BlockingGc? =
        before?.let { BlockingGc(count - it.count, timeMs - it.timeMs) }?.takeIf { it.count > 0 || it.timeMs > 0 }

    /** e.g. `waited for the memory cleaner 3 times, 640 ms (all threads)`. */
    fun describe() = "waited for the memory cleaner $count ${if (count == 1L) "time" else "times"}, $timeMs ms (all threads)"

    companion object {
        fun read(): BlockingGc? {
            val count = Debug.getRuntimeStat("art.gc.blocking-gc-count")?.toLongOrNull() ?: return null
            val time = Debug.getRuntimeStat("art.gc.blocking-gc-time")?.toLongOrNull() ?: return null
            return BlockingGc(count, time)
        }
    }
}

/** What one grid scroll cost besides its frames: blocking GC and the named parts. */
internal data class GridScrollCost(val blockingGcMs: Long?, val blockingGcs: Long?, val path: GridFramePath.Totals)

/**
 * The passive grid frame counter (#119 A2/A10): consecutive vsync timestamps
 * while a grid scrolls, each interval judged against [gridFrameBudgetMs].
 * Main thread only. On API 33+ it listens with a vsync callback, which gives
 * the frame's timelines; earlier releases use a frame callback and the
 * display's reported rate. The callback re-arms each frame only while a
 * scroll runs, like the original counter.
 */
internal class GridScrollFrameCounter(
    private val display: () -> Display?,
    private val onFrame: (frameMs: Double, budgetMs: Double) -> Unit
) {
    private val choreographer = Choreographer.getInstance()
    private var previousNs = 0L
    private var running = false
    private var gcAtStart: BlockingGc? = null

    private fun frame(frameTimeNanos: Long, timelines: LongArray?) {
        if (previousNs != 0L && frameTimeNanos > previousNs) {
            val screen = display()
            val budget = gridFrameBudgetMs(timelines, screen?.refreshRate?.toDouble())
            val interval = (frameTimeNanos - previousNs) / 1_000_000.0
            onFrame(interval, budget)
            GridFramePath.intervalSink?.invoke(previousNs, interval, budget, screen?.mode?.refreshRate)
        }
        previousNs = frameTimeNanos
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            frame(frameTimeNanos, null)
            choreographer.postFrameCallback(this)
        }
    }

    private val vsyncCallback: Any? =
        if (Build.VERSION.SDK_INT >= 33) VsyncListener() else null

    @RequiresApi(33)
    private inner class VsyncListener : Choreographer.VsyncCallback {
        override fun onVsync(data: Choreographer.FrameData) {
            if (!running) return
            val lines = data.frameTimelines
            frame(data.frameTimeNanos, LongArray(lines.size) { lines[it].expectedPresentationTimeNanos })
            choreographer.postVsyncCallback(this)
        }
    }

    fun start() {
        if (running) return
        running = true
        previousNs = 0L
        gcAtStart = BlockingGc.read()
        GridFramePath.begin()
        val vsync = vsyncCallback
        if (Build.VERSION.SDK_INT >= 33 && vsync is Choreographer.VsyncCallback) choreographer.postVsyncCallback(vsync)
        else choreographer.postFrameCallback(frameCallback)
    }

    /** Stops listening; the scroll's blocking GC and frame-path totals. */
    fun stop(): GridScrollCost {
        running = false
        val vsync = vsyncCallback
        if (Build.VERSION.SDK_INT >= 33 && vsync is Choreographer.VsyncCallback) choreographer.removeVsyncCallback(vsync)
        choreographer.removeFrameCallback(frameCallback)
        val before = gcAtStart
        val after = BlockingGc.read()
        gcAtStart = null
        val path = GridFramePath.end()
        return if (before == null || after == null) GridScrollCost(null, null, path)
        else GridScrollCost((after.timeMs - before.timeMs).coerceAtLeast(0L),
            (after.count - before.count).coerceAtLeast(0L), path)
    }
}
