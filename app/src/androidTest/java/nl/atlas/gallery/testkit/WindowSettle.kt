package nl.atlas.gallery.testkit

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.clearSystemAnrDialogs

/**
 * Call after anything that changes the window: display size, rotation, night
 * mode, recreate, coming back from a system dialog (rule 6). The system
 * applies those on its own schedule and Compose's idle check cannot see it.
 *
 * Returns when the keyboard, system-bar and cutout insets and the window size
 * are the same on two frames in a row and an app window has focus.
 */
fun ComposeTestRule.awaitWindowSettled(timeoutMs: Long = 10_000L) {
    awaitNavigationBarBack()
    var last = "no Compose window yet"
    try {
        awaitThat("the window to settle", timeoutMs) {
            val views = rootViews()
            if (views.isEmpty()) return@awaitThat false
            val frames = sampleOnFrames { views.map { it.windowState() } }
            last = frames.last().toString()
            val focused = frames.last().any { it.focused }
            if (!focused) dismissSystemAnrDialog()
            frames.distinct().size == 1 && focused
        }
    } catch (timeout: AssertionError) {
        throw AssertionError("${timeout.message}; last window state: $last", timeout)
    }
}

/**
 * After a font-scale or night change Android takes the navigation bar down and puts it back a
 * moment later. A screen laid out in between is one bar taller at the bottom and jumps when the
 * bar returns: the Albums tab moved 135 px under the finger, always one bar (#1454).
 *
 * The bar's inset "ignoring visibility" is above zero in every navigation mode, also while the
 * app hides the bar, so zero means the bar itself is away. Waits until both the system and a
 * window of this test have it back. Never fails a test: it logs and goes on after [timeoutMs],
 * and a device that never showed a bar in this process is not waited for again.
 */
internal fun ComposeTestRule.awaitNavigationBarBack(timeoutMs: Long = 5_000L) {
    if (deviceWithoutBar) return
    val start = SystemClock.uptimeMillis()
    var waited = false
    while (true) {
        val system = systemNavigationBar()
        val windows = rootViews().mapNotNull { it.rootWindowInsets }.map { it.navigationBar() }
        val after = SystemClock.uptimeMillis() - start
        if (system > 0 && (windows.isEmpty() || windows.any { it > 0 })) {
            barSeen = true
            if (waited) Log.i(TEST_KIT_LOG_TAG, "the navigation bar was away and came back after " +
                "$after ms: system $system px, windows $windows")
            return
        }
        if (after >= timeoutMs) {
            deviceWithoutBar = !barSeen
            Log.w(TEST_KIT_LOG_TAG, "the navigation bar stayed away for $after ms: system " +
                "$system px, windows $windows, seen earlier in this process: $barSeen")
            return
        }
        waited = true
        SystemClock.sleep(50L)
    }
}

private var barSeen = false
private var deviceWithoutBar = false

/** The navigation bar the system would give a full-screen window right now; 0 when it is away. */
internal fun systemNavigationBar(): Int =
    InstrumentationRegistry.getInstrumentation().targetContext
        .getSystemService(WindowManager::class.java)
        .currentWindowMetrics.windowInsets.navigationBar()

private fun WindowInsets.navigationBar(): Int =
    getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
        .run { maxOf(left, top, right, bottom) }

private var lastAnrCheck = 0L

/**
 * The emulator's launcher sometimes stops responding, and its system "isn't
 * responding" dialog then takes focus from the app: no keyboard can open and
 * no window settles (run 44338113784, shard 1, all six runs). That is the
 * device, not ATLAS. Presses Wait on such a dialog, at most once every two
 * seconds, and logs it. Never touches the app's own windows.
 */
internal fun dismissSystemAnrDialog() {
    val now = SystemClock.uptimeMillis()
    if (now - lastAnrCheck < 2_000L) return
    lastAnrCheck = now
    val cleared = runCatching { clearSystemAnrDialogs(attempts = 1) }.getOrDefault(0)
    if (cleared > 0) Log.w(TEST_KIT_LOG_TAG, "dismissed a system 'isn't responding' dialog")
}

internal data class WindowState(
    val width: Int, val height: Int, val keyboard: Int,
    val bars: String, val cutout: String, val focused: Boolean
)

internal fun View.windowState(): WindowState {
    val insets = rootWindowInsets
    return WindowState(
        width = rootView.width,
        height = rootView.height,
        keyboard = insets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0,
        bars = insets?.getInsets(WindowInsets.Type.systemBars())?.toString() ?: "-",
        cutout = insets?.getInsets(WindowInsets.Type.displayCutout())?.toString() ?: "-",
        focused = hasWindowFocus()
    )
}
