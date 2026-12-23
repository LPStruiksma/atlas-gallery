package nl.atlas.gallery

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ContentProviderController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource

/**
 * "Save frame" (#961, asked again as "Save current frame" in #580): a new photo of
 * the frame on screen, as large as the video, beside it, and never a touch on the
 * video itself. A real decoder and MediaStore are the emulator journeys' part.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ViewerSavedFrameJvmTest {
    private class Store(private val dir: File) : ContentProvider() {
        val calls = mutableListOf<String>()
        val inserted = mutableListOf<ContentValues>()
        val changed = mutableListOf<ContentValues>()
        val file = File(dir, "saved.jpg")
        override fun onCreate() = true
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            calls += "insert ${uri.pathSegments.drop(1)}"
            inserted += ContentValues(values)
            return ContentUris.withAppendedId(uri, 77L)
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            calls += "open $mode ${uri.pathSegments.drop(1)}"
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY)
        }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int {
            calls += "update ${uri.pathSegments.drop(1)}"
            changed += ContentValues(values)
            return 1
        }
        override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int { calls += "delete $uri"; return 1 }
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? = null
        override fun getType(uri: Uri) = "image/jpeg"
    }

    @Test fun savesTheFrameOnScreenAtFullSizeBesideTheVideoAndLeavesTheVideoAlone() {
        val app = RuntimeEnvironment.getApplication()
        val store = Store(app.cacheDir)
        ContentProviderController.of(store).create(ProviderInfo().apply {
            authority = MediaStore.AUTHORITY; name = Store::class.java.name; exported = true })
        val video = Uri.parse("content://media/external/video/media/5")
        val source = DataSource.toDataSource(app, video)
        fun frame(colour: Int) = Bitmap.createBitmap(1_920, 1_080, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
        ShadowMediaMetadataRetriever.addFrame(source, 0L, frame(Color.RED))
        ShadowMediaMetadataRetriever.addFrame(source, 12_400_000L, frame(Color.BLUE))
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, "1920")
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, "1080")

        val media = MediaRecord(5L, video.toString(), "Invented clip.mp4", "DCIM/ATLAS-SYNTHETIC/", 1L, 1_790_000_000_000L, isVideo = true)
        val result = saveViewerVideoFrame(app, media, 12_400L)

        assertTrue("$result", result is ViewerSavedFrame.Saved)
        result as ViewerSavedFrame.Saved
        assertEquals("the video's own size", 1_920 to 1_080, result.width to result.height)
        assertEquals("beside the video", "DCIM/ATLAS-SYNTHETIC/", result.folder)
        val saved = BitmapFactory.decodeFile(store.file.path)
        assertEquals(1_920 to 1_080, saved.width to saved.height)
        val middle = saved.getPixel(960, 540)
        assertTrue("the frame at 12.4 s, not the first one", Color.blue(middle) > 200 && Color.red(middle) < 60)
        val row = store.inserted.single()
        assertEquals("Invented clip_frame_0-12-400.jpg", row.getAsString(MediaStore.Images.Media.DISPLAY_NAME))
        assertEquals("hidden until it is whole", 1, row.getAsInteger(MediaStore.Images.Media.IS_PENDING))
        assertEquals(0, store.changed.single().getAsInteger(MediaStore.Images.Media.IS_PENDING))
        // Everything written is the new photo; the video is not opened for writing, changed or deleted.
        assertEquals(listOf("insert [images, media]", "open w [images, media, 77]", "update [images, media, 77]"), store.calls)
    }
}
