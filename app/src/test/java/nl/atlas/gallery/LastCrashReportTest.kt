package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class LastCrashReportTest {
    @get:Rule val folder = TemporaryFolder()

    private val sample = "Last native/PSS sample (current process): native_heap_mib=64 pss_mib=128 captured_ms=1000"
    private val exit = ProcessExitFact(1_700_000_000_000L, "low_memory", 131072L, 262144L)

    @Test fun noCrashOrExitRemainsEmptyEvenWithMemory() {
        val evidence = formatCrashEvidence(null, emptyList())
        assertNull(evidence)
        assertNull(withCrashMemoryContext(evidence) { null })
        assertNull(withCrashMemoryContext(evidence) { sample })
    }

    @Test fun actualCrashAndExitReportsKeepCompleteEvidenceWithOrWithoutMemory() {
        val crash = formatCrashReport(1_700_000_000_001L, "0.3.0", "main", IllegalStateException())
        val exitReport = formatProcessExits(listOf(exit)).trimEnd('\n')
        val cases = listOf(
            Triple(crash, emptyList<ProcessExitFact>(), crash.trimEnd('\n')),
            Triple(null, listOf(exit), exitReport),
            Triple(crash, listOf(exit), crash.trimEnd('\n') + "\n\n" + exitReport)
        )
        for ((record, exits, expected) in cases) {
            val evidence = formatCrashEvidence(record, exits)
            assertEquals(expected, evidence)
            assertEquals(expected, withCrashMemoryContext(evidence) { null })
            assertEquals(expected + "\n\n" + sample, withCrashMemoryContext(evidence) { sample })
        }
    }

    @Test fun fullEvidenceSnapshotIgnoresOnlyMutableMemoryContext() {
        val store = CrashReportStore(folder.newFolder().resolve("last.txt"))
        fun snapshot(exits: List<ProcessExitFact> = listOf(exit)) =
            formatCrashEvidence(store.read(), exits)
        fun report(at: Long, handled: Boolean) =
            formatCrashReport(at, "0.3.0", "background", IllegalStateException(), handled = handled)

        val exitsOnly = snapshot()
        store.writeFatal(report(1_700_000_000_001L, false))
        val fatal = snapshot()
        assertNotEquals(exitsOnly, fatal)
        store.writeHandled(report(1_700_000_000_002L, true))
        val both = snapshot()
        assertNotEquals(fatal, both)
        assertTrue(requireNotNull(both).contains("Latest handled failure"))
        assertTrue(both.orEmpty().contains("Outcome: handled, app kept running"))
        assertTrue(both.orEmpty().contains(requireNotNull(fatal).substringBefore("\n\nRecent app exits")))
        assertTrue(both.orEmpty().contains(formatProcessExits(listOf(exit)).trimEnd('\n')))

        val beforeDisplay = withCrashMemoryContext(both) { sample }
        val afterEvidence = snapshot()
        val afterDisplay = withCrashMemoryContext(afterEvidence) {
            sample.replace("pss_mib=128", "pss_mib=192")
        }
        assertNotEquals(beforeDisplay, afterDisplay)
        assertEquals(both, afterEvidence)

        store.writeHandled(report(1_700_000_000_003L, true))
        val changedHandled = snapshot()
        assertNotEquals(both, changedHandled)
        store.writeFatal(report(1_700_000_000_004L, false))
        val changedFatal = snapshot()
        assertNotEquals(changedHandled, changedFatal)
        assertNotEquals(changedFatal, snapshot(listOf(exit.copy(timestampMillis = exit.timestampMillis + 1), exit)))
    }

    @Test fun redactsExceptionMessageFileNamesAndUnknownFrames() {
        val error = IllegalStateException("content://media/private/Jane-Doe.jpg /sdcard/DCIM/secret.jpg")
        error.stackTrace = arrayOf(
            StackTraceElement("nl.atlas.gallery.PhotoDnaHostKt", "planPhotoDna", "/sdcard/secret-name.jpg", 123),
            StackTraceElement("com.example.JaneDoe", "privateName", "content://secret", 20),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 55)
        )
        val report = formatCrashReport(1_700_000_000_000L, "0.3.0", "background", error)
        assertTrue(report.contains("Exception: java.lang.IllegalStateException"))
        assertTrue(report.contains("nl.atlas.gallery.PhotoDnaHostKt.planPhotoDna:123"))
        assertTrue(report.contains("android.os.Handler.dispatchMessage:55"))
        assertFalse(report.contains("Jane"))
        assertFalse(report.contains("secret"))
        assertFalse(report.contains("content://"))
        assertFalse(report.contains("/sdcard/"))
        assertFalse(report.contains("com.example"))
        assertFalse(report.contains("Handler.java"))
    }

    @Test fun unknownVersionAndThreadLabelsCannotLeakPrivateValues() {
        val report = formatCrashReport(
            1_700_000_000_000L, "1.0 content://private", "person-name/private",
            RuntimeException("private")
        )
        assertTrue(report.contains("Version: unknown"))
        assertTrue(report.contains("Thread: background"))
        assertFalse(report.contains("person-name"))
        assertFalse(report.contains("content://"))
        assertFalse(report.contains("private"))
    }

    @Test fun stackCaptureIsBoundedAndNoCauseMessagesAreIncluded() {
        val cause = RuntimeException("face-123")
        val error = IllegalStateException("photo-456", cause)
        error.stackTrace = Array(1000) { index ->
            StackTraceElement("nl.atlas.gallery.MainActivity", "render", "name.jpg", index)
        }
        val report = formatCrashReport(1_700_000_000_000L, "0.3.0", "main", error)
        assertTrue(report.contains("Thread: main"))
        assertTrue(report.contains("Caused by: java.lang.RuntimeException"))
        assertFalse(report.contains("face-123"))
        assertFalse(report.contains("photo-456"))
        assertTrue(report.lines().count { it.startsWith("  at ") } <= 48)
        assertTrue(report.length <= 8_192)
    }
}
