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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.longClick
import nl.atlas.gallery.featuregrid.dayHeadingLabel
import nl.atlas.gallery.featuregrid.epochDayOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuregrid.LARGER_TILES_ACTION
import nl.atlas.gallery.featuregrid.SMALLER_TILES_ACTION
import nl.atlas.gallery.featuregrid.SQUARE_GRID_ACTION
import org.junit.Rule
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
    private val picturesZoomKey = "photos.zoom.v1"
    private val fixtureCount: Int
        get() = (InstrumentationRegistry.getArguments().getString("atlasPerfA1FixtureCount") ?: "6")
            .toInt().also { require(it in setOf(6, 150_000, PERF_BUCKET_FIXTURE_ROWS)) { "Unknown PERF-A1A fixture count: $it" } }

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
     * typed race outside any timed cold sample. Seed/verify retain the five
     * scans; post-delete cleanup allows a bounded settling window.
     * This follows the existing PeopleScanProcessKillTest settled-load pattern.
     */
    private fun settledLoad(settleTimeoutMs: Long = 0L): List<MediaRecord> {
        val deadline = android.os.SystemClock.elapsedRealtime() + settleTimeoutMs
        var attempt = 0
        while (true) {
            attempt++
            try { return GalleryRepository(target).load() }
            catch (e: GalleryProviderSnapshotChanged) {
                android.util.Log.w("ATLAS_PERF_A1_FIXTURE", "provider snapshot race attempt=$attempt", e)
                // Keep the five-scan default for seed/verify. After bulk
                // deletion, the provider can still settle beyond those scans.
                if (settleTimeoutMs == 0L && attempt >= 5 ||
                    settleTimeoutMs > 0L && android.os.SystemClock.elapsedRealtime() >= deadline) {
                    throw e
                }
                // Wait for a provider change when possible; rescan after a
                // bounded timeout if publication raced observer registration.
                awaitProviderChange(500L)
            }
        }
    }

    private fun awaitProviderChange(timeoutMs: Long) {
        val changed = java.util.concurrent.CountDownLatch(1)
        val observer = object : android.database.ContentObserver(
            android.os.Handler(android.os.Looper.getMainLooper())
        ) {
            override fun onChange(selfChange: Boolean) { changed.countDown() }
        }
        target.contentResolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        try {
            changed.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        } finally {
            target.contentResolver.unregisterContentObserver(observer)
        }
    }

    private fun rows(settleTimeoutMs: Long = 0L): List<MediaRecord> = settledLoad(settleTimeoutMs)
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
                    scaleTakenMillis(index)?.let { put(MediaStore.Images.Media.DATE_TAKEN, it) }
                }))
            try {
                requireNotNull(target.contentResolver.openOutputStream(uri)).use {
                    it.write(pngs[(index - 1) % pngs.size])
                }
                scaleTakenMillis(index)?.let { millis ->
                    // DATE_TAKEN alone does not survive the publish scan of an
                    // EXIF-less PNG (run 48246448286: every row read back as the
                    // file time). Set the pending file's mtime too, as
                    // MediaStoreAlbumTransfer does, so DATE_MODIFIED carries it.
                    val path = target.contentResolver.query(uri,
                        arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                    assertNotNull("Pending fixture has no DATA path: $uri", path)
                    assertTrue("Cannot set fixture mtime $millis on $path",
                        java.io.File(requireNotNull(path)).setLastModified(millis))
                }
                // The publish-time scan replaces an insert-time DATE_TAKEN with its
                // own fallback for these EXIF-less PNGs (run 48226523224: all 150k
                // rows landed on one day); supply it again here as well as the mtime.
                assertEquals(1, target.contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                    scaleTakenMillis(index)?.let { put(MediaStore.Images.Media.DATE_TAKEN, it) }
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

    /** Nine photos per day across decades for the scale arm, rather than one giant day. */
    private fun scaleTakenMillis(index: Int): Long? = perfA1ScaleTakenMillis(index, fixtureCount)

    private fun fixtureIndex(name: String): Int {
        val tail = name.removePrefix(prefix)
        val dot = tail.lastIndexOf('.')
        require(dot > 0) { "Unexpected fixture filename: $name" }
        val ext = tail.substring(dot)
        if (fixtureCount == PERF_BUCKET_FIXTURE_ROWS) {
            require(ext == ".jpg" || ext == ".png") { "Unexpected 250k fixture extension: $name" }
        } else {
            require(ext == ".png") { "Unexpected PERF-A1A fixture extension: $name" }
        }
        return tail.substring(0, dot).toInt()
    }

    private fun assertFixtureAndCache(settleTimeoutMs: Long = 0L) {
        val fixtures = rows(settleTimeoutMs)
        assertEquals("All synthetic Pictures images must remain granted", fixtureCount, fixtures.size)
        assertEquals(fixtureCount, fixtures.map { it.id }.distinct().size)
        val byId = fixtures.associateBy { it.id }
        // Decode the six shapes at both ends of the scale fixture; every row
        // is independently materialized, and every cached identity is checked below.
        val sample = fixtures.filter { row ->
            val index = fixtureIndex(row.name)
            index <= 6 || index > fixtureCount - 6
        }
        assertEquals(minOf(fixtureCount, 12), sample.size)
        if (fixtureCount > 6) {
            // The scale arm depends on real day groups: verify the provider kept them.
            val wrongDates = sample.mapNotNull { row ->
                val index = fixtureIndex(row.name)
                val expected = scaleTakenMillis(index)
                if (row.takenAtMillis == expected) null
                else "${row.name} id=${row.id} takenAtMillis=${row.takenAtMillis} expected=$expected"
            }
            assertTrue("Fixture DATE_TAKEN not kept by the provider: $wrongDates", wrongDates.isEmpty())
        }
        sample.forEach { row ->
            target.contentResolver.openInputStream(android.net.Uri.parse(row.uri)).use { stream ->
                assertNotNull("Fixture bitmap became inaccessible", stream)
                val expected = fixtureShapes[(fixtureIndex(row.name) - 1) % fixtureShapes.size]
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
        val preseeded = InstrumentationRegistry.getArguments().getString("atlasPerfA1Preseeded") == "1"
        if (preseeded) {
            assertEquals("Preseeded fixture unpack is only valid for the 250k PERF-BUCKET arm",
                PERF_BUCKET_FIXTURE_ROWS, fixtureCount)
        }
        val settleMs = if (fixtureCount == PERF_BUCKET_FIXTURE_ROWS) 120_000L else 0L
        if (!marker.exists()) {
            assertTrue("First-start benchmark must not inherit a Pictures zoom",
                !densityPrefs.contains("photos") && !densityPrefs.contains(picturesZoomKey))
            if (preseeded) {
                val loaded = settledLoad(settleTimeoutMs = settleMs)
                val fixtures = loaded.filter { it.relativePath == "Pictures/$folder/" && it.name.startsWith(prefix) }
                assertEquals("Preseeded fixture rows must match count", fixtureCount, fixtures.size)
                assertEquals("No foreign media may share the library with a preseeded fixture",
                    loaded.size, fixtures.size)
                assertTrue(marker.createNewFile())
            } else {
                // Mark ownership first: even a failed partial insert is removable
                // in the host's unconditional cleanup path.
                assertEquals("Fixture folder must be empty before claiming ownership", 0, rows().size)
                assertTrue(marker.createNewFile())
                insertFixture()
            }
        }
        if (fixtureCount >= 150_000) {
            File(target.noBackupFilesDir, "atlas-pictures-startup-matrix").writeText("enabled")
        }
        val all = rows(settleTimeoutMs = settleMs)
        assertEquals(fixtureCount, all.size)
        GalleryInventoryCacheFile(inventoryFile).write(
            GalleryMediaGrant(images = true, videos = true, selected = false), all)
        assertFixtureAndCache(settleTimeoutMs = settleMs)
    }

    @Test fun verifyFreshPicturesAndCacheAfterColdFrame() {
        phase("verify")
        assertTrue("Host measurement marker disappeared", marker.isFile)
        assertEquals("Cold Pictures must persist MEDIUM", "MEDIUM",
            densityPrefs.getString(picturesZoomKey, null))
        assertFixtureAndCache()
    }

    private data class StartupCase(val legacy: Int?, val versioned: String?, val expected: String)

    private fun startupCase(): StartupCase {
        val name = InstrumentationRegistry.getArguments().getString("atlasPicturesStartupCase")
        return when (name) {
            "legacy-missing" -> StartupCase(null, null, "MEDIUM")
            "legacy-3" -> StartupCase(3, null, "LARGE")
            "legacy-4" -> StartupCase(4, null, "MEDIUM")
            "legacy-7" -> StartupCase(7, null, "MEDIUM")
            "legacy-12" -> StartupCase(12, null, "MEDIUM")
            "legacy-28" -> StartupCase(28, null, "MEDIUM")
            "legacy-invalid" -> StartupCase(1, null, "MEDIUM")
            "ORIGINAL", "LARGE", "MEDIUM", "SMALL", "MONTH", "YEAR" ->
                StartupCase(3, name, requireNotNull(name))
            "invalid-versioned" -> StartupCase(3, "obsolete", "MEDIUM")
            else -> error("Unknown Pictures startup case: $name")
        }
    }

    @Test fun seedPicturesStartupCase() {
        phase("matrix-seed")
        assertEquals(6, fixtureCount)
        assertTrue(marker.isFile)
        val case = startupCase()
        val edit = densityPrefs.edit().remove("photos").remove(picturesZoomKey)
        case.legacy?.let { edit.putInt("photos", it) }
        case.versioned?.let { edit.putString(picturesZoomKey, it) }
        assertTrue(edit.commit())
        File(target.noBackupFilesDir, "atlas-pictures-startup-matrix").writeText("enabled")
        val all = rows()
        GalleryInventoryCacheFile(inventoryFile).write(
            GalleryMediaGrant(images = true, videos = true, selected = false), all)
        assertFixtureAndCache()
    }

    @Test fun verifyPicturesStartupCase() {
        phase("matrix-verify")
        assertEquals(6, fixtureCount)
        val case = startupCase()
        assertEquals("Pictures migration or saved stop", case.expected,
            densityPrefs.getString(picturesZoomKey, null))
        assertEquals("Pictures legacy density must remain untouched", case.legacy,
            densityPrefs.all["photos"])
        assertFixtureAndCache()
    }

    private fun ownedFixtureCursor() =
        requireNotNull(target.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("Pictures/$folder/", "$prefix%"),
            null
        )) { "MediaStore returned null cursor during owned fixture cleanup" }

    private fun ownedFixtureIdsDirect(): List<Long> {
        val ids = ArrayList<Long>()
        ownedFixtureCursor().use {
            while (it.moveToNext()) ids += it.getLong(0)
        }
        return ids
    }

    @Test fun cleanupOnlyPerfA1Fixture() {
        phase("cleanup")
        assertTrue("Cleanup requires its own fixture marker", marker.isFile)
        if (fixtureCount == PERF_BUCKET_FIXTURE_ROWS) {
            // Query the owned folder directly so cleanup cannot fail on a full-library
            // GalleryProviderSnapshotChanged race after an interrupted 250k seed, and
            // delete in bounded ID batches (one giant IN clause overflows CursorWindow).
            val ownedIds = ownedFixtureIdsDirect()
            assertTrue("Cleanup refuses an oversized fixture (${ownedIds.size} > $fixtureCount)",
                ownedIds.size <= fixtureCount)
            android.util.Log.i("ATLAS_PERF_A1_FIXTURE", "cleanup begin rows=${ownedIds.size} mode=owned_direct")
            var deleted = 0
            ownedIds.chunked(400).forEach { chunk ->
                val count = target.contentResolver.delete(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns._ID} IN (${chunk.joinToString(",")})",
                    null
                )
                assertTrue("Deleted $count rows for owned batch of ${chunk.size}", count in 0..chunk.size)
                deleted += count
                if (deleted % 5_000 < count || deleted == ownedIds.size) {
                    android.util.Log.i("ATLAS_PERF_A1_FIXTURE", "cleanup rows=$deleted/${ownedIds.size}")
                }
            }
            // If the host's volume scan is still retiring rows for unpacked files, wait on
            // MediaStore change notifications up to the same 120 s settling window instead of sleeping.
            val deadline = android.os.SystemClock.elapsedRealtime() + 120_000L
            var remaining = ownedFixtureCursor().use { it.count }
            while (remaining > 0 && android.os.SystemClock.elapsedRealtime() < deadline) {
                android.util.Log.i("ATLAS_PERF_A1_FIXTURE", "cleanup remaining=$remaining deleted_by_app=$deleted")
                awaitProviderChange(2_000L)
                remaining = ownedFixtureCursor().use { it.count }
            }
            assertEquals("Owned fixture rows remained after direct cleanup (deleted_by_app=$deleted)", 0, remaining)
            assertEquals(0, rows(settleTimeoutMs = 120_000L).size)
            android.util.Log.i("ATLAS_PERF_A1_FIXTURE", "cleanup remaining=0 deleted_by_app=$deleted")
        } else {
            val fixtures = rows(settleTimeoutMs = 120_000L)
            assertTrue("Cleanup refuses an oversized fixture", fixtures.size <= fixtureCount)
            android.util.Log.i("ATLAS_PERF_A1_FIXTURE", "cleanup begin rows=${fixtures.size}")
            fixtures.forEachIndexed { index, row ->
                assertTrue("Only one invented MediaStore row may be deleted",
                    target.contentResolver.delete(android.net.Uri.parse(row.uri), null, null) == 1)
                if ((index + 1) % 5_000 == 0 || index + 1 == fixtures.size) {
                    android.util.Log.i("ATLAS_PERF_A1_FIXTURE", "cleanup rows=${index + 1}/${fixtures.size}")
                }
            }
            assertEquals(0, rows(settleTimeoutMs = 120_000L).size)
        }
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

/** PERF-BUCKET (#591): the 250k fixture, opt-in; the 150k journey keeps its nine-photos-a-day dates. */
internal const val PERF_BUCKET_FIXTURE_ROWS = 250_000
internal const val PERF_BUCKET_NEWEST_MILLIS = 1_700_000_000_000L
internal const val PERF_BUCKET_SPAN_DAYS = 4_380

/**
 * Insert-time DATE_TAKEN of fixture row [index] (1-based); null for the six-row arm.
 * 150k: nine photos a day back from the newest. 250k: spread evenly over 4,380 days
 * (12 years, so ten years back is inside the data and the month buckets are populated).
 */
internal fun perfA1ScaleTakenMillis(index: Int, fixtureCount: Int): Long? = when {
    fixtureCount == PERF_BUCKET_FIXTURE_ROWS -> PERF_BUCKET_NEWEST_MILLIS -
        ((index - 1).toLong() * PERF_BUCKET_SPAN_DAYS / PERF_BUCKET_FIXTURE_ROWS) * 86_400_000L
    fixtureCount > 6 -> PERF_BUCKET_NEWEST_MILLIS - ((index - 1) / 9) * 86_400_000L
    else -> null
}

/** Host-only: choose a Pictures stop via accessibility or real touchscreen input. */
@RunWith(AndroidJUnit4::class)
class PicturesStartupChoiceJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun chooseStopThroughGallery() {
        val arguments = InstrumentationRegistry.getArguments()
        val phase = arguments.getString("atlasPerfA1Phase")
        assumeTrue(phase == "ui-choice" || phase == "touch-choice")
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(File(target.noBackupFilesDir, "atlas-perf-a1-enabled").isFile)
        val prefs = target.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
        val key = "photos.zoom.v1"
        val expected = requireNotNull(arguments.getString("atlasPicturesStartupCase"))
        val (initial, label) = when (expected) {
            "ORIGINAL" -> "LARGE" to LARGER_TILES_ACTION
            "LARGE" -> "MEDIUM" to LARGER_TILES_ACTION
            "MEDIUM" -> "SMALL" to LARGER_TILES_ACTION
            "SMALL" -> "MEDIUM" to SQUARE_GRID_ACTION
            "MONTH" -> "SMALL" to SMALLER_TILES_ACTION
            "YEAR" -> "MONTH" to SMALLER_TILES_ACTION
            else -> error("Unknown UI choice: $expected")
        }
        assertEquals(initial, prefs.getString(key, null))
        fun surface(stop: String): SemanticsMatcher {
            val (tag, description) = when (stop) {
                "ORIGINAL" -> "atlas-ratio-gallery" to "One photo per row, real shape"
                "LARGE" -> "atlas-ratio-gallery" to "Large rows, real shape"
                "MEDIUM" -> "atlas-ratio-gallery" to "Medium rows, real shape"
                "SMALL" -> "atlas-timeline-grid" to "7 columns"
                "MONTH" -> "atlas-timeline-grid" to "12 columns"
                "YEAR" -> "atlas-timeline-grid" to "28 columns"
                else -> error("Unknown surface: $stop")
            }
            return hasTestTag(tag) and
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, description)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(60_000L) {
                compose.onAllNodes(surface(initial)).fetchSemanticsNodes().isNotEmpty()
            }
            if (phase == "touch-choice") {
                // Use the paired-theme journeys' one-stop span changes and
                // anchor on a fixture row, not the short gallery's empty centre.
                check(initial == "MEDIUM" && expected in setOf("LARGE", "SMALL"))
                val tile = SemanticsMatcher("PERF-A1A ratio fixture") { node ->
                    node.config.getOrNull(SemanticsProperties.TestTag)
                        ?.startsWith("atlas-ratio-media-") == true &&
                        node.config.getOrNull(SemanticsProperties.ContentDescription)
                            .orEmpty().any { it.startsWith("IMG_PERFA1A_") }
                }
                compose.waitUntil(60_000L) {
                    compose.onAllNodes(tile).fetchSemanticsNodes().isNotEmpty()
                }
                val gallery = compose.onNode(surface(initial)).fetchSemanticsNode().boundsInRoot
                val fixture = compose.onAllNodes(tile).fetchSemanticsNodes().first().boundsInRoot
                val focus = Offset(gallery.center.x, fixture.center.y)
                val from = if (expected == "LARGE") 75f else 150f
                val to = if (expected == "LARGE") 112.5f else 100f
                compose.onRoot().performTouchInput {
                    pinch(
                        start0 = focus - Offset(from, 0f), end0 = focus - Offset(to, 0f),
                        start1 = focus + Offset(from, 0f), end1 = focus + Offset(to, 0f),
                        durationMillis = 400L
                    )
                }
            } else {
                val actions = compose.onNode(surface(initial)).fetchSemanticsNode()
                    .config[SemanticsActions.CustomActions]
                val action = actions.single { it.label == label }
                compose.runOnIdle { assertTrue("Gallery action rejected", action.action()) }
            }
            compose.waitUntil(60_000L) {
                compose.onAllNodes(surface(expected)).fetchSemanticsNodes().isNotEmpty() &&
                    prefs.getString(key, null) == expected
            }
            assertEquals("Legacy density was modified by UI choice", 3, prefs.getInt("photos", -1))
        }
        // Host force-stops and verifies this exact chosen stop on a fresh PID.
    }
}

/** Outside the timed samples: prove the actual full day index reaches the
 * far end of the provider catalogue and survives a deep Activity recreation. */
@RunWith(AndroidJUnit4::class)
class PicturesScaleIndexJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun exerciseFullIndexAfterColdSamples() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("atlasPerfA1Phase") == "scale-index")
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("150000", args.getString("atlasPerfA1FixtureCount"))
        assertTrue(File(target.noBackupFilesDir, "atlas-perf-a1-enabled").isFile)
        val snapshot = requireNotNull(GalleryInventoryCacheFile(
            File(target.noBackupFilesDir, "gallery-inventory.bin")).read())
        val fixtures = snapshot.items.filter {
            it.relativePath == "Pictures/ATLAS-PerfA1A/" &&
                it.name.startsWith("IMG_PERFA1A_")
        }
        assertEquals(150_000, fixtures.size)
        val zone = java.time.ZoneId.systemDefault()
        val oldest = fixtures.minOf { it.takenAtMillis }
        val tailDay = requireNotNull(epochDayOrNull(oldest, zone))
        val tailIds = fixtures.filter { epochDayOrNull(it.takenAtMillis, zone) == tailDay }
            .map { it.id }.toSet()
        assertTrue("Expected a nonempty oldest fixture day", tailIds.isNotEmpty())
        val title = dayHeadingLabel(tailDay, java.time.LocalDate.now(zone), java.util.Locale.getDefault())
        fun tile(id: Long) = hasTestTag("atlas-ratio-media-$id-photo")
        // Outside selection the heading row is not clickable, so its text stays on
        // a child node in the merged tree; while selecting it merges (#1641).
        val heading = hasTestTag("atlas-day-heading") and
            (hasText(title) or hasAnyDescendant(hasText(title)))
        val scrub = hasTestTag("atlas-timeline-date-scrub")
        fun waitForTail(stage: String) {
            android.util.Log.i("ATLAS_PERF_A1_FIXTURE", "scale_index stage=$stage expected_ids=$tailIds expected_heading=$title")
            try {
                compose.waitUntil(120_000L) {
                    tailIds.all { compose.onAllNodes(tile(it)).fetchSemanticsNodes().isNotEmpty() } &&
                        compose.onAllNodes(heading).fetchSemanticsNodes().isNotEmpty()
                }
            } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                android.util.Log.e("ATLAS_PERF_A1_FIXTURE", "scale_index stage=$stage", failure)
                try {
                    compose.onRoot(useUnmergedTree = true).printToString().lineSequence().forEach {
                        android.util.Log.i("ATLAS_PERF_A1_FIXTURE", it)
                    }
                } catch (diagnostic: Exception) {
                    android.util.Log.e("ATLAS_PERF_A1_FIXTURE", "scale_index tree capture failed", diagnostic)
                }
                throw failure
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.waitUntil(120_000L) {
                compose.onAllNodes(scrub).fetchSemanticsNodes().isNotEmpty()
            }
            // This accessibility action uses the actual day fast-scroll index.
            compose.onNodeWithTag("atlas-timeline-date-scrub")
                .performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
            waitForTail("after_scrub")
            scenario.recreate()
            // Do not scroll again: the saved deep position must restore itself.
            waitForTail("after_recreate")
            compose.onNode(tile(tailIds.first())).performTouchInput { longClick() }
            compose.waitUntil(120_000L) {
                compose.onAllNodes(hasTestTag("atlas-selection-count") and hasText("1 selected"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            // The full index, not a first-viewport prefix, owns the day action.
            compose.onNode(heading).performClick()
            compose.waitUntil(120_000L) {
                compose.onAllNodes(hasTestTag("atlas-selection-count") and
                    hasText("${tailIds.size} selected")).fetchSemanticsNodes().isNotEmpty()
            }
            val selectedIds = tailIds.filter { id ->
                compose.onNode(tile(id)).fetchSemanticsNode().config
                    .getOrNull(SemanticsProperties.Selected) == true
            }.toSet()
            assertEquals(tailIds, selectedIds)
            android.util.Log.i("ATLAS_PERF_A1_FIXTURE",
                "scale_index rows=${fixtures.size} oldest_day_items=${tailIds.size} recreated=1 selected=${selectedIds.size}")
        }
    }
}


/** Real MainActivity, actual Android grant and provider state; host-only, after fixture cleanup. */
@RunWith(AndroidJUnit4::class)
class PicturesStartupQuietStateJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext

    private fun phase(name: String) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("atlasPerfA1Phase") == name)
        assertTrue("Quiet-state proof is confined to the hosted emulator",
            Build.HARDWARE in setOf("ranchu", "goldfish") ||
                Build.FINGERPRINT.contains("generic") ||
                Build.FINGERPRINT.contains("emulator"))
    }

    private fun capture(state: String) {
        compose.waitForIdle()
        val shot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            check(uiEvidenceProblem(shot) == null) { uiEvidenceProblem(shot).orEmpty() }
            File(target.filesDir, "pictures-startup-quiet-$state.png").outputStream().use {
                check(shot.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { shot.recycle() }
    }

    @Test fun permissionDenied() {
        phase("quiet-denied")
        assertTrue("Denied evidence requires no real media grant", !readGalleryMediaGrant(target).hasAny)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(60_000L) {
                compose.onAllNodes(hasTestTag("atlas-photos-permission")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(hasText("Allow access")).assertExists()
            compose.onNodeWithTag("atlas-ratio-gallery").assertDoesNotExist()
            compose.onNodeWithTag("atlas-timeline-grid").assertDoesNotExist()
            capture("denied")
        }
    }

    @Test fun loadingFailureAndRetry() {
        phase("quiet-failure")
        val grant = readGalleryMediaGrant(target)
        assertTrue("Failure journey requires real grants", grant.images && grant.videos)
        val fixtureIds = GalleryRepository(target).load()
            .filter { it.relativePath == "Pictures/ATLAS-PerfA1A/" && it.name.startsWith("IMG_PERFA1A_") }
            .map { it.id }
        assertEquals(6, fixtureIds.size)
        val cache = File(target.noBackupFilesDir, "gallery-inventory.bin")
        val prefs = target.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
        // The host owns these synthetic fixtures and disposable app data.
        // Remove the cached inventory before a new ViewModel is constructed.
        check(!cache.exists() || cache.delete())
        val pendingCache = File(target.noBackupFilesDir, "gallery-inventory.bin.tmp")
        check(!pendingCache.exists() || pendingCache.delete())
        check(prefs.edit().remove("photos").remove("photos.zoom.v1").commit())
        check(File(target.noBackupFilesDir, "atlas-perf-a1-enabled").isFile)
        File(target.noBackupFilesDir, "atlas-pictures-startup-matrix").writeText("enabled")
        val entered = kotlinx.coroutines.CompletableDeferred<Long>()
        val releaseFailure = kotlinx.coroutines.CompletableDeferred<Unit>()
        val failure = IllegalStateException("Synthetic Pictures provider scan failure: quiet-failure")
        PicturesScanTestSeam.hook = { ticket ->
            if (entered.complete(ticket)) {
                releaseFailure.await()
                android.util.Log.e("ATLAS_PICTURES_FAILURE", "injected provider boundary ticket=$ticket", failure)
                throw failure
            }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: GalleryViewModel
                lateinit var probe: PerfA1FrameProbe
                scenario.onActivity { activity ->
                    vm = androidx.lifecycle.ViewModelProvider(activity)[GalleryViewModel::class.java]
                    probe = requireNotNull(activity.perfA1Probe)
                }
                compose.waitUntil(60_000L) { entered.isCompleted }
                val failedTicket = kotlinx.coroutines.runBlocking { entered.await() }
                compose.waitUntil(60_000L) {
                    compose.onAllNodes(hasTestTag("atlas-first-scan")).fetchSemanticsNodes().isNotEmpty()
                }
                assertTrue(!vm.publishedInventory.value.showable(grant))
                compose.onNodeWithTag("atlas-timeline-grid").assertDoesNotExist()
                capture("loading")
                releaseFailure.complete(Unit)
                compose.waitUntil(60_000L) {
                    vm.failedInventoryEpoch.value == failedTicket &&
                        compose.onAllNodes(hasText("Retry")).fetchSemanticsNodes().isNotEmpty()
                }
                android.util.Log.i("ATLAS_PICTURES_FAILURE", "failed_ticket=$failedTicket")
                compose.onNode(hasText("Couldn't load your photos.")).assertExists()
                compose.onNodeWithTag("atlas-ratio-gallery").assertDoesNotExist()
                capture("error")
                compose.onNode(hasText("Retry")).performClick()
                compose.waitUntil(60_000L) {
                    vm.publishedInventory.value.epoch > failedTicket &&
                        vm.publishedInventory.value.showable(grant) &&
                        !vm.publishedInventory.value.fromCache &&
                        fixtureIds.all { id -> vm.publishedInventory.value.items.any { it.id == id } }
                }
                compose.waitUntil(60_000L) {
                    var drawn = false
                    scenario.onActivity { drawn = probe.matrixPhotoDrawObserved }
                    drawn && compose.onAllNodes(hasTestTag("atlas-ratio-gallery")).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNode(hasText("Retry")).assertDoesNotExist()
                compose.onNodeWithTag("atlas-timeline-grid").assertDoesNotExist()
                assertEquals("MEDIUM", prefs.getString("photos.zoom.v1", null))
                android.util.Log.i("ATLAS_PICTURES_FAILURE",
                    "retry_published_ticket=${vm.publishedInventory.value.epoch} failed_ticket=$failedTicket")
                capture("retry")
            }
        } finally {
            PicturesScanTestSeam.hook = null
            releaseFailure.complete(Unit)
        }
    }

    @Test fun emptyPictures() {
        phase("quiet-empty")
        val grant = readGalleryMediaGrant(target)
        assertTrue("Empty evidence requires real image and video grants", grant.images && grant.videos)
        assertTrue("Empty evidence requires an empty provider", GalleryRepository(target).load().isEmpty())
        val prefs = target.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
        assertTrue("Empty cold start must not inherit a stop",
            !prefs.contains("photos") && !prefs.contains("photos.zoom.v1"))
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(60_000L) {
                compose.onAllNodes(hasTestTag("atlas-pictures-empty")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(hasText("No photos yet")).assertExists()
            compose.onNodeWithTag("atlas-timeline-grid").assertDoesNotExist()
            compose.onNodeWithTag("atlas-photos-permission").assertDoesNotExist()
            assertEquals("MEDIUM", prefs.getString("photos.zoom.v1", null))
            capture("empty")
        }
    }
}
