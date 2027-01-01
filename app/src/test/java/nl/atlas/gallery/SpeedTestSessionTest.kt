package nl.atlas.gallery

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.nio.file.Files
import org.junit.Test

// Dispatchers.Unconfined runs each launch inline until it suspends, so the steps below are deterministic.
class SpeedTestSessionTest {
    @After fun reset() = SpeedTestSession.resetForTest()

    @Test fun runOutlivesTheScreenThatStartedIt() {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        // A screen scope, like Settings' rememberCoroutineScope, that is cancelled when the user leaves.
        val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val gate = CompletableDeferred<Unit>()
        assertTrue(SpeedTestSession.start(appScope) { progress, _ ->
            progress(1, 2, "Library")
            gate.await()
            "report"
        })
        assertEquals("Running step 1 of 2: Library", SpeedTestSession.state.value.progress)
        screenScope.cancel() // leave Settings
        gate.complete(Unit)
        assertFalse(SpeedTestSession.state.value.running)
        assertEquals("report", SpeedTestSession.state.value.report) // still there on return
        appScope.cancel()
    }

    @Test fun externallyCancelledRunKeepsItsActualCancellationReason() {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val gate = CompletableDeferred<Unit>()
        SpeedTestSession.start(appScope) { _, _ ->
            gate.await()
            "unreachable"
        }
        appScope.cancel("Process-owned work was cancelled")
        assertFalse(SpeedTestSession.state.value.running)
        assertTrue(SpeedTestSession.state.value.failed.orEmpty().contains("Process-owned work was cancelled"))
        assertNull(SpeedTestSession.state.value.completedAtMs)
    }

    @Test fun repeatedRestoreDoesNotOverwriteTheLastInMemoryResult() {
        val directory = Files.createTempDirectory("atlas-speed-session-restore").toFile()
        try {
            val store = SpeedTestReportStore.inDirectory(directory)
            store.write("Old completed report", 1790000000000L)
            SpeedTestSession.restoreFromStore(store)
            assertEquals("Old completed report", SpeedTestSession.state.value.report)

            val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            SpeedTestSession.start(appScope) { _, _ -> "New completed report" }
            assertEquals("New completed report", SpeedTestSession.state.value.report)

            // An activity returning from background must not replay old disk state
            // over the process-local result or its completion timestamp.
            SpeedTestSession.restoreFromStore(store)
            assertEquals("New completed report", SpeedTestSession.state.value.report)
            appScope.cancel()
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun secondStartWhileRunningIsIgnored() {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val gate = CompletableDeferred<Unit>()
        assertTrue(SpeedTestSession.start(appScope) { _, _ -> gate.await(); "first" })
        assertFalse(SpeedTestSession.start(appScope) { _, _ -> "second" })
        gate.complete(Unit)
        assertEquals("first", SpeedTestSession.state.value.report)
        appScope.cancel()
    }

    @Test fun stopIsCooperativeAndFailureKeepsRawReason() {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var sawStop = false
        val gate = CompletableDeferred<Unit>()
        SpeedTestSession.start(appScope) { _, stop -> gate.await(); sawStop = stop(); "partial" }
        SpeedTestSession.requestStop()
        assertEquals("Stopping speed test", SpeedTestSession.state.value.progress)
        assertTrue(SpeedTestSession.state.value.stopping)
        gate.complete(Unit)
        assertTrue(sawStop)
        assertEquals("partial", SpeedTestSession.state.value.report)
        assertEquals("Speed test stopped", SpeedTestSession.state.value.progress)
        assertNull(SpeedTestSession.state.value.completedAtMs)

        SpeedTestSession.start(appScope) { _, _ -> throw IllegalStateException("People scope unavailable") }
        assertEquals("IllegalStateException: People scope unavailable", SpeedTestSession.state.value.failed)
        assertNull(SpeedTestSession.state.value.report)
        appScope.cancel()
    }

    @Test fun waitingForForegroundAndNotificationStopUpdateStateTruthfully() {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val gate = CompletableDeferred<Unit>()
        SpeedTestSession.start(appScope) { progress, _ ->
            progress(13, 17, "${SpeedTestSession.WAITING_FOR_FOREGROUND_PREFIX} for on-screen steps")
            gate.await()
            "done"
        }
        assertEquals(
            "${SpeedTestSession.WAITING_FOR_FOREGROUND_PREFIX} for on-screen steps",
            SpeedTestSession.state.value.progress
        )
        assertTrue(SpeedTestSession.currentNotificationState().waitingForForeground)
        assertEquals(
            "Return to Atlas for on-screen steps",
            speedTestNotificationText(SpeedTestSession.currentNotificationState())
        )
        gate.complete(Unit)
        assertEquals("done", SpeedTestSession.state.value.report)
        appScope.cancel()
    }

    @Test fun workerRunAbsentInFreshProcessDoesNotOverwriteRestoredReport() {
        val directory = Files.createTempDirectory("atlas-speed-session-process-death").toFile()
        try {
            val store = SpeedTestReportStore.inDirectory(directory)
            store.write("Earlier completed report", 1790000000000L)
            SpeedTestSession.restoreFromStore(store)
            assertNull(SpeedTestSession.claimWorkerRun())
            assertEquals("Earlier completed report", SpeedTestSession.state.value.report)
            assertEquals(1790000000000L, SpeedTestSession.state.value.completedAtMs)
        } finally {
            directory.deleteRecursively()
        }
    }
    @Test fun processDeathMidRunIsReportedAsInterruptedAndKeepsLastReport() {
        val directory = Files.createTempDirectory("atlas-speed-session-interrupted").toFile()
        try {
            val store = SpeedTestReportStore.inDirectory(directory)
            store.write("Earlier completed report", 1790000000000L)
            store.markRunning(1790000100000L) // the previous process died before it could clear this
            SpeedTestSession.restoreFromStore(store)
            val dump = java.io.File(directory, "left.hprof").apply { writeText("left by the run that ended") }
            SpeedTestSession.reportInterruptedRun(store, dump)
            assertFalse("the heap dump of that run", dump.exists())
            val state = SpeedTestSession.state.value
            assertFalse(state.running)
            assertEquals("Earlier completed report", state.report)
            assertEquals("Speed test was interrupted when Atlas closed. Run it again.", state.progress)
            assertNull(store.readInterrupted()) // reported once, then cleared
            assertNull(SpeedTestSession.claimWorkerRun()) // never auto-restarts the benchmark
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun normalFinishLeavesNoInterruptedMarker() {
        val directory = Files.createTempDirectory("atlas-speed-session-marker-cleared").toFile()
        try {
            val store = SpeedTestReportStore.inDirectory(directory)
            store.markRunning(1790000100000L)
            store.clearRunning()
            SpeedTestSession.reportInterruptedRun(store)
            assertNull(SpeedTestSession.state.value.progress)
        } finally {
            directory.deleteRecursively()
        }
    }
}
