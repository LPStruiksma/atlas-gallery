package nl.atlas.gallery

import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/**
 * #1162 diagnostic only: one measured launch/finish of the isolated no-media
 * recipient fixture, then bounded read-only samples of the same verbose activity
 * metadata the pinned #1161 proof (9bfa425) used. Never part of the ordinary
 * suite: it skips before any fixture interaction unless the dedicated workflow
 * passes atlasRecordObservation=true and exact run/head/API identity arguments.
 *
 * Raw dumps stay in memory and are never logged, stored or emitted. Output is
 * neutral categories, counts, booleans and synthetic ids only.
 */
@RunWith(AndroidJUnit4::class)
class ViewerRecordObservationTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val context = inst.targetContext
    private val ui get() = inst.uiAutomation
    private val pkg = RecordDumpAnalyzer.RECIPIENT
    private val component = ComponentName(pkg, "$pkg.RecipientActivity")
    private val pool = Executors.newCachedThreadPool()
    private var phase = "setup"
    private var step = "arguments"
    private var lastSample = -1
    private var t0 = SystemClock.elapsedRealtime()

    // Attempted vs completed, reported on every exit.
    private var measuredLaunchAttempted = 0
    private var measuredLaunchCompleted = 0
    private var measuredFinishAttempted = 0
    private var measuredFinishCompleted = 0
    private var readerLaunchAttempted = 0
    private var readerLaunchCompleted = 0
    private var readerFinishAttempted = 0
    private var readerFinishCompleted = 0

    private class Stop(val reason: String) : RuntimeException(reason)
    private class OverBudget : RuntimeException("over-budget")

    private fun need(ok: Boolean, reason: String) {
        if (!ok) throw Stop(reason)
    }

    private fun now() = SystemClock.elapsedRealtime()
    private fun elapsed() = now() - t0

    private fun status(key: String, value: String) {
        inst.sendStatus(0, Bundle().apply { putString(key, value) })
    }

    /** Bounded phase/step progress so the host can write a stop record after a crash. */
    private fun at(newPhase: String, newStep: String) {
        phase = newPhase
        step = newStep
        status("obsStep", "$phase|$step|$lastSample|${elapsed()}")
    }

    /**
     * Runs one operation against a single monotonic deadline. Nothing starts once
     * the deadline has passed, and an operation still running at the deadline is
     * abandoned: OverBudget inside the sampling window, Stop elsewhere.
     */
    private fun <T> bounded(deadline: Long, window: Boolean, reason: String, block: (AtomicReference<ParcelFileDescriptor?>) -> T): T {
        val remaining = deadline - now()
        if (remaining <= 0) { if (window) throw OverBudget() else throw Stop("$reason-deadline") }
        val handle = AtomicReference<ParcelFileDescriptor?>(null)
        val future = pool.submit(Callable { block(handle) })
        return try {
            future.get(remaining, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            runCatching { handle.get()?.close() }
            if (window) throw OverBudget() else throw Stop("$reason-timeout")
        }
    }

    /** Read-only system metadata; the text never leaves memory. */
    private fun metadata(command: String, deadline: Long, window: Boolean = false): String =
        bounded(deadline, window, "metadata") { handle ->
            val pfd = ui.executeShellCommand(command)
            handle.set(pfd)
            ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
        }

    private fun soon() = now() + 5000L

    private fun uidOf(p: String): Int {
        val regex = Regex("^package:" + Regex.escape(p) + "\\s+uid:(\\d+)\\s*$")
        val matches = metadata("pm list packages -U $p", soon()).lineSequence()
            .mapNotNull { regex.matchEntire(it.trim()) }.toList()
        need(matches.size == 1, "package-uid")
        return matches.single().groupValues[1].toInt()
    }

    /** 0 when the process is gone; a single positive pid otherwise. */
    private fun pidOrZero(p: String, deadline: Long = soon(), window: Boolean = false): Int {
        val value = metadata("pidof $p", deadline, window).trim()
        if (value.isEmpty()) return 0
        need(value.matches(Regex("[1-9][0-9]*")), "package-pid")
        return value.toInt()
    }

    private fun activityDump(deadline: Long = soon(), window: Boolean = false) =
        metadata("dumpsys activity -a activities", deadline, window)

    private fun focused(): AccessibilityNodeInfo? {
        val windows = ui.windows.filter {
            it.isActive && it.isFocused && it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        }
        val root = windows.singleOrNull()?.root ?: return null
        val active = ui.rootInActiveWindow ?: return null
        return root.takeIf { active.windowId == root.windowId && active.packageName == root.packageName }
    }

    private fun focusedPackage(deadline: Long = soon(), window: Boolean = false): String? =
        bounded(deadline, window, "focus") { focused()?.packageName?.toString() }

    private fun <T : Any> await(reason: String, limitMs: Long = 20000L, read: () -> T?): T {
        val deadline = now() + limitMs
        while (now() < deadline) {
            read()?.let { return it }
            try {
                ui.executeAndWaitForEvent({}, { e ->
                    e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                        e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
                        e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                }, minOf(500L, maxOf(1L, deadline - now())))
            } catch (_: TimeoutException) { /* bounded event wait */ }
        }
        throw Stop(reason)
    }

    /** Sampling cadence: a bounded accessibility-event wait that never matches, so it only paces. */
    private fun pace(ms: Long) {
        if (ms <= 0) return
        try {
            ui.executeAndWaitForEvent({}, { false }, ms)
        } catch (_: TimeoutException) { /* expected: the pacing interval elapsed */ }
    }

    private fun atlas(limitMs: Long = 20000L) {
        await("atlas-focus", limitMs) { focused()?.takeIf { it.packageName?.toString() == context.packageName } }
    }

    private fun nodes(root: AccessibilityNodeInfo, text: String) =
        root.findAccessibilityNodeInfosByText(text).filter { it.isVisibleToUser && it.text?.toString() == text }

    private fun tap(node: AccessibilityNodeInfo) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        need(!rect.isEmpty, "input-bounds")
        val t = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action,
                rect.centerX().toFloat(), rect.centerY().toFloat(), 0)
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                need(ui.injectInputEvent(event, true), "input")
            } finally { event.recycle() }
        }
    }

    /** The focused, verified fixture's Finish button. No ATLAS wait here. */
    private fun finishButton(): AccessibilityNodeInfo = await("finish-button") {
        val root = focused()?.takeIf { it.packageName?.toString() == pkg } ?: return@await null
        nodes(root, "Finish proof").singleOrNull()?.takeIf { it.packageName?.toString() == pkg }
    }

    /** Same explicit CONTROL startActivityForResult from the focused ATLAS ActivityScenario as #1161. */
    private fun control(scenario: ActivityScenario<MainActivity>, nonce: String, mode: String) {
        atlas()
        scenario.onActivity { activity ->
            need(activity.hasWindowFocus(), "control-focus")
            activity.startActivityForResult(Intent("nl.atlas.viewerproof.CONTROL").apply {
                component = this@ViewerRecordObservationTest.component
                putExtra("nonce", nonce)
                putExtra("mode", mode)
            }, 1162)
        }
    }

    private fun receipt(): List<String> = await("recipient-receipt") {
        val root = focused()?.takeIf { it.packageName?.toString() == pkg } ?: return@await null
        val matches = root.findAccessibilityNodeInfosByText("ATLAS1162|").filter {
            it.isVisibleToUser && it.packageName?.toString() == pkg &&
                it.text?.toString()?.startsWith("ATLAS1162|") == true
        }
        if (matches.isEmpty()) return@await null
        need(matches.size == 1, "duplicate-node")
        matches.single().text.toString().split('|')
    }

    private fun fixtureFailure(f: List<String>) {
        val code = f.getOrNull(7).orEmpty()
        if (code.matches(Regex("FAIL_[A-Z_]+"))) throw Stop("fixture-" + code.lowercase().replace('_', '-'))
    }

    private data class Identity(val uid: Int, val pid: Int, val instance: String, val record: String,
                                val atlasTask: String?, val recordTask: String?)

    private fun establishIdentity(nonce: String): Identity {
        at("identity", "receipt")
        val f = receipt()
        fixtureFailure(f)
        need(f.size == 9 && f[0] == "ATLAS1162" && f[1] == nonce && f[2] == "measured" &&
            f[7] == "measured-ready" && f[8] == "-", "receipt-binding")
        need(f[3].matches(Regex("[a-f0-9]{32}")), "instance")
        need(f[6] == Build.VERSION.SDK_INT.toString(), "receipt-api")
        at("identity", "uid-pid")
        val uid = uidOf(pkg)
        val pid = pidOrZero(pkg)
        need(f[4].toIntOrNull() == uid && uid != Process.myUid() && uidOf(context.packageName) == Process.myUid(), "uid")
        need(pid > 0 && f[5].toIntOrNull() == pid && pid != Process.myPid() &&
            pidOrZero(context.packageName) == Process.myPid(), "pid")
        at("identity", "record")
        // One coherent snapshot: the record must be the single recipient record,
        // resumed, and foreground focus must be the verified fixture.
        val snapshot = activityDump()
        val r = RecordDumpAnalyzer.identity(snapshot, context.packageName)
        status("obsSections", "identity|" + RecordDumpAnalyzer.sectionInventory(snapshot))
        need(r.completeness == "complete", "identity-" + r.completeness)
        if (r.recipientIds.size != 1 || r.resumedRecipient == null || r.recipientIds.single() != r.resumedRecipient) {
            // The verified fixture is focused but the #1161 predicates cannot see exactly one resumed record.
            status("obsResult", "parser-format-mismatch|identity-record")
            throw Stop("identity-record")
        }
        need(focusedPackage() == pkg, "identity-focus")
        return Identity(uid, pid, f[3], r.resumedRecipient!!, r.atlasTask, r.recipientTask)
    }

    private fun observe(scenario: ActivityScenario<MainActivity>, nonce: String) {
        at("baseline", "snapshot")
        val baseDump = activityDump()
        status("obsSections", "baseline|" + RecordDumpAnalyzer.sectionInventory(baseDump))
        val base = RecordDumpAnalyzer.analyze(baseDump, context.packageName, null)
        need(base.completeness == "complete", "baseline-" + base.completeness)
        need(base.originalMatchedIds == 0 && base.unknown == 0 && base.active == 0 && base.historical == 0,
            "preexisting-recipient-reference")
        status("obsBaseline", "complete|${base.originalMatchedIds}|${base.originalAtlasResumed}")

        at("measured", "launch")
        measuredLaunchAttempted = 1
        control(scenario, nonce, "measured")
        val id = establishIdentity(nonce)
        measuredLaunchCompleted = 1
        status("obsIdentity", listOf("R1", "uid-match", "pid-match", "distinct-from-atlas",
            if (id.atlasTask != null && id.atlasTask == id.recordTask) "same-task-as-atlas"
            else if (id.atlasTask == null || id.recordTask == null) "task-unknown" else "different-task",
            "focused-fixture").joinToString("|"))

        at("measured", "finish")
        val button = finishButton()
        measuredFinishAttempted = 1
        tap(button)
        measuredFinishCompleted = 1
        val finishAt = now()
        val budget = RecordDumpAnalyzer.WINDOW_MS
        val deadline = finishAt + budget
        at("window", "sampling")
        val samples = mutableListOf<RecordDumpAnalyzer.Sample>()
        var rejected = 0
        while (samples.size < RecordDumpAnalyzer.MAX_SAMPLES) {
            val start = now()
            if (start >= deadline) break
            val sample = try {
                val dump = activityDump(deadline, window = true)
                val pid = pidOrZero(pkg, deadline, window = true)
                val atlasPid = pidOrZero(context.packageName, deadline, window = true)
                val fp = focusedPackage(deadline, window = true)
                val done = now()
                // A sample that completes after the deadline is never emitted or classified.
                if (done > deadline) throw OverBudget()
                val idx = samples.size
                lastSample = idx
                status("obsSections", "$idx|" + RecordDumpAnalyzer.sectionInventory(dump))
                val s = RecordDumpAnalyzer.analyze(dump, context.packageName, id.record)
                val drift = when {
                    s.completeness != "complete" -> s.completeness
                    atlasPid != Process.myPid() -> "atlas-pid-drift"
                    pid != 0 && pid != id.pid -> "recipient-pid-drift"
                    s.unexpectedRecipientIds > 0 -> "foreign-recipient-record"
                    else -> null
                }
                val out = s.copy(index = idx, elapsedMs = done - finishAt,
                    recipientProcess = if (pid == 0) "gone" else "same-pid",
                    atlasFocused = fp == context.packageName, recipientFocused = fp == pkg,
                    sameTaskAsAtlas = s.recordTask?.let { it == id.atlasTask })
                status("obsSample", out.line())
                need(drift == null, drift ?: "")
                out
            } catch (_: OverBudget) {
                rejected = 1
                break
            }
            samples += sample
            val wait = RecordDumpAnalyzer.INTERVAL_MS - (now() - start)
            pace(minOf(wait, deadline - now()))
        }
        status("obsWindow", "samples=${samples.size}|rejected=$rejected|budget-ms=$budget")
        need(samples.isNotEmpty(), "no-sample-in-budget")
        need(samples.all { it.elapsedMs in 0..budget } &&
            samples.map { it.index } == samples.indices.toList(), "sample-order-or-budget")
        status("obsResult", RecordDumpAnalyzer.classify(samples))

        // Separately counted marker read: only after the final measured sample
        // and ATLAS focus return. Its own record is never sampled.
        at("marker", "atlas-return")
        atlas()
        at("marker", "launch")
        readerLaunchAttempted = 1
        control(scenario, nonce, "marker-read")
        val m = receipt()
        fixtureFailure(m)
        at("marker", "binding")
        val verdict = try {
            RecordDumpAnalyzer.markerVerdict(m, nonce, id.instance, id.uid, id.pid,
                uidOf(pkg), pidOrZero(pkg), Build.VERSION.SDK_INT)
        } catch (e: RecordDumpAnalyzer.Reject) {
            throw Stop("marker-" + e.reason)
        }
        readerLaunchCompleted = 1
        status("obsMarker", verdict)
        at("cleanup", "marker-reader-finish")
        val readerButton = finishButton()
        readerFinishAttempted = 1
        tap(readerButton)
        readerFinishCompleted = 1
        atlas()
    }

    @Test fun recordFinishObservation() {
        assumeTrue("dedicated #1162 diagnostic workflow only", args.getString("atlasRecordObservation") == "true")
        val run = args.getString("obsRun").orEmpty()
        val head = args.getString("obsHead").orEmpty()
        val runId = args.getString("obsRunId").orEmpty()
        val pinned = args.getString("obsPinned").orEmpty()
        val cert = args.getString("recipientCert").orEmpty()
        t0 = now()
        var stopClass = "none"
        var stopReason = "-"
        try {
            at("setup", "arguments")
            need(run.matches(Regex("[a-f0-9]{32}")) && head.matches(Regex("[a-f0-9]{40}")) &&
                runId.matches(Regex("[1-9][0-9]{0,19}")) &&
                pinned == "9bfa42519a722da04ad9d9ad86402982d0179092" &&
                cert.matches(Regex("[a-f0-9]{64}")), "arguments")
            need(Build.VERSION.SDK_INT.toString() == args.getString("obsApi"), "api-argument")
            at("setup", "classifier-self-test")
            val failures = RecordDumpAnalyzerCases.run()
            need(failures.isEmpty(), "classifier-self-test")
            status("obsSelfTest", "pass|${RecordDumpAnalyzerCases.COUNT}")
            ui.serviceInfo = ui.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            at("setup", "atlas-launch")
            val nonce = run + "." + UUID.randomUUID().toString().replace("-", "")
            ActivityScenario.launch(MainActivity::class.java).use { s ->
                atlas()
                observe(s, nonce)
            }
            at("done", "complete")
        } catch (error: Throwable) {
            stopClass = error.javaClass.simpleName.takeIf { it.matches(Regex("[A-Za-z0-9_]{1,64}")) } ?: "Unnamed"
            stopReason = (error as? Stop)?.reason?.takeIf { it.matches(Regex("[a-z0-9-]{1,48}")) } ?: "-"
            throw AssertionError("record-observation stopped at $phase/$step")
        } finally {
            status("obsCounts", listOf(measuredLaunchAttempted, measuredLaunchCompleted, measuredFinishAttempted,
                measuredFinishCompleted, readerLaunchAttempted, readerLaunchCompleted, readerFinishAttempted,
                readerFinishCompleted).joinToString("|"))
            status("obsStop", "$phase|$step|$stopClass|$stopReason|$lastSample|${elapsed()}")
            pool.shutdownNow()
        }
    }
}

