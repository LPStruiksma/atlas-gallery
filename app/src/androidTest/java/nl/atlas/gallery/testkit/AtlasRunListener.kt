package nl.atlas.gallery.testkit

import android.accessibilityservice.AccessibilityService
import android.app.UiModeManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.AtlasApplication
import nl.atlas.gallery.UserEditFeedback
import nl.atlas.gallery.clearSystemAnrDialogs
import org.junit.runner.Description
import org.junit.runner.Result
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener

/** Log tag of the drift lines and the per-class drift summary. */
const val BASELINE_LOG_TAG = "ATLAS_BASELINE"

/** Log tag of the one device-state line per failing test. */
const val DIAG_LOG_TAG = "ATLAS_DIAG"

/**
 * Makes every test start from the same device state (docs/testing/EMULATOR_TESTS.md,
 * rule 7 and "Reading a red shard"). The shard script registers it on the
 * whole suite with the runner argument
 * `listener=nl.atlas.gallery.testkit.AtlasRunListener`; no Gradle change.
 *
 * - At the start of the run it brings the navigation bar back on a device that started without one
 *   ([MissingNavigationBar], #2143).
 * - At the start of the run it takes the launcher's place with an empty home screen ([QuietHome],
 *   #1368), and gives it back at the end.
 * - Then it records the baseline: keyboard hidden, display
 *   size and density, animator scale, night mode and the app on top.
 * - Before each test it compares the device with that baseline. Anything
 *   different is logged as one `ATLAS_BASELINE drift <what> left by <previous test>`
 *   line and put back: the keyboard is hidden (Back), a non-ATLAS app on top
 *   gets Back, settings and display size are restored.
 * - It also drops a message for the user that the app still keeps from the previous test
 *   ([LeftoverMessage], #2340), and logs it as drift.
 * - When the app that was on top at the start is gone and the home screen shows
 *   instead, Back cannot bring it back. The home screen becomes the baseline
 *   and that is logged once (#2187: the wait repeated before 250 tests, 14 min).
 * - For each failing test it logs one `ATLAS_DIAG <test> <describeDevice()>` line.
 * - At the end it logs how often each test class left drift behind.
 * - Around each test it runs a [SuiteHangWatch], so no test can hold the shard (#2223).
 * - At the start it gives the codec services more than one thread to answer them ([CodecAnswerThreads], #2467).
 *
 * On API 35 display 0, the normal path uses one window-displays snapshot
 * for focus and explicit IME source visibility. A contextual fallback is bounded.
 * The listener never touches the accessibility window list on that path: in
 * the #870 A/B the earlier listener, which asked UiAutomation for interactive
 * windows and their node trees before every test, came with teardown failures
 * the same tests never showed without it. Interactive windows are used only
 * to answer a system dialog it found, and switched back off afterwards.
 * A listener must never fail a test: every callback catches everything and logs it.
 */
class AtlasRunListener : RunListener() {
    private var baseline: DeviceBaseline? = null
    private var previousTest = "(run start)"
    private val driftByClass = linkedMapOf<String, Int>()
    private var checkedTests = 0
    private var checkMillis = 0L
    private val hangWatch = SuiteHangWatch()

    override fun testRunStarted(description: Description?) = guarded("testRunStarted") {
        guarded("navigation bar") { MissingNavigationBar.repair() }
        guarded("home screen") { QuietHome.start() }
        guarded("codec answer threads") { CodecAnswerThreads.raise() }
        DeviceBaseline.resetImeCounters()
        baseline = DeviceBaseline.baseline()
        Log.i(BASELINE_LOG_TAG, "baseline ${baseline?.describe()}")
    }

    override fun testStarted(description: Description) = guarded("testStarted") {
        val started = SystemClock.uptimeMillis()
        try {
            guarded("leftover message") { dropLeftoverMessage() }
            checkBaseline()
        } finally {
            checkedTests++
            checkMillis += SystemClock.uptimeMillis() - started
            hangWatch.testStarted(description.name())
        }
    }

