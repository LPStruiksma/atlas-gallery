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
internal data class FrameSample(
    val vsyncNs: Long,
    val totalMs: Double,
    val deadlineMs: Double,
    /** SPEED-TEST-4 (#2156): FrameMetrics stage times in [FrameAttribution.STAGES] order; empty when unknown. */
    val stagesMs: DoubleArray = DoubleArray(0)
) {
    companion object {
        /**
         * The frames of a journey: those whose intended vsync falls in
         * [beginNs, endNs], whatever order or time their metrics arrived in.
         */
        fun window(samples: List<FrameSample>, beginNs: Long, endNs: Long): List<FrameSample> =
            samples.filter { it.vsyncNs in beginNs..endNs }.sortedBy { it.vsyncNs }
    }
}

/**
 * SPEED-TEST-4 (#2156): what a journey's frames say beyond their totals, from
 * FrameMetrics alone (no trace needed): the display cadence actually delivered
 * (median gap between consecutive intended vsyncs) next to the rate the display
 * reported, and which FrameMetrics stages the janky frames spent their time in.
 * Numbers and fixed stage names only.
 */
internal object FrameAttribution {
    val STAGES = listOf("input", "animation", "layout", "draw", "sync", "commands", "swap", "gpu", "delay")

    /** Median gap between consecutive frames' vsyncs in ms, ignoring pauses longer than 50 ms. */
    fun cadenceMs(samples: List<FrameSample>): Double? {
        val gaps = samples.sortedBy { it.vsyncNs }.zipWithNext { a, b -> (b.vsyncNs - a.vsyncNs) / 1e6 }
            .filter { it > 0.5 && it < 50.0 }
        if (gaps.isEmpty()) return null
        return FrameStats.percentile(gaps.toDoubleArray().sortedArray(), 50.0)
    }

    /** Share of the janky frames' stage time per stage, largest first. */
    fun jankyStages(samples: List<FrameSample>): List<Pair<String, Double>> {
        val janky = samples.filter { it.totalMs > it.deadlineMs && it.stagesMs.size == STAGES.size }
        if (janky.isEmpty()) return emptyList()
        val sums = DoubleArray(STAGES.size)
        for (f in janky) for (i in STAGES.indices) sums[i] += f.stagesMs[i].coerceAtLeast(0.0)
        val total = sums.sum()
        if (total <= 0.0) return emptyList()
        return STAGES.indices.map { STAGES[it] to 100.0 * sums[it] / total }
            .filter { it.second >= 0.5 }.sortedByDescending { it.second }
    }

    /** A frame this long is a stop of the screen, and the report says when it came (#2606). */
    const val LONG_MS = 100.0

    /**
     * e.g. `slowest frame 946 ms, 0.3 s into the step: animation 612 ms, delay 320 ms`, its two largest stages.
     * Null when no frame took [LONG_MS].
     */
    fun slowest(samples: List<FrameSample>, beginNs: Long): String? {
        val frame = samples.maxByOrNull { it.totalMs }?.takeIf { it.totalMs >= LONG_MS } ?: return null
        val stages = STAGES.zip(frame.stagesMs.toList()).filter { it.second >= 1.0 }
            .sortedByDescending { it.second }.take(2)
            .joinToString(", ") { (name, ms) -> String.format(Locale.US, "%s %.0f ms", name, ms) }
        return String.format(Locale.US, "slowest frame %.0f ms, %.1f s into the step", frame.totalMs,
            (frame.vsyncNs - beginNs) / 1e9) + if (stages.isEmpty()) "" else ": $stages"
    }

    /**
     * e.g. `display 120 Hz reported, frames every 16.7 ms (60 Hz) · janky frames: layout 54 %, draw 21 %, gpu 12 %`.
     * Null when there is nothing to say.
     */
    fun describe(samples: List<FrameSample>, reportedHz: Float?, mode: String? = null): String? {
        val parts = ArrayList<String>()
        val cadence = cadenceMs(samples)
        val shown = buildString {
            if (reportedHz != null && reportedHz > 1f) append("display ").append(reportedHz.toInt()).append(" Hz reported")
            if (mode != null) {
                if (isNotEmpty()) append(", ")
                append("mode ").append(mode)
            }
            if (cadence != null) {
                if (isNotEmpty()) append(", ")
                append("frames every ").append(String.format(Locale.US, "%.1f", cadence)).append(" ms (")
                    .append((1000.0 / cadence).let { Math.round(it) }).append(" Hz)")
            }
        }
        if (shown.isNotEmpty()) parts += shown
        val stages = jankyStages(samples).take(3)
        if (stages.isNotEmpty()) parts += "janky frames: " + stages.joinToString(", ") { (name, pct) ->
            name + " " + Math.round(pct) + " %"
        }
        return parts.joinToString(" · ").ifEmpty { null }
    }
}
