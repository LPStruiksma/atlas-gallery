package nl.atlas.gallery

import android.content.Context
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The "Run speed test" run lives here and executes inside [SpeedTestWorker]
 * (expedited foreground WorkManager work with a native progress/Stop
 * notification), so leaving Settings or pressing Home for several minutes does
 * not cancel or drop the run. A completed report is stored app-privately for
 * the next launch.
 */
internal object SpeedTestSession {
    data class State(
        val running: Boolean = false,
        val stopping: Boolean = false,
        val progress: String? = null,
        val report: String? = null,
        val failed: String? = null,
        val completedAtMs: Long? = null,
        val notificationDenied: Boolean = false,
        val foregroundError: String? = null
    )

    internal class ClaimedRun(
        val id: Long,
        val runTest: suspend ((Int, Int, String) -> Unit, () -> Boolean) -> String
    )

    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private val lock = Any()
    private val runIds = AtomicLong(0L)
    private val stop = AtomicBoolean(false)
    private var job: Job? = null
    private var pendingRun: ClaimedRun? = null
    private var activeWorkerRunId: Long? = null
    private var activeNotificationState = SpeedTestNotificationState(preparing = true)
    private var activeNotificationUpdater: ((SpeedTestNotificationState) -> Unit)? = null
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    @Volatile private var appContext: Context? = null
    @Volatile private var reportStore: SpeedTestReportStore? = null

    /** Install once per process; an Activity returning must not reset newer state. */
    @Synchronized fun install(context: Context) {
        if (reportStore != null) return
        val app = context.applicationContext
        appContext = app
        val store = SpeedTestReportStore(app)
        reportStore = store
        restoreFromStore(store)
        reportInterruptedRun(store)
    }

    /**
     * A leftover running marker means the previous process died mid-run (not a
     * normal finish or Stop). Say so truthfully; never auto-restart the benchmark.
     */
    internal fun reportInterruptedRun(
        store: SpeedTestReportStore, heapDump: java.io.File? = appContext?.let(::heapDumpFile)
    ) {
        if (isRunActive()) return
        try {
            val startedAt = store.readInterrupted() ?: return
            heapDump?.delete() // Of a run that ended while it read its own memory.
            Log.w("ATLAS_SPEED", "Previous speed test did not finish (started at $startedAt); process ended mid-run")
            _state.value = _state.value.copy(
                progress = "Speed test was interrupted when Atlas closed. Run it again."
            )
            store.clearRunning()
        } catch (failure: Exception) {
            Log.e("ATLAS_SPEED", "Interrupted speed-test marker handling failed", failure)
        }
    }

    private fun markRunStarted() {
        try {
            reportStore?.markRunning(System.currentTimeMillis())
        } catch (failure: Exception) {
            Log.e("ATLAS_SPEED", "Could not record the running speed test", failure)
        }
    }

    private fun markRunSettled() {
        try {
            reportStore?.clearRunning()
        } catch (failure: Exception) {
            Log.e("ATLAS_SPEED", "Could not clear the running speed-test marker", failure)
        }
    }

    /** Testable restore boundary. A completed or stopped in-memory run wins over disk. */
    internal fun restoreFromStore(store: SpeedTestReportStore) {
        if (isRunActive() || _state.value != State()) return
        try {
            store.read()?.let { saved ->
                if (_state.value == State() && !isRunActive()) {
                    _state.value = State(report = saved.report, completedAtMs = saved.completedAtMs)
                }
            }
        } catch (failure: Exception) {
            // A corrupt saved report cannot prevent Atlas startup. Preserve the full reason.
            android.util.Log.e("ATLAS_SPEED", "Saved speed-test report restore failed", failure)
            if (_state.value == State()) {
                _state.value = State(failed = failure.stackTraceToString())
            }
        }
    }

    private fun isRunActive(): Boolean = synchronized(lock) {
        job?.isActive == true || pendingRun != null || activeWorkerRunId != null
    }

