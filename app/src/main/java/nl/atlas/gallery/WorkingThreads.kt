package nl.atlas.gallery

import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * #2689: what every thread that is inside Atlas's own code does at this moment, in the lines of a crash record:
 * names of functions and numbers, nothing of the library. When something holds People up for minutes, its times
 * alone only say that it was held up; this says by what.
 */
internal object WorkingThreads {
    private const val MAX_FRAMES = 20

    /** The main thread first, then the others, without the one that asks. */
    fun now(): List<String> {
        val main = Looper.getMainLooper().thread
        return Thread.getAllStackTraces().entries
            .filter { (thread, frames) -> thread !== Thread.currentThread() && frames.any(::isOwn) }
            .sortedBy { it.key !== main }
            .flatMap { (thread, frames) ->
                listOf((if (thread === main) "Main thread" else "Working thread") + ", ${thread.state}:") +
                    buildString { appendFrames(frames, MAX_FRAMES) }.trimEnd('\n').lines()
            }
    }

    private fun isOwn(frame: StackTraceElement) = frame.className.startsWith(CrashRecordLines.OWN)
}

/** Looks at a step of the speed test that goes on and on, a few times, and keeps what Atlas was doing then. */
internal class LongStepLooks(private val atMs: List<Long> = listOf(60_000L, 300_000L, 900_000L),
                             private val look: () -> List<String> = WorkingThreads::now) {
    private val seen = ArrayList<String>()

    suspend fun <T> during(step: String, run: suspend () -> T): T = coroutineScope {
        val watch = launch(Dispatchers.Default) {
            var waited = 0L
            for (at in atMs) {
                delay(at - waited)
                waited = at
                val lines = look()
                synchronized(seen) { seen += "Still busy after ${at / 1000} s: $step\n" + lines.joinToString("\n") }
            }
        }
        try { run() } finally { watch.cancel() }
    }

    /** Null when no step took that long. */
    fun text(): String? = synchronized(seen) { seen.joinToString("\n\n").ifEmpty { null } }
}