/**
 * Pure in-memory classifier for one `dumpsys activity -a activities` snapshot.
 * No Android dependencies, so the host can exercise it. Each line that names a
 * recipient ActivityRecord is classified only by a positively recognised AOSP
 * dump prefix. Every other recipient-package or former-id mention outside the
 * record's own detail block is UNKNOWN, never absence.
 */
object RecordDumpAnalyzer {
    const val RECIPIENT = "nl.atlas.viewerproof.recipient"
    const val WINDOW_MS = 20000L
    const val MAX_SAMPLES = 40
    const val INTERVAL_MS = 500L
    private val component = "(?:\\.RecipientActivity|" + Regex.escape("$RECIPIENT.RecipientActivity") + ")"

    // The exact #1161 predicates (pinned 9bfa425 records()/resumedRecord()).
    private val originalRecord = Regex("ActivityRecord\\{([0-9a-fA-F]+)\\s+u\\d+\\s+" +
        Regex.escape(RECIPIENT) + "/" + component + "(?:\\s|\\})")
    private fun originalResumed(p: String) = Regex(
        "(?:mResumedActivity|topResumedActivity|ResumedActivity)\\s*[:=]\\s*ActivityRecord\\{([0-9a-fA-F]+)\\s+u\\d+\\s+" +
            Regex.escape(p) + "/")
    private val token = Regex("ActivityRecord\\{([0-9a-fA-F]+)\\s+u\\d+\\s+([A-Za-z0-9_.]+)/([A-Za-z0-9_.$]+)((?:\\s+[^}\\s]+)*)\\s*\\}")
    private val taskSuffix = Regex("(?:^|\\s)t(-?\\d+)(?:\\s|$)")
    private val componentRegex = Regex(component)
    private val stateRegex = Regex("(?:^|\\s)(?:state|mState)=([A-Z_]+)")
    private val finishingRegex = Regex("(?:^|\\s)finishing=(true|false)")
    private val histRule = Regex("^(?:\\*\\s*)?Hist\\s+#\\d+:")
    private val taskHeaderRule = Regex("^\\*\\s*(?:TaskRecord|Task)\\{")
    private val resumedRule = Regex("^(?:mResumedActivity|ResumedActivity|topResumedActivity|mTopResumedActivity|Resumed)\\s*[:=]")

