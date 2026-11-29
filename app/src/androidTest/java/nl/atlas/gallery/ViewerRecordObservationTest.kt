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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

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
    private val shell = Executors.newSingleThreadExecutor()
    private var phase = "setup"
    private var step = "arguments"
    private var lastSample = -1
    private var t0 = SystemClock.elapsedRealtime()
    private var measuredLaunches = 0
    private var measuredFinishes = 0
    private var markerReadLaunches = 0
    private var markerReaderFinishes = 0

    private class Stop(val reason: String) : RuntimeException(reason)

    private fun need(ok: Boolean, reason: String) {
        if (!ok) throw Stop(reason)
    }

    private fun elapsed() = SystemClock.elapsedRealtime() - t0

    private fun status(key: String, value: String) {
        inst.sendStatus(0, Bundle().apply { putString(key, value) })
    }

    /** Bounded phase/step progress so the host can write a stop record after a crash. */
    private fun at(newPhase: String, newStep: String) {
        phase = newPhase
        step = newStep
        status("obsStep", "$phase|$step|$lastSample|${elapsed()}")
    }

    /** Read-only system metadata, bounded in time; the text never leaves memory. */
    private fun metadata(command: String, timeoutMs: Long = 5000L): String {
        val pfd = ui.executeShellCommand(command)
        val read = shell.submit<String> {
            ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
        }
        return try {
            read.get(maxOf(1L, timeoutMs), TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            read.cancel(true)
            runCatching { pfd.close() }
            throw Stop("metadata-timeout")
        }
    }

    private fun uidOf(p: String): Int {
        val regex = Regex("^package:" + Regex.escape(p) + "\\s+uid:(\\d+)\\s*$")
        val matches = metadata("pm list packages -U $p").lineSequence()
            .mapNotNull { regex.matchEntire(it.trim()) }.toList()
        need(matches.size == 1, "package-uid")
        return matches.single().groupValues[1].toInt()
    }

    /** 0 when the process is gone; a single positive pid otherwise. */
    private fun pidOrZero(p: String, timeoutMs: Long = 5000L): Int {
        val value = metadata("pidof $p", timeoutMs).trim()
        if (value.isEmpty()) return 0
        need(value.matches(Regex("[1-9][0-9]*")), "package-pid")
        return value.toInt()
    }

    private fun activityDump(timeoutMs: Long = 5000L) = metadata("dumpsys activity -a activities", timeoutMs)

    private fun focused(): AccessibilityNodeInfo? {
        val windows = ui.windows.filter {
            it.isActive && it.isFocused && it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        }
        val root = windows.singleOrNull()?.root ?: return null
        val active = ui.rootInActiveWindow ?: return null
        return root.takeIf { active.windowId == root.windowId && active.packageName == root.packageName }
    }

    private fun focusedPackage(): String? = focused()?.packageName?.toString()

    private fun <T : Any> await(reason: String, limitMs: Long = 20000L, read: () -> T?): T {
        val deadline = SystemClock.elapsedRealtime() + limitMs
        while (SystemClock.elapsedRealtime() < deadline) {
            read()?.let { return it }
            try {
                ui.executeAndWaitForEvent({}, { e ->
                    e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                        e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
                        e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                }, minOf(500L, maxOf(1L, deadline - SystemClock.elapsedRealtime())))
            } catch (_: TimeoutException) { /* bounded event wait */ }
        }
        throw Stop(reason)
    }

    /** Sampling cadence: a bounded accessibility-event wait that never matches, so it only paces. */
    private fun pace(ms: Long) {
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

    /** One genuine tap on the focused, verified fixture's Finish button. No ATLAS wait here. */
    private fun tapFinish() {
        val button = await("finish-button") {
            val root = focused()?.takeIf { it.packageName?.toString() == pkg } ?: return@await null
            nodes(root, "Finish proof").singleOrNull()?.takeIf { it.packageName?.toString() == pkg }
        }
        tap(button)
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
        need(r.complete, "identity-metadata-incomplete")
        status("obsSections", RecordDumpAnalyzer.sectionInventory(snapshot))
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
        val base = RecordDumpAnalyzer.analyze(activityDump(), context.packageName, null)
        need(base.complete, "baseline-metadata-incomplete")
        need(base.originalMatchedIds == 0, "preexisting-recipient-record")
        status("obsBaseline", "complete|${base.originalMatchedIds}|${base.originalAtlasResumed}")

        at("measured", "launch")
        measuredLaunches = 1
        control(scenario, nonce, "measured")
        val id = establishIdentity(nonce)
        status("obsIdentity", listOf("R1", "uid-match", "pid-match", "distinct-from-atlas",
            if (id.atlasTask != null && id.atlasTask == id.recordTask) "same-task-as-atlas"
            else if (id.atlasTask == null || id.recordTask == null) "task-unknown" else "different-task",
            "focused-fixture").joinToString("|"))

        at("measured", "finish")
        tapFinish()
        measuredFinishes = 1
        val finishAt = SystemClock.elapsedRealtime()
        at("window", "sampling")
        val samples = mutableListOf<RecordDumpAnalyzer.Sample>()
        val window = 20000L
        val interval = 500L
        while (samples.size < 40) {
            val start = SystemClock.elapsedRealtime()
            val remaining = window - (start - finishAt)
            if (remaining <= 0) break
            val dump = activityDump(remaining)
            val pid = pidOrZero(pkg, maxOf(1L, window - (SystemClock.elapsedRealtime() - finishAt)))
            val atlasPid = pidOrZero(context.packageName, maxOf(1L, window - (SystemClock.elapsedRealtime() - finishAt)))
            val fp = focusedPackage()
            val s = RecordDumpAnalyzer.analyze(dump, context.packageName, id.record)
            val idx = samples.size
            lastSample = idx
            val drift = when {
                !s.complete -> "metadata-incomplete"
                atlasPid != Process.myPid() -> "atlas-pid-drift"
                pid != 0 && pid != id.pid -> "recipient-pid-drift"
                s.unexpectedRecipientIds > 0 -> "foreign-recipient-record"
                else -> null
            }
            val sample = s.copy(index = idx, elapsedMs = SystemClock.elapsedRealtime() - finishAt,
                recipientProcess = if (pid == 0) "gone" else "same-pid",
                atlasFocused = fp == context.packageName, recipientFocused = fp == pkg,
                sameTaskAsAtlas = s.recordTask?.let { it == id.atlasTask })
            samples += sample
            status("obsSample", sample.line())
            need(drift == null, drift ?: "")
            val wait = interval - (SystemClock.elapsedRealtime() - start)
            val left = window - (SystemClock.elapsedRealtime() - finishAt)
            if (wait > 0 && left > wait) pace(wait)
        }
        need(samples.isNotEmpty(), "no-sample")
        status("obsResult", RecordDumpAnalyzer.classify(samples))

        // Separately counted marker read: only after the final measured sample
        // and ATLAS focus return. Its own record is never sampled.
        at("marker", "atlas-return")
        atlas()
        at("marker", "launch")
        markerReadLaunches = 1
        control(scenario, nonce, "marker-read")
        val m = receipt()
        fixtureFailure(m)
        need(m.size == 9 && m[0] == "ATLAS1162" && m[1] == nonce && m[2] == "marker-read" &&
            m[3].matches(Regex("[a-f0-9]{32}")) && m[3] != id.instance, "marker-receipt-binding")
        need(m[4].toIntOrNull() == id.uid && m[4].toIntOrNull() == uidOf(pkg), "marker-uid")
        val marker = when {
            m[7] == "marker-present" && m[8] == id.instance -> "present-bound-to-measured-instance"
            m[7] == "marker-missing" && m[8] == "-" -> "missing"
            else -> throw Stop("marker-receipt-result")
        }
        status("obsMarker", marker)
        at("cleanup", "marker-reader-finish")
        tapFinish()
        markerReaderFinishes = 1
        atlas()
    }

    @Test fun recordFinishObservation() {
        assumeTrue("dedicated #1162 diagnostic workflow only", args.getString("atlasRecordObservation") == "true")
        val run = args.getString("obsRun").orEmpty()
        val head = args.getString("obsHead").orEmpty()
        val runId = args.getString("obsRunId").orEmpty()
        val pinned = args.getString("obsPinned").orEmpty()
        val cert = args.getString("recipientCert").orEmpty()
        t0 = SystemClock.elapsedRealtime()
        var stopClass = "none"
        var stopReason = "-"
        try {
            at("setup", "arguments")
            need(run.matches(Regex("[a-f0-9]{32}")) && head.matches(Regex("[a-f0-9]{40}")) &&
                runId.matches(Regex("[1-9][0-9]{0,19}")) &&
                pinned == "9bfa42519a722da04ad9d9ad86402982d0179092" &&
                cert.matches(Regex("[a-f0-9]{64}")), "arguments")
            need(Build.VERSION.SDK_INT.toString() == args.getString("obsApi"), "api-argument")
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
            status("obsCounts", "$measuredLaunches|$measuredFinishes|$markerReadLaunches|$markerReaderFinishes")
            status("obsStop", "$phase|$step|$stopClass|$stopReason|$lastSample|${elapsed()}")
            shell.shutdownNow()
        }
    }
}

/**
 * Pure in-memory classifier for one `dumpsys activity -a activities` snapshot.
 * No Android dependencies, so the host can exercise it. Each line that names a
 * recipient ActivityRecord is classified only by a positively recognised AOSP
 * dump prefix; every other mention is UNKNOWN, never absence.
 */
object RecordDumpAnalyzer {
    const val RECIPIENT = "nl.atlas.viewerproof.recipient"
    private val component = "(?:\\.RecipientActivity|" + Regex.escape("$RECIPIENT.RecipientActivity") + ")"

    // The exact #1161 predicates (pinned 9bfa425 records()/resumedRecord()).
    private val originalRecord = Regex("ActivityRecord\\{([0-9a-fA-F]+)\\s+u\\d+\\s+" +
        Regex.escape(RECIPIENT) + "/" + component + "(?:\\s|\\})")
    private fun originalResumed(p: String) = Regex(
        "(?:mResumedActivity|topResumedActivity|ResumedActivity)\\s*[:=]\\s*ActivityRecord\\{([0-9a-fA-F]+)\\s+u\\d+\\s+" +
            Regex.escape(p) + "/")
    private val token = Regex("ActivityRecord\\{([0-9a-fA-F]+)\\s+u\\d+\\s+([A-Za-z0-9_.]+)/([A-Za-z0-9_.$]+)((?:\\s+[^}\\s]+)*)\\s*\\}")
    private val taskSuffix = Regex("(?:^|\\s)t(-?\\d+)(?:\\s|$)")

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
        Regex("^(?:\\*\\s*)?Hist\\s+#\\d+:") to Kind.TASK_MEMBER,
        Regex("^Run\\s+#\\d+:") to Kind.TASK_MEMBER,
        Regex("^Activities=\\[") to Kind.TASK_MEMBER,
        Regex("^(?:\\*\\s*)?Fin\\s+#\\d+:") to Kind.PENDING_FINISH,
        Regex("^(?:\\*\\s*)?Stop\\s+#\\d+:") to Kind.PENDING_STOP,
        Regex("^(?:\\*\\s*)?Sleep\\s+#\\d+:") to Kind.PENDING_SLEEP,
        Regex("^mPausingActivity\\s*[:=]") to Kind.PAUSING,
        Regex("^(?:mResumedActivity|ResumedActivity|topResumedActivity|mTopResumedActivity|Resumed)\\s*[:=]") to Kind.RESUMED_POINTER,
        Regex("^(?:mFocusedApp|mFocusedActivity)\\s*[:=]") to Kind.FOCUS_POINTER,
        Regex("^mLastPausedActivity\\s*[:=]") to Kind.LAST_PAUSED,
        Regex("^(?:mLastNoHistoryActivity|mLastFocusedApp)\\s*[:=]") to Kind.HISTORICAL,
    )
    private val inventoryRules = listOf(
        "hist" to Regex("^(?:\\*\\s*)?Hist\\s+#\\d+:"),
        "run" to Regex("^Run\\s+#\\d+:"),
        "finish-list" to Regex("^Activities waiting to finish:"),
        "stop-list" to Regex("^Activities waiting to stop:"),
        "sleep-list" to Regex("^Activities waiting to sleep:"),
        "resumed" to Regex("^(?:mResumedActivity|ResumedActivity|topResumedActivity|mTopResumedActivity|Resumed)\\s*[:=]"),
        "last-paused" to Regex("^mLastPausedActivity\\s*[:=]"),
        "state-field" to Regex("(?:^|\\s)(?:state|mState)=[A-Z_]+"),
        "task-header" to Regex("^\\*\\s*(?:TaskRecord|Task)\\{"),
    )

    fun complete(dump: String, atlas: String) = dump.length in 1..8_000_000 &&
        dump.contains("ACTIVITY MANAGER ACTIVITIES") && dump.contains("ActivityRecord{") && dump.contains(atlas)

    data class IdentityView(val complete: Boolean, val recipientIds: Set<String>, val resumedRecipient: String?,
                            val atlasTask: String?, val recipientTask: String?)

    fun identity(dump: String, atlas: String): IdentityView {
        val ids = originalRecord.findAll(dump).map { it.groupValues[1] }.toSet()
        val resumed = originalResumed(RECIPIENT).findAll(dump).map { it.groupValues[1] }.toSet().singleOrNull()
        val recipientTok = resumed?.let { r -> token.findAll(dump).firstOrNull { it.groupValues[1] == r } }
        // ATLAS's own records (ActivityScenario host); a single task id or unknown.
        val atlasTask = token.findAll(dump).filter { it.groupValues[2] == atlas }
            .mapNotNull { taskOf(it.groupValues[4]) }.toSet().singleOrNull()
        return IdentityView(complete(dump, atlas), ids, resumed, atlasTask, recipientTok?.let { taskOf(it.groupValues[4]) })
    }

    private fun taskOf(suffix: String): String? = taskSuffix.findAll(suffix).map { it.groupValues[1] }.toSet().singleOrNull()

    /** Counts of recognised section prefixes in the whole snapshot (any package), for per-image source justification. */
    fun sectionInventory(dump: String): String {
        val lines = dump.lineSequence().map { it.trim() }.toList()
        return inventoryRules.joinToString("|") { (name, rule) -> name + "=" + minOf(999, lines.count { rule.containsMatchIn(it) }) }
    }

    data class Sample(
        val complete: Boolean, val originalMatchedIds: Int, val formerIdPresent: Boolean,
        val unexpectedRecipientIds: Int, val counts: Map<Kind, Int>, val lifecycle: String,
        val finishing: String, val recordTask: String?, val originalRecordsEmpty: Boolean,
        val originalAtlasResumed: Boolean, val originalRecordGone: Boolean,
        val index: Int = -1, val elapsedMs: Long = -1, val recipientProcess: String = "-",
        val atlasFocused: Boolean = false, val recipientFocused: Boolean = false,
        val sameTaskAsAtlas: Boolean? = null,
    ) {
        private fun n(k: Kind) = counts[k] ?: 0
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
            n(Kind.HISTORICAL), n(Kind.UNKNOWN), lifecycle, finishing,
            when (sameTaskAsAtlas) { true -> "same-task"; false -> "other-task"; null -> "task-absent" },
            originalAtlasResumed, atlasFocused, recipientFocused, recipientProcess,
            originalRecordsEmpty, originalRecordGone, category).joinToString("|")
    }

    fun analyze(dump: String, atlas: String, former: String?): Sample {
        val ok = complete(dump, atlas)
        val ids = originalRecord.findAll(dump).map { it.groupValues[1] }.toSet()
        val counts = mutableMapOf<Kind, Int>()
        var unexpected = 0
        var recordTask: String? = null
        val states = mutableSetOf<String>()
        val finishing = mutableSetOf<String>()
        val lines = dump.lines()
        var blockIndent = -1
        for (raw in lines) {
            val indent = raw.length - raw.trimStart().length
            val line = raw.trim()
            if (blockIndent >= 0) {
                if (line.isNotEmpty() && indent <= blockIndent) blockIndent = -1
                else {
                    Regex("(?:^|\\s)(?:state|mState)=([A-Z_]+)").find(line)?.let { states += it.groupValues[1] }
                    Regex("(?:^|\\s)finishing=(true|false)").find(line)?.let { finishing += it.groupValues[1] }
                }
            }
            val mentions = token.findAll(line).filter {
                it.groupValues[2] == RECIPIENT && Regex(component).matches(it.groupValues[3])
            }.toList()
            if (mentions.isEmpty()) continue
            for (m in mentions) {
                val id = m.groupValues[1]
                if (former != null && id != former) { unexpected++; continue }
                val kind = rules.firstOrNull { it.first.containsMatchIn(line) }?.second ?: Kind.UNKNOWN
                counts[kind] = (counts[kind] ?: 0) + 1
                if (kind == Kind.TASK_MEMBER || kind == Kind.PENDING_FINISH || kind == Kind.PENDING_STOP) {
                    taskOf(m.groupValues[4])?.let { recordTask = it }
                }
                if (line.startsWith("*") && (kind == Kind.TASK_MEMBER || kind == Kind.PENDING_FINISH ||
                        kind == Kind.PENDING_STOP || kind == Kind.PENDING_SLEEP)) blockIndent = indent
            }
        }
        val formerPresent = former != null && Regex("ActivityRecord\\{" + Regex.escape(former) + "(?:\\s|\\})").containsMatchIn(dump)
        val atlasResumed = originalResumed(atlas).findAll(dump).map { it.groupValues[1] }.toSet().singleOrNull() != null
        val recordsEmpty = ok && ids.isEmpty()
        return Sample(ok, ids.size, formerPresent, unexpected, counts,
            when (states.size) { 0 -> "state-absent"; 1 -> "state-" + states.single().lowercase(); else -> "state-ambiguous" },
            when (finishing.size) { 0 -> "finishing-absent"; 1 -> "finishing-" + finishing.single(); else -> "finishing-ambiguous" },
            recordTask, recordsEmpty, atlasResumed, ok && !formerPresent && recordsEmpty && atlasResumed)
    }

    /** Diagnostic classification of the ordered samples; never a teardown proof. */
    fun classify(samples: List<Sample>): String {
        val last = samples.last()
        val firstEmpty = samples.firstOrNull { it.originalRecordsEmpty }?.index ?: -1
        val firstGone = samples.firstOrNull { it.originalRecordGone }?.index ?: -1
        val classification = when (last.category) {
            "retained-active-or-pending" -> "retained-active-or-pending-record"
            "historical-only-reference" -> "positively-identified-historical-only-reference"
            "valid-absence" -> "valid-absence-from-complete-relevant-sections"
            "unknown-reference" -> "inconclusive-unknown-reference-section"
            else -> "inconclusive-incomplete-metadata"
        }
        return listOf(classification, samples.size, last.index, last.elapsedMs,
            "original-records-empty-first=$firstEmpty", "original-record-gone-first=$firstGone").joinToString("|")
    }
}
