package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TIDY-1D (#945): below Android 11 the counted Delete is disabled and a line above it says why;
 * from Android 11 it works and the line is absent. The changed-photo sentence stays whole. Renders
 * of both, light and dark at 100% and 200% text, go to app/build/outputs/roborazzi/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class DeclutterTrashAndroid10JvmTest {
    @get:Rule val compose = createComposeRule()

    private val folder = "Pictures/ATLAS-SYNTHETIC/"
    private val deck = (1..8).map { i ->
        MediaRecord(i.toLong(), "content://synthetic/$i", "ATLAS_SYNTHETIC_$i.jpg", folder,
            2_400_000L, i.toLong(), false, modifiedAtSeconds = 1L)
    }
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private val requests = mutableListOf<List<MediaRecord>>()

    private fun openReview(trashSupported: Boolean, validationError: String? = null) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        DeclutterScreen(folder, deck, onExit = {}, onTrashRequest = { requests += it },
                            validationError = validationError, trashSupported = trashSupported)
                    }
                }
            }
        }
        repeat(2) { compose.onNodeWithTag("atlas-declutter-discard").performClick() }
        compose.onNodeWithTag("atlas-declutter-review").performClick()
    }

    private fun eachAppearance(name: String, check: () -> Unit) {
        for (night in listOf(false, true)) for (scale in listOf(1f, 2f)) {
            dark = night; fontScale = scale
            compose.waitForIdle()
            check()
            val button = compose.onNodeWithTag("atlas-declutter-trash").assertIsDisplayed().getUnclippedBoundsInRoot()
            val screen = compose.onNodeWithTag("atlas-declutter-surface").getUnclippedBoundsInRoot()
            assertTrue("$button in $screen", button.bottom - button.top >= 48.dp && button.bottom <= screen.bottom)
            val file = File(JVM_SCREENSHOT_DIR, "tidy1d-$name-${if (night) "dark" else "light"}-${scale.toInt()}x.png")
            file.delete()
            compose.onRoot().captureRoboImage(file.path,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            assertTrue(file.length() > 0)
        }
    }

    @Test fun belowAndroid11DeleteIsDisabledAndTheLineAboveItSaysWhy() {
        openReview(trashSupported = false)
        eachAppearance("android10") {
            val line = compose.onNodeWithTag("atlas-declutter-trash-unsupported").assertIsDisplayed()
                .assertTextEquals("Moving to Trash needs Android 11 or newer. Keep and Skip still work.")
                .getUnclippedBoundsInRoot()
            val button = compose.onNodeWithTag("atlas-declutter-trash").assertIsNotEnabled()
                .assertTextEquals("Delete 2").getUnclippedBoundsInRoot()
            assertTrue("$line above $button", line.bottom <= button.top)
        }
        compose.onNodeWithTag("atlas-declutter-trash").performClick()
        compose.runOnIdle { assertTrue(requests.isEmpty()) }
    }

    @Test fun fromAndroid11DeleteWorksWithoutTheLine() {
        openReview(trashSupported = true)
        compose.onNodeWithTag("atlas-declutter-trash-unsupported").assertDoesNotExist()
        compose.onNodeWithTag("atlas-declutter-trash").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(deck.take(2)), requests) }
    }

    @Test fun theChangedPhotoSentenceStaysWhole() {
        val sentence = "Selected files changed or became inaccessible. Start this review again; nothing was trashed."
        openReview(trashSupported = true, validationError = sentence)
        eachAppearance("changed") {
            compose.onNodeWithTag("atlas-declutter-validation-error").assertIsDisplayed().assertTextEquals(sentence)
            compose.onNodeWithTag("atlas-declutter-trash").assertIsEnabled()
        }
    }
}
