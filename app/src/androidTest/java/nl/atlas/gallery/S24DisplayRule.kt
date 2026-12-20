package nl.atlas.gallery

import android.app.Activity
import android.app.Application
import android.graphics.Insets
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.WindowInsets
import android.view.WindowManager
import androidx.lifecycle.LifecycleOwner
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.IdentityHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Renders at the owner's Galaxy S24+ size (1080×2340, density 450) for the
 * test. Shared by evidence tests. [landscape] turns the phone sideways
 * (2340×1080).
 *
 * The emulator's launcher owns the navigation bar and rebuilds it after
 * every display change, on its own schedule, 0.4 to 3.4 s later. Until then
 * the bar keeps its old pixel height (126 px = 48 dp at 420 dpi; 135 px at
 * 450), and a test that measures in between sees its content area move by
 * 3.2 dp (#968). Each rebuild also destroys a render context, which on this
 * emulator can block for good and takes the launcher down (#1110).
 *
 * So the display is changed as rarely as possible. The CI shard script puts
 * the emulator at 1080×2340, 450 dpi once, before the suite; the rule then
 * finds the display it wants and touches nothing. Only when the display is
 * something else (the landscape tests, a local run) does the rule change it,
 * wait for the navigation bar to reach its height at the new density, and
 * afterwards put back exactly what it found.
 *
 * The rule also keeps the test display awake until the inner Compose rule has
 * closed its ActivityScenario. Long Compose-only journeys may perform no
 * physical input for longer than the emulator's screen-off timeout; if the
 * display sleeps, Android can leave the Activity PAUSED and teardown cannot
 * observe DESTROYED. The wake lock is test-APK-only and released after inner-rule
 * teardown. Lifecycle, power, focus, IME and accessibility-window state are
 * retained in a thrown teardown diagnostic.
 */
internal class S24DisplayRule(private val landscape: Boolean = false) : TestRule {
    @Suppress("DEPRECATION")
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val application = instrumentation.targetContext.applicationContext as Application
                val power = application.getSystemService(PowerManager::class.java)
                val wakeLock = power.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "nl.atlas.gallery:" + description.className + "." + description.methodName
                ).apply { setReferenceCounted(false) }
                val history = CopyOnWriteArrayList<String>()
                val diagnosticErrors = CopyOnWriteArrayList<DiagnosticReadFailure>()
                val testId = "${description.className}#${description.methodName}"
                fun captureField(event: String, field: String, read: () -> Any?): String =
                    readDiagnosticField(
                        event = event,
                        field = field,
                        onError = { error ->
                            diagnosticErrors += DiagnosticReadFailure(event, field, error)
                            Log.w(TAG, "snapshot($event) failed to read $field for $testId", error)
                        },
                        read = read,
                    )
                fun snapshot(event: String, activity: Activity? = null): String {
                    val interactive = captureField(event, "interactive") { power.isInteractive }
                    val focus = captureField(event, "windowFocus") {
                        activity?.window?.decorView?.hasWindowFocus()
                    }
                    val ime = captureField(event, "imeVisible") {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            activity?.window?.decorView?.rootWindowInsets
                                ?.isVisible(WindowInsets.Type.ime())
                        } else false
                    }
                    val lifecycle = captureField(event, "lifecycle") {
                        (activity as? LifecycleOwner)?.lifecycle?.currentState?.name
                            ?: "not-a-LifecycleOwner"
                    }
                    val finishing = captureField(event, "finishing") { activity?.isFinishing }
                    val windows = captureField(event, "windows") {
                        interactiveUiAutomation().windows.joinToString(
                            prefix = "[", postfix = "]", separator = ";"
                        ) { window ->
                            "type=${window.type},title=${window.title},active=${window.isActive}," +
                                "focused=${window.isFocused}"
                        }
                    }
                    return "event=$event test=$testId " +
                        "pid=${Process.myPid()} interactive=$interactive wakeLockHeld=${wakeLock.isHeld} " +
                        "activity=${activity?.javaClass?.name ?: "none"} lifecycle=$lifecycle " +
                        "finishing=$finishing windowFocus=$focus imeVisible=$ime windows=$windows"
                }
                val observer = FinishingPauseObserver.forTest(testId, history, diagnosticErrors)
                fun record(event: String, activity: Activity) {
                    if (activity is LifecycleOwner) {
                        observer?.transition(event, activity) { activity.isFinishing }
                        val line = snapshot(event, activity)
                        history += line
                        Log.i(TAG, line)
                    }
                }
                val callbacks = object : Application.ActivityLifecycleCallbacks {
                    override fun onActivityCreated(activity: Activity, state: Bundle?) =
                        record("created", activity)
                    override fun onActivityStarted(activity: Activity) =
                        record("started", activity)
                    override fun onActivityResumed(activity: Activity) =
                        record("resumed", activity)
                    override fun onActivityPaused(activity: Activity) =
                        record("paused", activity)
                    override fun onActivityStopped(activity: Activity) =
                        record("stopped", activity)
                    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) =
                        record("save-instance-state", activity)
                    override fun onActivityDestroyed(activity: Activity) =
                        record("destroyed", activity)
                }

                application.registerActivityLifecycleCallbacks(callbacks)
                try {
                    evaluateWithTeardownDiagnostics(
                        evaluate = {
                            wakeLock.acquire()
                            check(wakeLock.isHeld) { "S24DisplayRule could not hold its screen wake lock" }
                            Log.i(TAG, snapshot("rule-start") +
                                " runner=${instrumentation.javaClass.name} args=${InstrumentationRegistry.getArguments()}")

                            val wanted = DisplayMode(if (landscape) "2340x1080" else "1080x2340", 450)
                            val found = readDisplay("before ${description.methodName}")
                            if (found == null) {
                                // What cannot be read cannot be put back. The display is left
                                // exactly as it is; readDisplay has logged the commands' output.
                                Log.w(TAG, "display state unreadable; not changed, the test runs on the display as it is")
                                base.evaluate()
                                return@evaluateWithTeardownDiagnostics
                            }
                            if (found.mode == wanted) {
                                Log.i(TAG, "display already $wanted, navigation bar ${navigationBar()}; not changed")
                                base.evaluate()
                                return@evaluateWithTeardownDiagnostics
                            }
                            changeDisplay("wm size ${wanted.size}", "wm density ${wanted.density}")
                            try {
                                base.evaluate()
                            } finally {
                                // Awaited too: the next test must not start on a bar that is
                                // still on its way back (run 46357275671: reset at 43.9 s,
                                // next change at 44.1 s, old bar until 45.3 s). An override
                                // that was there before is restored, not reset.
                                changeDisplay(
                                    if (found.sizeOverridden) "wm size ${found.mode.size}" else "wm size reset",
                                    if (found.densityOverridden) "wm density ${found.mode.density}"
                                    else "wm density reset")
                            }
                        },
                        failureSnapshot = { snapshot("rule-failure") },
                        wakeLockHeld = { wakeLock.isHeld },
                        history = history,
                        diagnosticErrors = diagnosticErrors,
                        logFailure = { detail, cause ->
                            Log.e(TAG, "S24 display / ActivityScenario teardown failed: $detail", cause)
                        },
                    )
                } finally {
                    observer?.close()
                    try {
                        application.unregisterActivityLifecycleCallbacks(callbacks)
                    } finally {
                        if (wakeLock.isHeld) wakeLock.release()
                    }
                    Log.i(TAG, snapshot("rule-end") +
                        " wakeLockReleased=${!wakeLock.isHeld}")
                }
            }
        }

    private fun changeDisplay(vararg commands: String) {
        val displayBefore = readDisplay("before ${commands.joinToString("; ")}")?.mode
        val barBefore = navigationBar()
        commands.forEach { shell(it) }
        runCatching { awaitNavigationBarRescaled(displayBefore, barBefore) }
            .onFailure { Log.w(TAG, "navigation bar wait failed", it) }
    }

    /**
     * Never fails a test: when the bar cannot be read, has no size, or does
     * not arrive in time, this logs what it saw and lets the test run.
     *
     * The target is the height this process has already seen settled for
     * the new display, or else the height before the change scaled by the
     * density ratio.
     */
    private fun awaitNavigationBarRescaled(displayBefore: DisplayMode?, barBefore: Insets?) {
        val displayNow = readDisplay("after the change")?.mode
        val start = SystemClock.uptimeMillis()
        if (displayBefore == null || displayNow == null) {
            Log.w(TAG, "navigation bar not awaited: display $displayBefore -> $displayNow, bar $barBefore")
            return
        }
        if (displayBefore == displayNow) return
        val known = settled[displayNow]
        // Only the very first reading is trusted as settled: no rule has
        // changed the display yet. Recorded before the wait, so a launcher
        // that is already hung cannot make the next target scale from a
        // stale bar (run 46462001524 computed 118 px that way).
        if (settled.isEmpty()) barBefore?.longestSide()?.takeIf { it > 0 }
            ?.let { settled[displayBefore] = it }
        val basis = settled[displayBefore] ?: barBefore?.longestSide() ?: 0
        val expected = known
            ?: Math.round(basis.toFloat() * displayNow.density / displayBefore.density)
        if (expected == 0) {
            Log.w(TAG, "navigation bar not awaited: display $displayBefore -> $displayNow, bar $barBefore")
            return
        }
        var last: Insets? = barBefore
        while (SystemClock.uptimeMillis() - start < TIMEOUT_MS) {
            last = navigationBar()
            val now = last?.longestSide()
            if (now != null && kotlin.math.abs(now - expected) <= 1) {
                settled[displayNow] = now
                Log.i(TAG, "navigation bar rescaled: display $displayBefore -> $displayNow, " +
                    "bar $barBefore -> $last, target=$expected " +
                    "(${if (known != null) "seen before" else "scaled from $basis"}), " +
                    "after_ms=${SystemClock.uptimeMillis() - start}")
                return
            }
            SystemClock.sleep(POLL_MS)
        }
        // Nothing is learned from a timeout. Run 46416148985 did record the
        // height then on screen, and one launcher that skipped a rebuild (bar
        // still 135 px at 420 dpi) turned every later reset wait into a no-op.
        Log.w(TAG, "navigation bar did not reach $expected px in $TIMEOUT_MS ms: " +
            "display $displayBefore -> $displayNow, bar $barBefore -> $last")
    }

    /**
     * What `wm size` and `wm density` report. When either cannot be run or
     * parsed, the whole output of both and the failure go to the log under
     * [TAG], and the answer is null: unknown, never "the default display".
     */
    private fun readDisplay(moment: String): DisplayState? {
        val size = runCatching { shell("wm size") }
        val density = runCatching { shell("wm density") }
        val state = parseDisplayState(size.getOrNull().orEmpty(), density.getOrNull().orEmpty())
        if (state == null) {
            Log.w(TAG, "display state unreadable ($moment). wm size: " +
                "${size.fold({ "output <<$it>>" }, { "failed: $it" })}; wm density: " +
                density.fold({ "output <<$it>>" }, { "failed: $it" }),
                size.exceptionOrNull() ?: density.exceptionOrNull())
        }
        return state
    }

    /** The navigation bar inset the system reports for the display right now. */
    private fun navigationBar(): Insets? = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(WindowManager::class.java)
            .currentWindowMetrics.windowInsets
            .getInsets(WindowInsets.Type.navigationBars())
    }.onFailure { Log.w(TAG, "navigation bar could not be read", it) }.getOrNull()

    private fun Insets.longestSide(): Int = maxOf(left, top, right, bottom)

    private fun shell(command: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(command)
        // Reading to EOF waits for the command to finish.
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use {
            it.readBytes().decodeToString()
        }
    }

    private companion object {
        /** Navigation bar height, in px, seen settled for a display in this process. */
        val settled = mutableMapOf<DisplayMode, Int>()
        const val TAG = "ATLAS_S24_DISPLAY"
        /** The slowest rebuild in runs 46416148985 to 46479977805 took 3.4 s (1,300 waits). */
        const val TIMEOUT_MS = 4_000L
        const val POLL_MS = 50L
    }
}

