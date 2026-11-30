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
 * afterwards put back exactly what it found, waiting again.
 */
internal class S24DisplayRule(private val landscape: Boolean = false) : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val wanted = DisplayMode(if (landscape) "2340x1080" else "1080x2340", 450)
                val found = runCatching { display() }.getOrNull()
                if (found?.mode == wanted) {
                    Log.i(TAG, "display already $wanted, navigation bar ${navigationBar()}; not changed")
                    base.evaluate()
                    return
                }
                changeDisplay("wm size ${wanted.size}", "wm density ${wanted.density}")
                try {
                    base.evaluate()
                } finally {
                    // Awaited too: the next test must not start on a bar that is
                    // still on its way back (run 46357275671: reset at 43.9 s,
                    // next change at 44.1 s, old bar until 45.3 s).
                    changeDisplay(
                        found?.takeIf { it.sizeOverridden }?.let { "wm size ${it.mode.size}" }
                            ?: "wm size reset",
                        found?.takeIf { it.densityOverridden }?.let { "wm density ${it.mode.density}" }
                            ?: "wm density reset")
                }
            }
        }

    private fun changeDisplay(vararg commands: String) {
        val displayBefore = runCatching { display()?.mode }.getOrNull()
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
        val displayNow = display()?.mode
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

    /** What `wm size` and `wm density` report: the mode in force and whether it is an override. */
    private fun display(): DisplayState? {
        val sizes = Regex("""size:\s*(\d+x\d+)""").findAll(shell("wm size"))
            .map { it.groupValues[1] }.toList()
        val densities = Regex("""density:\s*(\d+)""").findAll(shell("wm density"))
            .mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        val size = sizes.lastOrNull() ?: return null
        val density = densities.lastOrNull()?.takeIf { it > 0 } ?: return null
        return DisplayState(DisplayMode(size, density), sizes.size > 1, densities.size > 1)
    }

    private data class DisplayMode(val size: String, val density: Int)

    private data class DisplayState(
        val mode: DisplayMode, val sizeOverridden: Boolean, val densityOverridden: Boolean
    )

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