    private fun dropLeftoverMessage() {
        val message = LeftoverMessage.drop() ?: return
        Log.w(BASELINE_LOG_TAG, "drift the message '$message' that no page had shown yet left by $previousTest")
        val owner = previousTest.substringBefore('#')
        driftByClass[owner] = (driftByClass[owner] ?: 0) + 1
    }

    private fun checkBaseline() {
        val base = baseline ?: DeviceBaseline.baseline().also { baseline = it }
        // A system "isn't responding" dialog (Quickstep on the CI emulator)
        // takes focus from every test after it: run 44856398928 shard 0 lost
        // ExternalPickerJourneyTest to one. Press Wait before the test starts.
        val first = DeviceBaseline.now()
        if (first.anrDialog) {
            val cleared = try {
                withInteractiveWindows { clearSystemAnrDialogs(attempts = 2) }
            } catch (t: Throwable) {
                Log.w(BASELINE_LOG_TAG, "clearing the system 'isn't responding' dialog failed", t)
                0
            }
            Log.w(BASELINE_LOG_TAG, "drift system 'isn't responding' dialog (cleared $cleared) " +
                "left by $previousTest")
            val owner = previousTest.substringBefore('#')
            driftByClass[owner] = (driftByClass[owner] ?: 0) + 1
        }
        var drift = settleAndCompare(base, if (first.anrDialog) DeviceBaseline.now() else first)
        if (drift.isNotEmpty()) {
            Log.w(BASELINE_LOG_TAG, "drift ${drift.joinToString(", ") { it.what }} " +
                "left by $previousTest")
            val owner = previousTest.substringBefore('#')
            driftByClass[owner] = (driftByClass[owner] ?: 0) + 1
            val target = base.withHomeIfTopAppIsGone(drift)
            if (target != base) {
                baseline = target
                drift = drift.filter { it.kind != DriftKind.TopApp }
                Log.w(BASELINE_LOG_TAG, "baseline top app ${base.topPackage} is gone; " +
                    "from here the baseline is the home screen ${target.topPackage}")
            }
            if (drift.isNotEmpty()) restore(target, drift)
        }
    }

    override fun testFinished(description: Description) = guarded("testFinished") {
        hangWatch.testFinished()
        previousTest = description.name()
    }

    override fun testFailure(failure: Failure) = guarded("testFailure") {
        // describeDevice() lists the accessibility windows; put the flag back after.
        val device = withInteractiveWindows { describeDevice() }
        Log.e(DIAG_LOG_TAG, "${failure.description.name()} $device")
    }

    override fun testRunFinished(result: Result?) = guarded("testRunFinished") {
        hangWatch.close()
        guarded("home screen") { QuietHome.stop() }
        Log.i(BASELINE_LOG_TAG, "checked $checkedTests test(s) in $checkMillis ms")
        Log.i(BASELINE_LOG_TAG, "IME fallback reads=${DeviceBaseline.fallbackReads}, unknown reads=${DeviceBaseline.unknownReads}")
        if (driftByClass.isEmpty()) {
            Log.i(BASELINE_LOG_TAG, "summary no drift")
        } else {
            driftByClass.forEach { (owner, count) ->
                Log.w(BASELINE_LOG_TAG, "summary $owner left drift $count time(s)")
            }
        }
    }

    /**
     * Reads the device and returns what differs from [base]. A test's window
     * and its keyboard go away a moment after the test ends, so a difference
     * counts only when it is still there after [SETTLE_MS] of real time.
     */
    private fun settleAndCompare(base: DeviceBaseline, first: DeviceBaseline): List<Drift> {
        val until = SystemClock.uptimeMillis() + SETTLE_MS
        var current = first
        var drift = base.compare(current)
        while (drift.isNotEmpty() && SystemClock.uptimeMillis() < until) {
            SystemClock.sleep(POLL_MS)
            current = DeviceBaseline.now()
            drift = base.compare(current)
        }
        if (current.keyboard == ImeState.UNKNOWN) {
            Log.w(BASELINE_LOG_TAG, "IME visibility unknown before next test; no inferred keyboard drift")
        }
        return drift
    }