    /**
     * Line prefixes and their category. Sources (AOSP frameworks/base, services/core/.../wm):
     * Hist/Run: Task/TaskFragment history dump and ActivityTaskSupervisor "Running activities";
     * Fin/Stop/Sleep: ActivityTaskSupervisor.dump dumpHistoryList of mFinishingActivities,
     * mStoppingActivities, mGoingToSleepActivities; mPausingActivity/mResumedActivity/
     * mLastPausedActivity: ActivityStack (API 29) / TaskFragment (API 31+) dump;
     * ResumedActivity/topResumedActivity/Resumed: RootWindowContainer/ActivityTaskSupervisor dump.
     */
    enum class Kind { TASK_MEMBER, PENDING_FINISH, PENDING_STOP, PENDING_SLEEP, PAUSING, RESUMED_POINTER,
        FOCUS_POINTER, LAST_PAUSED, HISTORICAL, UNKNOWN }

    private val rules: List<Pair<Regex, Kind>> = listOf(
        histRule to Kind.TASK_MEMBER,
        Regex("^Run\\s+#\\d+:") to Kind.TASK_MEMBER,
        Regex("^Activities=\\[") to Kind.TASK_MEMBER,
        Regex("^(?:\\*\\s*)?Fin\\s+#\\d+:") to Kind.PENDING_FINISH,
        Regex("^(?:\\*\\s*)?Stop\\s+#\\d+:") to Kind.PENDING_STOP,
        Regex("^(?:\\*\\s*)?Sleep\\s+#\\d+:") to Kind.PENDING_SLEEP,
        Regex("^mPausingActivity\\s*[:=]") to Kind.PAUSING,
        resumedRule to Kind.RESUMED_POINTER,
        Regex("^(?:mFocusedApp|mFocusedActivity)\\s*[:=]") to Kind.FOCUS_POINTER,
        Regex("^mLastPausedActivity\\s*[:=]") to Kind.LAST_PAUSED,
        Regex("^(?:mLastNoHistoryActivity|mLastFocusedApp)\\s*[:=]") to Kind.HISTORICAL,
    )
    private val blockKinds = setOf(Kind.TASK_MEMBER, Kind.PENDING_FINISH, Kind.PENDING_STOP, Kind.PENDING_SLEEP)
    private val inventoryRules = listOf(
        "hist" to histRule,
        "run" to Regex("^Run\\s+#\\d+:"),
        "finish-list" to Regex("^Activities waiting to finish:"),
        "stop-list" to Regex("^Activities waiting to stop:"),
        "sleep-list" to Regex("^Activities waiting to sleep:"),
        "resumed" to resumedRule,
        "last-paused" to Regex("^mLastPausedActivity\\s*[:=]"),
        "state-field" to stateRegex,
        "task-header" to taskHeaderRule,
    )

