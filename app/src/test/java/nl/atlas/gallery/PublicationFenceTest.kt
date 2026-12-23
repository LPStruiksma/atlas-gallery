package nl.atlas.gallery

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Looper
import android.os.Process
import android.os.storage.StorageManager
import android.provider.MediaStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.StorageVolumeBuilder

/**
 * PERF-KEY-1 (#1209): the real [GalleryViewModel] publishes real scans. Under
 * hand-picked access each one drops the decoded pictures, because Android lets
 * the user pick other photos without changing a permission bit; under full
 * access none does. An empty invented library is enough: only the publication counts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PublicationFenceTest {
    class EmptyMediaProvider : ContentProvider() {
        override fun onCreate() = true
        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor =
            MatrixCursor(p ?: arrayOf(MediaStore.MediaColumns._ID))
        override fun call(method: String, arg: String?, extras: Bundle?) = Bundle().apply {
            putString(Intent.EXTRA_TEXT, "v1")
            putLong(Intent.EXTRA_INDEX, 10L)
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    }

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private var emptied = 0

    @Before fun setUp() {
        val provider = EmptyMediaProvider()
        provider.attachInfo(app, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", provider)
        shadowOf(app.getSystemService(StorageManager::class.java)).addStorageVolume(
            StorageVolumeBuilder("primary", app.cacheDir, "Phone", Process.myUserHandle(), Environment.MEDIA_MOUNTED)
                .setIsPrimary(true).build())
        decodedImageFence.emptyOnLoss { emptied++ }
    }

    /** Scans and publishes once more; returns how often the picture caches were emptied for it. */
    private fun GalleryViewModel.rescan(): Int {
        val shown = publishedInventory.value.epoch
        val before = emptied
        val generation = decodedImageFence.generation.value
        refresh()
        val deadline = System.nanoTime() + 20_000_000_000L
        while (publishedInventory.value.epoch == shown) {
            assertTrue("no publication: error=${error.value} busy=${busy.value}", System.nanoTime() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
        assertEquals("the number moves with each emptying",
            generation + (emptied - before), decodedImageFence.generation.value)
        return emptied - before
    }

    @Test fun everyScanOfHandPickedPhotosDropsTheDecodedPictures() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        val vm = GalleryViewModel(app)
        vm.rescan()
        assertEquals("the same permission, perhaps other photos", 1, vm.rescan())
        assertEquals("the same permission, perhaps other photos", 1, vm.rescan())
    }

    @Test fun aScanUnderFullAccessDropsNothing() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        val vm = GalleryViewModel(app)
        vm.rescan()
        assertEquals(0, vm.rescan())
        // The user takes the videos away: the next live read of the grant, here by the scan, sees it.
        shadowOf(app).denyPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        assertEquals(1, vm.rescan())
        assertEquals(0, vm.rescan())
    }
}
