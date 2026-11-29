package nl.atlas.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurepeople.splitpreview.SyntheticSplitFacePreview
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Spike: real ATLAS theme and composables rendered to PNG on the JVM, no emulator. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-480dpi")
class JvmScreenshotSpikeTest {
    private fun shot(dark: Boolean, name: String) {
        captureRoboImage("build/outputs/roborazzi/$name.png") {
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("Lapis Atlas", style = MaterialTheme.typography.headlineMedium)
                        Text("Rendered on the JVM, no emulator", style = MaterialTheme.typography.bodyLarge)
                        SyntheticSplitFacePreview(Modifier.size(120.dp))
                        PersonPortraitFallback()
                        Button(onClick = {}) { Text("Name person") }
                    }
                }
            }
        }
    }

    @Test fun themeLight() = shot(false, "theme-light")
    @Test fun themeDark() = shot(true, "theme-dark")
}
