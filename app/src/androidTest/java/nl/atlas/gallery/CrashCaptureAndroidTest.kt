package nl.atlas.gallery

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The debug-only probe crashes a separate app process; the test runner survives. */
@RunWith(AndroidJUnit4::class)
class CrashCaptureAndroidTest {
    private fun await(what: String, reached: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 20_000L
        while (!reached() && SystemClock.uptimeMillis() < end) {
            SystemClock.sleep(100L)
        }
        assertTrue(what, reached())
    }

    private fun awaitFile(file: File) = await("Probe did not persist ${file.name}") { file.exists() }

    /** Neither the process that crashed nor its task is left. */
    private fun probeIsGone(context: Context): Boolean {
        val system = context.getSystemService(ActivityManager::class.java)
        val page = CrashProbeActivity::class.java.name
        return system.runningAppProcesses.orEmpty().none { it.processName == "${context.packageName}:crash_probe" } &&
            system.appTasks.none { task ->
                // A task that ends meanwhile has no record any more.
                try { task.taskInfo.baseActivity?.className == page } catch (_: IllegalArgumentException) { false }
            }
    }

    @Test fun backgroundUncaughtCrashSurvivesAppProcessRelaunch() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = File(context.filesDir, "crash")
        val last = File(folder, "last.txt")
        val relaunched = File(folder, "probe-relaunched")
        last.delete()
        relaunched.delete()
        val launch = Intent(context, CrashProbeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(Intent(launch).setAction(CrashProbeActivity.ACTION_CRASH))
        awaitFile(last)
        val report = last.readText()
        assertTrue(report.contains("Exception: java.lang.IllegalStateException"))
        assertTrue(report.contains("Thread: background"))
        assertFalse(report.contains("content://"))
        assertFalse(report.contains("/sdcard/"))
        assertFalse(report.contains("person-name"))
        // The report is written before the process dies. A page opened in between is given to the task of the
        // dying process, and Android removes both together (run 53257030333: no second process was ever started).
        await("The crashed process or its task stays") { probeIsGone(context) }
        // Fresh crash-probe process; the new instance can still read the persisted trace.
        context.startActivity(Intent(launch).setAction(CrashProbeActivity.ACTION_RELAUNCH))
        awaitFile(relaunched)
        assertTrue(LastCrashRecorder.read(context)?.contains("IllegalStateException") == true)
    }
}
