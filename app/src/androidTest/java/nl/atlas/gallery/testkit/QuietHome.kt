package nl.atlas.gallery.testkit

import android.os.SystemClock
import android.util.Log

/**
 * #1368: the suite runs with an empty home screen of its own, [QuietHomeActivity], in place of the
 * emulator's launcher.
 *
 * When a test's last activity closes, Android goes back to the home screen, and the launcher asks
 * to play that movement itself. When a test then changes dark or light, the launcher must also
 * build its navigation bar and its page again. The two can wait for each other for ever (run
 * 51281454077, 15 times in 4 of 8 runs of one class):
 *
 * - the launcher's main thread, building the bar, waits for its render thread
 *   (`TaskbarManager.recreateTaskbar` … `HardwareRenderer.createHardwareBitmap`);
 * - the render thread waits for a free buffer (`BLASTBufferQueue::onFrameAvailable`), which comes
 *   back when the movement of the windows is over;
 * - the movement is over when the launcher's main thread says so (`RemoteTransitionHandler`).
 *
 * Android destroys no closed activity before that movement is over. The test then fails in
 * "Activity never becomes requested state [DESTROYED] (last lifecycle transition = PAUSED)" or in
 * a wait for the result of an activity that has long finished, and so can every test after it.
 *
 * With another home screen Android plays the movement itself. The launcher still draws the
 * navigation bar; it only never comes to the front. ATLAS does nothing with either.
 */
internal object QuietHome {
    private const val PACKAGE = "nl.atlas.gallery.test"
    private const val ROLE = "android.app.role.HOME"
    private const val SHOWN_MS = 15_000L
    private const val POLL_MS = 100L

    private var before: String? = null

    /** Makes the empty page the home screen and shows it. The launcher stays when that fails. */
    fun start() {
        val holder = testShell("cmd role get-role-holders --user 0 $ROLE")
        if (holder == PACKAGE) return
        before = holder
        val answer = testShell("cmd role add-role-holder --user 0 $ROLE $PACKAGE")
        testShell("input keyevent KEYCODE_HOME")
        val until = SystemClock.uptimeMillis() + SHOWN_MS
        while (DeviceBaseline.focus().topPackage != PACKAGE) {
            if (SystemClock.uptimeMillis() > until) {
                Log.w(BASELINE_LOG_TAG, "home screen: $PACKAGE is not on top after $SHOWN_MS ms " +
                    "(role holder ${testShell("cmd role get-role-holders --user 0 $ROLE")}, answer '$answer', " +
                    "on top ${DeviceBaseline.focus()}); back to $holder (#1368)")
                stop()
                return
            }
            SystemClock.sleep(POLL_MS)
        }
        Log.i(BASELINE_LOG_TAG, "home screen: $PACKAGE in place of $holder (#1368)")
    }

    /** Gives the home screen back to the app that had it. */
    fun stop() {
        val holder = before?.takeIf { it.isNotBlank() } ?: return
        before = null
        testShell("cmd role add-role-holder --user 0 $ROLE $holder")
        testShell("input keyevent KEYCODE_HOME")
    }
}
