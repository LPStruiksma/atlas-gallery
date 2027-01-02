package nl.atlas.gallery.featureperf

import java.util.Locale

/** #2689: what a finger does in a journey. */
internal enum class MoveKind(val one: String, val more: String) {
    TAP("tap", "taps"), SWIPE("swipe", "swipes"), PINCH("pinch", "pinches"), BACK("Back", "Backs"),
    LETTER("letter", "letters")
}

/** One move, by the moment it was made on the clock of the frames' vsyncs; [what] is a fixed word. */
internal data class Move(val kind: MoveKind, val atNs: Long, val what: String? = null)

/**
 * What the finger waited for: the first new picture after the move, and the screen standing still again.
 * Null when no picture came, or when the next move was made before the screen stood still.
 */
internal data class MoveAnswer(val kind: MoveKind, val firstMs: Double?, val stillMs: Double?, val what: String? = null)

/**
 * #2689: how long the screen takes to answer. Late frames say that a movement stutters; a screen that stands
 * still for a second before it does anything can have none. From the same frames as [FrameStats]. Numbers and
 * fixed words only.
 */
internal object MoveAnswers {
    /** A person sees that the screen waits. */
    const val SLOW_MS = 100.0
    /** And believes that the move was not seen: a second one follows. */
    const val STUCK_MS = 250.0
    private const val STILL_MS = 300.0
    private const val TOLD = 5

    /** Until [endNs] no further frame came: the screen stands still at the end of a journey. */
    fun of(moves: List<Move>, frames: List<FrameSample>, endNs: Long): List<MoveAnswer> {
        val byTime = frames.sortedBy { it.vsyncNs }
        val inOrder = moves.sortedBy { it.atNs }
        return inOrder.mapIndexed { i, move ->
            val after = byTime.dropWhile { it.vsyncNs < move.atNs }
            val next = inOrder.getOrNull(i + 1)?.atNs ?: endNs
            var shownNs = after.firstOrNull()?.let(::shownAt)
            val first = shownNs
            for (frame in after.drop(1)) {
                if ((frame.vsyncNs - shownNs!!) / 1e6 >= STILL_MS) break
                shownNs = maxOf(shownNs, shownAt(frame))
            }
            MoveAnswer(move.kind, first?.let { (it - move.atNs) / 1e6 },
                shownNs?.takeIf { it <= next }?.let { (it - move.atNs) / 1e6 }, move.what)
        }
    }

    private fun shownAt(frame: FrameSample) = frame.vsyncNs + (frame.totalMs * 1e6).toLong()

    /**
     * e.g. `answer on screen: 10 swipes after 9 ms, slowest 640 ms (number 3), still again after 410 ms,
     * slowest 1200 ms; 1 tap after 12 ms, still again after 520 ms`. Medians. Null without a move.
     */
    fun describe(answers: List<MoveAnswer>): String? {
        if (answers.isEmpty()) return null
        return "answer on screen: " + answers.groupBy { it.kind }.map { (kind, of) ->
            val first = of.mapNotNull { it.firstMs }
            val still = of.mapNotNull { it.stillMs }
            val slowest = of.withIndex().maxBy { it.value.firstMs ?: 0.0 }
            "${of.size} ${if (of.size == 1) kind.one else kind.more}" +
                (if (first.isEmpty()) " without a new picture"
                    else " after " + spread(first, slowest.value.what ?: "number ${slowest.index + 1}")) +
                (if (first.size in 1 until of.size) ", ${of.size - first.size} without a new picture" else "") +
                (if (still.isNotEmpty()) ", still again after ${spread(still)}" else "")
        }.joinToString("; ")
    }

    /** The median, and the slowest when there are more. */
    private fun spread(values: List<Double>, slowestIs: String? = null): String {
        val median = whole(FrameStats.percentile(values.toDoubleArray().sortedArray(), 50.0))
        if (values.size == 1) return median
        return "$median, slowest ${whole(values.max())}" + (slowestIs?.let { " ($it)" } ?: "")
    }

    /**
     * Over all steps, by their ids: `96 moves: 7 answered after more than 100 ms, 1 after more than 250 ms;
     * slowest: Back 640 ms in feel_viewer_back, …`. Null when no step made a move.
     */
    fun overall(steps: List<Pair<String, List<MoveAnswer>>>): String? {
        val all = steps.flatMap { (id, answers) -> answers.map { id to it } }
        val timed = all.filter { it.second.firstMs != null }
        if (timed.isEmpty()) return null
        val slow = timed.count { it.second.firstMs!! > SLOW_MS }
        val stuck = timed.count { it.second.firstMs!! > STUCK_MS }
        val told = timed.sortedByDescending { it.second.firstMs }.take(TOLD).joinToString(", ") { (id, a) ->
            a.kind.one + (a.what?.let { " ($it)" } ?: "") + " ${whole(a.firstMs!!)} in $id"
        }
        return "${all.size} moves: $slow answered after more than ${SLOW_MS.toInt()} ms, $stuck after more than " +
            "${STUCK_MS.toInt()} ms" +
            (if (timed.size < all.size) ", ${all.size - timed.size} without a new picture" else "") + "; slowest: $told"
    }

    private fun whole(ms: Double) = String.format(Locale.US, "%.0f ms", ms)
}
