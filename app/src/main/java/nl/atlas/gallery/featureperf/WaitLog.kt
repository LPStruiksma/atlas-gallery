package nl.atlas.gallery.featureperf

import android.util.Log
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * #2689: what a person waited for while using Atlas. The speed test drives the same journeys every time; a screen
 * that freezes once an hour, in the evening, with the scan running beside it, is not in it.
 *
 * Kept per version in a small file: for each screen how long it took to answer a move, and the longest times that
 * the main thread was held, with the code it stood in. Numbers, times, fixed words and names of functions only.
 * Everything happens on [own], one thread: a move only hands in its number.
 */
internal class WaitLog(
    private val file: File,
    private val version: String,
    private val own: ExecutorService,
    private val wallMs: () -> Long = System::currentTimeMillis
) {
    /** The moves on one screen by how long it took to answer them. */
    private class Answers(var moves: Int = 0, var slow: Int = 0, var stuck: Int = 0, var second: Int = 0, var longestMs: Long = 0) {
        fun add(ms: Long) {
            moves++
            if (ms > MoveAnswers.SLOW_MS) slow++
            if (ms > MoveAnswers.STUCK_MS) stuck++
            if (ms > 1_000) second++
            longestMs = maxOf(longestMs, ms)
        }

        fun words() = "${moves.of("move")}, answered after more than 100 ms: $slow, 250 ms: $stuck, 1 s: $second, " +
            "longest $longestMs ms"
    }

    /** One version of Atlas: an update starts from nothing, so that the two compare. */
    private class Version(val name: String, val since: Long) {
        val screens = LinkedHashMap<String, Answers>()
        var holds = 0
        var heldMs = 0L
        var longestMs = 0L
        var leftOut = 0
    }

    private class Hold(val at: Long, val version: String, val ms: Long, val words: String)

    private val versions = ArrayList<Version>()
    private val holds = ArrayList<Hold>()
    private var read = false
    private var writtenAt = 0L
    private var changed = false

    /** The screen answered a move after [ms]. */
    fun answered(screen: String, ms: Long) = change { at -> current(at).screens.getOrPut(screen, ::Answers).add(ms) }

    /** The main thread was held for [ms]; [words] say where, after what, and in which code. */
    fun held(ms: Long, words: String) {
        change(now = ms >= 1_000) { at ->
            current(at).let { it.holds++; it.heldMs += ms; it.longestMs = maxOf(it.longestMs, ms) }
            holds += Hold(at, version, ms, words.replace('\n', ' '))
            // The newest always stay; of those before them the longest.
            if (holds.size > KEPT) holds.removeAt((0 until holds.size - NEWEST).minBy { holds[it].ms })
        }
    }

    /** A move made in a hold was left out (#2688). */
    fun leftOut() = change { at -> current(at).leftOut++ }

    /** Atlas left the screen. */
    fun save() = own.execute { if (changed) write() }

    /** Name and text of each line of the diagnostics, this version first. */
    fun lines(): List<Pair<String, String>> = ask {
        versions.asReversed().flatMap { v ->
            listOf("Waiting in normal use, ${v.name}" to total(v)) +
                v.screens.entries.sortedByDescending { it.value.stuck }.map { (screen, a) ->
                    "Waiting in normal use, ${v.name}, $screen" to a.words()
                }
        } + holds.asReversed().map { h ->
            "Held ${Instant.ofEpochMilli(h.at).truncatedTo(ChronoUnit.SECONDS)}, ${h.version}" to "${h.ms} ms ${h.words}"
        }
    } ?: listOf("Waiting in normal use" to "not read: the record was busy for $ASK_S s")

    /** This version in one line; null before the first move. */
    fun summary(): String? = ask { versions.lastOrNull { it.name == version }?.let(::total) }

    private fun total(v: Version): String {
        val all = Answers()
        for (a in v.screens.values) {
            all.moves += a.moves; all.slow += a.slow; all.stuck += a.stuck; all.second += a.second
            all.longestMs = maxOf(all.longestMs, a.longestMs)
        }
        return "since ${Instant.ofEpochMilli(v.since).truncatedTo(ChronoUnit.SECONDS)} ${all.words()}; main thread held " +
            "$HELD_MS ms or longer ${v.holds.of("time")}" +
            (if (v.holds > 0) String.format(Locale.US, ", %.1f s together, longest %d ms", v.heldMs / 1000.0, v.longestMs) else "") +
            "; ${v.leftOut.of("move")} made in a hold left out"
    }

    private fun current(at: Long): Version = versions.lastOrNull { it.name == version } ?: Version(version, at).also {
        versions += it
        while (versions.size > VERSIONS) versions.removeAt(0)
    }

    /** [change] gets the time at which it was asked for. */
    private fun change(now: Boolean = false, change: (Long) -> Unit) {
        val at = wallMs()
        own.execute {
            readOnce()
            change(at)
            changed = true
            if (now || at - writtenAt !in 0 until WRITE_EVERY_MS) write()
        }
    }

    private fun <T> ask(question: () -> T): T? {
        val answer = own.submit(Callable { readOnce(); question() })
        return try {
            answer.get(ASK_S, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            null
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    // ---- The file: a line per version, per screen and per hold ------------------------------------

    private fun readOnce() {
        if (read) return
        read = true
        try {
            if (file.isFile) file.forEachLine(action = ::readLine)
        } catch (e: IOException) {
            Log.w("ATLAS_HOLD", "waits not read", e)
        }
    }

    /** A line that this version cannot read is left out. */
    private fun readLine(line: String) {
        val at = line.split('\t')
        fun n(i: Int) = at[i].toLong()
        runCatching {
            when (at[0]) {
                "version" -> versions += Version(at[1], n(2)).apply {
                    holds = n(3).toInt(); heldMs = n(4); longestMs = n(5); leftOut = n(6).toInt()
                }
                "screen" -> versions.last().screens[at[1]] =
                    Answers(n(2).toInt(), n(3).toInt(), n(4).toInt(), n(5).toInt(), n(6))
                "held" -> holds += Hold(n(1), at[2], n(3), at[4])
            }
        }.onFailure { Log.w("ATLAS_HOLD", "a line of the waits not read", it) }
    }

    private fun write() {
        writtenAt = wallMs()
        val text = buildString {
            for (v in versions) {
                line("version", v.name, v.since, v.holds, v.heldMs, v.longestMs, v.leftOut)
                for ((screen, a) in v.screens) line("screen", screen, a.moves, a.slow, a.stuck, a.second, a.longestMs)
            }
            for (h in holds) line("held", h.at, h.version, h.ms, h.words.replace('\t', ' '))
        }
        try {
            val next = File(file.path + ".tmp")
            next.writeText(text)
            if (!next.renameTo(file)) throw IOException("cannot move ${next.name} into place")
            changed = false
        } catch (e: IOException) {
            Log.w("ATLAS_HOLD", "waits not written", e)
        }
    }

    private fun StringBuilder.line(vararg parts: Any) { append(parts.joinToString("\t")).append('\n') }

    companion object {
        /** Shorter holds are in the answers of their screen. */
        const val HELD_MS = 250L
        private const val VERSIONS = 3
        private const val KEPT = 40
        private const val NEWEST = 15
        private const val WRITE_EVERY_MS = 30_000L
        private const val ASK_S = 5L

        private fun Int.of(one: String) = "$this $one${if (this == 1) "" else "s"}"
    }
}
