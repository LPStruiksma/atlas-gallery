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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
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
            for ((suffix, screenReader) in listOf("" to false, "-talkback" to true)) {
                val shots = jvmScreenshot(name + suffix) {
                    val base = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxWidth().height(1500.dp)
                                .background(Color(0xFF8A9BB0)).align(Alignment.TopCenter))
                            Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp)) {
                                GestureTipInSelectionSlot(
                                    messages = SelectionResultMessages(),
                                    tip = tipCopyFor(GestureTips.Kind.GRID_SIZE, screenReader),
                                    glyph = gestureTipGlyph(GestureTips.Kind.GRID_SIZE),
                                    onActuallyShown = {}, onDismiss = {})
                            }
                        }
                    }
                }
                assertTrue(shots.light.exists() && shots.dark.exists())
            }
        }
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** Robolectric draws only on request: one real software draw pass of the window. */
    private fun drawOnce() {
        compose.waitForIdle()
        compose.runOnUiThread {
            val root = compose.activity.window.decorView
            val bitmap = android.graphics.Bitmap.createBitmap(
                root.width.coerceAtLeast(1), root.height.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(bitmap))
        }
    }

    /** #1650 item 2: a cue that cannot fit is never painted and consumes nothing. */
    @Test fun aCueThatDoesNotFitIsDeferredWithoutConsumingAnything() {
        var shown = 0
        var deferred = 0
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, 2f)) {
                // A short landscape-like space above a slab: 200 % text cannot fit in a third of it.
                Box(Modifier.fillMaxWidth().height(180.dp)) {
                    GestureTipInSelectionSlot(
                        messages = SelectionResultMessages(),
                        tip = tipCopyFor(GestureTips.Kind.VIDEO_SCRUB, true),
                        glyph = gestureTipGlyph(GestureTips.Kind.VIDEO_SCRUB),
                        onActuallyShown = { shown++ }, onDismiss = {}, onDoesNotFit = { deferred++ })
                }
            }
        }
        drawOnce()
        compose.waitForIdle()
        assertEquals(0, shown)
        assertEquals(1, deferred)
        compose.onNodeWithTag("atlas-gesture-tip").assertIsNotDisplayed()
    }

    @Test fun aCueThatFitsIsPaintedOnceWithItsGlyph() {
        var shown = 0
        var deferred = 0
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                GestureTipInSelectionSlot(
                    messages = SelectionResultMessages(),
                    tip = gestureTipCopy(GestureTips.Kind.GRID_SIZE),
                    glyph = gestureTipGlyph(GestureTips.Kind.GRID_SIZE),
                    onActuallyShown = { shown++ }, onDismiss = {}, onDoesNotFit = { deferred++ })
            }
        }
        // Robolectric draws only on request: capture forces the real draw pass.
        drawOnce()
        compose.waitForIdle()
        assertEquals("deferred", 0, deferred)
        assertEquals("shown", 1, shown)
        compose.onNodeWithTag("atlas-gesture-tip-glyph", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun everyTipSentenceIsOneShortLine() {
        for (kind in GestureTips.Kind.entries) {
            val copy = gestureTipCopy(kind)!!
            assertTrue("$kind tip too long: $copy", copy.length <= 48)
            // Screen-reader copy stays within two lines at 200 % text where it can.
            tipCopyFor(kind, screenReader = true)?.let { assertTrue("$kind TalkBack tip too long: $it", it.length <= 40) }
        }
    }
}
