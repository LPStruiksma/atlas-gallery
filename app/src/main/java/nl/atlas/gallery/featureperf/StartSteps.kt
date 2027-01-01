package nl.atlas.gallery.featureperf

import android.os.Process
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLongArray
import nl.atlas.gallery.PerformanceSession

/** The steps of a cold start, in the order a start usually takes them. */
internal enum class StartStep(val key: String, val label: String) {
    ATLAS("start_atlas_ms", "Start: Atlas itself begins"),
    SCREEN("start_screen_ms", "Start: its screen begins"),
    LIBRARY("start_library_ms", "Start: saved photo list read"),
    HANDED("start_handed_ms", "Start: photo list given to the screen"),
    PICTURE("start_picture_ms", "Start: first photo has its picture")
}

/**
 * #603: says for every cold start that counts ("Cold start to cached photos") when each of its steps was
 * reached, so that a speed test shows where the time went. Every time runs from the moment Android made the
 * process. Numbers only, one write a step: the trace for CI ([nl.atlas.gallery.StartupPhaseTrace]) tells more
 * and is off on every phone.
 */
internal class StartSteps(
    private val sinceStartNs: () -> Long,
    private val record: (key: String, ms: Double) -> Unit
) {
    private val times = AtomicLongArray(StartStep.entries.size)
    private var counted = false

    /** Only the first time counts: what comes later belongs to another visit. */
    fun reached(step: StartStep) {
        if (times.get(step.ordinal) != 0L) return
        val at = sinceStartNs()
        if (at !in 1L until LONGEST_NS) return
        val late = synchronized(this) {
            if (!times.compareAndSet(step.ordinal, 0L, at)) return
            counted
        }
        if (late) keep(step, at)
    }

    /** The start reached its first frame with photos, and counts. A step that comes after it is kept as it comes. */
    fun counted() {
        val before = synchronized(this) {
            if (counted) return
            counted = true
            StartStep.entries.map { it to times.get(it.ordinal) }
        }
        before.forEach { (step, at) -> if (at != 0L) keep(step, at) }
    }

    private fun keep(step: StartStep, atNs: Long) = record(step.key, atNs / 1e6)

    private companion object {
        /** As for the cold start itself: a process that did something else first is no start. */
        const val LONGEST_NS = 15_000_000_000L
    }
}

internal val startSteps = StartSteps(
    { SystemClock.elapsedRealtimeNanos() - Process.getStartElapsedRealtime() * 1_000_000L },
    { key, ms -> PerformanceSession.recordStartStep(key, ms) }
)
