package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featureorganization.GestureTipInSelectionSlot
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TIPS-1 (#1650): JVM renders (1080 x 2340, light and dark, 100% and 200% text) of the
 * Gestures reference page and of a contextual tip in the shared result slot over painted
 * still blocks. Written by the ordinary unit-test run under app/build/outputs/roborazzi/.
 * These are not the emulator proof; they let any seat see the screens without KVM.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class TipsJvmScreenshotTest {
    @Test fun gesturesPage() {
        for ((name, scale) in listOf("tips-1650-gestures" to 1f, "tips-1650-gestures-200" to 2f)) {
            val shots = jvmScreenshot(name) {
                val base = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) {
                    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                        AtlasGesturesScreen(onBack = {}, onResetTips = {})
                    }
                }
            }
            assertTrue(shots.light.exists() && shots.dark.exists())
        }
    }

    @Test fun tipInSharedSlot() {
        for ((name, scale) in listOf("tips-1650-tip" to 1f, "tips-1650-tip-200" to 2f)) {
            val shots = jvmScreenshot(name) {
                val base = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxWidth().height(1500.dp)
                            .background(Color(0xFF8A9BB0)).align(Alignment.TopCenter))
                        Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp)) {
                            GestureTipInSelectionSlot(
                                messages = SelectionResultMessages(),
                                tip = gestureTipCopy(GestureTips.Kind.GRID_SIZE),
                                onActuallyShown = {}, onDismiss = {})
                        }
                    }
                }
            }
            assertTrue(shots.light.exists() && shots.dark.exists())
        }
    }

    @Test fun everyTipSentenceIsOneShortLine() {
        for (kind in GestureTips.Kind.entries) {
            val copy = gestureTipCopy(kind)!!
            assertTrue("$kind tip too long: $copy", copy.length <= 48)
        }
    }
}