    private fun restore(base: DeviceBaseline, drift: List<Drift>) {
        val kinds = drift.map { it.kind }.toSet()
        // The keyboard goes first: a display reset with the keyboard up can
        // leave LatinIME unavailable for the rest of the shard (#437).
        if (DriftKind.Keyboard in kinds && DeviceBaseline.keyboardState() == ImeState.SHOWN) {
            back()
        }
        if (DriftKind.Keyboard in kinds || DriftKind.TopApp in kinds || DriftKind.Display in kinds) {
            if (!waitFor { DeviceBaseline.keyboardState() == ImeState.HIDDEN }) {
                Log.w(BASELINE_LOG_TAG, "restore incomplete: keyboard hidden not established; no top-app or display reset")
                return
            }
        }
        if (DriftKind.TopApp in kinds) {
            // External Settings search can need more than one Back to return to
            // the launcher. Each action needs fresh positive external focus.
            repeat(3) {
                val top = DeviceBaseline.focus().topPackage
                if (top == null || top == base.topPackage || top.startsWith(ATLAS_PACKAGE)) return@repeat
                if (DeviceBaseline.keyboardState() != ImeState.HIDDEN) return@repeat
                back()
                waitFor(timeoutMs = 500L) { DeviceBaseline.focus().topPackage != top }
            }
        }
        if (DriftKind.Animator in kinds) {
            testShell(base.animatorScale?.let { "settings put global animator_duration_scale $it" }
                ?: "settings delete global animator_duration_scale")
        }
        if (DriftKind.Night in kinds) {
            testShell("cmd uimode night ${nightArgument(base.nightMode)}")
            waitFor { DeviceBaseline.nightMode() == base.nightMode }
        }
        if (DriftKind.Display in kinds) {
            if (!waitFor { DeviceBaseline.keyboardState() == ImeState.HIDDEN }) {
                Log.w(BASELINE_LOG_TAG, "restore incomplete: keyboard hidden not established before display reset")
                return
            }
            testShell(base.sizeOverride?.let { "wm size $it" } ?: "wm size reset")
            testShell(base.densityOverride?.let { "wm density $it" } ?: "wm density reset")
            waitFor { DeviceBaseline.display() == base.display }
        }
        val finalState = DeviceBaseline.now()
        val left = base.compare(finalState).map { it.what }.toMutableList()
        if (finalState.keyboard == ImeState.UNKNOWN) left.add("keyboard visibility unknown")
        if (base.topPackage != null && finalState.topPackage == null) left.add("top app unknown")
        if (base.display != null && finalState.display == null) left.add("display unknown")
        if (left.isNotEmpty()) {
            Log.w(BASELINE_LOG_TAG, "restore incomplete: ${left.joinToString(", ")}")
        }
    }

    /** A global Back. Needs no interactive windows. */
    private fun back() {
        runCatching {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }
    }

    /**
     * Runs [block] with UiAutomation's interactive windows on and puts the
     * service flags back as they were, so a found dialog does not leave the
     * flag on for the tests after it.
     */
    private fun <T> withInteractiveWindows(block: () -> T): T {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val before = automation.serviceInfo?.flags
        try {
            return block()
        } finally {
            val info = automation.serviceInfo
            if (before != null && info != null && info.flags != before) {
                info.flags = before
                automation.serviceInfo = info
            }
        }
    }

    private fun waitFor(timeoutMs: Long = RESTORE_MS, condition: () -> Boolean): Boolean {
        val until = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            if (runCatching(condition).getOrDefault(false)) return true
            if (SystemClock.uptimeMillis() >= until) return false
            SystemClock.sleep(POLL_MS)
        }
    }

    private inline fun guarded(callback: String, body: () -> Unit) {
        try {
            body()
        } catch (t: Throwable) {
            // The Throwable itself, so logcat keeps the full stack and every cause.
            Log.w(BASELINE_LOG_TAG, "listener $callback skipped: ${t.javaClass.name}: ${t.message}", t)
        }
    }

    private companion object {
        const val SETTLE_MS = 1_500L
        const val RESTORE_MS = 3_000L
        const val POLL_MS = 100L
        const val ATLAS_PACKAGE = "nl.atlas.gallery"

        fun Description.name(): String =
            if (methodName == null) className else "$className#$methodName"

        fun nightArgument(mode: Int) = when (mode) {
            UiModeManager.MODE_NIGHT_YES -> "yes"
            UiModeManager.MODE_NIGHT_NO -> "no"
            else -> "auto"
        }
    }
}