    /**
     * Positive per-snapshot completeness of the sections this classifier relies on:
     * the dump header, at least one task header, task history lines, ATLAS's own
     * record as a task-history member (the task the recipient joins), and a resumed
     * pointer. Anything less is incomplete, never "empty".
     */
    fun completeness(dump: String, atlas: String): String {
        if (dump.isEmpty() || dump.length > 8_000_000) return "incomplete-size"
        if (!dump.contains("ACTIVITY MANAGER ACTIVITIES")) return "incomplete-header"
        val lines = dump.lines().map { it.trim() }
        if (lines.none { taskHeaderRule.containsMatchIn(it) }) return "incomplete-task-section"
        val hist = lines.filter { histRule.containsMatchIn(it) }
        if (hist.isEmpty()) return "incomplete-history-section"
        if (hist.none { l -> token.findAll(l).any { it.groupValues[2] == atlas } }) return "incomplete-atlas-task"
        if (lines.none { resumedRule.containsMatchIn(it) && it.contains("ActivityRecord{") }) return "incomplete-resumed-section"
        return "complete"
    }

    data class IdentityView(val completeness: String, val recipientIds: Set<String>, val resumedRecipient: String?,
                            val atlasTask: String?, val recipientTask: String?)

    fun identity(dump: String, atlas: String): IdentityView {
        val ids = originalRecord.findAll(dump).map { it.groupValues[1] }.toSet()
        val resumed = originalResumed(RECIPIENT).findAll(dump).map { it.groupValues[1] }.toSet().singleOrNull()
        val recipientTok = resumed?.let { r -> token.findAll(dump).firstOrNull { it.groupValues[1] == r } }
        // ATLAS's own records (ActivityScenario host); a single task id or unknown.
        val atlasTask = token.findAll(dump).filter { it.groupValues[2] == atlas }
            .mapNotNull { taskOf(it.groupValues[4]) }.toSet().singleOrNull()
        return IdentityView(completeness(dump, atlas), ids, resumed, atlasTask, recipientTok?.let { taskOf(it.groupValues[4]) })
    }