    /** Starts a foreground WorkManager run when installed, or an in-process scope run in JVM tests. */
    fun start(runTest: suspend ((Int, Int, String) -> Unit, () -> Boolean) -> String): Boolean {
        val ctx = appContext ?: return start(scope, runTest = runTest)
        val claimed = synchronized(lock) {
            if (job?.isActive == true || pendingRun != null || activeWorkerRunId != null) return false
            stop.set(false)
            val id = runIds.incrementAndGet()
            val next = ClaimedRun(id, runTest)
            pendingRun = next
            activeNotificationState = SpeedTestNotificationState(preparing = true)
            _state.value = State(
                running = true,
                progress = "Preparing speed test",
                notificationDenied = !ForegroundWorkSupport.areNotificationsEnabled(ctx)
            )
            next
        }
        markRunStarted()
        return try {
            SpeedTestWorkScheduler.enqueue(ctx)
            true
        } catch (error: Exception) {
            // WorkManager unavailable (for example an isolated test harness): keep full reason and fall back.
            android.util.Log.w("ATLAS_SPEED", "WorkManager enqueue failed; falling back to process scope", error)
            synchronized(lock) {
                if (pendingRun?.id == claimed.id) pendingRun = null
            }
            markRunSettled()
            start(scope, foregroundError = error.stackTraceToString(), runTest = runTest)
        }
    }

    internal fun start(
        on: CoroutineScope,
        foregroundError: String? = null,
        runTest: suspend ((Int, Int, String) -> Unit, () -> Boolean) -> String
    ): Boolean {
        val id = synchronized(lock) {
            if (job?.isActive == true || pendingRun != null || activeWorkerRunId != null) return false
            stop.set(false)
            activeNotificationState = SpeedTestNotificationState(preparing = true)
            _state.value = State(
                running = true,
                progress = "Preparing speed test",
                foregroundError = foregroundError
            )
            runIds.incrementAndGet()
        }
        job = on.launch {
            executeBody(id, runTest, isWorkerStopped = { false }, onNotificationState = null)
        }
        return true
    }

    internal fun currentNotificationState(): SpeedTestNotificationState = synchronized(lock) {
        activeNotificationState
    }

    internal fun claimWorkerRun(): ClaimedRun? = synchronized(lock) {
        val run = pendingRun ?: return null
        pendingRun = null
        activeWorkerRunId = run.id
        run
    }

    internal fun updateForegroundStatus(
        runId: Long,
        notificationsEnabled: Boolean,
        foregroundError: String?
    ) {
        synchronized(lock) {
            if (activeWorkerRunId != runId) return
            _state.value = _state.value.copy(
                notificationDenied = !notificationsEnabled,
                foregroundError = foregroundError ?: _state.value.foregroundError
            )
        }
    }

    internal suspend fun executeClaimedRun(
        run: ClaimedRun,
        isWorkerStopped: () -> Boolean,
        onNotificationState: (SpeedTestNotificationState) -> Unit
    ) {
        synchronized(lock) {
            activeNotificationUpdater = onNotificationState
            if (stop.get()) {
                val stopping = SpeedTestNotificationState(stopping = true)
                activeNotificationState = stopping
                onNotificationState(stopping)
            }
        }
        try {
            executeBody(run.id, run.runTest, isWorkerStopped, onNotificationState)
        } finally {
            markRunSettled()
            synchronized(lock) {
                if (activeWorkerRunId == run.id) {
                    activeWorkerRunId = null
                    activeNotificationUpdater = null
                }
            }
        }
    }

