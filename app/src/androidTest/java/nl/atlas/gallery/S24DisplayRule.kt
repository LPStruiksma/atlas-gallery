package nl.atlas.gallery

import android.graphics.Insets
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.WindowInsets
import android.view.WindowManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Renders at the owner's Galaxy S24+ size (1080×2340, density 450) for the
 * test, then restores the emulator's own display. Shared by evidence tests.
 * [landscape] turns the phone sideways (2340×1080).
 *
 * #968: the emulator's launcher owns the navigation bar. After `wm density`
 * it rebuilds that bar on its own schedule, about 1.4 s later, and until then
 * the bar keeps its old pixel height (126 px = 48 dp at 420 dpi; 135 px at
 * 450). A test that started measuring in between saw its content area move
 * by 3.2 dp. The rule therefore waits for that one event, the bar reaching
 * its height at the new density, before the test starts.
 */
internal class S24DisplayRule(private val landscape: Boolean = false) : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                changeDisplay(
                    "wm size ${if (landscape) "2340x1080" else "1080x2340"}", "wm density 450")
                try {
                    base.evaluate()
                } finally {
                    // Awaited too: the next test must not start on a bar that is
                    // still on its way back (run 46357275671: reset at 43.9 s,
                    // next change at 44.1 s, bar 126 px until 45.3 s).
                    changeDisplay("wm size reset", "wm density reset")
                }
            }
        }

    private fun changeDisplay(vararg commands: String) {
        val displayBefore = runCatching { display() }.getOrNull()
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
        val displayNow = display()
        val start = SystemClock.uptimeMillis()
        if (displayBefore == null || displayNow == null) {
            Log.w(TAG, "navigation bar not awaited: display $displayBefore -> $displayNow, bar $barBefore")
            return
        }
        if (displayBefore == displayNow) return
        val known = settled[displayNow]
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
                if (settled[displayBefore] == null && known == null) settled[displayBefore] = basis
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

    /** The size and density in force: the override when there is one, else the physical one. */
    private fun display(): DisplayMode? {
        val size = Regex("""size:\s*(\d+x\d+)""").findAll(shell("wm size")).lastOrNull()
            ?.groupValues?.get(1)
        val density = Regex("""density:\s*(\d+)""").findAll(shell("wm density")).lastOrNull()
            ?.groupValues?.get(1)?.toIntOrNull()
        return if (size == null || density == null || density == 0) null else DisplayMode(size, density)
    }

    private data class DisplayMode(val size: String, val density: Int)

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
        /** The slowest rebuild in run 46416148985 took 2.2 s (631 waits); a skipped one never comes. */
        const val TIMEOUT_MS = 4_000L
        const val POLL_MS = 50L
    }
}
