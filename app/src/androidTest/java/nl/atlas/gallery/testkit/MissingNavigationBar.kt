package nl.atlas.gallery.testkit

import android.os.Build
import android.os.SystemClock
import android.util.Log

/**
 * #2143: now and then an emulator starts without a navigation bar and stays without one, so a whole
 * shard is laid out one bar too low (135 px at the bottom).
 *
 * The emulator's launcher makes the bar, and only after it has heard that the user is unlocked. In
 * run 50732227933, shard 0, it was still starting at that moment: `TaskbarManager created` at
 * 05:54:41.753, `uc_finish_user_unlocked` at 05:54:41.764. It never heard it, and wrote
 * `recreateTaskbar: isTaskbarEnabled=false [dp != null (i.e. mUserUnlocked)]=false` for the rest of
 * the shard. A launcher that starts now finds the user unlocked. SystemUI starts it again itself.
 */
internal object MissingNavigationBar {
    private const val LAUNCHER = "com.android.launcher3"
    /** A healthy start has its bar long before the first test; this is for one that is late. */
    private const val LATE_MS = 5_000L
    private const val BACK_MS = 20_000L

    /** Once per test process, before the first test. Never fails a test: it logs what it saw. */
    fun repair() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || awaitBar(LATE_MS)) return
        Log.w(TEST_KIT_LOG_TAG, "this device has no navigation bar; starting $LAUNCHER again")
        restartLauncher()
    }

    /** Milliseconds until the bar was back, or null when it did not come. */
    fun restartLauncher(): Long? {
        val start = SystemClock.uptimeMillis()
        val said = testShell("am force-stop $LAUNCHER")
        val back = awaitBar(BACK_MS)
        val after = SystemClock.uptimeMillis() - start
        if (back) Log.i(TEST_KIT_LOG_TAG, "the navigation bar is there $after ms after the launcher was " +
            "stopped: ${systemNavigationBar()} px")
        else Log.w(TEST_KIT_LOG_TAG, "still no navigation bar $after ms after `am force-stop $LAUNCHER` " +
            "(it said <<$said>>); the tests run without one")
        return after.takeIf { back }
    }

    private fun awaitBar(timeoutMs: Long): Boolean {
        val until = SystemClock.uptimeMillis() + timeoutMs
        while (systemNavigationBar() == 0) {
            if (SystemClock.uptimeMillis() >= until) return false
            SystemClock.sleep(100L)
        }
        return true
    }
}