    private fun taskOf(suffix: String): String? = taskSuffix.findAll(suffix).map { it.groupValues[1] }.toSet().singleOrNull()

    /** Counts of recognised section prefixes in the whole snapshot (any package), per snapshot. */
    fun sectionInventory(dump: String): String {
        val lines = dump.lineSequence().map { it.trim() }.toList()
        return inventoryRules.joinToString("|") { (name, rule) -> name + "=" + minOf(999, lines.count { rule.containsMatchIn(it) }) }
    }

    data class Sample(
        val completeness: String, val originalMatchedIds: Int, val formerIdPresent: Boolean,
        val unexpectedRecipientIds: Int, val counts: Map<Kind, Int>, val lifecycle: String,
        val finishing: String, val recordTask: String?, val originalRecordsEmpty: Boolean,
        val originalAtlasResumed: Boolean, val originalRecordGone: Boolean,
        val index: Int = -1, val elapsedMs: Long = -1, val recipientProcess: String = "-",
        val atlasFocused: Boolean = false, val recipientFocused: Boolean = false,
        val sameTaskAsAtlas: Boolean? = null,
    ) {
        private fun n(k: Kind) = counts[k] ?: 0
        val complete get() = completeness == "complete"
        val active get() = n(Kind.TASK_MEMBER) + n(Kind.PENDING_FINISH) + n(Kind.PENDING_STOP) +
            n(Kind.PENDING_SLEEP) + n(Kind.PAUSING) + n(Kind.RESUMED_POINTER) + n(Kind.FOCUS_POINTER)
        val historical get() = n(Kind.LAST_PAUSED) + n(Kind.HISTORICAL)
        val unknown get() = n(Kind.UNKNOWN)
        val category get() = when {
            !complete -> "incomplete"
            unknown > 0 -> "unknown-reference"
            active > 0 -> "retained-active-or-pending"
            historical > 0 -> "historical-only-reference"
            !formerIdPresent && originalMatchedIds == 0 -> "valid-absence"
            else -> "unknown-reference"
        }
        fun line(): String = listOf(index, elapsedMs, if (complete) "complete" else "incomplete",
            minOf(originalMatchedIds, 99), formerIdPresent,
            n(Kind.TASK_MEMBER), n(Kind.PENDING_FINISH), n(Kind.PENDING_STOP), n(Kind.PENDING_SLEEP),
            n(Kind.PAUSING), n(Kind.RESUMED_POINTER), n(Kind.FOCUS_POINTER), n(Kind.LAST_PAUSED),
            n(Kind.HISTORICAL), minOf(n(Kind.UNKNOWN), 999), lifecycle, finishing,
            when (sameTaskAsAtlas) { true -> "same-task"; false -> "other-task"; null -> "task-absent" },
            originalAtlasResumed, atlasFocused, recipientFocused, recipientProcess,
            originalRecordsEmpty, originalRecordGone, category).joinToString("|")
    }

