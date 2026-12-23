package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlin.coroutines.ContinuationInterceptor
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme

/**
 * JVM screenshot helper (#1248): renders [content] inside the real ATLAS theme, light and dark,
 * and writes one PNG per theme under `app/build/outputs/roborazzi/` during the ordinary
 * `gradle :app:testDebugUnitTest`. Record only: nothing is compared against a golden image.
 *
 * The calling test class must run under Robolectric with native graphics and the phone
 * qualifiers in [JVM_SCREENSHOT_QUALIFIERS] (1080 x 2340 px):
 *
 * ```
 * @RunWith(RobolectricTestRunner::class)
 * @GraphicsMode(GraphicsMode.Mode.NATIVE)
 * @Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
 * ```
 *
 * Use the content form only. A dialog with an auto-focused text field never idles under the
 * Compose test rule (AppNotIdle, #1245), so leave such dialogs out.
 *
 * Previous outputs with the same name are deleted first, so a returned file always comes from
 * this run. Capture failures propagate unchanged with Roborazzi's and Robolectric's own errors.
 */
internal fun jvmScreenshot(name: String, content: @Composable () -> Unit): JvmScreenshotPair {
    require(name.matches(Regex("[a-z0-9][a-z0-9-]*"))) { "jvmScreenshot name must be kebab-case: '$name'" }
    val pair = JvmScreenshotPair(
        light = File(JVM_SCREENSHOT_DIR, "$name-light.png"),
        dark = File(JVM_SCREENSHOT_DIR, "$name-dark.png"),
    )
    for (file in listOf(pair.light, pair.dark)) {
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
    }
    capture(pair.light, dark = false, content)
    capture(pair.dark, dark = true, content)
    return pair
}

internal data class JvmScreenshotPair(val light: File, val dark: File)

/** 360 x 780 dp at 480 dpi: a 1080 x 2340 px phone. */
internal const val JVM_SCREENSHOT_QUALIFIERS = "w360dp-h780dp-480dpi"
internal const val JVM_SCREENSHOT_WIDTH_PX = 1080
internal const val JVM_SCREENSHOT_HEIGHT_PX = 2340

/** Relative to the app module, which is the working directory of its unit tests. */
internal val JVM_SCREENSHOT_DIR = File("build/outputs/roborazzi")

private val RECORD_ONLY = RoborazziOptions(taskType = RoborazziTaskType.Record)

/**
 * Compose's main dispatcher outlives a test. One that ends with work still posted leaves it waiting for
 * a message Robolectric has thrown away: from then on no LaunchedEffect starts and nothing composes
 * again in this JVM, and a frame shows only its first moment. Its own callback, run once, frees it.
 */
private fun wakeComposeDispatcher() {
    val dispatcher = checkNotNull(AndroidUiDispatcher.Main[ContinuationInterceptor])
    val callback = AndroidUiDispatcher::class.java.getDeclaredField("dispatchCallback")
    callback.isAccessible = true
    (callback.get(dispatcher) as Runnable).run()
}

private fun capture(file: File, dark: Boolean, content: @Composable () -> Unit) {
    wakeComposeDispatcher()
    // Roborazzi records nothing on a plain test run unless told to (its default task type is None,
    // set only by its own record task). Pinning Record here is what makes ordinary
    // testDebugUnitTest write the PNGs, with no special task or gradle.properties switch.
    captureRoboImage(file.path, roborazziOptions = RECORD_ONLY) {
        AtlasGalleryTheme(dark = dark) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                content()
            }
        }
    }
}