internal data class DisplayMode(val size: String, val density: Int)

/** The mode in force and whether each half of it is an override of the physical display. */
internal data class DisplayState(
    val mode: DisplayMode, val sizeOverridden: Boolean, val densityOverridden: Boolean
)

/**
 * Reads the output of `wm size` and `wm density`. Each must hold a
 * `Physical …:` line; an `Override …:` line, when present, is the value in
 * force. Anything else (an error message, empty output, a size or density
 * that is not a positive number) is null: the state is unknown.
 */
internal fun parseDisplayState(wmSize: String, wmDensity: String): DisplayState? {
    fun value(output: String, kind: String, what: String, pattern: String): String? =
        Regex("""(?m)^\s*$kind $what:\s*($pattern)\s*$""").find(output)?.groupValues?.get(1)
    val physicalSize = value(wmSize, "Physical", "size", """[1-9]\d*x[1-9]\d*""") ?: return null
    val overrideSize = value(wmSize, "Override", "size", """[1-9]\d*x[1-9]\d*""")
    val physicalDensity = value(wmDensity, "Physical", "density", """[1-9]\d*""")?.toIntOrNull()
        ?: return null
    val overrideDensity = value(wmDensity, "Override", "density", """[1-9]\d*""")?.toIntOrNull()
    // A line that names an override but did not parse is not "no override".
    if (overrideSize == null && wmSize.contains("Override size")) return null
    if (overrideDensity == null && wmDensity.contains("Override density")) return null
    return DisplayState(
        DisplayMode(overrideSize ?: physicalSize, overrideDensity ?: physicalDensity),
        sizeOverridden = overrideSize != null,
        densityOverridden = overrideDensity != null
    )
}

