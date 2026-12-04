package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PERF-A1A: intentionally excluded from regular connected instrumentation by
 * the required atlasPerfA1Phase argument. The host owns real force-stops and
 * launches. No test method tries to force-stop its instrumentation process.
 * Every fixture is invented, bounded, and lives on an isolated CI emulator.
 */
@RunWith(AndroidJUnit4::class)
class PerfA1CachedFirstFrameBenchmarkTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = "ATLAS-PerfA1A"
    private val prefix = "IMG_PERFA1A_"
    private val marker = File(target.noBackupFilesDir, "atlas-perf-a1-enabled")
    private val inventoryFile = File(target.noBackupFilesDir, "gallery-inventory.bin")
    private val fixtureShapes = listOf(96 to 160, 160 to 96, 96 to 96,
        72 to 192, 192 to 72, 128 to 96)
    private val densityPrefs = target.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
    private val fixtureCount: Int
        get() = (InstrumentationRegistry.getArguments().getString("atlasPerfA1FixtureCount") ?: "6")
            .toInt().also { require(it in setOf(6, 150_000)) { "Unknown PERF-A1A fixture count: $it" } }

    private fun phase(expected: String) {
        assumeTrue(
            "PERF-A1A is host-invoked only, never part of connectedDebugAndroidTest",
            InstrumentationRegistry.getArguments().getString("atlasPerfA1Phase") == expected
        )
        assertTrue("Only an Android emulator may run PERF-A1A",
            Build.HARDWARE in setOf("ranchu", "goldfish") ||
                Build.FINGERPRINT.contains("generic") ||
                Build.FINGERPRINT.contains("emulator"))
        assertTrue("Images grant is needed before a cached frame",
            readGalleryMediaGrant(target).images)
    }

    /**
     * MediaStore may still advance its generation immediately after fixture
     * writes. Preserve the strict coherent-snapshot check and retry only that
     * typed race, bounded to five scans outside any timed cold sample.
     * This follows the existing PeopleScanProcessKillTest settled-load pattern.
     */
    private fun settledLoad(): List<MediaRecord> {
        repeat(4) {
            try { return GalleryRepository(target).load() }
            catch (e: GalleryProviderSnapshotChanged) {
                // Wait for a provider change when possible; rescan after a
                // bounded timeout if publication raced observer registration.
                val changed = java.util.concurrent.CountDownLatch(1)
                val observer = object : android.database.ContentObserver(
                    android.os.Handler(android.os.Looper.getMainLooper())
                ) {
                    override fun onChange(selfChange: Boolean) { changed.countDown() }
                }
                target.contentResolver.registerContentObserver(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
                try {
                    changed.await(500L, java.util.concurrent.TimeUnit.MILLISECONDS)
                } finally {
                    target.contentResolver.unregisterContentObserver(observer)
                }
            }
        }
        return GalleryRepository(target).load()
    }

    private fun rows(): List<MediaRecord> = settledLoad()
        .filter { it.relativePath == "Pictures/$folder/" && it.name.startsWith(prefix) }

    /** Real provider rows and files; six invented PNG shapes reused as bytes, never as row IDs. */
    private fun insertFixture() {
        assertEquals("Preexisting PERF-A1A rows risk destructive cleanup", 0, rows().size)
        val pngs = fixtureShapes.mapIndexed { offset, (width, height) ->
            val index = offset + 1
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.rgb(index * 27, 90 + index * 13, 220 - index * 17))
                val paint = android.graphics.Paint().apply { color = Color.WHITE }
                canvas.drawRect(0f, 0f, width.toFloat(), 6f, paint)
                paint.color = Color.BLACK
                canvas.drawRect(0f, height - 6f, width.toFloat(), height.toFloat(), paint)
                java.io.ByteArrayOutputStream().use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                    output.toByteArray()
                }
            } finally { bitmap.recycle() }
        }
        android.util.Log.i("ATLAS_PERF_A1_FIXTURE", "insert begin rows=$fixtureCount")
        for (index in 1..fixtureCount) {
            val uri = requireNotNull(target.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "$prefix$index.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$folder/")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                    if (fixtureCount > 6) {
                        // Nine photos per day across decades, rather than one giant day.
                        put(MediaStore.Images.Media.DATE_TAKEN,
                            1_700_000_000_000L - ((index - 1) / 9) * 86_400_000L)
                    }
                }))
            try {
                requireNotNull(target.contentResolver.openOutputStream(uri)).use {
                    it.write(pngs[(index - 1) % pngs.size])
                }
                assertEquals(1, target.contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null))
            } catch (error: Throwable) {
                // A failed image write must not strand an IS_PENDING row that
                // the normal MediaStore gallery query/cleanup cannot see.
                target.contentResolver.delete(uri, null, null)
                throw error
            }
            if (index % 5_000 == 0 || index == fixtureCount) {
                android.util.Log.i("ATLAS_PERF_A1_FIXTURE", "insert rows=$index/$fixtureCount")
            }
        }
        assertEquals(fixtureCount, rows().size)
    }

    private fun assertFixtureAndCache() {
        val fixtures = rows()
        assertEquals("All synthetic Pictures images must remain granted", fixtureCount, fixtures.size)
        assertEquals(fixtureCount, fixtures.map { it.id }.distinct().size)
        val byId = fixtures.associateBy { it.id }
        // Decode the six shapes at both ends of the scale fixture; every row
        // is independently materialized, and every cached identity is checked below.
        val sample = fixtures.filter { row ->
            val index = row.name.removePrefix(prefix).removeSuffix(".png").toInt()
            index <= 6 || index > fixtureCount - 6
        }
        assertEquals(minOf(fixtureCount, 12), sample.size)
        sample.forEach { row ->
            target.contentResolver.openInputStream(android.net.Uri.parse(row.uri)).use { stream ->
                assertNotNull("Fixture bitmap became inaccessible", stream)
                val expected = fixtureShapes[(row.name.removePrefix(prefix).removeSuffix(".png").toInt() - 1) % fixtureShapes.size]
                val actual = BitmapFactoryCompat.dimensions(stream)
                assertEquals("Fixture dimensions changed", expected, actual)
            }
        }
        val snapshot = GalleryInventoryCacheFile(inventoryFile).read()
        assertNotNull("Synthetic cached catalogue missing", snapshot)
        val cached = requireNotNull(snapshot)
        assertEquals("Cached inventory must still contain all grant-correct tiles", fixtureCount,
            cached.items.count { candidate -> byId[candidate.id]?.uri == candidate.uri })
        assertEquals(fixtureCount, cached.items.filter { byId[it.id]?.uri == it.uri }
            .map { it.id }.distinct().size)
    }

    @Test fun seedCachedPicturesOutsideTimedWindow() {
        phase("seed")
        if (!marker.exists()) {
            assertTrue("First-start benchmark must not inherit a Pictures zoom",
                !densityPrefs.contains("photos") && !densityPrefs.contains("photos.zoom.v1"))
            // Mark ownership first: even a failed partial insert is removable
            // in the host's unconditional cleanup path.
            assertEquals("Fixture folder must be empty before claiming ownership", 0, rows().size)
            assertTrue(marker.createNewFile())
            insertFixture()
        }
        if (fixtureCount == 150_000) {
            File(target.noBackupFilesDir, "atlas-pictures-startup-matrix").writeText("enabled")
        }
        val all = rows()
        assertEquals(fixtureCount, all.size)
        GalleryInventoryCacheFile(inventoryFile).write(
            GalleryMediaGrant(images = true, videos = true, selected = false), all)
        assertFixtureAndCache()
    }

    @Test fun verifyFreshPicturesAndCacheAfterColdFrame() {
        phase("verify")
        assertTrue("Host measurement marker disappeared", marker.isFile)
        assertEquals("Historical Pictures must persist four-column MEDIUM", 4,
            densityPrefs.getInt("photos", -1))
        assertTrue("Historical carrier must not migrate zoom", !densityPrefs.contains("photos.zoom.v1"))
        assertFixtureAndCache()
    }

    @Test fun cleanupOnlyPerfA1Fixture() {
        phase("cleanup")
        assertTrue("Cleanup requires its own fixture marker", marker.isFile)
        val fixtures = rows()
        assertTrue("Cleanup refuses an oversized fixture", fixtures.size <= fixtureCount)
        android.util.Log.i("ATLAS_PERF_A1_FIXTURE", "cleanup begin rows=${fixtures.size}")
        fixtures.forEachIndexed { index, row ->
            assertTrue("Only one invented MediaStore row may be deleted",
                target.contentResolver.delete(android.net.Uri.parse(row.uri), null, null) == 1)
            if ((index + 1) % 5_000 == 0 || index + 1 == fixtures.size) {
                android.util.Log.i("ATLAS_PERF_A1_FIXTURE", "cleanup rows=${index + 1}/${fixtures.size}")
            }
        }
        assertEquals(0, rows().size)
        // The host also pm-clears this isolated emulator after the test.
        assertTrue(marker.delete())
        if (inventoryFile.isFile) assertTrue(inventoryFile.delete())
    }

    private object BitmapFactoryCompat {
        fun dimensions(stream: java.io.InputStream?): Pair<Int, Int>? {
            if (stream == null) return null
            val bitmap = android.graphics.BitmapFactory.decodeStream(stream) ?: return null
            return try { bitmap.width to bitmap.height } finally { bitmap.recycle() }
        }
    }
}

