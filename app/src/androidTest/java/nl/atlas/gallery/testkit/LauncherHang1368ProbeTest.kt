package nl.atlas.gallery.testkit

import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import org.junit.After
import org.junit.Test

/** PROBE ONLY (#1368): how long an activity takes to close while the launcher stands still. */
class LauncherHang1368ProbeTest {
    private val lines = ArrayList<String>()

    @After fun wake() {
        launcher("CONT")
        testShell("cmd role add-role-holder --user 0 android.app.role.HOME $LAUNCHER")
    }

    @Test fun closeWhileTheLauncherStandsStill() {
        say("homes: " + testShell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME"))
        say("holder: " + testShell("cmd role get-role-holders --user 0 android.app.role.HOME"))
        repeat(2) { arm("launcher normal") }
        launcher("STOP")
        repeat(2) { arm("launcher stopped") }
        launcher("CONT")
        SystemClock.sleep(3_000)
        repeat(2) { arm("launcher continued") }
        say("role: " + testShell("cmd role add-role-holder --user 0 android.app.role.HOME nl.atlas.gallery.test"))
        testShell("input keyevent KEYCODE_HOME")
        SystemClock.sleep(3_000)
        say("holder: " + testShell("cmd role get-role-holders --user 0 android.app.role.HOME"))
        repeat(2) { arm("quiet home, launcher normal") }
        launcher("STOP")
        repeat(3) { arm("quiet home, launcher stopped") }
        launcher("CONT")
        throw AssertionError("PROBE REPORT\n" + lines.joinToString("\n"))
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
            say(testShell("dumpsys activity activities").lineSequence()
                .filter { "Hist " in it || "mState=" in it || "state=" in it || "ResumedActivity" in it || "topDisplayFocused" in it }
                .take(40).joinToString("\n"))
            say(testShell("dumpsys window transitions").lineSequence().take(40).joinToString("\n"))
        }
    }

    private fun launcher(signal: String) {
        val pid = testShell("pidof $LAUNCHER")
        say("$signal launcher $pid: " + testShell("su 0 kill -$signal $pid") + " state " + testShell("su 0 ps -o S,NAME -p $pid"))
    }

    private fun say(text: String) {
        lines += text
        text.lineSequence().forEach { Log.i("ATLAS_TESTKIT", "PROBE1368 $it") }
    }

    private companion object { const val LAUNCHER = "com.android.launcher3" }
}
