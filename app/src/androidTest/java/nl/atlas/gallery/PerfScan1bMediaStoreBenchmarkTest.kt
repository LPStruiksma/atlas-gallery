package nl.atlas.gallery

import android.content.ContentValues
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * #1557: explicit host-only, synthetic MediaStore benchmark.
 * The caller must be an isolated API35 emulator with a disposable media volume.
 * Inserting empty placeholder metadata is NOT a valid media fixture: publish
 * real synthetic PNG bytes. Instrumentation has no broad storage grant beyond the app's normal
 * image/video read permissions.
 *
 * The benchmark logs aggregate-only timings; no user content or paths.
 */
@RunWith(AndroidJUnit4::class)
class PerfScan1bMediaStoreBenchmarkTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val count = 270_000
    private val folder = "Pictures/ATLAS-PerfScan1B/"
    private val prefix = "ATLAS_PERFSCAN1B_"

    private fun phase(name: String) {
        assumeTrue("Host-only benchmark phase",
            args.getString("atlasPerfScan1bPhase") == name)
        assertTrue("API35 required", Build.VERSION.SDK_INT == 35)
        assertTrue("Emulator required", android.os.Build.HARDWARE.contains("ranchu", true) ||
            android.os.Build.HARDWARE.contains("goldfish", true))
        assertTrue(
            "Emulator identity required: fingerprint=${Build.FINGERPRINT}, " +
                "product=${Build.PRODUCT}, hardware=${Build.HARDWARE}",
            Build.FINGERPRINT.contains("generic", true) ||
                Build.FINGERPRINT.contains("emulator", true) ||
                Build.PRODUCT.contains("sdk", true))
        assertTrue("Gallery read grant required", readGalleryMediaGrant(context).images)
    }

    private fun fixtureCursor() = context.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.MediaColumns._ID),
        "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
        arrayOf(folder, "$prefix%"),
        null
    ) ?: error("MediaStore fixture query returned null")

    private fun fixtureCount(): Int = fixtureCursor().use { cursor ->
        var total = 0
        while (cursor.moveToNext()) total++
        total
    }

    @Test fun seed() {
        phase("seed")
        assertEquals("Fixture folder must start empty", 0, fixtureCount())
        val resolver = context.contentResolver
        // Single 1x1 PNG; identical bytes are published under invented names.
        val png = android.util.Base64.decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScL/nwAAAABJRU5ErkJggg==",
            android.util.Base64.DEFAULT)
        val begun = SystemClock.elapsedRealtimeNanos()
        for (index in 0 until count) {
            val row = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "$prefix${index.toString().padStart(6, '0')}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, folder)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, row)) {
                "MediaStore insertion returned null at row $index"
            }
            try {
                requireNotNull(resolver.openOutputStream(uri)).use { it.write(png) }
                assertEquals(1, resolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null))
            } catch (failure: Throwable) {
                resolver.delete(uri, null, null)
                throw failure
            }
            if ((index + 1) % 10_000 == 0) {
                Log.i("ATLAS_SCAN1B", "event=seed_progress rows=${index + 1} " +
                    "elapsed_ms=${(SystemClock.elapsedRealtimeNanos() - begun) / 1_000_000}")
            }
        }
        assertEquals("Only published MediaStore rows count", count, fixtureCount())
        Log.i("ATLAS_SCAN1B", "event=seed_done rows=$count elapsed_ms=" +
            ((SystemClock.elapsedRealtimeNanos() - begun) / 1_000_000))
    }

    @Test fun measure() {
        phase("measure")
        assertEquals("Must measure exactly 270k visible fixture rows", count, fixtureCount())
        val repo = GalleryRepository(context)
        repeat(3) { round ->
            val start = SystemClock.elapsedRealtimeNanos()
            val items = repo.load()
            val fullMs = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000
            val fixtures = items.count { it.name.startsWith(prefix) && it.relativePath == folder }
            assertEquals("Full scan must retain every fixture", count, fixtures)
            val reusedStart = SystemClock.elapsedRealtimeNanos()
            val again = repo.load(previous = items)
            val reusedMs = (SystemClock.elapsedRealtimeNanos() - reusedStart) / 1_000_000
            assertEquals(items.size, again.size)
            assertEquals(count, again.count { it.name.startsWith(prefix) && it.relativePath == folder })
            Log.i("ATLAS_SCAN1B", "event=measure round=${round + 1} rows=$fixtures " +
                "full_ms=$fullMs previous_media_ms=$reusedMs reused=${repo.lastReusedCount}")
        }
    }

    @Test fun cleanup() {
        phase("cleanup")
        // The script destroys the entire disposable emulator on completion.
        // Never bulk-delete MediaStore, even under a synthetic prefix.
        assertEquals("Fixture rows must remain for disposable emulator teardown", count, fixtureCount())
    }
}
