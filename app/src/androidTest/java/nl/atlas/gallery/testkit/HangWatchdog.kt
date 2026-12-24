package nl.atlas.gallery.testkit

import android.os.Looper
import android.util.Log
import android.util.Printer
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

/** Logcat tag of [HangWatchdogRule]'s thread dumps. */
const val HANG_LOG_TAG = "ATLAS_HANG"

/**
 * #1632: a test that blocks inside a wait with no time limit of its own (an
 * Espresso or Compose sync loop, a platform call) stalls its whole shard until
 * the job is cancelled, and leaves no record of where it stood. After
 * [limitMs] this logs every thread's stack and the main looper's queue under
 * [HANG_LOG_TAG], then interrupts the test thread so the test fails with the
 * place it was stuck instead of hanging. Make it the OUTER rule, so the inner
 * rules still restore the device. A test that finishes in time pays nothing.
 */
class HangWatchdogRule(private val limitMs: Long = 120_000L) : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val testThread = Thread.currentThread()
            val finished = CountDownLatch(1)
            val fired = AtomicBoolean(false)
            val name = "${description.className.substringAfterLast('.')}#${description.methodName}"
            val dog = Thread({
                try {
                    if (finished.await(limitMs, TimeUnit.MILLISECONDS)) return@Thread
                    fired.set(true)
                    dumpAll("$name passed ${limitMs / 1000} s", testThread)
                    testThread.interrupt()
                    // Still stuck after an interrupt: dump again so the record shows whether
                    // the interrupt moved it, and try once more.
                    if (finished.await(30, TimeUnit.SECONDS)) return@Thread
                    dumpAll("$name still running 30 s after the interrupt", testThread)
                    testThread.interrupt()
                } catch (_: InterruptedException) {
                    // The test ended; nothing to report.
                }
            }, "atlas-hang-watchdog")
            dog.isDaemon = true
            dog.start()
            var failure: Throwable? = null
            try {
                base.evaluate()
            } catch (t: Throwable) {
                failure = t
            } finally {
                finished.countDown()
                dog.interrupt()
            }
            if (fired.get()) {
                Thread.interrupted() // do not carry the flag into the next test
                throw AssertionError("$name ran past the ${limitMs / 1000} s hang watchdog; " +
                    "every thread's stack is in logcat tag $HANG_LOG_TAG", failure)
            }
            failure?.let { throw it }
        }
    }
}

/** Logs every live thread's full stack (test thread and main first) and the main queue. */
internal fun dumpAll(reason: String, testThread: Thread) {
    val stacks = Thread.getAllStackTraces()
    val main = Looper.getMainLooper().thread
    val ordered = listOf(testThread, main) +
        stacks.keys.filter { it !== testThread && it !== main }.sortedBy { it.name }
    log("=== hang dump: $reason; ${stacks.size} threads ===")
    for (thread in ordered) {
        val frames = stacks[thread] ?: thread.stackTrace
        val role = when (thread) {
            testThread -> " [test thread]"
            main -> " [main]"
            else -> ""
        }
        log("thread \"${thread.name}\"$role state=${thread.state} frames=${frames.size}")
        frames.forEach { log("    at $it") }
    }
    log("--- main looper queue ---")
    Looper.getMainLooper().dump(Printer { line -> log(line) }, "  ")
    log("=== end hang dump ===")
}

/**
 * Logcat silently drops the tail of a fast burst (atlas-gallery #1490), so pace the
 * lines: a short park every 20 lines. Not a test wait: this runs on the watchdog thread.
 */
private var logged = 0
private fun log(line: String) {
    // Logcat cuts an entry near 4 KB: split a long line (marked) rather than lose its end.
    line.chunked(1_000).forEachIndexed { i, part ->
        Log.e(HANG_LOG_TAG, if (i == 0) part else "  (cont.) $part")
        if (++logged % 20 == 0) LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(8))
    }
}