internal data class DiagnosticReadFailure(
    val event: String,
    val field: String,
    val error: Throwable,
)

/**
 * Evaluates a single diagnostic snapshot field. On failure, invokes [onError]
 * with the original throwable and returns its full [Throwable.stackTraceToString]
 * (class, message, stack frames, causes, and suppressed exceptions) so no raw
 * diagnostic detail is discarded.
 */
internal fun readDiagnosticField(
    event: String,
    field: String,
    onError: (Throwable) -> Unit,
    read: () -> Any?,
): String = try {
    read().toString()
} catch (error: Throwable) {
    onError(error)
    "ERROR($field@$event):\n${error.stackTraceToString().trimEnd()}"
}

/**
 * Runs [evaluate], rethrowing JUnit assumption violations unchanged so opt-in
 * skips stay skipped, while wrapping genuine failures with the full teardown
 * snapshot, lifecycle history, and any captured diagnostic read throwables.
 */
internal fun evaluateWithTeardownDiagnostics(
    evaluate: () -> Unit,
    failureSnapshot: () -> String,
    wakeLockHeld: () -> Boolean,
    history: List<String>,
    diagnosticErrors: List<DiagnosticReadFailure>,
    logFailure: (String, Throwable) -> Unit,
) {
    try {
        evaluate()
    } catch (assumption: org.junit.internal.AssumptionViolatedException) {
        throw assumption
    } catch (failure: Throwable) {
        val snapshot = failureSnapshot()
        throw wrapTeardownFailure(
            failure = failure,
            failureSnapshot = snapshot,
            wakeLockHeld = wakeLockHeld(),
            history = history,
            diagnosticErrors = diagnosticErrors,
            logFailure = logFailure,
        )
    }
}

