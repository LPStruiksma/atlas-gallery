package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-14C (#1900): JVM renders (1080 x 2340, light and dark, 100% and 200% text)
 * of the Keep or delete resume landing, the fresh deck and the completed page,
 * written by the ordinary unit-test run under app/build/outputs/roborazzi/.
 * The emulator evidence (DeclutterResumeEvidenceTest) is the Android proof;
 * these let any seat see the screens without KVM. Synthetic records only (the
 * hero has no real file here, so it shows its placeholder tone).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class One14cDeclutterJvmScreenshotTest {
    private val folder = "Pictures/ATLAS-SYNTHETIC/"
    private val deck = (1..640).map { i ->
        MediaRecord(i.toLong(), "content://synthetic/$i", "ATLAS_SYNTHETIC_$i.jpg", folder,
            2_400_000L, i.toLong(), false, modifiedAtSeconds = 1L,
            widthPixels = 4000, heightPixels = 3000)
    }
    private val key = declutterScopeKey("album", folder, sort = "size")

    @Composable
    private fun Scaled(fontScale: Float, content: @Composable () -> Unit) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale), content = content)
    }

    private fun store(kept: Int) = InMemoryDeclutterKeepStore().also { s ->
        deck.take(kept).forEach { s.add(key, declutterKeepIdentity(it)) }
    }

    private fun render(name: String, kept: Int) {
        for (scale in listOf(1f, 2f)) {
            val keepStore = store(kept)
            val pair = jvmScreenshot("$name-${scale.toInt()}x") {
                Scaled(scale) {
                    DeclutterScreen(folder, deck, onExit = {}, onTrashRequest = {},
                        scopeKey = key, keepStore = keepStore)
                }
            }
            assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
        }
    }

    @Test fun resumableLanding() = render("one14c-resumable", kept = 212)

    @Test fun freshGoesStraightToDeck() = render("one14c-fresh", kept = 0)

    @Test fun completedPage() = render("one14c-completed", kept = 640)
}
