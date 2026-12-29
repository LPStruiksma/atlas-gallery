package nl.atlas.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster
import nl.atlas.gallery.featurepeopleui.UnknownGroupFacesPage
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-14A (#1898): JVM renders (1080 x 2340, light and dark, 100% and 200% text) of the
 * Cover photo and Faces task pages, recorded by the ordinary unit-test run under
 * app/build/outputs/roborazzi/. Synthetic painted faces only; the emulator evidence
 * (PersonPageJourneyTest, label emulator:run) is the Android proof.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class One14aIdentityJvmScreenshotTest {
    private fun face(i: Int) = NativeFaceObservationId("%032x".format(i + 1))
    private val faces = (0 until 14).map { face(it) }

    @Composable
    private fun Portrait(f: NativeFaceObservationId, modifier: Modifier = Modifier.fillMaxSize()) {
        val seed = f.localHex.takeLast(2).toInt(16)
        val skin = listOf(0xFFE8B896, 0xFFD9A07A, 0xFFC68B65, 0xFFF0C8A8)[seed % 4]
        val hair = listOf(0xFF3B2A20, 0xFF6B4A32, 0xFF1E1E26, 0xFF8A6A48)[(seed / 2) % 4]
        Canvas(modifier) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFFB9C7D8), Color(0xFF8795A8))))
            val c = Offset(size.width * (0.45f + (seed % 3) * 0.05f), size.height * 0.5f)
            val r = size.minDimension * 0.28f
            drawCircle(Color(hair), r * 1.18f, Offset(c.x, c.y - r * 0.12f))
            drawCircle(Color(skin), r, c)
            drawCircle(Color(0xFF2B2B33), r * 0.08f, Offset(c.x - r * 0.35f, c.y - r * 0.1f))
            drawCircle(Color(0xFF2B2B33), r * 0.08f, Offset(c.x + r * 0.35f, c.y - r * 0.1f))
        }
    }

    @Composable
    private fun Phone(fontScale: Float, content: @Composable () -> Unit) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            Box(Modifier.fillMaxSize()) { content() }
        }
    }

    /** As the app gives them: 56 dp previews with their own corners, and one large picture. */
    @Composable
    private fun Faces(group: UnknownFaceCluster, shown: Int = 0) = UnknownGroupFacesPage(group,
        group.members[shown], onShow = {},
        preview = { Portrait(it, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))) },
        large = { Portrait(it) }, onBack = {}, onName = {})

    private val group = UnknownFaceCluster(FaceClusterId(faces[0]), faces.take(5), null)
    private val shots = mutableListOf<JvmScreenshotPair>()

    @Test fun recordsCoverPhotoAndFacesPages() {
        val big = UnknownFaceCluster(FaceClusterId(faces[0]), (0 until 40).map { face(it) }, null)
        for (scale in listOf(1f, 2f)) {
            val pct = (scale * 100).toInt()
            shots += jvmScreenshot("one14a-cover-photo-$pct") {
                Phone(scale) { PersonCoverPage(faces, faces[2].localHex, { Portrait(it) }, {}, {}, {}, "Mila") }
            }
            shots += jvmScreenshot("one14a-cover-photo-automatic-$pct") {
                Phone(scale) { PersonCoverPage(faces, null, { Portrait(it) }, {}, null, {}, "Mila") }
            }
            shots += jvmScreenshot("one14a-faces-$pct") {
                Phone(scale) { Faces(group) }
            }
            shots += jvmScreenshot("one14a-faces-many-$pct") {
                Phone(scale) { Faces(big, shown = 6) }
            }
            shots += jvmScreenshot("one14a-cover-photo-problem-$pct") {
                Phone(scale) {
                    PersonCoverPage(faces, faces[2].localHex, { Portrait(it) }, {}, {}, {}, "Mila",
                        problem = personRefusalText("STALE_SNAPSHOT"))
                }
            }
        }
        recorded()
    }

    /** A landscape phone: the faces must stay reachable. */
    @Config(qualifiers = "w780dp-h360dp-land-480dpi")
    @Test fun recordsTheShortWindow() {
        shots += jvmScreenshot("one14a-faces-short") { Phone(1f) { Faces(group) } }
        shots += jvmScreenshot("one14a-cover-photo-short") {
            Phone(1f) { PersonCoverPage(faces, faces[2].localHex, { Portrait(it) }, {}, {}, {}, "Mila") }
        }
        recorded()
    }

    private fun recorded() {
        shots.forEach { assertTrue(it.light.exists() && it.dark.exists()) }
    }
}