    fun analyze(dump: String, atlas: String, former: String?): Sample {
        val completeness = completeness(dump, atlas)
        val ok = completeness == "complete"
        val ids = originalRecord.findAll(dump).map { it.groupValues[1] }.toSet()
        val counts = mutableMapOf<Kind, Int>()
        fun add(k: Kind) { counts[k] = (counts[k] ?: 0) + 1 }
        var unexpected = 0
        var recordTask: String? = null
        val states = mutableSetOf<String>()
        val finishing = mutableSetOf<String>()
        val formerWord = former?.let { Regex("(?<![0-9A-Za-z])" + Regex.escape(it) + "(?![0-9A-Za-z])") }
        var blockIndent = -1
        for (raw in dump.lines()) {
            val indent = raw.length - raw.trimStart().length
            val line = raw.trim()
            var inBlock = false
            if (blockIndent >= 0) {
                if (line.isNotEmpty() && indent <= blockIndent) blockIndent = -1
                else {
                    inBlock = true
                    stateRegex.find(line)?.let { states += it.groupValues[1] }
                    finishingRegex.find(line)?.let { finishing += it.groupValues[1] }
                }
            }
            val all = token.findAll(line).toList()
            val mine = all.filter { it.groupValues[2] == RECIPIENT && componentRegex.matches(it.groupValues[3]) }
            // Recipient-package or former-id text that no strict recipient token covers.
            var rest = line
            for (m in mine.sortedByDescending { it.range.first }) rest = rest.removeRange(m.range)
            val stray = rest.contains(RECIPIENT) || (formerWord?.containsMatchIn(rest) == true)
            if (stray && !inBlock) add(Kind.UNKNOWN)
            for (m in mine) {
                val id = m.groupValues[1]
                if (former != null && id != former) { unexpected++; continue }
                val kind = rules.firstOrNull { it.first.containsMatchIn(line) }?.second ?: Kind.UNKNOWN
                add(kind)
                if (kind in blockKinds) taskOf(m.groupValues[4])?.let { recordTask = it }
                if (line.startsWith("*") && kind in blockKinds) blockIndent = indent
            }
        }
        val formerPresent = former != null && Regex("ActivityRecord\\{" + Regex.escape(former) + "(?:\\s|\\})").containsMatchIn(dump)
        val atlasResumed = originalResumed(atlas).findAll(dump).map { it.groupValues[1] }.toSet().singleOrNull() != null
        val recordsEmpty = ok && ids.isEmpty()
        return Sample(completeness, ids.size, formerPresent, unexpected, counts,
            when (states.size) { 0 -> "state-absent"; 1 -> "state-" + states.single().lowercase(); else -> "state-ambiguous" },
            when (finishing.size) { 0 -> "finishing-absent"; 1 -> "finishing-" + finishing.single(); else -> "finishing-ambiguous" },
            recordTask, recordsEmpty, atlasResumed, ok && !formerPresent && recordsEmpty && atlasResumed)
    }

