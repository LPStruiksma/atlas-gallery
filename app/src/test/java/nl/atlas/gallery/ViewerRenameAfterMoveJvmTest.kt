package nl.atlas.gallery

import android.app.Activity
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextRange
import androidx.core.app.ActivityOptionsCompat
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import nl.atlas.gallery.featureorganization.AlbumTransferTarget
import nl.atlas.gallery.featureorganization.planAlbumTransfer
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.OpenWindows
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #1966: Rename file in Details, before and after a move from the viewer, on the real viewer and its
 * own MediaStore calls. The dialog never comes to rest under the Compose rule of
 * [ViewerFoldersInAppJvmTest] ([OpenWindows]), so its part of the journey is here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
class ViewerRenameAfterMoveJvmTest {
    /** Museum has a Boat.png already. */
    @get:Rule val library = FakeMediaLibrary(listOf(FakePicture("IMG_1966_1.png", HARBOUR, 1_790_000_000_000L),
        FakePicture("Boat.png", MUSEUM, 1_789_000_000_000L)))
    private val folders = ViewerFolders()
    private val uri = "content://media/external/images/media/1"

    /** Named in Details, then moved to a folder that has that name: Details shows the file's own, and can change it. */
    @Test fun detailsShowsTheNameTheMoveGaveAndRenamesFromIt() {
        val photo = MediaRecord(1L, uri, "IMG_1966_1.png", HARBOUR, size(), 1_790_000_000_000L, isVideo = false,
            volumeName = MediaStore.VOLUME_EXTERNAL_PRIMARY)
        OpenWindows {
            AtlasGalleryTheme(dark = false) {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides Yes) {
                    GalleryViewer(listOf(photo), uri, onFileRenamed = { _, _ -> }, sheetFirst = true,
                        albums = ViewerAlbums({ emptyList() }, {}, {}, folders), onBack = {})
                }
            }
        }.use { screen ->
            screen.rename("Boat")
            assertEquals("Boat.png" to "Boat.png", screen.name() to library.files.getValue(1).name)
            val move = planAlbumTransfer(AlbumTransferMode.MOVE, AlbumTransferTarget("external_primary", MUSEUM, "ATLAS-Museum"),
                listOf(folders.placed(photo.copy(name = "Boat.png"))), setOf("Boat.png"))
            library.change(1) { it.copy(name = move.steps.single().targetName, folder = MUSEUM) }
            folders.onMoved(move)
            screen.settle()
            assertEquals("Boat(1).png" to "Boat(1).png", screen.name() to library.files.getValue(1).name)
            screen.rename("Sail")
            assertEquals("Sail.png" to "Sail.png", screen.name() to library.files.getValue(1).name)
        }
    }

    private fun size() = checkNotNull(RuntimeEnvironment.getApplication().contentResolver.query(Uri.parse(uri),
        arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)).use { it.moveToFirst(); it.getLong(0) }

    private fun OpenWindows.name() = node("atlas-details-value-Name").config[SemanticsProperties.Text].joinToString()

    private fun OpenWindows.rename(to: String) {
        click("atlas-details-rename-file")
        select("atlas-file-rename-input", TextRange(0, text("atlas-file-rename-input").length))
        type("atlas-file-rename-input", to)
        click("atlas-file-rename-save")
        // The checks and the write run on their own thread.
        repeat(100) { if (find("atlas-file-rename-input") != null) { Thread.sleep(10); settle(50) } }
        assertEquals("the dialog closes without an error", null,
            find("atlas-file-rename-error")?.config?.get(SemanticsProperties.Text)?.joinToString())
        settle()
    }

    /** Android's question about the file, answered with yes. */
    private object Yes : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, Activity.RESULT_OK, null)
            }
        }
    }

    private companion object {
        const val HARBOUR = "Pictures/ATLAS-Harbour/"
        const val MUSEUM = "Pictures/ATLAS-Museum/"
    }
}