internal fun wrapTeardownFailure(
    failure: Throwable,
    failureSnapshot: String,
    wakeLockHeld: Boolean,
    history: List<String>,
    diagnosticErrors: List<DiagnosticReadFailure>,
    logFailure: (String, Throwable) -> Unit,
): AssertionError {
    val recordedHistory = history.toList()
    val recordedErrors = diagnosticErrors.toList()
    val detail = buildString {
        append(failureSnapshot)
        // The Gradle console prints only this message, not the cause chain:
        // name the test's own failure here so the console never hides it.
        append("\nOriginal failure: ").append(failure.toString())
        append("\nWake-lock held=$wakeLockHeld")
        append("\nLifecycle history (${recordedHistory.size} events):")
        recordedHistory.forEach { append("\n").append(it) }
        if (recordedErrors.isNotEmpty()) {
            append("\nDiagnostic read failures (${recordedErrors.size}):")
            recordedErrors.forEach { readFailure ->
                append("\n[${readFailure.event}.${readFailure.field}]\n")
                append(readFailure.error.stackTraceToString().trimEnd())
            }
        }
    }
    logFailure(detail, failure)
    val wrapped = AssertionError(
        "S24 display / ActivityScenario teardown diagnostics:\n$detail",
        failure
    )
    recordedErrors.forEach { readFailure ->
        if (readFailure.error !== failure && readFailure.error !== wrapped) {
            wrapped.addSuppressed(readFailure.error)
        }
    }
    return wrapped
}

