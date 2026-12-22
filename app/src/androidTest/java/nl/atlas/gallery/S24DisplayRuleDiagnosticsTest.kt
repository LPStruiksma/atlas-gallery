package nl.atlas.gallery

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.AssumptionViolatedException
import org.junit.Test
import org.junit.runner.RunWith

/**
 * #1368: S24DisplayRule must keep JUnit assumption skips intact (never wrapping
 * AssumptionViolatedException into AssertionError) and must retain full
 * throwables (stack trace, causes, suppressed exceptions) whenever a diagnostic
 * snapshot read fails.
 */
@RunWith(AndroidJUnit4::class)
class S24DisplayRuleDiagnosticsTest {
    @Test fun assumeTrueViolationsPropagateUnchanged() {
        var logged = false
        try {
            evaluateWithTeardownDiagnostics(
                evaluate = { assumeTrue("opt-in benchmark skipped", false) },
                failureSnapshot = { "event=rule-failure" },
                wakeLockHeld = { true },
                history = emptyList(),
                diagnosticErrors = emptyList(),
                logFailure = { _, _ -> logged = true },
            )
            fail("Expected AssumptionViolatedException to propagate")
        } catch (actual: AssumptionViolatedException) {
            assertTrue(actual.message.orEmpty().contains("opt-in benchmark skipped"))
            assertFalse("Assumptions must not be logged as teardown failures", logged)
        }
    }

    @Suppress("DEPRECATION")
    @Test fun internalAssumptionViolationsPropagateUnchanged() {
        val original = org.junit.internal.AssumptionViolatedException("legacy assumption skip")
        var logged = false
        try {
            evaluateWithTeardownDiagnostics(
                evaluate = { throw original },
                failureSnapshot = { "event=rule-failure" },
                wakeLockHeld = { true },
                history = emptyList(),
                diagnosticErrors = emptyList(),
                logFailure = { _, _ -> logged = true },
            )
            fail("Expected internal AssumptionViolatedException to propagate")
        } catch (actual: org.junit.internal.AssumptionViolatedException) {
            assertSame(original, actual)
            assertFalse("Assumptions must not be logged as teardown failures", logged)
        }
    }

    @Test fun diagnosticSnapshotFailuresRetainFullThrowableCauseAndSuppressed() {
        val rootCause = IllegalStateException("accessibility binder died")
        val suppressedError = SecurityException("window token denied")
        val snapshotError = RuntimeException("uiAutomation.windows failed", rootCause).apply {
            addSuppressed(suppressedError)
        }
        val recordedErrors = mutableListOf<DiagnosticReadFailure>()
        val loggedErrors = mutableListOf<Throwable>()

        val fieldValue = readDiagnosticField(
            event = "rule-failure",
            field = "windows",
            onError = { error ->
                recordedErrors += DiagnosticReadFailure("rule-failure", "windows", error)
                loggedErrors += error
            },
            read = { throw snapshotError },
        )

        assertEquals(listOf(snapshotError), loggedErrors)
        assertTrue(fieldValue.contains("RuntimeException: uiAutomation.windows failed"))
        assertTrue(fieldValue.contains("Caused by: java.lang.IllegalStateException: accessibility binder died"))
        assertTrue(fieldValue.contains("Suppressed: java.lang.SecurityException: window token denied"))
        assertTrue(fieldValue.contains("S24DisplayRuleDiagnosticsTest"))

        val testFailure = AssertionError("Activity never becomes requested state [DESTROYED]")
        var loggedDetail = ""
        var loggedCause: Throwable? = null
        try {
            evaluateWithTeardownDiagnostics(
                evaluate = { throw testFailure },
                failureSnapshot = { "event=rule-failure windows=$fieldValue" },
                wakeLockHeld = { true },
                history = listOf("event=paused lifecycle=STARTED"),
                diagnosticErrors = recordedErrors,
                logFailure = { detail, cause ->
                    loggedDetail = detail
                    loggedCause = cause
                },
            )
            fail("Expected wrapped AssertionError")
        } catch (wrapped: AssertionError) {
            assertSame(testFailure, wrapped.cause)
            assertSame(testFailure, loggedCause)
            assertTrue(wrapped.suppressed.contains(snapshotError))
            val message = wrapped.message.orEmpty()
            assertEquals("Original failure: $testFailure", message.lines()[1])
            assertTrue(message.contains("event=rule-failure windows=$fieldValue"))
            assertTrue(message.contains("Diagnostic read failures (1):"))
            assertTrue(message.contains("Caused by: java.lang.IllegalStateException: accessibility binder died"))
            assertTrue(message.contains("Suppressed: java.lang.SecurityException: window token denied"))
            assertTrue(loggedDetail.contains("event=paused lifecycle=STARTED"))
        }
    }

    private val service = "nl.atlas.gallery.AiEditServiceJourneyTest#generateSaveCancelAndRestoreAgainstAFakeService"
    private val provenance = "nl.atlas.gallery.AiEditProvenanceJourneyTest#originalAndTwoSavedEditsRenderSeparatelyAndOpenTheirOwnDetails"
    private val history = mutableListOf<String>()
    private val errors = mutableListOf<DiagnosticReadFailure>()
    private val lines = mutableListOf<String>()
    private val tasks = mutableListOf<Runnable>()
    private val cancelled = mutableListOf<Runnable>()
    private var delayMs = 0L
    private var now = 0L

