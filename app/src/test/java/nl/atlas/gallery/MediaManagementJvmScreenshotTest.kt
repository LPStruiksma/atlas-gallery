package nl.atlas.gallery

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuretrash.TrashItem
import nl.atlas.gallery.featuretrash.TrashLoad
import nl.atlas.gallery.featuretrash.TrashScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #1648 renders: the Settings row, and Atlas's question before the Trash is emptied, from the
 * production screens with the state given to them. Whole windows, so the question is in the picture.
 * Photos are the licence-clean stock copies of the TRASH-1 frames; counts and dates are synthetic.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class MediaManagementJvmScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private class Kept(override var yeses: Int = 0, override var used: Boolean = false) : MediaManagementOfferStore

    private fun media(state: MediaManagementState, open: () -> Unit = {}) =
        MediaManagement({ state }, { open() }, MediaManagementOffer(Kept()))

    private val now = 1_765_000_000L
    private val photos: List<ImageBitmap> by lazy {
        listOf("p42.jpg", "p63.jpg", "p77.jpg", "p95.jpg", "s-bay.jpg", "s-cliff.jpg").map { name ->
            BitmapFactory.decodeFile(File("../docs/design/trash-1-preflight/photos", name).path,
                BitmapFactory.Options().apply { inSampleSize = 4 }).asImageBitmap()
        }
    }
    private val items = List(24) { i ->
        TrashItem(uri = "content://media/external_primary/images/media/${i + 1}", id = i + 1L, isVideo = false,
            expiresAtSeconds = now + 29 * 86_400L, width = if (i % 3 == 1) 3000 else 4000,
            height = if (i % 3 == 1) 4000 else 3000)
    }

    private fun show(state: MediaManagement, dark: Boolean, font: Float, page: @Composable () -> Unit) = compose.setContent {
        AtlasGalleryTheme(dark = dark) {
            CompositionLocalProvider(LocalMediaManagement provides state,
                LocalDensity provides Density(LocalDensity.current.density, font)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground, content = page)
            }
        }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "media-1648-$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        captureScreenRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("${file.name} written", file.length() > 0)
    }

    private fun settings(name: String, state: MediaManagement, dark: Boolean = false, font: Float = 1f) {
        show(state, dark, font) {
            AtlasSettingsScreen(
                scanPhase = null, onPauseScan = null, onResumeScan = null,
                visualIndexOn = null, showPhotoDetails = false, versionName = "0.0.0-jvm",
                onVisualIndex = {}, onPeopleNumbers = {}, onPhotoDetails = {},
                onImportV4 = {}, onLinkV4 = {}, onDiagnostics = {}, changelog = null, onLibraryInsights = {})
        }
        compose.onNodeWithTag("atlas-settings-media-management").performScrollTo()
        shot("settings-$name")
    }

    @Test fun settingsOff() = settings("off-light", media(MediaManagementState.OFF))
    @Test fun settingsOffDark() = settings("off-dark", media(MediaManagementState.OFF), dark = true)
    @Test fun settingsOffLargeText() = settings("off-font200", media(MediaManagementState.OFF), font = 2f)
    @Test fun settingsOn() = settings("on-light", media(MediaManagementState.ON))
    @Test fun settingsOnDark() = settings("on-dark", media(MediaManagementState.ON), dark = true)
    @Test fun settingsSaysWhyAndroidsScreenDidNotOpen() {
        val broken = media(MediaManagementState.OFF) {
            throw android.content.ActivityNotFoundException("No Activity found to handle Intent") }
        broken.open(RuntimeEnvironment.getApplication())
        settings("problem-light", broken)
        compose.onNodeWithTag("atlas-settings-media-management-problem", useUnmergedTree = true).assertExists()
    }

    private fun question(name: String, dark: Boolean = false, font: Float = 1f) {
        RuntimeEnvironment.getApplication().getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        show(media(MediaManagementState.ON), dark, font) {
            CompositionLocalProvider(LocalAtlasBottomChrome provides 104.dp) {
                Box(Modifier.fillMaxSize().padding(top = 24.dp)) {
                    TrashScreen(onClose = {}, onChanged = {}, nowSeconds = { now },
                        loader = { TrashLoad.Items(items, limited = false) },
                        tileRenderer = { item, m ->
                            Image(photos[(item.id % photos.size).toInt()], null, m, contentScale = ContentScale.Crop) },
                        previewRenderer = { _, m -> Box(m.background(MaterialTheme.colorScheme.primary)) })
                    AtlasGalleryNavigation(AtlasDestination.ALBUMS, onSelect = {},
                        modifier = Modifier.align(Alignment.BottomCenter))
                }
            }
        }
        compose.onNodeWithTag("atlas-trash-empty-action").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-trash-forever-cancel").performScrollTo()
        compose.onNodeWithTag("atlas-trash-forever-confirm").performScrollTo()
        shot("question-$name")
    }

    @Test fun questionLight() = question("light")
    @Test fun questionDark() = question("dark", dark = true)
    @Test fun questionLargeText() = question("font200", font = 2f)
    @Test @Config(qualifiers = LANDSCAPE) fun questionLandscape() = question("landscape")
    @Test @Config(qualifiers = LANDSCAPE) fun questionLandscapeLargeText() = question("landscape-font200", font = 2f)

    private companion object {
        const val LANDSCAPE = "w780dp-h360dp-land-480dpi"
    }
}
