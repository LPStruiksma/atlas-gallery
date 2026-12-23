package nl.atlas.gallery.testkit

import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.concurrent.thread

/**
 * PROBE ONLY (#1368): an activity closes while the launcher is stuck in the relaunch that a
 * change to dark or light asks of it, as the two records of run 51274486774 show.
 */
class LauncherHang1368ProbeTest {
    private val lines = ArrayList<String>()

    @Before fun logTransitions() {
        say("wm logging: " + testShell("wm logging enable-text WM_DEBUG_WINDOW_TRANSITIONS WM_DEBUG_WINDOW_TRANSITIONS_MIN WM_DEBUG_SYNC_ENGINE"))
        say("shell logging: " + testShell("$SHELL_DUMP protolog enable-text WM_SHELL_TRANSITIONS"))
    }

    @After fun wake() {
        launcher("CONT")
        testShell("cmd role add-role-holder --user 0 android.app.role.HOME $LAUNCHER")
        testShell("cmd uimode night no")
        testShell("wm logging disable-text WM_DEBUG_WINDOW_TRANSITIONS WM_DEBUG_WINDOW_TRANSITIONS_MIN WM_DEBUG_SYNC_ENGINE")
        testShell("$SHELL_DUMP protolog disable-text WM_SHELL_TRANSITIONS")
        SystemClock.sleep(3_000)
    }

    @Test fun a_stuckLauncherThenRestartBetween() {
        say("SHELL DUMP\n" + testShell(SHELL_DUMP).lineSequence().take(250).joinToString("\n"))
        arm("launcher runs")
        night("yes")
        arm("launcher runs, theme changed")
        launcher("STOP")
        night("no")
        repeat(2) { arm("launcher stuck in its relaunch") }
        restart()
        repeat(2) { arm("launcher restarted") }
        throw AssertionError("PROBE REPORT\n" + lines.joinToString("\n"))
    }

    @Test fun b_stuckLauncherRestartedDuringTheClose() {
        arm("launcher runs")
        launcher("STOP")
        night("yes")
        val helper = thread { SystemClock.sleep(8_000); restart() }
        repeat(2) { arm("launcher stuck, restarted after 8 s") }
        helper.join()
        throw AssertionError("PROBE REPORT\n" + lines.joinToString("\n"))
    }

    @Test fun c_stuckLauncherIsNotTheHomeScreen() {
        say("role: " + testShell("cmd role add-role-holder --user 0 android.app.role.HOME nl.atlas.gallery.test"))
        testShell("input keyevent KEYCODE_HOME")
        SystemClock.sleep(3_000)
        say("holder: " + testShell("cmd role get-role-holders --user 0 android.app.role.HOME"))
        arm("quiet home, launcher runs")
        launcher("STOP")
        night("yes")
        repeat(2) { arm("quiet home, launcher stuck") }
        throw AssertionError("PROBE REPORT\n" + lines.joinToString("\n"))
    }

    private fun night(value: String) {
        say("night $value: " + testShell("cmd uimode night $value"))
        SystemClock.sleep(500)
        say(launcherState())
    }

    private fun restart() {
        val began = SystemClock.uptimeMillis()
        testShell("am force-stop $LAUNCHER")
        var pid = ""
        while (pid.isEmpty() && SystemClock.uptimeMillis() - began < 20_000) {
            pid = testShell("pidof $LAUNCHER")
            SystemClock.sleep(100)
        }
        say("restarted the launcher: pid $pid after ${SystemClock.uptimeMillis() - began} ms\n" + launcherState())
    }

    private fun arm(name: String) {
        val began = SystemClock.uptimeMillis()
        var opened = -1L
        val result = runCatching {
            val scenario = ActivityScenario.launch(ComponentActivity::class.java)
            opened = SystemClock.uptimeMillis() - began
            SystemClock.sleep(500)
            val closing = SystemClock.uptimeMillis()
            runCatching { scenario.close() }.fold(
                { "closed in ${SystemClock.uptimeMillis() - closing} ms" },
                { "CLOSE FAILED after ${SystemClock.uptimeMillis() - closing} ms: $it" })
        }.getOrElse { "OPEN FAILED after ${SystemClock.uptimeMillis() - began} ms: $it" }
        say("ARM $name: opened in $opened ms, $result")
        if ("FAILED" in result) {
            say(launcherState())
            say(testShell("dumpsys activity activities").lineSequence()
                .filter { "Hist " in it || "state=" in it || "ResumedActivity" in it || "waiting to stop" in it }
                .take(40).joinToString("\n"))
            say("SHELL DUMP\n" + testShell(SHELL_DUMP).lineSequence().take(250).joinToString("\n"))
            say("TRANSITION LOG\n" + testShell("logcat -d -v time -t 6000 -s WindowManager:V WindowManagerShell:V ShellTransitions:V ActivityTaskManager:V")
                .lineSequence().toList().takeLast(250).joinToString("\n"))
        }
    }

    private fun launcherState(): String = "launcher: " + testShell("dumpsys activity activities").lineSequence()
        .dropWhile { "Hist " !in it || LAUNCHER !in it }.drop(1).takeWhile { "Hist " !in it }
        .filter { l -> STATE.any { it in l } }.joinToString(" | ") { it.trim() }

    private fun launcher(signal: String) {
        val pid = testShell("pidof $LAUNCHER")
        say("$signal launcher $pid: " + testShell("su 0 kill -$signal $pid") + " state " +
            testShell("su 0 ps -o S,NAME -p $pid").replace('\n', ' '))
    }

    private fun say(text: String) = synchronized(lines) {
        lines += text
        text.lineSequence().forEach { Log.i("ATLAS_TESTKIT", "PROBE1368 $it") }
    }

    private companion object {
        const val LAUNCHER = "com.android.launcher3"
        const val SHELL_DUMP = "dumpsys activity service com.android.systemui/.SystemUIService WMShell"
        val STATE = listOf("mPendingRelaunchCount", "nowVisible", "state=", "mNumDrawnWindows", "lastVisibleTime")
    }
}
