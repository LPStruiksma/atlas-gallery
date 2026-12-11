package nl.atlas.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import nl.atlas.gallery.featurepeople.splitpreview.SyntheticSplitFacePreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Proof for #1248: the ordinary unit-test run records fresh light and dark PNGs of real ATLAS
 * components (the person portrait fallback and the synthetic split-face preview) at 1080 x 2340.
 * Synthetic content only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class JvmScreenshotProofTest {

    @Test
    fun recordsFreshLightAndDarkPersonPortrait() {
        val shots = jvmScreenshot("jvm-screenshot-proof-person-portrait") { SyntheticPersonCard() }

        val light = decode(shots.light)
        val dark = decode(shots.dark)
        for ((label, image) in listOf<Pair<String, Bitmap>>("light" to light, "dark" to dark)) {
            assertEquals("$label width", JVM_SCREENSHOT_WIDTH_PX, image.width)
            assertEquals("$label height", JVM_SCREENSHOT_HEIGHT_PX, image.height)
        }
        val differing = countDifferingPixels(light, dark)
        assertTrue(
            "light and dark captures must differ; differing pixels = $differing of ${light.width * light.height}",
            differing > light.width * light.height / 2,
        )
    }

    /** Decodes with Robolectric's native graphics (real PNG decoder), not the shadow stub. */
    private fun decode(file: File): Bitmap {
        assertTrue(
            "missing capture ${file.absolutePath}; directory holds ${file.parentFile?.list()?.sorted()}",
            file.isFile,
        )
        val image = BitmapFactory.decodeFile(file.absolutePath)
        assertNotNull("not a decodable PNG: ${file.absolutePath} (${file.length()} bytes)", image)
        return image
    }

    private fun countDifferingPixels(a: Bitmap, b: Bitmap): Int {
        val pa = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val pb = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return pa.indices.count { pa[it] != pb[it] }
    }
}

@Composable
private fun SyntheticPersonCard() {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Person", style = MaterialTheme.typography.headlineMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(120.dp), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
                Box(contentAlignment = Alignment.Center) { PersonPortraitFallback() }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Unnamed person", style = MaterialTheme.typography.titleMedium)
                Text("Synthetic sample, no real photos", style = MaterialTheme.typography.bodyMedium)
            }
        }
        SyntheticSplitFacePreview(Modifier.size(48.dp))
    }
}
