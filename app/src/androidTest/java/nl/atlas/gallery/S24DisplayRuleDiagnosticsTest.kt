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
}
