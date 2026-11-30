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
 * it rebuilds that bar on its own schedule, about 1.5 s later, and until then
 * the bar keeps its old pixel height (126 px = 48 dp at 420 dpi; 135 px at
 * 450). A test that started measuring in between saw its content area move
 * by 3.2 dp. The rule therefore waits for that one event, the bar reaching
 * its height at the new density, before the test starts.
 */
internal class S24DisplayRule(private val landscape: Boolean = false) : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val densityBefore = density()
                val barBefore = navigationBar()
                shell("wm size ${if (landscape) "2340x1080" else "1080x2340"}")
                shell("wm density 450")
                awaitNavigationBarRescaled(densityBefore, barBefore)
                try {
                    base.evaluate()
                } finally {
                    shell("wm size reset")
                    shell("wm density reset")
                }
            }
        }

    /**
     * Never fails a test: when the bar cannot be read, has no size, or does
     * not arrive in time, this logs what it saw and lets the test run.
     */
    private fun awaitNavigationBarRescaled(densityBefore: Int?, barBefore: Insets?) {
        val densityNow = density()
        val start = SystemClock.uptimeMillis()
        val before = barBefore?.longestSide() ?: 0
        if (densityBefore == null || densityNow == null || before == 0) {
            Log.w(TAG, "navigation bar not awaited: density $densityBefore -> $densityNow, bar $barBefore")
            return
        }
        val expected = Math.round(before.toFloat() * densityNow / densityBefore)
        var last: Insets? = barBefore
        while (SystemClock.uptimeMillis() - start < TIMEOUT_MS) {
            last = navigationBar()
            val now = last?.longestSide()
            if (now != null && kotlin.math.abs(now - expected) <= 1) {
                Log.i(TAG, "navigation bar rescaled: density $densityBefore -> $densityNow, " +
                    "bar $barBefore -> $last, after_ms=${SystemClock.uptimeMillis() - start}")
                return
            }
            SystemClock.sleep(POLL_MS)
        }
        Log.w(TAG, "navigation bar did not reach $expected px in $TIMEOUT_MS ms: " +
            "density $densityBefore -> $densityNow, bar $barBefore -> $last")
    }

    /** The density in force: the override when there is one, else the physical one. */
    private fun density(): Int? =
        Regex("""density:\s*(\d+)""").findAll(shell("wm density")).lastOrNull()
            ?.groupValues?.get(1)?.toIntOrNull()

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
        const val TAG = "ATLAS_S24_DISPLAY"
        const val TIMEOUT_MS = 10_000L
        const val POLL_MS = 50L
    }
}