/**
 * #2340: what the app has to tell about a save is kept by the process when no page can show it,
 * and the next page shows it. All tests share one process: a refusal in a test that shows only a
 * part of the app came up as a card in the next test, on top of the row that test tapped.
 */
internal object LeftoverMessage {
    /** Forgets the message that waits for a page, and returns it. A page that is open keeps its own. */
    fun drop(feedback: UserEditFeedback = app().editFeedback): String? = synchronized(feedback) {
        val pending = UserEditFeedback::class.java.getDeclaredField("pending").apply { isAccessible = true }
        (pending.get(feedback) as String?).also { pending.set(feedback, null) }
    }

    private fun app() =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AtlasApplication
}

internal enum class ImeState { SHOWN, HIDDEN, UNKNOWN }

internal data class WindowSnapshot(
    val focus: Focus,
    val focusLine: String?,
    val contextValid: Boolean,
    val state: ImeState,
    val fallbackEligible: Boolean
)

private fun explicitIme(value: String?) = when (value) {
    "true" -> ImeState.SHOWN
    "false" -> ImeState.HIDDEN
    else -> ImeState.UNKNOWN
}

/** API35 fixture: display block, exact type token, explicit agreeing visibility.
 * Ignore records on other displays; a second active focus is ambiguous. */
internal fun parseWindowSnapshot(raw: String): WindowSnapshot {
    val lines = raw.lines().map { it.trim() }
    val sections = lines.withIndex().filter { it.value.startsWith("Display: mDisplayId=") }
    val zero = sections.filter { it.value.substringAfter("mDisplayId=").substringBefore(' ') == "0" }
    val unknown = WindowSnapshot(Focus.parse(null), null, false, ImeState.UNKNOWN, false)
    if (!lines.firstOrNull().orEmpty().startsWith("WINDOW MANAGER DISPLAY CONTENTS") ||
        zero.size != 1) return unknown
    val index = zero.single().index
    val end = sections.firstOrNull { it.index > index }?.index ?: lines.size
    val scoped = lines.subList(index + 1, end)
    val focusLine = scoped.filter { it.startsWith("mCurrentFocus=") }.singleOrNull()
    val focus = Focus.parse(focusLine)
    val otherActive = lines.withIndex().any {
        (it.index < index || it.index >= end) &&
            it.value.startsWith("mCurrentFocus=") && it.value != "mCurrentFocus=null"
    }
    val valid = focus.topPackage != null && !focus.anrDialog && !otherActive
    val sources = scoped.filter { line ->
        (line.startsWith("InsetsSource ") || line.startsWith("mSource=InsetsSource ")) &&
            line.split(' ').contains("type=ime")
    }
    val states = sources.map { line ->
        explicitIme(line.split(' ').filter { it.startsWith("visible=") }
            .singleOrNull()?.substringAfter('='))
    }
    val agreed = states.distinct().singleOrNull() ?: ImeState.UNKNOWN
    return WindowSnapshot(focus, focusLine, valid,
        if (valid) agreed else ImeState.UNKNOWN,
        valid && sources.isEmpty())
}

internal fun contextualFallback(before: WindowSnapshot, input: String, after: WindowSnapshot): ImeState {
    if (!before.contextValid || !after.contextValid || before.focusLine != after.focusLine) return ImeState.UNKNOWN
    val lines = input.lines().map { it.trim() }
    if (lines.filter { it.startsWith("mCurTokenDisplayId=") }.singleOrNull() != "mCurTokenDisplayId=0")
        return ImeState.UNKNOWN
    val client = lines.filter { it.startsWith("mFocusedWindowClient=") }.singleOrNull()
    if (client == null || !client.startsWith("mFocusedWindowClient=ClientState{") ||
        !client.contains(" mSelfReportedDisplayId=0}")) return ImeState.UNKNOWN
    val value = explicitIme(lines.filter { it.startsWith("mInputShown=") }.singleOrNull()?.substringAfter('='))
    if (after.state != ImeState.UNKNOWN && after.state != value) return ImeState.UNKNOWN
    if (before.state != ImeState.UNKNOWN && before.state != value) return ImeState.UNKNOWN
    // A changed/malformed source on the second bracket is not a valid fallback.
    if (after.state == ImeState.UNKNOWN && !after.fallbackEligible) return ImeState.UNKNOWN
    return value
}

