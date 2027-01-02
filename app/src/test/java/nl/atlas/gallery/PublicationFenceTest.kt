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
import org.junit.Assert.assertSame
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
 * access none does, and a scan that finds the same library publishes nothing (#2280).
 * The library is invented: ids and sizes only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PublicationFenceTest {
    class InventedMediaProvider : ContentProvider() {
        /** Image id to file size. */
        @Volatile var images = sortedMapOf<Long, Long>()
            set(value) {
                // As Android does it: a new or edited row carries a newer generation.
                val now = generation + 1
                changedAt = value.mapValues { (id, size) -> if (field[id] == size) changedAt.getValue(id) else now }
                field = value
                generation = now
            }
        @Volatile private var generation = 10L
        @Volatile private var changedAt = emptyMap<Long, Long>()
        @Volatile var broken = false
        override fun onCreate() = true
        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor {
            if (broken) throw IllegalStateException("synthetic provider failure")
            val columns = p ?: arrayOf(MediaStore.MediaColumns._ID)
            val cursor = MatrixCursor(columns)
            val after = a?.singleOrNull()?.toLongOrNull() ?: Long.MIN_VALUE
            if ("video" !in u.pathSegments) for ((id, size) in images) if (id > after)
                cursor.addRow(columns.map { column -> when (column) {
                    MediaStore.MediaColumns._ID -> id
                    MediaStore.MediaColumns.SIZE -> size
                    MediaStore.MediaColumns.VOLUME_NAME -> "external_primary"
                    MediaStore.MediaColumns.DISPLAY_NAME -> "invented-$id.jpg"
                    MediaStore.MediaColumns.RELATIVE_PATH -> "DCIM/Synthetic/"
                    MediaStore.MediaColumns.GENERATION_ADDED, MediaStore.MediaColumns.GENERATION_MODIFIED -> changedAt[id]
                    else -> 1L
                } })
            return cursor
        }
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            if (broken) throw IllegalStateException("synthetic provider failure")
            return Bundle().apply {
                putString(Intent.EXTRA_TEXT, "v1")
                putLong(Intent.EXTRA_INDEX, generation)
            }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    }

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val provider = InventedMediaProvider()
    private var emptied = 0

    @Before fun setUp() {
        provider.attachInfo(app, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", provider)
        shadowOf(app.getSystemService(StorageManager::class.java)).addStorageVolume(
            StorageVolumeBuilder("primary", app.cacheDir, "Phone", Process.myUserHandle(), Environment.MEDIA_MOUNTED)
                .setIsPrimary(true).build())
        decodedImageFence.emptyOnLoss { emptied++ }
    }

    /** Runs [start] and waits until its scan has ended, published or not. */
    private fun GalleryViewModel.scanned(scanFails: Boolean = false, start: () -> Unit) {
        val last = AtlasDiagnosticsRing.scans().lastOrNull()
        start()
        val deadline = System.nanoTime() + 20_000_000_000L
        while (busy.value || AtlasDiagnosticsRing.scans().lastOrNull() === last) {
            assertTrue("the scan does not end: error=${error.value} busy=${busy.value}", System.nanoTime() < deadline)
            // Runs the main thread and its short waits (a burst of notices is gathered for 120 ms).
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            Thread.sleep(2)
        }
        assertEquals("no scan failed", scanFails, error.value != null)
    }

    /** Android says that something in the library changed, without saying what: Atlas reads it again. */
    private fun GalleryViewModel.notice() =
        scanned { app.contentResolver.notifyChange(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null) }

    /** Scans once more; returns how often the picture caches were emptied for it. */
    private fun GalleryViewModel.rescan(): Int {
        val before = emptied
        val generation = decodedImageFence.generation.value
        scanned { refresh() }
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
        allowEverything()
        val vm = GalleryViewModel(app)
        vm.rescan()
        assertEquals(0, vm.rescan())
        provider.images = sortedMapOf(1L to 10L)
        assertEquals("a new photo", 0, vm.rescan())
        // The user takes the videos away: the next live read of the grant, here by the scan, sees it.
        shadowOf(app).denyPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        assertEquals(1, vm.rescan())
        assertEquals(0, vm.rescan())
    }

    private fun allowEverything() = shadowOf(app).grantPermissions(
        Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)

    /** #2280: a new publication makes every grid plan again, so the page is empty for a moment. */
    @Test fun aScanThatFindsTheSameLibraryLeavesThePageAlone() {
        allowEverything()
        provider.images = sortedMapOf(1L to 10L, 2L to 20L)
        val vm = GalleryViewModel(app)
        vm.rescan()
        val shown = vm.publishedInventory.value
        assertEquals(listOf(1L, 2L), shown.items.map { it.id })
        repeat(3) {
            vm.notice()
            assertSame("nothing changed", shown, vm.publishedInventory.value)
        }

        provider.images = sortedMapOf(1L to 10L, 2L to 21L)
        vm.notice()
        val edited = vm.publishedInventory.value
        assertTrue("an edited photo is shown", edited.epoch > shown.epoch)
        assertEquals(listOf(10L, 21L), edited.items.map { it.sizeBytes })
        provider.images = sortedMapOf(2L to 21L)
        vm.notice()
        val fewer = vm.publishedInventory.value
        assertEquals("a deleted photo is gone", listOf(2L), fewer.items.map { it.id })

        // Refresh, or a page that asks for it, always gets an answer: some work starts again on it.
        vm.scanned { vm.refresh() }
        val asked = vm.publishedInventory.value
        assertTrue(asked.epoch > fewer.epoch)
        assertEquals(fewer.items, asked.items)
        vm.notice()
        assertSame("one answer for one question", asked, vm.publishedInventory.value)
    }

    @Test fun thePageThatWaitsForANewerScanStillGetsOne() {
        allowEverything()
        provider.images = sortedMapOf(1L to 10L)
        val vm = GalleryViewModel(app)
        vm.rescan()

        // After a change of access the page waits for that very ticket.
        var ticket = 0L
        vm.scanned { ticket = vm.refreshForAccessChange() }
        assertTrue(vm.publishedInventory.value.satisfies(ticket))

        // After a failed scan it waits for one newer than the failure.
        provider.broken = true
        vm.scanned(scanFails = true) { app.contentResolver.notifyChange(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null) }
        assertTrue("the scan failed", vm.failedInventoryEpoch.value > vm.publishedInventory.value.epoch)
        provider.broken = false
        vm.notice()
        assertTrue(vm.publishedInventory.value.epoch > vm.failedInventoryEpoch.value)
        assertEquals(listOf(1L), vm.publishedInventory.value.items.map { it.id })
    }
}