    private fun observer(id: String, stack: (Thread) -> Array<StackTraceElement> = { it.stackTrace }) =
        FinishingPauseObserver.forTest(id, history, errors, schedule = { delay, task ->
            delayMs = delay
            tasks += task
            val cancel: () -> Unit = { cancelled += task }
            cancel
        }, timestamp = { "wallMs=${1_800_000_000_000L + now} elapsedMs=$now" }, stack = stack, log = { line ->
            lines += line
            android.util.Log.i("ATLAS_S24_DISPLAY", "synthetic $line")
        })

    @Test fun sustainedFinishingPauseLogsBothCompleteStacksOnceEvenAfterRecovery() {
        val reads = mutableListOf<Thread>()
        val frames = Array(150) { StackTraceElement("Synthetic", "frame$it", "Journey.kt", it) }
        val probe = requireNotNull(observer(service) { reads += it; frames })
        val activity = Any()
        try {
            probe.transition("resumed", activity) { false }
            probe.transition("paused", activity) { true }
            probe.transition("stopped", Any()) { true }
            assertTrue(history.isEmpty())
            assertEquals(5_000L, delayMs)
            now += delayMs
            tasks.single().run()
            tasks.single().run()
            probe.transition("resumed", activity) { false }
        } finally {
            probe.close()
        }
        assertEquals(listOf(android.os.Looper.getMainLooper().thread, Thread.currentThread()), reads)
        val capture = history.single()
        assertTrue(capture.contains("test=$service activity=java.lang.Object@"))
        assertTrue(capture.contains("pid=${android.os.Process.myPid()}"))
        assertTrue(capture.startsWith("event=finishing-paused") && capture.substringBefore('\n').endsWith("elapsedMs=5000"))
        assertEquals(4, Regex("""wallMs=\d+ elapsedMs=\d+""").findAll(capture).count())
        assertTrue(capture.indexOf("event=resumed") in 0 until capture.indexOf("event=paused"))
        for ((role, thread) in listOf("main", "evaluation").zip(reads)) {
            assertTrue(capture.contains("$role=name=${thread.name} id=${thread.id} state="))
        }
        assertEquals(2, capture.split(frames.joinToString("") { "\n    at $it" }).size - 1)
        assertEquals(capture, lines.joinToString("\n") { it.substringAfter("] ") })
        assertTrue(errors.isEmpty())
    }

    @Test fun rapidTeardownRecoveryAndExitInvalidateEvenDequeuedTasks() {
        val probe = requireNotNull(observer(provenance))
        val activity = Any()
        probe.transition("paused", activity) { false }
        assertTrue(tasks.isEmpty())
        for (event in listOf("stopped", "destroyed", "resumed")) {
            probe.transition("paused", activity) { true }
            probe.transition(event, activity) { false }
        }
        probe.transition("paused", activity) { true }
        tasks.dropLast(1).forEach { it.run() }
        probe.close()
        probe.transition("paused", activity) { true }
        tasks.forEach { it.run() }
        assertEquals(4, tasks.size)
        assertEquals(tasks, cancelled)
        assertTrue(history.isEmpty() && lines.isEmpty() && errors.isEmpty())
    }

    @Test fun exitDuringMainStackReadPreventsLateEvaluationReadAndPublication() {
        lateinit var probe: FinishingPauseObserver
        val reads = mutableListOf<Thread>()
        probe = requireNotNull(observer(service) {
            reads += it
            probe.close()
            emptyArray()
        })
        probe.transition("paused", Any()) { true }
        tasks.single().run()
        assertEquals(listOf(android.os.Looper.getMainLooper().thread), reads)
        assertTrue(history.isEmpty() && lines.isEmpty() && errors.isEmpty())
    }

    @Test fun unrelatedMethodsNeverArm() {
        assertEquals(null, observer(service.substringBefore('#') + "#uncertainCopyLandscape130"))
        assertEquals(null, observer("other.$provenance"))
    }

    @Test fun failedStackReadPreservesOtherThreadAndOriginalResult() {
        val readError = IllegalStateException("stack denied", SecurityException("cause")).apply {
            addSuppressed(IllegalArgumentException("suppressed"))
        }
        val probe = requireNotNull(observer(provenance) {
            if (it === android.os.Looper.getMainLooper().thread) throw readError
            it.stackTrace
        })
        try {
            probe.transition("paused", Any()) { true }
            tasks.single().run()
        } finally {
            probe.close()
        }
        assertSame(readError, errors.single().error)
        assertTrue(history.single().contains(readError.stackTraceToString().trimEnd()))
        assertTrue(history.single().contains("evaluation=name="))
        assertEquals(history.single(), lines.joinToString("\n") { it.substringAfter("] ") })
        val assumption = AssumptionViolatedException("skip")
        val original = AssertionError("keyboard layout")
        fun evaluate(block: () -> Unit) = evaluateWithTeardownDiagnostics(
            block, { "event=rule-failure" }, { true }, history, errors, { _, _ -> },
        )
        evaluate {}
        assertSame(assumption, runCatching { evaluate { throw assumption } }.exceptionOrNull())
        val wrapped = runCatching { evaluate { throw original } }.exceptionOrNull() as AssertionError
        assertSame(original, wrapped.cause)
        assertSame(readError, wrapped.suppressed.single())
        assertTrue(wrapped.message.orEmpty().contains(history.single()))
    }
}