    /**
     * Diagnostic classification of the ordered in-budget samples; never a teardown proof.
     * Any incomplete or unknown sample keeps the whole image inconclusive.
     */
    fun classify(samples: List<Sample>): String {
        require(samples.isNotEmpty())
        val last = samples.last()
        val unknownSamples = samples.count { it.unknown > 0 }
        val incomplete = samples.count { !it.complete }
        val firstEmpty = samples.firstOrNull { it.originalRecordsEmpty }?.index ?: -1
        val firstGone = samples.firstOrNull { it.originalRecordGone }?.index ?: -1
        val classification = when {
            incomplete > 0 -> "inconclusive-incomplete-metadata"
            unknownSamples > 0 -> "inconclusive-unknown-reference-section"
            last.category == "retained-active-or-pending" -> "retained-active-or-pending-record"
            last.category == "historical-only-reference" -> "positively-identified-historical-only-reference"
            last.category == "valid-absence" -> "valid-absence-from-complete-relevant-sections"
            else -> "inconclusive-unknown-reference-section"
        }
        return listOf(classification, samples.size, last.index, last.elapsedMs,
            "unknown-samples=$unknownSamples", "incomplete-samples=$incomplete",
            "original-records-empty-first=$firstEmpty", "original-record-gone-first=$firstGone").joinToString("|")
    }

    class Reject(val reason: String) : RuntimeException(reason)

    /**
     * Binds the separately launched marker reader independently: nonce, a fresh
     * instance, the fixture UID, the reader's own live PID and API. A new PID is
     * legitimate (the measured process may have exited); a PID that is not the
     * live fixture process is not.
     */
    fun markerVerdict(f: List<String>, nonce: String, measuredInstance: String, measuredUid: Int, measuredPid: Int,
                      currentUid: Int, currentPid: Int, sdk: Int): String {
        fun need(ok: Boolean, reason: String) { if (!ok) throw Reject(reason) }
        need(f.size == 9 && f[0] == "ATLAS1162" && f[1] == nonce && f[2] == "marker-read", "receipt-binding")
        need(!f[7].startsWith("FAIL_"), "fixture-failure")
        need(f[3].matches(Regex("[a-f0-9]{32}")) && f[3] != measuredInstance, "reader-instance")
        need(f[4].toIntOrNull() == measuredUid && currentUid == measuredUid, "reader-uid")
        need(currentPid > 0 && f[5].toIntOrNull() == currentPid, "reader-pid")
        need(f[6] == sdk.toString(), "reader-api")
        val marker = when {
            f[7] == "marker-present" && f[8] == measuredInstance -> "present-bound-to-measured-instance"
            f[7] == "marker-missing" && f[8] == "-" -> "missing"
            else -> throw Reject("result")
        }
        return marker + "|" + (if (currentPid == measuredPid) "reader-same-process" else "reader-new-process")
    }
}

/**
 * Committed synthetic regression cases for the classifier and marker binding. They
 * run as the first gated step of the diagnostic (before any fixture interaction) and
 * can be run on a JVM host; see the PR for the command.
 */
object RecordDumpAnalyzerCases {
    private const val A = "nl.atlas.gallery"
    private const val R = RecordDumpAnalyzer.RECIPIENT
    private const val ATLAS_REC = "ActivityRecord{aaa1 u0 nl.atlas.gallery/.MainActivity t7}"
    private const val REC = "ActivityRecord{bbb2 u0 $R/.RecipientActivity t7}"
    const val COUNT = 22