internal enum class DriftKind { Keyboard, Display, Animator, Night, TopApp }

/** [topPackage] is the app on top now, for [DriftKind.TopApp] only. */
internal data class Drift(val kind: DriftKind, val what: String, val topPackage: String? = null)

/** Display size, density and rotation as the system reports them now. */
internal data class DisplayState(val width: Int, val height: Int, val densityDpi: Int, val rotation: Int) {
    override fun toString() = "${width}x$height ${densityDpi}dpi rotation $rotation"
}

/**
 * The device state a test must leave behind, read without the shell except
 * for the one-time `wm size`/`wm density` overrides at the start of the run.
 */
internal data class DeviceBaseline(
    val keyboard: ImeState,
    val display: DisplayState?,
    val sizeOverride: String?,
    val densityOverride: String?,
    val animatorScale: String?,
    val nightMode: Int,
    val topPackage: String?,
    /** A system "isn't responding" dialog has focus. Answered, never compared. */
    val anrDialog: Boolean = false,
    /** The launcher's package, read once for the baseline of a run. */
    val homePackage: String? = null
) {
    fun describe() = "keyboard ${keyboard.name.lowercase()}, display $display " +
        "(override size ${sizeOverride ?: "none"}, density ${densityOverride ?: "none"}), " +
        "animator scale ${animatorScale ?: "default"}, night ${nightMode}, top ${topPackage ?: "?"}, " +
        "home ${homePackage ?: "?"}"

    /** What [now] has that differs from this baseline. The keyboard baseline is always hidden. */
    fun compare(now: DeviceBaseline): List<Drift> = buildList {
        if (now.keyboard == ImeState.SHOWN) add(Drift(DriftKind.Keyboard, "keyboard shown"))
        if (display != null && now.display != null && now.display != display) {
            add(Drift(DriftKind.Display, "display ${now.display} (baseline $display)"))
        }
        if (now.animatorScale != animatorScale) {
            add(Drift(DriftKind.Animator, "animator scale ${now.animatorScale ?: "default"} " +
                "(baseline ${animatorScale ?: "default"})"))
        }
        if (now.nightMode != nightMode) {
            add(Drift(DriftKind.Night, "night mode ${now.nightMode} (baseline $nightMode)"))
        }
        if (topPackage != null && now.topPackage != null && now.topPackage != topPackage) {
            add(Drift(DriftKind.TopApp, "top app ${now.topPackage} (baseline $topPackage)", now.topPackage))
        }
    }

    /** This baseline, with the home screen on top when [drift] shows it replaced the baseline app. */
    fun withHomeIfTopAppIsGone(drift: List<Drift>): DeviceBaseline =
        if (homePackage != null && drift.any { it.kind == DriftKind.TopApp && it.topPackage == homePackage }) {
            copy(topPackage = homePackage)
        } else this

    companion object {
        private val context: Context
            get() = InstrumentationRegistry.getInstrumentation().targetContext

        /** The state now, without the shell overrides. */
        fun now(): DeviceBaseline = read(withOverrides = false)

        /** The baseline for a run: the state now, the keyboard counted as hidden. */
        fun baseline(): DeviceBaseline = read(withOverrides = true).copy(keyboard = ImeState.HIDDEN)

        private fun read(withOverrides: Boolean): DeviceBaseline {
            val snapshot = windowSnapshot()
            val focus = snapshot.focus
            return DeviceBaseline(
                keyboard = observeIme(snapshot),
                display = display(),
                sizeOverride = if (withOverrides) override("wm size", "Override size: ") else null,
                densityOverride = if (withOverrides) override("wm density", "Override density: ") else null,
                animatorScale = Settings.Global.getString(context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE),
                nightMode = nightMode(),
                topPackage = focus.topPackage,
                anrDialog = focus.anrDialog,
                homePackage = if (withOverrides) homePackage() else null
            )
        }

        var fallbackReads = 0
            private set
        var unknownReads = 0
            private set

        fun resetImeCounters() {
            fallbackReads = 0
            unknownReads = 0
        }

        private fun windowSnapshot(): WindowSnapshot = parseWindowSnapshot(
            shellOrEmpty("dumpsys window displays")
        )

        // A failed device read still yields "" (so visibility stays UNKNOWN, never
        // HIDDEN), but the full exception and stack trace go to the log first.
        private fun shellOrEmpty(command: String): String =
            try {
                testShell(command)
            } catch (t: Throwable) {
                Log.w(BASELINE_LOG_TAG, "device read failed: $command", t)
                ""
            }

        fun focus(): Focus = windowSnapshot().focus

        fun keyboardState(): ImeState = observeIme(windowSnapshot())

        private fun observeIme(snapshot: WindowSnapshot): ImeState {
            val state = when {
                Build.VERSION.SDK_INT == 35 && snapshot.state != ImeState.UNKNOWN -> snapshot.state
                !snapshot.contextValid || (Build.VERSION.SDK_INT == 35 && !snapshot.fallbackEligible) ->
                    ImeState.UNKNOWN
                else -> {
                    // One fresh input-method read; bracket it with the same
                    // explicit display/focus identity, never use a cached flag.
                    fallbackReads++
                    val input = shellOrEmpty("dumpsys -t 1 input_method")
                    val after = windowSnapshot()
                    contextualFallback(snapshot, input, after)
                }
            }
            if (state == ImeState.UNKNOWN) unknownReads++
            return state
        }

        fun nightMode(): Int =
            (context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).nightMode

        @Suppress("DEPRECATION")
        fun display(): DisplayState? = runCatching {
            val display = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
                .getDisplay(Display.DEFAULT_DISPLAY)
            val metrics = DisplayMetrics().also { display.getRealMetrics(it) }
            DisplayState(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, display.rotation)
        }.getOrNull()

        /** `--brief` ends with one `<package>/<activity>` line; the shell sees every package. */
        private fun homePackage(): String? = shellOrEmpty(
            "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME"
        ).lines().map { it.trim() }.lastOrNull { '/' in it && ' ' !in it }?.substringBefore('/')

        private fun override(command: String, prefix: String): String? =
            shellOrEmpty(command).lineSequence()
                .map { it.trim() }.firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)
    }
}

