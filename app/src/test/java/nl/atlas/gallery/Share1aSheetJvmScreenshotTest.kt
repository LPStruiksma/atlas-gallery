package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SHARE-1A-R (#2094): JVM renders of the share sheet in all seven phases at
 * 100 % and 200 % text, under app/build/outputs/roborazzi/, so any seat can
 * compare them with docs/design/share-584-a-target without KVM. The emulator
 * evidence (Share1aLocation*EvidenceTest) is the Android proof. Synthetic item;
 * the thumbnail box stays empty here (no MediaStore on the JVM).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class Share1aSheetJvmScreenshotTest {
    private val item = MediaRecord(1L, "content://synthetic/1", "Lake photo", "DCIM/ATLAS-SYNTHETIC/", 1L,
        1_721_000_000_000L, false)

    @Test fun recordsEveryPhase() {
        val shots = mutableListOf<JvmScreenshotPair>()
        for (scale in listOf(1f, 2f)) for (phase in ShareLocationPhase.entries) {
            shots += jvmScreenshot("share-2094-${phase.name.lowercase().replace('_', '-')}-${(scale * 100).toInt()}") {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF3A3F47))) {
                        ShareLocationSheetContent(
                            media = item, phase = phase, remove = phase != ShareLocationPhase.OFF,
                            dispatching = false,
                            shareEnabled = ShareLocationModel.action(phase) == ShareLocationAction.SHARE,
                            onToggle = {}, onCancel = {}, onShare = {}, onRetry = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        shots.forEach { assertTrue(it.light.exists() && it.dark.exists()) }
    }
}