    private fun dump(hist: Boolean = false, lastPaused: Boolean = false, fin: Boolean = false,
                     extra: List<String> = emptyList(), atlasHist: Boolean = true, resumed: Boolean = true,
                     taskHeader: Boolean = true) = buildString {
        appendLine("ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)")
        appendLine("Display #0 (activities from top to bottom):")
        if (taskHeader) appendLine("    * Task{1a2b #7 type=standard A=10123:nl.atlas.gallery}")
        if (hist) {
            appendLine("      * Hist  #1: $REC")
            appendLine("          packageName=$R processName=$R")
            appendLine("          state=DESTROYING stopped=false finishing=true")
        }
        if (atlasHist) {
            appendLine("      * Hist  #0: $ATLAS_REC")
            appendLine("          state=RESUMED stopped=false finishing=false")
        }
        if (lastPaused) appendLine("    mLastPausedActivity: $REC")
        if (fin) { appendLine("  Activities waiting to finish:"); appendLine("    * Fin #0: $REC"); appendLine("        state=FINISHING finishing=true") }
        if (resumed) appendLine("  ResumedActivity: $ATLAS_REC")
        extra.forEach { appendLine(it) }
    }

    private fun cat(d: String) = RecordDumpAnalyzer.analyze(d, A, "bbb2").category

    fun run(): List<String> {
        val failures = mutableListOf<String>()
        var count = 0
        fun check(name: String, ok: Boolean) { count++; if (!ok) failures += name }
        // Complete snapshots.
        check("complete-empty", cat(dump()) == "valid-absence")
        check("complete-active", cat(dump(hist = true)) == "retained-active-or-pending")
        check("complete-historical", cat(dump(lastPaused = true)) == "historical-only-reference")
        check("complete-pending-finish", cat(dump(fin = true)) == "retained-active-or-pending")
        check("record-block-not-unknown", RecordDumpAnalyzer.analyze(dump(hist = true), A, "bbb2").unknown == 0)
        // Partial snapshots are incomplete, never empty.
        check("partial-no-task", cat(dump(taskHeader = false)) == "incomplete")
        check("partial-no-atlas-hist", cat(dump(atlasHist = false)) == "incomplete")
        check("partial-no-resumed", cat(dump(resumed = false)) == "incomplete")
        check("partial-header-only", cat("ACTIVITY MANAGER ACTIVITIES\n  $ATLAS_REC\n") == "incomplete")
        // Malformed or unrecognised references are unknown, even beside a recognised historical one.
        check("malformed-beside-historical", cat(dump(lastPaused = true,
            extra = listOf("  mSomething: ActivityRecord{bbb2 u0 $R}"))) == "unknown-reference")
        check("bare-former-id", cat(dump(extra = listOf("  mPendingRecord=bbb2"))) == "unknown-reference")
        check("bare-package", cat(dump(extra = listOf("  pending=$R/.RecipientActivity"))) == "unknown-reference")
        check("unknown-prefix", cat(dump(extra = listOf("  mNewField: $REC"))) == "unknown-reference")
        // Classification keeps unknown and incomplete samples.
        fun s(d: String, i: Int) = RecordDumpAnalyzer.analyze(d, A, "bbb2").copy(index = i, elapsedMs = i * 500L)
        val unknownThenEmpty = RecordDumpAnalyzer.classify(listOf(
            s(dump(extra = listOf("  mNewField: $REC")), 0), s(dump(), 1)))
        check("unknown-then-empty", unknownThenEmpty.startsWith("inconclusive-unknown-reference-section|"))
        check("active-then-empty", RecordDumpAnalyzer.classify(listOf(s(dump(hist = true), 0), s(dump(), 1)))
            .startsWith("valid-absence-from-complete-relevant-sections|"))
        check("historical-final", RecordDumpAnalyzer.classify(listOf(s(dump(hist = true), 0), s(dump(lastPaused = true), 1)))
            .startsWith("positively-identified-historical-only-reference|"))
        // Marker reader binding.
        val inst = "c".repeat(32)
        val reader = "d".repeat(32)
        fun mk(pid: String = "4242", api: String = "33", uid: String = "10123", own: String = reader,
               result: String = "marker-present", marker: String = inst) =
            listOf("ATLAS1162", "n", "marker-read", own, uid, pid, api, result, marker)
        fun verdict(f: List<String>, current: Int) = try {
            RecordDumpAnalyzer.markerVerdict(f, "n", inst, 10123, 4000, 10123, current, 33)
        } catch (e: RecordDumpAnalyzer.Reject) { "reject-" + e.reason }
        check("marker-new-process", verdict(mk(), 4242) == "present-bound-to-measured-instance|reader-new-process")
        check("marker-same-process", verdict(mk(pid = "4000"), 4000) == "present-bound-to-measured-instance|reader-same-process")
        check("marker-wrong-pid", verdict(mk(pid = "4243"), 4242) == "reject-reader-pid")
        check("marker-wrong-api", verdict(mk(api = "35"), 4242) == "reject-reader-api")
        check("marker-own-instance", verdict(mk(own = inst), 4242) == "reject-reader-instance")
        check("marker-missing", verdict(mk(result = "marker-missing", marker = "-"), 4242) == "missing|reader-new-process")
        if (count != COUNT) failures += "case-count"
        return failures
    }
}
