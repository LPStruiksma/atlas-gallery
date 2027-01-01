package nl.atlas.gallery

import android.content.ContentValues
import android.database.ContentObserver
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * #1557: explicit host-only, synthetic MediaStore benchmark.
 * The caller must be an isolated API35 emulator with a disposable media volume.
 * Empty placeholder metadata is NOT a valid media fixture: the host unpacks real
 * synthetic pictures (scripts/generate_perf_scan_1b_library.py). Instrumentation has
 * no broad storage grant beyond the app's normal image/video read permissions.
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

    /** The host unpacks the library and MediaProvider scans it; nothing is timed before it is complete. */
    @Test fun seeded() {
        phase("seeded")
        assertEquals("Every library file must be a published row", count, fixtureCount())
    }

    /**
     * The provider writes once more by itself soon after a write of ours, and a check that meets
     * that write half-way ends. Waits until Android's generation has stood still for a while.
     */
    private fun awaitQuietProvider() {
        val writes = LinkedBlockingQueue<Unit>()
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) { writes.offer(Unit) }
        }
        context.contentResolver.registerContentObserver(MediaStore.Files.getContentUri("external"), true, observer)
        try {
            fun generation() = MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val until = SystemClock.elapsedRealtime() + 120_000
            do {
                assertTrue("The provider kept writing for two minutes", SystemClock.elapsedRealtime() < until)
                val before = generation()
                // Not every write is announced, so the generation has the last word.
                val announced = writes.poll(5, TimeUnit.SECONDS) != null
            } while (announced || generation() != before)
        } finally {
            context.contentResolver.unregisterContentObserver(observer)
        }
    }

    /**
     * Rounds of the ways the app reads the whole library: a full scan, a full scan
     * that reuses the shown rows, and the check from a checkpoint (#602, #2575),
     * after a write and with nothing written.
     * `digest` covers every field of every record in list order, so two builds
     * measured on the same emulator can be compared row for row.
     */
    @Test fun measure() {
        phase("measure")
        val arm = args.getString("atlasPerfScan1bArm") ?: "single"
        val rounds = args.getString("atlasPerfScan1bRounds")?.toInt() ?: 3
        assertEquals("Must measure exactly 270k visible fixture rows", count, fixtureCount())
        val repo = GalleryRepository(context)
        fun <T> timed(block: () -> T): Pair<T, Long> {
            val start = SystemClock.elapsedRealtimeNanos()
            val value = block()
            return value to (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000
        }
        repeat(rounds) { round ->
            val (full, fullMs) = timed { repo.loadWithCheckpoint() }
            val items = full.items
            val fixtures = items.count { it.name.startsWith(prefix) && it.relativePath == folder }
            assertEquals("Full scan must retain every fixture", count, fixtures)
            val (again, reusedMs) = timed { repo.load(previous = items) }
            assertEquals(items, again)
            val reused = repo.lastReusedCount
            val (same, sameMs) = timed { repo.loadSinceCheckpoint(items, full.checkpoint) }
            assertSame("Nothing was written since: the list itself", items, same.items)
            // Any write moves Android's generation; then the photos that are there are listed.
            val extra = requireNotNull(context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "atlas-scan1b-extra-$round.png")
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }))
            assertEquals(1, context.contentResolver.delete(extra, null, null))
            awaitQuietProvider()
            val (resumed, resumeMs) = timed { repo.loadSinceCheckpoint(items, full.checkpoint) }
            assertEquals("The cold-start check must list what the full scan lists", items, resumed.items)
            // An enum's own hash differs per process, and every step here is a new process:
            // take it out of the record's hash and count its position instead. In Int, as the
            // hash was summed: in Long the difference keeps the sum's overflow.
            var digest = 17L
            for (item in items) {
                val fields: Int = item.hashCode() - item.dateSource.hashCode()
                digest = ((digest * 31 + fields) * 31 + item.dateSource.ordinal) * 31 + item.uri.hashCode()
            }
            Log.i("ATLAS_SCAN1B", "event=measure arm=$arm round=${round + 1} rows=$fixtures " +
                "full_ms=$fullMs previous_media_ms=$reusedMs reused=$reused resume_ms=$resumeMs same_ms=$sameMs " +
                "capture_dated=${items.count { it.dateSource == MediaDateSource.TAKEN }} digest=$digest")
        }
    }

    @Test fun cleanup() {
        phase("cleanup")
        // The script destroys the entire disposable emulator on completion.
        // Never bulk-delete MediaStore, even under a synthetic prefix.
        assertEquals("Fixture rows must remain for disposable emulator teardown", count, fixtureCount())
    }
}