    private suspend fun executeBody(
        runId: Long,
        runTest: suspend ((Int, Int, String) -> Unit, () -> Boolean) -> String,
        isWorkerStopped: () -> Boolean,
        onNotificationState: ((SpeedTestNotificationState) -> Unit)?
    ) {
        try {
            // Cancel is cooperative, so the steps already measured still come back as a report.
            val report = runTest({ step, steps, label ->
                if (!stop.get() && !isWorkerStopped()) {
                    val waiting = label.startsWith(WAITING_FOR_FOREGROUND_PREFIX)
                    val progressLine = if (waiting) label else "Running step $step of $steps: $label"
                    val notifState = SpeedTestNotificationState(
                        step = step,
                        steps = steps,
                        detail = label,
                        waitingForForeground = waiting
                    )
                    synchronized(lock) {
                        activeNotificationState = notifState
                    }
                    _state.value = _state.value.copy(progress = progressLine)
                    onNotificationState?.invoke(notifState)
                }
            }, { stop.get() || isWorkerStopped() })
            // The runner returns measured partial results after cooperative Stop.
            // Keep those results available for diagnostics without presenting them
            // as a completed, restart-persisted benchmark.
            if (stop.get() || isWorkerStopped()) {
                _state.value = State(report = report, progress = "Speed test stopped")
                return
            }
            val completed = System.currentTimeMillis()
            // Persistence is part of completion; failures remain visible in full.
            try {
                reportStore?.write(report, completed)
                _state.value = State(report = report, completedAtMs = completed)
            } catch (failure: Exception) {
                // Do not lose the completed report because persistence failed.
                android.util.Log.e("ATLAS_SPEED", "Completed speed-test report save failed", failure)
                _state.value = State(
                    report = report,
                    failed = "Report not saved for restart: ${failure.stackTraceToString()}",
                    completedAtMs = completed
                )
            }
        } catch (cancelled: CancellationException) {
            if (stop.get() || isWorkerStopped()) {
                finishStoppedByWorker(runId)
            } else {
                // Cancellation is not a successful completion. Keep the actual
                // cancellation reason visible rather than silently resetting
                // the row to idle.
                finishCancelledExternally(runId, cancelled)
            }
            throw cancelled
        } catch (e: Exception) {
            // Raw reason, shown on screen so it can be copied with a screenshot.
            _state.value = State(failed = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        }
    }

    internal fun finishStoppedByWorker(runId: Long) {
        synchronized(lock) {
            if (activeWorkerRunId != null && activeWorkerRunId != runId) return
            if (activeWorkerRunId == runId) {
                activeWorkerRunId = null
                activeNotificationUpdater = null
            }
            _state.value = State(report = _state.value.report, progress = "Speed test stopped")
        }
    }

    internal fun finishCancelledExternally(runId: Long, cancelled: CancellationException) {
        synchronized(lock) {
            if (activeWorkerRunId != null && activeWorkerRunId != runId) return
            if (activeWorkerRunId == runId) {
                activeWorkerRunId = null
                activeNotificationUpdater = null
            }
            _state.value = State(failed = cancelled.stackTraceToString())
        }
    }

    fun requestStop() {
        var cancelQueued = false
        var updater: ((SpeedTestNotificationState) -> Unit)? = null
        synchronized(lock) {
            if (job?.isActive != true && pendingRun == null && activeWorkerRunId == null) return
            stop.set(true)
            val stoppingState = SpeedTestNotificationState(stopping = true)
            activeNotificationState = stoppingState
            if (pendingRun != null && activeWorkerRunId == null) {
                // Stopped before WorkManager launched doWork(): finish immediately.
                pendingRun = null
                cancelQueued = true
                _state.value = State(progress = "Speed test stopped")
            } else {
                _state.value = _state.value.copy(stopping = true, progress = "Stopping speed test")
                updater = activeNotificationUpdater
            }
        }
        if (cancelQueued) {
            markRunSettled()
            appContext?.let {
                try {
                    SpeedTestWorkScheduler.cancel(it)
                } catch (failure: Exception) {
                    Log.w("ATLAS_SPEED", "Cancelling the queued speed-test work failed", failure)
                }
                SpeedTestWorker.clearNotification(it)
            }
        } else {
            updater?.invoke(SpeedTestNotificationState(stopping = true))
        }
    }

    /** Test hook: forget the last run. */
    internal fun resetForTest() {
        val ctx = appContext
        synchronized(lock) {
            job?.cancel()
            job = null
            pendingRun = null
            activeWorkerRunId = null
            activeNotificationUpdater = null
            activeNotificationState = SpeedTestNotificationState(preparing = true)
            stop.set(false)
            _state.value = State()
            reportStore = null
        }
        if (ctx != null) {
            try {
                SpeedTestWorkScheduler.cancel(ctx)
            } catch (failure: Exception) {
                Log.w("ATLAS_SPEED", "Cancelling speed-test work in test reset failed", failure)
            }
            SpeedTestWorker.clearNotification(ctx)
        }
    }

    internal const val WAITING_FOR_FOREGROUND_PREFIX = "Waiting for Atlas to open"
}

