package nl.atlas.gallery.featureperf

import java.util.Locale

/**
 * FEEL-1-PHONE (#1861): the numbers of one measured journey, from the
 * platform's FrameMetrics per drawn frame. A frame is janky when its
 * TOTAL_DURATION passes its own DEADLINE (the frame interval before API 31),
 * the same rule as `Feel1FrameBudgetTest` (FEEL-1 #1803), so the phone rows
 * and the emulator JSON compare. Pure Kotlin so JVM tests pin the maths.
 */
internal data class FrameStats(
    val frames: Int,
    val jankyFrames: Int,
    val jankyPct: Double,
    val p50Ms: Double,
    val p90Ms: Double,
    val p99Ms: Double,
    /** Median of the frames' own deadlines: 8.3 ms at 120 Hz, 16.7 ms at 60 Hz. */
    val deadlineMs: Double
) {
    val overBudget: Boolean get() = jankyPct > BUDGET_PCT

    companion object {
        /** FEEL-1 Done item 3: every journey keeps at most 5 % janky frames. */
        const val BUDGET_PCT = 5.0

        /**
         * [totalsMs] and [deadlinesMs] per frame, same order. Null when no frame
         * was drawn: the caller reports a typed skip, never a row of zeros.
         */
        fun of(totalsMs: DoubleArray, deadlinesMs: DoubleArray): FrameStats? {
            if (totalsMs.isEmpty()) return null
            val janky = totalsMs.indices.count { totalsMs[it] > deadlinesMs.getOrElse(it) { FALLBACK_DEADLINE_MS } }
            val sorted = totalsMs.sortedArray()
            val deadlines = if (deadlinesMs.isEmpty()) doubleArrayOf(FALLBACK_DEADLINE_MS) else deadlinesMs.sortedArray()
            return FrameStats(
                frames = totalsMs.size,
                jankyFrames = janky,
                jankyPct = 100.0 * janky / totalsMs.size,
                p50Ms = percentile(sorted, 50.0),
                p90Ms = percentile(sorted, 90.0),
                p99Ms = percentile(sorted, 99.0),
                deadlineMs = percentile(deadlines, 50.0)
            )
        }

        /** Linear interpolation between the closest ranks of a sorted array. */
        fun percentile(sorted: DoubleArray, p: Double): Double {
            if (sorted.isEmpty()) return Double.NaN
            if (sorted.size == 1) return sorted[0]
            val rank = (p / 100.0) * (sorted.size - 1)
            val lo = rank.toInt().coerceIn(0, sorted.size - 1)
            val hi = (lo + 1).coerceAtMost(sorted.size - 1)
            return sorted[lo] + (sorted[hi] - sorted[lo]) * (rank - lo)
        }

        const val FALLBACK_DEADLINE_MS = 16.7

        private fun one(v: Double) = String.format(Locale.US, "%.1f", v)

        /**
         * The report body for one journey, numbers only, e.g.
         * `412 frames · 3.2 % janky (13 over the 8.3 ms deadline) · p50 6.1 ms · p90 9.8 ms · p99 21.4 ms`,
         * with `· over the 5 % budget` when it is.
         */
        fun line(s: FrameStats): String =
            "${s.frames} frames · ${one(s.jankyPct)} % janky (${s.jankyFrames} over the ${one(s.deadlineMs)} ms deadline)" +
                " · p50 ${one(s.p50Ms)} ms · p90 ${one(s.p90Ms)} ms · p99 ${one(s.p99Ms)} ms" +
                if (s.overBudget) " · over the ${BUDGET_PCT.toInt()} % budget" else ""
    }
}

/** One reported frame: its intended vsync (System.nanoTime clock), duration and deadline. */
internal data class FrameSample(val vsyncNs: Long, val totalMs: Double, val deadlineMs: Double) {
    companion object {
        /**
         * The frames of a journey: those whose intended vsync falls in
         * [beginNs, endNs], whatever order or time their metrics arrived in.
         */
        fun window(samples: List<FrameSample>, beginNs: Long, endNs: Long): List<FrameSample> =
            samples.filter { it.vsyncNs in beginNs..endNs }.sortedBy { it.vsyncNs }
    }
}
