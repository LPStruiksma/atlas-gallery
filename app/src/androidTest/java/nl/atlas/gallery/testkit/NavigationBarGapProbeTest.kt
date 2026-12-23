package nl.atlas.gallery.testkit

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.S24DisplayRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** PROBE ONLY (#1454): when is the navigation bar away after a font-scale or night change? */
@RunWith(AndroidJUnit4::class)
class NavigationBarGapProbeTest {
    @get:Rule internal val display = S24DisplayRule()

    private fun watch(what: String, change: () -> Unit): String {
        val began = SystemClock.uptimeMillis()
        val seen = StringBuilder("$what: ")
        var last = -1
        val changer = Thread(change).also { it.start() }
        while (SystemClock.uptimeMillis() - began < 4_000L) {
            val now = systemNavigationBar()
            if (now != last) { seen.append("${SystemClock.uptimeMillis() - began}ms=$now "); last = now }
            SystemClock.sleep(10L)
        }
        changer.join()
        return seen.toString()
    }

    @Test fun recordGaps() {
        val record = ArrayList<String>()
        try {
            repeat(4) {
                record += watch("font 2.0") { testShell("settings put system font_scale 2.0") }
                record += watch("night yes") { testShell("cmd uimode night yes") }
                record += watch("night no") { testShell("cmd uimode night no") }
                record += watch("font 1.0") { testShell("settings put system font_scale 1.0") }
                record += watch("font 2.0 + night yes") {
                    testShell("settings put system font_scale 2.0"); testShell("cmd uimode night yes")
                }
                record += watch("font 1.0 + night no") {
                    testShell("settings put system font_scale 1.0"); testShell("cmd uimode night no")
                }
            }
        } finally {
            testShell("settings put system font_scale 1.0"); testShell("cmd uimode night no")
        }
        record.forEach { android.util.Log.i(TEST_KIT_LOG_TAG, "GAPRECORD $it") }
    }
}

private fun systemNavigationBar(): Int =
    androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        .getSystemService(android.view.WindowManager::class.java)
        .currentWindowMetrics.windowInsets
        .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars())
        .run { maxOf(left, top, right, bottom) }