/**
 * The focused window from a `mCurrentFocus=Window{4282c7e u0 <title>}` line.
 * An activity window's title is `<package>/<activity>`; the system ANR dialog's
 * title starts with "Application Not Responding".
 */
internal data class Focus(val topPackage: String?, val anrDialog: Boolean) {
    companion object {
        /**
         * Plain string parsing, no Regex: the first version's pattern ended in
         * an unescaped `}`, which Android's ICU regex rejects, and the class
         * failed to load on the emulator (A/B run 44897203737).
         */
        fun parse(line: String?): Focus {
            val start = line?.indexOf("Window{") ?: -1
            val end = if (start < 0) -1 else line!!.indexOf('}', start)
            if (end < 0) return Focus(topPackage = null, anrDialog = false)
            // "<hash> u<user> <title>"
            val parts = line!!.substring(start + "Window{".length, end).split(' ', limit = 3)
            val title = parts.getOrNull(2)?.trim().orEmpty()
            val anr = title.startsWith("Application Not Responding", ignoreCase = true) ||
                title.contains("isn't responding", ignoreCase = true)
            val pkg = title.substringBefore('/', missingDelimiterValue = "")
                .takeIf { it.isNotBlank() && ' ' !in it }
            return Focus(topPackage = if (anr) null else pkg, anrDialog = anr)
        }
    }
}