/**
 * Refs #1368 and Refs #1369. A sample is an observation only. Confirm a close
 * timeout from the nested ActivityScenario.close cause in the method XML.
 * Match wallMs and pid to EmptyActivity display and launcher/watchdog logcat.
 */
internal class FinishingPauseObserver private constructor(
    private val testId: String,
    private val history: MutableList<String>,
    private val errors: MutableList<DiagnosticReadFailure>,
    private val schedule: (Long, Runnable) -> (() -> Unit),
    private val shutdown: () -> Unit,
    private val timestamp: () -> String,
    private val stack: (Thread) -> Array<StackTraceElement>,
    private val log: (String) -> Unit,
) {
    private val evaluation = Thread.currentThread()
    private val chronology = mutableListOf<String>()
    private val publication = Any()
    private class Pause(var cancel: () -> Unit = {})
    private val pending = IdentityHashMap<Any, Pause>()
    private var closed = false

    // Arm before the ordinary snapshot (including its accessibility binder call).
    @Synchronized fun transition(event: String, activity: Any, finishing: () -> Boolean) {
        if (closed) return
        val id = "${activity.javaClass.name}@${System.identityHashCode(activity).toString(16)}"
        chronology += "event=$event activity=$id ${timestamp()}"
        when (event) {
            "resumed", "stopped", "destroyed" -> pending.remove(activity)?.let {
                guard("cancel activity=$id", it.cancel)
            }
            "paused" -> if (!pending.containsKey(activity)) {
                guard("arm activity=$id") {
                    if (!finishing()) return@guard
                    val pause = Pause()
                    pause.cancel = schedule(5_000L, Runnable { sample(activity, id, pause) })
                    pending[activity] = pause
                }
            }
        }
    }

    private fun sample(activity: Any, id: String, pause: Pause) {
        val events = synchronized(this) {
            if (pending[activity] !== pause) return
            chronology.toList()
        }
        // Never hold the callback lock while inspecting another thread.
        val failures = mutableListOf<DiagnosticReadFailure>()
        fun thread(role: String, target: () -> Thread) = readDiagnosticField(
            "finishing-paused", role,
            { failures += DiagnosticReadFailure("finishing-paused", role, it) },
        ) {
            val t = target()
            val state = "name=${t.name} id=${t.id} state=${t.state}"
            val frames = readDiagnosticField(
                "finishing-paused", "$role.stack",
                { failures += DiagnosticReadFailure("finishing-paused", "$role.stack", it) },
            ) { stack(t).joinToString("") { "\n    at $it" } }
            "$state $frames"
        }
        val capture = buildString {
            appendLine("event=finishing-paused test=$testId activity=$id pid=${Process.myPid()} ${timestamp()}")
            events.forEach { appendLine(it) }
            appendLine("main=" + thread("main") { Looper.getMainLooper().thread })
            synchronized(this@FinishingPauseObserver) {
                if (pending[activity] !== pause) return
            }
            append("evaluation=" + thread("evaluation") { evaluation })
        }
        // Exit can invalidate a read in flight. Once committed, finish logging
        // inside this method's logcat window, without blocking lifecycle callbacks.
        synchronized(publication) {
            synchronized(this) {
                if (pending[activity] !== pause) return
                pending.remove(activity)
                errors.addAll(failures)
                history += capture
            }
            emit(capture)
        }
    }

    private fun guard(field: String, action: () -> Unit) = try {
        action()
    } catch (error: Throwable) {
        errors += DiagnosticReadFailure("finishing-paused", field, error)
        val detail = "test=$testId $field\n${error.stackTraceToString()}"
        history += detail
        emit(detail)
    }

    private fun emit(detail: String) {
        // Logcat bounds individual entries. Keep every line, including long exceptions.
        val parts = detail.lines().flatMap { if (it.isEmpty()) listOf("") else it.chunked(1000) }
        parts.forEachIndexed { index, part ->
            val line = "pause[$testId ${index + 1}/${parts.size}] $part"
            try {
                log(line)
            } catch (error: Throwable) {
                errors += DiagnosticReadFailure("finishing-paused", "log", error)
                Log.e("ATLAS_S24_DISPLAY", line, error)
            }
        }
    }

    fun close() = synchronized(publication) {
        synchronized(this) {
            closed = true
            pending.values.forEach { guard("cancel", it.cancel) }
            pending.clear()
            guard("shutdown", shutdown)
        }
    }

    companion object {
        fun forTest(
            testId: String,
            history: MutableList<String>,
            errors: MutableList<DiagnosticReadFailure>,
            schedule: ((Long, Runnable) -> (() -> Unit))? = null,
            timestamp: () -> String = {
                "wallMs=${System.currentTimeMillis()} elapsedMs=${SystemClock.elapsedRealtime()}"
            },
            stack: (Thread) -> Array<StackTraceElement> = { it.stackTrace },
            log: (String) -> Unit = { Log.i("ATLAS_S24_DISPLAY", it) },
        ): FinishingPauseObserver? {
            if (testId != "nl.atlas.gallery.AiEditServiceJourneyTest#generateSaveCancelAndRestoreAgainstAFakeService" &&
                testId != "nl.atlas.gallery.AiEditProvenanceJourneyTest#originalAndTwoSavedEditsRenderSeparatelyAndOpenTheirOwnDetails"
            ) return null
            // Allocate only on the first finishing pause, inside the guarded arm.
            val executor = lazy {
                ScheduledThreadPoolExecutor(1).apply {
                    removeOnCancelPolicy = true
                    setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
                }
            }
            return FinishingPauseObserver(
                testId, history, errors,
                schedule = schedule ?: { delay, task ->
                    val future = executor.value.schedule(task, delay, TimeUnit.MILLISECONDS)
                    val cancel: () -> Unit = { future.cancel(false) }
                    cancel
                },
                shutdown = { if (executor.isInitialized()) executor.value.shutdown() },
                timestamp = timestamp,
                stack = stack,
                log = log,
            )
        }
    }
}
