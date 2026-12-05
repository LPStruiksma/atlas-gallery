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
    private var startupCaptured = false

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
            if (phase == "start" && !startupCaptured) {
                startupCaptured = true
                try {
                    captureStartup(prefix)
                } catch (error: Exception) {
                    Log.w(TAG, "$prefix startup capture failed", error)
                }
            }
            Log.i(TAG, "$prefix boundary=end")
        }
    }

    // Once at the first JUnit start. Base64 framing retains bytes and
    // avoids logcat line/UTF-8 truncation; the shell emits each exit marker.
    private fun captureStartup(prefix: String) {
        val commands = listOf(
            "cat /proc/uptime", "wm size", "wm density", "cmd overlay list",
            "dumpsys display", "dumpsys window displays",
            "settings get system user_rotation", "settings get system accelerometer_rotation",
            "cat /proc/uptime"
        )
        Log.i(TAG, "$prefix startup=begin epochMs=${System.currentTimeMillis()} elapsedMs=${SystemClock.elapsedRealtime()}")
        commands.forEachIndexed { index, command ->
            val record = "$prefix startupCommand=$index"
            Log.i(TAG, "$record command=$command epochMs=${System.currentTimeMillis()} elapsedMs=${SystemClock.elapsedRealtime()}")
            var count = 0
            var chunks = 0
            try {
                val script = command + " 2>&1\nprintf '\\n__ATLAS_EXIT_STATUS__=%s\\n' \"\$?\"\nexit\n"
                val descriptors = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommandRw("sh")
                android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptors[0]).use { input ->
                    android.os.ParcelFileDescriptor.AutoCloseOutputStream(descriptors[1]).use { output ->
                        output.write(script.toByteArray(Charsets.UTF_8))
                    }
                    val buffer = ByteArray(2048)
                    while (true) {
                        val size = input.read(buffer)
                        if (size < 0) break
                        val encoded = android.util.Base64.encodeToString(buffer, 0, size, android.util.Base64.NO_WRAP)
                        Log.i(TAG, "$record startupChunk=$chunks base64=$encoded")
                        count += size
                        chunks++
                    }
                }
            } catch (error: Exception) {
                Log.w(TAG, "$record shell read failed", error)
            } finally {
                Log.i(TAG, "$record startupBytes=$count chunks=$chunks epochMs=${System.currentTimeMillis()} elapsedMs=${SystemClock.elapsedRealtime()}")
            }
        }
        Log.i(TAG, "$prefix startup=end epochMs=${System.currentTimeMillis()} elapsedMs=${SystemClock.elapsedRealtime()}")
    }

    private companion object {
        const val TAG = "ATLAS_DISPLAY_BOUNDARY"
    }
}
