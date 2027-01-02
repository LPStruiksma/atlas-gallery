package nl.atlas.gallery.featureperf

import android.os.Handler
import android.os.Looper
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * PERF-STALL-NAMES-1 (#2606): which code held the main thread while a smoothness journey ran. FrameMetrics
 * say that a frame took 946 ms; a lock, a database read or a call to Android that only the phone has does
 * not show in them.
 *
 * A thread of its own [ask]s [watched] for an answer, again and again. When none comes within [HELD_MS] it
 * notes where [watched] stands, every [LOOK_MS], until the answer. Nothing is noted in shorter holds, so a
 * journey without a long one is measured as it was. Names of functions only, never what they work on.
 */
internal class MainThreadWatch(
    private val watched: Thread,
    private val heldMs: Long = HELD_MS,
    private val lookMs: Long = LOOK_MS,
    private val pauseMs: Long = PAUSE_MS,
    private val ask: (Runnable) -> Unit
) {

    /** Where the thread stood: our own functions on its stack, outermost first, and the one at the very top. */
    data class Place(val own: List<StackTraceElement>, val top: StackTraceElement?, val locked: Boolean)

    /** One stretch of [ms] without an answer, and how often the thread was seen at each place in it. */
    data class Hold(val ms: Double, val seen: Map<Place, Int>)

    /** [found] is called when a hold is noticed, and what it gives with every look at it and, last, its answer. */
    private class Watching(
        val holds: ArrayList<Hold>, val inUse: () -> Boolean, val found: () -> (hold: Hold, over: Boolean) -> Unit
    ) {
        @Volatile var ended = false
    }

    private var watching: Watching? = null
    private var thread: Thread? = null

    fun start() {
        val holds = ArrayList<Hold>()
        begin(Watching(holds, { true }) {
            // In the list from the start: a journey that ends before the answer still has this hold.
            var at = -1
            { hold, _ -> synchronized(holds) { if (at < 0) { at = holds.size; holds += hold } else holds[at] = hold } }
        })
    }

    /**
     * Watches on for as long as [inUse] is true, and keeps nothing itself (#2689): [found] is called when a hold
     * is noticed, and what it gives when that is over. Both on the watch's own thread.
     */
    fun follow(inUse: () -> Boolean, found: () -> (Hold) -> Unit) = begin(Watching(ArrayList(), inUse) {
        found().let { told -> { hold, over -> if (over) told(hold) } }
    })

    private fun begin(now: Watching) {
        stop()
        watching = now
        thread = Thread({ watch(now) }, "atlas-holds").apply { isDaemon = true; start() }
    }

    /** Ends the watch and gives what it saw. Nothing when none was running. */
    fun stop(): List<Hold> {
        val now = watching ?: return emptyList()
        now.ended = true
        thread?.interrupt()
        thread = null
        watching = null
        return synchronized(now.holds) { now.holds.toList() }
    }

    private fun watch(now: Watching) {
        try {
            while (!now.ended) {
                if (!now.inUse()) { Thread.sleep(REST_MS); continue }
                val answer = CountDownLatch(1)
                val asked = System.nanoTime()
                ask { answer.countDown() }
                if (!answer.await(heldMs, TimeUnit.MILLISECONDS)) hold(now, asked, answer)
                Thread.sleep(pauseMs)
            }
        } catch (_: InterruptedException) {
            // stop(): the journey is over.
        }
    }

    private fun hold(now: Watching, asked: Long, answer: CountDownLatch) {
        val seen = LinkedHashMap<Place, Int>()
        val tell = now.found()
        do {
            val place = placeOf(watched.stackTrace, watched.state)
            seen[place] = (seen[place] ?: 0) + 1
            val answered = answer.await(lookMs, TimeUnit.MILLISECONDS)
            tell(Hold((System.nanoTime() - asked) / 1e6, LinkedHashMap(seen)), answered)
        } while (!answered && !now.ended)
    }

    companion object {
        /** Shorter holds are in the frame times; looking at the thread would only make them longer. */
        const val HELD_MS = 100L
        const val LOOK_MS = 25L
        private const val PAUSE_MS = 15L
        private const val REST_MS = 500L
        private const val HOLDS_TOLD = 2
        private const val TOPS_TOLD = 3
        private const val OWN = "nl.atlas.gallery."

        /** The watch over Android's main thread; null where there is none (plain JVM tests). */
        fun ofMainThread(
            heldMs: Long = HELD_MS, lookMs: Long = LOOK_MS, pauseMs: Long = PAUSE_MS
        ): MainThreadWatch? = Looper.getMainLooper()?.let { looper ->
            // Asynchronous: an ordinary message also waits for the next frame, which is no hold.
            val handler = Handler.createAsync(looper)
            MainThreadWatch(looper.thread, heldMs, lookMs, pauseMs) { handler.post(it) }
        }

        fun placeOf(stack: Array<StackTraceElement>, state: Thread.State) = Place(
            own = stack.filter { it.className.startsWith(OWN) }.reversed(),
            top = stack.firstOrNull(),
            locked = state == Thread.State.BLOCKED)

        /**
         * e.g. `main thread held 3 times over 100 ms: 946 ms (71 % in PhotoCache.read:88: Object.wait 71 %),
         * 204 ms (…), 1 shorter`. Null when it was never held that long.
         */
        fun describe(holds: List<Hold>): String? {
            if (holds.isEmpty()) return null
            val told = holds.sortedByDescending { it.ms }.take(HOLDS_TOLD).map { "${whole(it.ms)} ms (${places(it)})" }
            val rest = (holds.size - HOLDS_TOLD).takeIf { it > 0 }?.let { "$it shorter" }
            return "main thread held ${holds.size} ${if (holds.size == 1) "time" else "times"} over $HELD_MS ms: " +
                (told + listOfNotNull(rest)).joinToString(", ")
        }

        /** The innermost function of ours that at least half of the looks found, and what was at the top in it. */
        fun places(hold: Hold): String {
            val all = hold.seen.values.sum()
            fun share(times: Int) = "${whole(100.0 * times / all)} %"
            var inside = hold.seen.entries.toList()
            var depth = 0
            while (true) {
                val next = inside.filter { it.key.own.size > depth }.groupBy { functionOf(it.key.own[depth]) }.values
                    .maxByOrNull { group -> group.sumOf { it.value } } ?: break
                if (next.sumOf { it.value } * 2 < all) break
                inside = next
                depth++
            }
            val own = if (depth == 0) null else {
                val line = inside.groupBy { it.key.own[depth - 1].lineNumber }.maxBy { (_, at) -> at.sumOf { it.value } }.key
                "${share(inside.sumOf { it.value })} in ${functionOf(inside[0].key.own[depth - 1])}" +
                    if (line > 0) ":$line" else ""
            }
            val tops = inside.groupBy { functionOf(it.key.top) + if (it.key.locked) " waiting for a lock" else "" }
                .mapValues { (_, at) -> at.sumOf { it.value } }.entries.sortedByDescending { it.value }
            val rest = (tops.size - TOPS_TOLD).takeIf { it > 0 }?.let { "$it other functions" }
            val told = tops.take(TOPS_TOLD).map { "${it.key} ${share(it.value)}" } + listOfNotNull(rest)
            return listOfNotNull(own, told.joinToString(", ")).joinToString(": ")
        }

        private fun functionOf(e: StackTraceElement?) =
            if (e == null) "no stack" else e.className.substringAfterLast('.') + "." + e.methodName

        private fun whole(v: Double) = String.format(Locale.US, "%.0f", v)
    }
}
