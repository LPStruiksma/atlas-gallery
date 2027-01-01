package nl.atlas.gallery.featurealbums

import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.OpenWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #793: pictures of the folder picker, Hide albums and the cover page. Stock photos, invented names. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class AlbumPagesLookJvmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var dark by mutableStateOf(false)
    private var font by mutableStateOf(1f)

    private val photos = listOf(1018, 1019, 1022, 1035, 1036, 1039, 1044, 1052, 1053, 509, 515, 557, 559, 573)
    private val pictures = photos.map { n ->
        javaClass.getResourceAsStream("/trip-route/p$n.jpg")!!.use { BitmapFactory.decodeStream(it) }.asImageBitmap()
    }
    private val records = List(photos.size) { i ->
        MediaRecord(i + 1L, "content://synthetic/$i", "IMG_20260714_1830${10 + i}.jpg", "DCIM/Lisbon/", 1_000L,
            1_700_000_000_000L - i, isVideo = i == 4, volumeName = "external_primary")
    }
    private val cover: @Composable (MediaRecord, Modifier) -> Unit = { record, modifier ->
        Image(pictures[(record.id - 1).toInt()], null, modifier, contentScale = ContentScale.Crop)
    }

    private fun album(i: Int, title: String, location: String? = null) = AlbumSummary("Synthetic/$i/", title, 12 * i + 5,
        12 * i + 5, 0, records[i].uri, false, 1_700_000_000_000L - i, locationLabel = location,
        coverMedia = records[i])

    private val albums = listOf(album(0, "Camera"), album(1, "Lisbon"), album(2, "Garden"), album(3, "Long weekend by the sea"),
        album(5, "Camera", "SD card"), album(6, "Recipes"), album(7, "Work"), album(8, "Screenshots"))

    private fun shot(name: String) {
        compose.waitForIdle()
        val file = File("build/outputs/roborazzi/albums793-$name.png")
        file.delete()
        captureScreenRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.path, file.exists())
    }

    private fun both(name: String) {
        dark = false; shot("$name-light")
        dark = true; shot("$name-dark")
        dark = false
        font = 2f; shot("$name-large")
        font = 1f; compose.waitForIdle()
    }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun page(content: @Composable () -> Unit) = compose.setContent {
        AtlasGalleryTheme(dark = dark) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground, content = content)
            }
        }
    }

    @Test fun theFolderPicker() {
        page {
            AlbumPickerScreen("Move to folder", albums, onPick = {}, onCreate = {}, nameProblem = { null }, onClose = {},
                coverRenderer = cover)
        }
        both("picker")
        assertTrue(exists("atlas-album-picker-create"))
    }

    @Test fun hideAlbumsSaysHowManyAreHidden() {
        var hidden by mutableStateOf(emptySet<AlbumBucketKey>())
        page {
            HideAlbumsScreen(albums, hidden, { key -> hidden = if (key in hidden) hidden - key else hidden + key }, {},
                coverRenderer = cover)
        }
        shot("hide-none")
        compose.onNodeWithTag("atlas-hide-album-2").performClick()
        compose.onNodeWithTag("atlas-hide-album-7").performClick()
        compose.waitForIdle()
        assertEquals(2, hidden.size)
        both("hide")
    }

    @Test fun theCoverPageIsPhotos() {
        val route = AlbumRoute("DCIM/Lisbon/", AlbumMediaFilter.ALL, "external_primary")
        val projection = buildAlbumCoverChoices(records, route, 1L, limit = 12)
        var selected by mutableStateOf<String?>(null)
        var source by mutableStateOf(records)
        var loading by mutableStateOf(false)
        val chosen = mutableListOf<AlbumCoverChoice>()
        var restored = 0
        var older = 0
        page {
            AtlasAlbumCoverChooser(projection, source, 1L, route, onDismiss = {}, onChoose = { chosen += it },
                coverRenderer = cover, onOlderPage = { older++ }, isLoading = loading, selectedCoverUri = selected,
                onRestoreAutomatic = { restored++ })
        }
        both("cover")
        compose.onAllNodes(hasTestTag("atlas-cover-choice"))[2].performClick()
        compose.onNodeWithTag("atlas-cover-page-next").performClick()
        compose.waitForIdle()
        assertEquals(1, chosen.size)
        assertEquals(1, older)
        assertTrue("nothing to restore yet", !exists("atlas-cover-restore-automatic"))
        selected = records[2].uri
        both("cover-chosen")
        compose.onNodeWithTag("atlas-cover-restore-automatic").performClick()
        compose.waitForIdle()
        assertEquals(1, restored)
        loading = true; shot("cover-loading"); loading = false
        source = records.reversed(); shot("cover-changed")
    }
}

/** #793: the name of a new folder, asked for in the one name sheet. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class NewFolderLookJvmTest {
    private var dark by mutableStateOf(false)
    private var font by mutableStateOf(1f)

    private fun OpenWindows.shot(name: String) {
        settle()
        val file = File("build/outputs/roborazzi/albums793-$name.png")
        file.delete()
        captureScreenRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.path, file.exists())
    }

    private fun OpenWindows.all(name: String) {
        shot("$name-light")
        dark = true; shot("$name-dark"); dark = false
        font = 2f; shot("$name-large"); font = 1f
        settle()
    }

    private fun open(content: @Composable () -> Unit, check: OpenWindows.() -> Unit) = OpenWindows {
        AtlasGalleryTheme(dark = dark) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
            }
        }
    }.use(check)

    @Test fun aNewFolder() {
        val created = mutableListOf<String>()
        open({
            AlbumPickerScreen("Move to folder", emptyList(), onPick = {}, onCreate = { created += it },
                nameProblem = { if (it == "Lisbon") "A folder with this name already exists" else null }, onClose = {})
        }) {
            click("atlas-album-picker-create")
            assertFalse(enabled("atlas-album-name-confirm"))
            all("new-folder")
            type("atlas-album-name-field", "Lisbon")
            assertFalse(enabled("atlas-album-name-confirm"))
            shot("new-folder-taken")
            type("atlas-album-name-field", " 2026")
            click("atlas-album-name-confirm")
            assertEquals(listOf("Lisbon 2026"), created)
        }
    }
}
