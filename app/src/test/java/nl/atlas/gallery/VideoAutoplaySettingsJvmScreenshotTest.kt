package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * VIDEO-AUTO (#1652): Settings → Display → "Play videos automatically". The real
 * [AtlasSettingsScreen] row: ON by default, a 48 dp+ switch target that writes the
 * viewer's preference, and renders at 100 % and 200 % text in both themes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class VideoAutoplaySettingsJvmScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Composable
    private fun Screen() {
        Box(Modifier.fillMaxSize()) {
            AtlasSettingsScreen(
                scanPhase = null, onPauseScan = null, onResumeScan = null,
                visualIndexOn = null, showPhotoDetails = false, versionName = "0.0.0-jvm",
                onVisualIndex = {}, onPeopleNumbers = {}, onPhotoDetails = {},
                onImportV4 = {}, onLinkV4 = {}, onDiagnostics = {}, changelog = null)
        }
    }

    @Test fun switchIsOnByDefaultAndWritesTheViewerPreference() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences(ViewerVideoAutoplay.PREFS, 0).edit().clear().commit()
        assertTrue(ViewerVideoAutoplay.isOn(context))
        compose.setContent { Screen() }
        val row = compose.onNodeWithTag("atlas-settings-video-autoplay")
        row.performScrollTo().assertHeightIsAtLeast(48.dp)
        assertEquals(ToggleableState.On,
            row.fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
        row.performClick()
        compose.waitForIdle()
        assertFalse(ViewerVideoAutoplay.isOn(context))
        assertEquals(ToggleableState.Off,
            row.fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
        row.performClick()
        compose.waitForIdle()
        assertTrue(ViewerVideoAutoplay.isOn(context))
    }

    @Test fun rendersTheDisplayGroupAt100And200PercentText() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences(ViewerVideoAutoplay.PREFS, 0).edit().clear().commit()
        jvmScreenshot("video-autoplay-settings-100") { Screen() }
        jvmScreenshot("video-autoplay-settings-200") {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
                Screen()
            }
        }
        ViewerVideoAutoplay.setOn(context, false)
        jvmScreenshot("video-autoplay-settings-off") { Screen() }
        context.getSharedPreferences(ViewerVideoAutoplay.PREFS, 0).edit().clear().commit()
    }
}
