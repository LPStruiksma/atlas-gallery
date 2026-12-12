package nl.atlas.gallery

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The "Run speed test" run lives here, not in the Settings screen, so leaving
 * Settings (Back, another tab, the viewer) no longer cancels it or drops its
 * report. Before this, the run used the screen's rememberCoroutineScope and
 * `remember` state: leaving Settings cancelled the job and returning showed
 * the idle row again (owner report 2026-12-09).
 *
 * Scope is the app process: Android can still stop a run when the process dies.
 * A completed report is also stored app-privately for the next launch.
 */
internal object SpeedTestSession {
    data class State(
        val running: Boolean = false,
        val progress: String? = null,
        val report: String? = null,
        val failed: String? = null,
        val completedAtMs: Long? = null
    )

    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private val stop = AtomicBoolean(false)
    private var job: Job? = null
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    @Volatile private var reportStore: SpeedTestReportStore? = null

    /** Install once per process; an Activity returning must not reset newer state. */
    @Synchronized fun install(context: Context) {
        if (reportStore != null) return
        val store = SpeedTestReportStore(context.applicationContext)
        reportStore = store
        restoreFromStore(store)
    }

    /** Testable restore boundary. A completed or stopped in-memory run wins over disk. */
    internal fun restoreFromStore(store: SpeedTestReportStore) {
        if (job?.isActive == true || _state.value != State()) return
        try {
            store.read()?.let { saved ->
                if (_state.value == State() && job?.isActive != true) {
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

    /** Starts a run unless one is active. Returns false when a run was already going. */
    fun start(runTest: suspend ((Int, Int, String) -> Unit, () -> Boolean) -> String): Boolean =
        start(scope, runTest)

    internal fun start(
        on: CoroutineScope,
        runTest: suspend ((Int, Int, String) -> Unit, () -> Boolean) -> String
    ): Boolean {
        if (job?.isActive == true) return false
        stop.set(false)
        _state.value = State(running = true, progress = "Starting…")
        job = on.launch {
            try {
                // Cancel is cooperative, so the steps already measured still come back as a report.
                val report = runTest({ step, steps, label ->
                    if (!stop.get()) _state.value = _state.value.copy(progress = "Running step $step of $steps: $label")
                }, { stop.get() })
                // The runner returns measured partial results after cooperative Stop.
                // Keep those results available for diagnostics without presenting them
                // as a completed, restart-persisted benchmark.
                if (stop.get()) {
                    _state.value = State(report = report, progress = "Speed test stopped")
                    return@launch
                }
                val completed = System.currentTimeMillis()
                // Persistence is part of completion; failures remain visible in full.
                try {
                    reportStore?.write(report, completed)
                    _state.value = State(report = report, completedAtMs = completed)
                } catch (failure: Exception) {
                    // Do not lose the completed report because persistence failed.
                    android.util.Log.e("ATLAS_SPEED", "Completed speed-test report save failed", failure)
                    _state.value = State(report = report,
                        failed = "Report not saved for restart: ${failure.stackTraceToString()}",
                        completedAtMs = completed)
                }
            } catch (cancelled: CancellationException) {
                // Cancellation is not a successful completion. Keep the actual
                // cancellation reason visible rather than silently resetting
                // the row to idle.
                _state.value = State(failed = cancelled.stackTraceToString())
                throw cancelled
            } catch (e: Exception) {
                // Raw reason, shown on screen so it can be copied with a screenshot.
                _state.value = State(failed = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
            }
        }
        return true
    }

    fun requestStop() {
        if (job?.isActive != true) return
        stop.set(true)
        _state.value = _state.value.copy(progress = "Stopping after this round…")
    }

    /** Test hook: forget the last run. */
    internal fun resetForTest() {
        job?.cancel()
        job = null
        stop.set(false)
        _state.value = State()
        reportStore = null
    }
}
