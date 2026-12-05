package nl.atlas.gallery

import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.WindowInsets
import android.view.WindowManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.runner.Description
import org.junit.runner.notification.RunListener

/**
 * Read-only, opt-in observer for the connected suite's shard 1 (#1354).
 * JUnit boundaries bracket each test including its rules. Context metrics
 * describe the display/window service, not the vanished test Activity's decor.
 * Keep each field on its own line so missing or failed reads remain visible.
 */
@Suppress("DEPRECATION")
class ShardDisplayBoundaryListener : RunListener() {
    override fun testStarted(description: Description) = snapshot("start", description)

    override fun testFinished(description: Description) = snapshot("end", description)

    private fun snapshot(phase: String, description: Description) {
        val prefix = "phase=$phase test=${description.displayName} pid=${Process.myPid()} " +
            "uptimeMs=${SystemClock.uptimeMillis()}"
        Log.i(TAG, "$prefix boundary=begin")
        fun field(name: String, read: () -> Any?) {
            try {
                Log.i(TAG, "$prefix $name=${read()}")
            } catch (error: Exception) {
                Log.w(TAG, "$prefix $name read failed", error)
            }
        }
        try {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            fun display(): Display = requireNotNull(
                context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            ) { "Default display not available" }
            field("rotation") { display().rotation }
            field("realSize") { Point().also { display().getRealSize(it) } }
            field("configuration") { context.resources.configuration }
            field("userRotation") {
                Settings.System.getString(context.contentResolver, Settings.System.USER_ROTATION)
            }
            field("accelerometerRotation") {
                Settings.System.getString(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION)
            }
            field("displayCutout") {
                display().cutout?.let { cutout ->
                    "safe=${cutout.safeInsetLeft},${cutout.safeInsetTop},${cutout.safeInsetRight},${cutout.safeInsetBottom} boundingRects=${cutout.boundingRects}"
                }
            }
            field("currentWindowMetrics") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val metrics = context.getSystemService(WindowManager::class.java).currentWindowMetrics
                    "bounds=${metrics.bounds} cutout=${metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())} " +
                        "displayCutout=${metrics.windowInsets.displayCutout}"
                } else {
                    "not supported on API ${Build.VERSION.SDK_INT}"
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "$prefix snapshot failed", error)
        } finally {
            Log.i(TAG, "$prefix boundary=end")
        }
    }

    private companion object {
        const val TAG = "ATLAS_DISPLAY_BOUNDARY"
    }
}
