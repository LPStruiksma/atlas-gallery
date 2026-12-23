package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SpeedTestSettingsJvmScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun idleLight() = render(false, 1f)
    @Test fun idleDark() = render(true, 1f)
    @Test fun idleLarge() = render(false, 2f)

    @OptIn(ExperimentalRoborazziApi::class)
    private fun render(dark: Boolean, scale: Float) {
        SpeedTestSession.resetForTest()
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = scale)) {
                    Surface(Modifier.fillMaxSize()) {
                        AtlasSettingsScreen(
                            scanPhase = null, onPauseScan = null, onResumeScan = null,
                            visualIndexOn = null, showPhotoDetails = false, versionName = "test",
                            onVisualIndex = {}, onPeopleNumbers = {}, onPhotoDetails = {},
                            onImportV4 = {}, onLinkV4 = {}, onDiagnostics = {},
                            onRunSpeedTest = { _, _ -> "test" }, onCopySpeedTest = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("atlas-settings-speed-test").performScrollTo()
        compose.waitForIdle()
        val node = compose.onNodeWithTag("atlas-settings-speed-test-value", useUnmergedTree = true)
            .fetchSemanticsNode()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertEquals(scale, layout.layoutInput.density.fontScale, 0.001f)
        assertFalse("Speed test instructions truncated at $scale scale in ${layout.lineCount} lines",
            layout.hasVisualOverflow || (0 until layout.lineCount).any(layout::isLineEllipsized))
        val theme = if (dark) "dark" else "light"
        compose.onRoot().captureRoboImage(
            JVM_SCREENSHOT_DIR.resolve("speed-settings-$theme-${(scale * 100).toInt()}.png").path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }
}
