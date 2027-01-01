package nl.atlas.gallery

import android.Manifest
import android.app.Application
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.os.Environment
import android.os.Looper
import android.os.Process
import android.os.storage.StorageManager
import android.provider.MediaStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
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
 * #2575: after its first read the real [GalleryViewModel] reads only the changed photos in
 * full, also when Android does not say which photo changed, and still shows exactly the list
 * a full read makes. A real SQLite table stands behind the `media` authority; invented rows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LookForChangesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var provider: GalleryPagedReadTest.FakeMediaProvider
    private lateinit var phone: String
    private lateinit var card: String

    @Before fun setUp() {
        provider = GalleryPagedReadTest.FakeMediaProvider()
        provider.attachInfo(app, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", provider)
        val storage = shadowOf(app.getSystemService(StorageManager::class.java))
        storage.addStorageVolume(
            StorageVolumeBuilder("primary", app.cacheDir, "Phone", Process.myUserHandle(), Environment.MEDIA_MOUNTED)
                .setIsPrimary(true).build())
        phone = MediaStore.getExternalVolumeNames(app).single()
        storage.addStorageVolume(
            StorageVolumeBuilder("card", java.io.File(app.cacheDir, "card"), "Card", Process.myUserHandle(),
                Environment.MEDIA_MOUNTED).setIsPrimary(false).setFsUuid("1234-5678").build())
        card = MediaStore.getExternalVolumeNames(app).single { it != phone }
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        repeat(300) { i -> photo(id = 1L + i, video = i % 25 == 0, volume = if (i % 4 == 0) card else phone) }
    }

    @After fun tearDown() { provider.db.close() }

    private fun photo(id: Long, video: Boolean = false, volume: String = phone, name: String = "photo $id.jpg") {
        provider.db.insertOrThrow("files", null, ContentValues().apply {
            put("_id", id); put("video", if (video) 1 else 0); put("_display_name", name)
            put("relative_path", "DCIM/Camera/"); put("_size", 1_000L + id)
            put("date_modified", 1_700_000_000L + id); put("date_added", 1_700_000_000L + id * 7 % 90)
            put("volume_name", volume); put("width", 4000); put("height", 3000); put("orientation", 0)
            put("datetaken", 1_700_000_000_000L + id); put("is_favorite", 0)
            put("generation_added", provider.generation); put("generation_modified", provider.generation)
        })
    }

    private fun change(sql: String) {
        provider.generation++
        provider.db.execSQL(sql.replace("NOW", "generation_modified = ${provider.generation}"))
    }

    /** Runs [start] and waits until all it led to has ended; returns those scans. */
    private fun GalleryViewModel.scans(start: () -> Unit): List<AtlasScanDiagnostic> {
        val last = AtlasDiagnosticsRing.scans().lastOrNull()
        fun new() = AtlasDiagnosticsRing.scans().takeLastWhile { it !== last }
        start()
        val deadline = System.nanoTime() + 20_000_000_000L
        var quiet = 0
        while (quiet < 40) {
            assertTrue("the scan does not end: error=${error.value} busy=${busy.value}", System.nanoTime() < deadline)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            Thread.sleep(2)
            quiet = if (busy.value || new().isEmpty()) 0 else quiet + 1
        }
        assertEquals(null, error.value)
        return new()
    }

    /** Android says that something changed, without saying what. */
    private fun GalleryViewModel.notice() =
        scans { app.contentResolver.notifyChange(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null) }

    private fun opened() = GalleryViewModel(app).also { vm ->
        val first = vm.scans { vm.refresh() }.single()
        assertEquals("every_photo", first.from)
        assertEquals("nothing read before", first.because)
        assertEquals(300, vm.publishedInventory.value.items.size)
        provider.fullRows = 0
        provider.queries.clear()
    }

    private fun GalleryViewModel.assertShowsWhatAFullReadLists() {
        val read = provider.fullRows
        assertEquals(GalleryRepository(app).load(), publishedInventory.value.items)
        provider.fullRows = read
    }

    @Test fun aNoticeThatNamesNoPhotoReadsNoPhotoInFull() {
        val vm = opened()
        val shown = vm.publishedInventory.value
        repeat(3) { round ->
            val scan = vm.notice().single()
            assertEquals("notice", scan.asked)
            assertEquals("checkpoint", scan.from)
            assertEquals(null, scan.because)
            assertEquals(300, scan.rows)
            assertEquals("only Android's counter was asked", 0, provider.queries.size)
            assertSame("round $round: the page stays as it is", shown, vm.publishedInventory.value)
        }
        // Another file than a photo or video changed.
        provider.generation++
        vm.notice()
        assertTrue("which photos are there is asked again", provider.queries.isNotEmpty())
        assertEquals("none is read in full", 0, provider.fullRows)
        assertSame(shown, vm.publishedInventory.value)
    }

    @Test fun addedChangedMovedAndRemovedPhotosAreFoundWithoutTheirNames() {
        val vm = opened()
        provider.generation++
        photo(1_000L); photo(1_001L, video = true); photo(1_002L, volume = card)
        vm.notice()
        assertEquals("only the new ones", 3, provider.fullRows)
        vm.assertShowsWhatAFullReadLists()

        provider.fullRows = 0
        change("UPDATE files SET _size = 7, NOW WHERE _id = 12")
        change("UPDATE files SET is_favorite = 1, NOW WHERE _id = 13")
        change("UPDATE files SET relative_path = 'Pictures/Trip/', NOW WHERE _id = 14")
        vm.notice()
        assertEquals("only the changed ones", 3, provider.fullRows)
        vm.assertShowsWhatAFullReadLists()

        provider.fullRows = 0
        change("DELETE FROM files WHERE _id IN (12, 25, 26, 1001)")
        vm.notice()
        assertEquals("a removed photo needs no read", 0, provider.fullRows)
        assertEquals(299, vm.publishedInventory.value.items.size)
        vm.assertShowsWhatAFullReadLists()
    }

    /** Android says that photo [id] is new, and Atlas shows it. */
    private fun GalleryViewModel.hearsOf(id: Long) {
        app.contentResolver.notifyChange(ContentUris.withAppendedId(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), null, ContentResolver.NOTIFY_INSERT)
        val deadline = System.nanoTime() + 20_000_000_000L
        while (publishedInventory.value.items.none { it.id == id }) {
            assertTrue("the new photo never came", System.nanoTime() < deadline)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            Thread.sleep(2)
        }
    }

    /** Photo 40 is gone and Android has not said so yet; then a new photo arrives, and Android names that one. */
    private fun GalleryViewModel.newPhotoBeforeTheNewsOfARemovedOne() {
        change("DELETE FROM files WHERE _id = 40")
        provider.generation++
        photo(1_000L)
        hearsOf(1_000L)
        assertTrue("only the named photo was looked at", publishedInventory.value.items.any { it.id == 40L })
    }

    @Test fun aRemovalThatTheReadOfANewPhotoPassedIsStillFound() {
        val vm = opened()
        vm.newPhotoBeforeTheNewsOfARemovedOne()
        // The library's counter does not move any more.
        assertEquals("checkpoint", vm.notice().single().from)
        vm.assertShowsWhatAFullReadLists()
        assertTrue("${provider.fullRows} rows read in full", provider.fullRows <= 3)

        val queries = provider.queries.size
        vm.notice()
        assertEquals("looked at once", queries, provider.queries.size)
    }

    @Test fun aNoticeAfterANewPhotoLeavesThePageAsItIs() {
        val vm = opened()
        provider.generation++
        photo(1_000L)
        provider.db.execSQL("UPDATE files SET date_added = 1800000000 WHERE _id = 1000")
        vm.hearsOf(1_000L)
        val shown = vm.publishedInventory.value
        assertEquals("checkpoint", vm.notice().single().from)
        assertSame(shown, vm.publishedInventory.value)
    }

    @Test fun aRemovalThatTheReadOfANewPhotoPassedIsFoundAtTheNextStart() {
        val before = opened()
        before.newPhotoBeforeTheNewsOfARemovedOne()
        val kept = java.io.File(app.noBackupFilesDir, GALLERY_INVENTORY_CACHE_FILE)
        val cache = GalleryInventoryCacheFile { kept }
        val deadline = System.nanoTime() + 20_000_000_000L
        while (cache.read()?.items?.any { it.id == 1_000L } != true) {
            assertTrue("the list was never saved", System.nanoTime() < deadline)
            Thread.sleep(20)
        }
        val next = GalleryViewModel(app)
        assertEquals("checkpoint", next.scans { next.refresh() }.single().from)
        next.assertShowsWhatAFullReadLists()
    }

    @Test fun aPageThatChangedSomethingItselfGetsItsAnswerWithoutAFullRead() {
        val vm = opened()
        val before = vm.publishedInventory.value
        change("DELETE FROM files WHERE _id = 40")
        assertEquals(listOf("page"), vm.scans { vm.refresh() }.map { it.asked })
        assertEquals(0, provider.fullRows)
        vm.assertShowsWhatAFullReadLists()

        val asked = vm.publishedInventory.value
        assertTrue(asked.epoch > before.epoch)
        vm.scans { vm.refresh() }
        assertNotSame("an answer also when nothing changed", asked, vm.publishedInventory.value)
        assertEquals(asked.items, vm.publishedInventory.value.items)
        assertEquals(0, provider.fullRows)
    }

    @Test fun theRefreshButtonReadsEveryPhoto() {
        val vm = opened()
        val scan = vm.scans { vm.refreshEverything() }.single()
        assertEquals("button", scan.asked)
        assertEquals("every_photo", scan.from)
        assertEquals("Refresh photos was pressed", scan.because)
        assertEquals(300, provider.fullRows)
        vm.notice()
        assertEquals("once", 300, provider.fullRows)
    }

    @Test fun aRebuiltMediaListIsReadInFullAndTheDiagnosticsSayWhy() {
        val vm = opened()
        provider.version = "v2"
        val scan = vm.notice().single()
        assertEquals("every_photo", scan.from)
        assertEquals("nl.atlas.gallery.GalleryDeltaUnavailable: Incremental provider query unavailable: " +
            "Android rebuilt its media list (another version)", scan.because)
        assertEquals(300, provider.fullRows)
        val report = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(scans = listOf(scan)))
        assertTrue(report, " outcome=SUCCESS asked=notice from=every_photo\n  Every photo because: ${scan.because}\n" in report)
        vm.assertShowsWhatAFullReadLists()
    }

    @Test fun aPhotoThatArrivesDuringTheReadIsShownToo() {
        val vm = opened()
        change("UPDATE files SET _size = 8, NOW WHERE _id = 30")
        provider.queries.clear()
        provider.afterFirstPage = {
            provider.generation++
            photo(2_000L)
            app.contentResolver.notifyChange(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null)
        }
        vm.notice()
        assertTrue(vm.publishedInventory.value.items.any { it.id == 2_000L })
        vm.assertShowsWhatAFullReadLists()
        assertTrue("${provider.fullRows} rows read in full", provider.fullRows <= 6)
    }
}
