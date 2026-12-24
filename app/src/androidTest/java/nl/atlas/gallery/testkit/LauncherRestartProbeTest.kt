package nl.atlas.gallery.testkit

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** PROBE ONLY (#2143): does the navigation bar come back when the launcher is stopped? */
@RunWith(AndroidJUnit4::class)
class LauncherRestartProbeTest {
    @Test fun theBarComesBack() {
        repeat(4) { round ->
            assertTrue("a bar before round $round", systemNavigationBar() > 0)
            val start = SystemClock.uptimeMillis()
            testShell("am force-stop com.android.launcher3")
            var gone = -1L
            while (SystemClock.uptimeMillis() - start < 5_000L) {
                if (systemNavigationBar() == 0) { gone = SystemClock.uptimeMillis() - start; break }
                SystemClock.sleep(20L)
            }
            Log.i(TEST_KIT_LOG_TAG, "PROBE round $round: bar gone after $gone ms")
            while (systemNavigationBar() == 0 && SystemClock.uptimeMillis() - start < 30_000L) SystemClock.sleep(20L)
            Log.i(TEST_KIT_LOG_TAG, "PROBE round $round: bar ${systemNavigationBar()} px after " +
                "${SystemClock.uptimeMillis() - start} ms; pid ${testShell("pidof com.android.launcher3")}; focus ${DeviceBaseline.focus()}")
            assertTrue("no bar after round $round", systemNavigationBar() > 0)
            SystemClock.sleep(4_000L)
        }
        val back = MissingNavigationBar.restartLauncher()
        Log.i(TEST_KIT_LOG_TAG, "PROBE restartLauncher $back")
        assertNotNull(back)
        val log = testShell("logcat -d -v time")
        log.lineSequence().filter { "recreateTaskbar:" in it || "TaskbarManager created" in it }.toList().takeLast(24)
            .forEach { Log.i(TEST_KIT_LOG_TAG, "PROBE ${it.take(300)}") }
    }
}
