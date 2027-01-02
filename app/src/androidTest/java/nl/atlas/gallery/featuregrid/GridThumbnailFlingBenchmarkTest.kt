package nl.atlas.gallery.featuregrid

import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.os.Trace
import android.provider.MediaStore
import android.util.Log
import android.view.Choreographer
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.SingletonImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import androidx.compose.ui.platform.AndroidUiDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import nl.atlas.gallery.GalleryRepository
import nl.atlas.gallery.GalleryViewModel
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.PicturesTestStopRule
import nl.atlas.gallery.SyntheticHeaderFixtures
import nl.atlas.gallery.featuremedia.MicroThumbnailStore
import nl.atlas.gallery.featureperf.FrameBudgetJourneys
import nl.atlas.gallery.featureperf.FrameStats
import nl.atlas.gallery.testkit.withAnimatorScale
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.clearSystemAnrDialogs
import nl.atlas.gallery.visibleSystemAnrRoot
import nl.atlas.gallery.featuremedia.MicroThumbnailWarmer
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.SharpThumbnailStore
import nl.atlas.gallery.featuremedia.SharpThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.TileImageProbe
import nl.atlas.gallery.featuremedia.TileLayer
import nl.atlas.gallery.featuremedia.freeBytesAt
import nl.atlas.gallery.featuremedia.makeSharpCopy
import nl.atlas.gallery.featuremedia.sharpThumbnailDiskKey
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * #555 opt-in macro benchmark: grey tiles while flinging and scrubbing.
 *
 * Off by default (one short emulator test per PR, #509). Runs only with
 * `-e atlas_thumbnail_fling_opt_in true` on an emulator, on the Galaxy S24+
 * screen (1080x2340 px, 450 dpi, [S24DisplayRule]). Inserts N synthetic
 * 1280x960 JPEGs (default 8,000, as many as have room for a sharp copy on an
 * emulator; 20,000 before #1229) into a throwaway MediaStore folder, or with
 * `-e atlas_thumbnail_fling_photo 12mp` 1,200 of 4000x3000 and some 1.6 MB,
 * which cost the original path what a phone's photo costs it (#1229). It shows
 * the real Photos timeline in a plain activity (real frame clock, not the
 * Compose test clock), and measures in the same run:
 *
 * - `before`: the old path ([ThumbnailPipeline.enabled] = false: full decode
 *   of the original per tile, no micro tier, no prefetch);
 * - `after_cold`: the #555 pipeline with an empty micro-thumbnail store
 *   (first scroll after install, before the background warmer ran);
 * - `after_warm`: the #555 pipeline after [MicroThumbnailWarmer] populated the
 *   cleared store (up to its budget), with positive decoded sample coverage
 *   verified before timing and memory cache cleared. Sharp copies are off in
 *   these three arms;
 * - `sharp_cold` (#1229): as `after_warm`, with sharp copies on and none there
 *   yet, so they are made while the grid is used;
 * - `sharp_warm`: as `after_warm`, with a sharp copy of every photo.
 *
 * `before`, `after_warm` and `sharp_warm` repeat `atlas_thumbnail_fling_reps`
 * times (default 3), the last two at four and at three columns, in turned
 * order, so run-to-run noise is visible. `thumbnail_fling_bar` puts all rounds
 * together: with the copies there the slowest twentieth of the gestures must be
 * sharp in at most half the time, with no more late frames.
 * One mid-fling screenshot per arm (8k px/s phase, full 1080x2340, JPEG) goes
 * to logcat tag ATLAS_SHOT as base64 lines (synthetic pixels only).
 *
 * Phases per arm: a constant-speed fling-like scroll at two speeds (a real
 * fling ends instantly on CI because the emulator has animations off) and
 * a real-time touch drag of the fast-scroll handle (scrub). For every frame
 * it records the frame interval and whether any visible photo tile showed
 * no pixels (probe in MediaPreview: Coil painter null). One JSON line per arm
 * goes to logcat tag ATLAS_SCALE. Only counts and timings; no pixels or URIs.
 */
@RunWith(AndroidJUnit4::class)
class GridThumbnailFlingBenchmarkTest {
    @get:Rule val display = org.junit.rules.TestRule { base, description ->
        if (description.methodName != "populatedStoreDuringDayRowFlings") {
            S24DisplayRule().apply(base, description)
        } else object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                assumeTrue("Synthetic MediaStore fixtures are emulator-only",
                    (Build.HARDWARE.contains("ranchu", true) || Build.HARDWARE.contains("goldfish", true)) &&
                        (Build.FINGERPRINT.contains("generic", true) || Build.PRODUCT.contains("sdk", true)))
                org.junit.rules.RuleChain.outerRule(S24DisplayRule()).around(PicturesTestStopRule("MEDIUM"))
                    .around(SyntheticHeaderFixtures(sizes = List(160) { 96 to 72 },
                        folderOf = { "ATLAS-Fling-Startup" }))
                    .apply(base, description).evaluate()
            }
        }
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val args = InstrumentationRegistry.getArguments()

    // Real clock and the same six touches as the phone. Start both jobs on the
    // first actual scroll so a fast emulator cannot finish them during setup.
    @Test fun populatedStoreDuringDayRowFlings() = withAnimatorScale("1") {
        val root = java.io.File(context.cacheDir, "fling-sizing-${System.nanoTime()}")
        try {
            val seed = MicroThumbnailStore(root, Long.MAX_VALUE)
            val jpeg = ByteArrayOutputStream().use { out ->
                val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out))
                bitmap.recycle()
                out.toByteArray()
            }
            repeat(4096) { check(seed.write("fixture-$it", jpeg)) }
            val cold = MicroThumbnailStore(root, Long.MAX_VALUE)
            check(cold.bytesUsed == -1L)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var activity: MainActivity
                lateinit var vm: GalleryViewModel
                scenario.onActivity {
                    activity = it
                    vm = ViewModelProvider(it)[GalleryViewModel::class.java]
                }
                val journeys = FrameBudgetJourneys { activity }
                runBlocking {
                    withContext(Dispatchers.Main) {
                        withTimeout(90_000L) {
                            while (!activity.hasWindowFocus() || vm.publishedInventory.value.items.count {
                                it.relativePath == "Pictures/ATLAS-Fling-Startup/"
                            } < 160) delay(50)
                        }
                        checkNotNull(journeys.awaitNode("atlas-ratio-gallery", 30_000L))
                    }
                    val sizing = async(Dispatchers.IO) {
                        withTimeout(60_000L) {
                            while (!ThumbnailPipeline.gridScrolling) delay(5)
                            withContext(Dispatchers.Main) { vm.refresh() }
                            check(cold.prepareCatalog(4096) { MicroThumbnails.active })
                        }
                    }
                    val ids = listOf(FrameBudgetJourneys.GRID_FLING, FrameBudgetJourneys.GRID_PINCH)
                    val run = journeys.run(ids, vm.publishedInventory.value.items.size, { false }) {}
                    sizing.await()
                    check(cold.bytesUsed == 4096L * jpeg.size)
                    for (id in ids) {
                        val outcome = run.outcomes.getValue(id)
                        val stats = checkNotNull(outcome.stats) { outcome.toString() }
                        Log.i(TAG, "populated_store $id ${FrameStats.line(stats)} ${outcome.note}")
                    }
                    val note = run.outcomes.getValue(ids.first()).note.orEmpty()
                    val first = note.substringBefore("settled repeat")
                    assertTrue(note, "library refresh:" in first && "thumbnail store sizing:" in first)
                    assertTrue(note, "small thumbnails:" in first)
                    assertTrue(note, "settled repeat: " in note)
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun flingAndScrubPlaceholderFramesBeforeAndAfter() {
        assumeTrue("Explicit atlas_thumbnail_fling_opt_in=true required",
            args.getString("atlas_thumbnail_fling_opt_in") == "true")
        assumeTrue("Synthetic MediaStore fixtures are emulator-only",
            (Build.HARDWARE.contains("ranchu", true) || Build.HARDWARE.contains("goldfish", true)) &&
                (Build.FINGERPRINT.contains("generic", true) || Build.PRODUCT.contains("sdk", true)))
        val large = args.getString("atlas_thumbnail_fling_photo") == "12mp"
        val count = args.getString("atlas_thumbnail_fling_count")?.toIntOrNull() ?: if (large) 1_200 else 8_000
        val reps = args.getString("atlas_thumbnail_fling_reps")?.toIntOrNull()?.coerceIn(1, 5) ?: 3
        listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        val folder = "Pictures/ATLAS-Fling-Bench-${System.nanoTime()}/"
        val inserted = java.util.Collections.synchronizedList(ArrayList<android.net.Uri>(count))
        try {
            val insertMs = measure { insertFixtures(folder, count, inserted, large) }
            Log.i(TAG, JSONObject().put("bench", "thumbnail_fling_setup")
                .put("photos", inserted.size).put("photo", if (large) "4000x3000" else "1280x960")
                .put("insert_ms", insertMs).toString())
            val items = loadFixtures(folder)
            assertTrue("expected $count fixtures, got ${items.size}", items.size == count)
            MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
            val store = checkNotNull(MicroThumbnails.store) { "micro-thumbnail store not installed" }
            store.clear()
            SharpThumbnails.enabled = false
            val sharp = checkNotNull(SharpThumbnails.store) { "store of sharp copies not installed" }
            sharp.files.clear()
            Log.i(TAG, runArm("before", 1, items).toString())
            Log.i(TAG, runArm("after_cold", 1, items).toString())
            // Steady state: the background warmer fills the store newest-first.
            store.clear()
            ThumbnailPipeline.enabled = true
            check(store.scan() == 0L) { "warm benchmark must start with an empty store" }

            // Negative control: the historical trailing lambda bound to gate,
            // not yieldWhile. Prove that a stopped warmer cannot admit a warm arm.
            val noOp = runBlocking {
                MicroThumbnailWarmer.warm(context.contentResolver, items,
                    yieldWhile = { false }, gate = { false })
            }
            val emptyBytes = store.scan()
            val emptyReads = quietMicroReads(store, items).getInt("reads")
            check(noOp.checked == 0 && noOp.generated == 0 && emptyBytes == 0L && emptyReads == 0) {
                "disabled warmer unexpectedly populated the cleared store"
            }
            assertWarmCoverageRejected(noOp, emptyBytes, emptyReads)
            // Independently exercise each witness: a positive counter alone,
            // or readable bytes with no actual warm work, must not suffice.
            val claimedWork = MicroThumbnailWarmer.Report(1, 1, 0, 0L)
            assertWarmCoverageRejected(claimedWork, 1L, 0)
            assertWarmCoverageRejected(claimedWork, 0L, 1)
            assertWarmCoverageRejected(claimedWork.copy(checked = 0), 1L, 1)
            assertWarmCoverageRejected(claimedWork.copy(generated = 0), 1L, 1)

            val warm = runBlocking {
                MicroThumbnailWarmer.warm(context.contentResolver, items,
                    yieldWhile = { false }, gate = { true })
            }
            val storeBytes = store.scan()
            val quietReads = quietMicroReads(store, items)
            requireWarmCoverage(warm, storeBytes, quietReads.getInt("reads"))
            Log.i(TAG, JSONObject().put("bench", "thumbnail_fling_warm").put("photos", items.size)
                .put("warmer", warm.json()).put("store_bytes", storeBytes)
                .put("quiet_read_decode", quietReads)
                .put("invalid_warm_rejected", true).toString())

            SharpThumbnails.enabled = true
            check(SharpThumbnails.active && sharp.files.scan() == 0L && sharp.takes()) {
                "no room for sharp copies: ${freeBytesAt(context.noBackupFilesDir)} bytes free"
            }
            SharpThumbnails.making = true
            val cold = runArm("sharp_cold", 1, items)
            SharpThumbnails.making = false
            Log.i(TAG, cold.toString())
            Log.i(TAG, fillSharpCopies(sharp, items).toString())
            val rounds = ArrayList<JSONObject>()
            for (rep in 1..reps) {
                if (rep > 1) {
                    SharpThumbnails.enabled = false
                    Log.i(TAG, runArm("before", rep, items).toString())
                }
                for (density in listOf(GridDensity.MEDIUM, GridDensity.LARGE)) {
                    val arms = listOf("after_warm", "sharp_warm")
                    for (arm in if (rep % 2 == 1) arms else arms.reversed()) {
                        SharpThumbnails.enabled = arm == "sharp_warm"
                        val round = runArm(arm, rep, items, density)
                        rounds += round
                        Log.i(TAG, round.toString())
                    }
                }
            }
            Log.i(TAG, bar(rounds).toString())
        } catch (t: Throwable) {
            // Keep the real cause visible even if cleanup fails afterwards.
            Log.e(TAG, "thumbnail_fling failed", t)
            throw t
        } finally {
            ThumbnailPipeline.enabled = true
            ThumbnailPipeline.probe = null
            SharpThumbnails.enabled = true
            SharpThumbnails.making = ThumbnailPipeline.autoWarm
            SharpThumbnails.store?.files?.clear()
            MicroThumbnails.store?.clear()
            deleteFixtures(inserted)
        }
    }

    /**
     * A sharp copy for every photo. The fixtures are 16 pictures used over and over, so 16 copies are
     * made by the app's own code, timed, and kept under the name of each photo.
     */
    private fun fillSharpCopies(sharp: SharpThumbnailStore, items: List<MediaRecord>): JSONObject {
        val made = HashMap<Int, ByteArray>()
        val times = ArrayList<Long>()
        val fillMs = measure {
            for (media in items) {
                val variant = media.name.substringAfterLast('_').substringBefore('.').toInt() % 16
                val bytes = made.getOrPut(variant) {
                    val started = System.nanoTime()
                    checkNotNull(makeSharpCopy(context.contentResolver, android.net.Uri.parse(media.uri))) { "no copy of ${media.name}" }
                        .also { times += System.nanoTime() - started }
                }
                check(sharp.write(checkNotNull(sharpThumbnailDiskKey(media)), bytes, sharp.files.epoch)) {
                    "no room for the copy of ${media.name}: ${sharp.files.bytesUsed} of ${sharp.budgetBytes} bytes used, " +
                        "${freeBytesAt(context.noBackupFilesDir)} free"
                }
            }
        }
        check(items.all { sharp.files.contains(checkNotNull(sharpThumbnailDiskKey(it))) })
        return JSONObject().put("bench", "sharp_copies").put("photos", items.size).put("made", times.size)
            .put("make_p50_ms", Math.round(times.sorted()[times.size / 2] / 1e5) / 10.0)
            .put("make_max_ms", Math.round(times.max() / 1e5) / 10.0)
            .put("bytes_each", made.values.sumOf { it.size } / made.size).put("fill_ms", fillMs)
            .put("store_bytes", sharp.files.bytesUsed).put("budget_bytes", sharp.budgetBytes)
    }

    /** All rounds of `after_warm` and `sharp_warm` together, per number of columns. */
    private fun bar(rounds: List<JSONObject>): JSONObject {
        fun slowest(of: List<JSONObject>): Double {
            val ms = of.flatMap { round ->
                val sharp = round.getJSONObject("time_to_sharp")
                val settled = sharp.getJSONArray("settled_ms")
                // A gesture that was not sharp in time counts as the time it was given.
                List(settled.length()) { settled.getDouble(it) } + List(sharp.getInt("incomplete")) { SETTLE_TIMEOUT_MS.toDouble() }
            }.sorted()
            return ms[((ms.size * 95 + 99) / 100 - 1).coerceIn(0, ms.lastIndex)]
        }
        fun latePct(of: List<JSONObject>): Double {
            val phases = of.flatMap { round -> PHASES.map(round::getJSONObject) }
            return Math.round(phases.sumOf { it.getInt("frames_over_33ms") } * 1000.0 / phases.sumOf { it.getInt("frames") }) / 10.0
        }
        val result = JSONObject().put("bench", "thumbnail_fling_bar")
        for ((columns, of) in rounds.groupBy { it.getInt("columns") }) {
            val without = of.filter { it.getString("arm") == "after_warm" }
            val with = of.filter { it.getString("arm") == "sharp_warm" }
            result.put("columns_$columns", JSONObject()
                .put("micro_only_p95_ms", slowest(without)).put("sharp_p95_ms", slowest(with))
                .put("micro_only_late_pct", latePct(without)).put("sharp_late_pct", latePct(with))
                .put("met", slowest(with) <= slowest(without) / 2 && latePct(with) <= latePct(without)))
        }
        return result
    }

    /**
     * The provider may still bump its generation while it settles the bulk
     * insert, which makes a scan refuse a torn snapshot; retry a few times.
     */
    private fun loadFixtures(folder: String): List<MediaRecord> {
        var last: Throwable? = null
        repeat(5) {
            try {
                return GalleryRepository(context).load()
                    .filter { it.relativePath == folder }
                    .sortedByDescending { it.takenAtMillis }
            } catch (t: Exception) {
                last = t
                SystemClock.sleep(3_000)
            }
        }
        throw checkNotNull(last)
    }

    /** Row-id batches: one 20k-row delete overflows MediaProvider's CursorWindow. */
    private fun deleteFixtures(uris: List<android.net.Uri>) {
        val ids = synchronized(uris) { uris.mapNotNull { it.lastPathSegment?.toLongOrNull() } }
        ids.chunked(400).forEach { chunk ->
            runCatching {
                context.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns._ID} IN (${chunk.joinToString(",")})", null)
            }.onFailure { Log.w(TAG, "fixture cleanup batch failed: ${it.javaClass.simpleName}") }
        }
    }

    private fun runArm(
        arm: String, rep: Int, items: List<MediaRecord>, density: GridDensity = GridDensity.MEDIUM
    ): JSONObject {
        ThumbnailPipeline.enabled = arm != "before"
        ThumbnailPipeline.stats.reset()
        val copies = SharpThumbnails.stats.snapshot()
        val probe = TileImageProbe()
        ThumbnailPipeline.probe = probe
        SingletonImageLoader.get(context).memoryCache?.clear()
        MicroThumbnails.memory.clear()
        MicroThumbnails.tiny.clear()
        val epoch = 1L
        lateinit var gridState: LazyGridState
        var metrics: android.util.DisplayMetrics? = null
        var displayed: TimelineDisplayedSlots? = null
        val ready = CountDownLatch(1)
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        // AndroidUiDispatcher.Main carries the Choreographer frame clock that
        // withFrameNanos needs; plain Dispatchers.Main does not.
        val scope = CoroutineScope(AndroidUiDispatcher.Main + SupervisorJob())
        try {
            scenario.onActivity { activity ->
                metrics = activity.resources.displayMetrics
                activity.setContent {
                    gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
                    MaterialTheme {
                        CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch) {
                            AtlasTimelineGallery(
                                items = items, sort = TimelineSort.NEWEST, gridState = gridState,
                                onOpen = {}, modifier = Modifier.fillMaxSize(),
                                viewKey = "fling-bench-$arm-$density", catalogueEpoch = epoch, entryDensity = density,
                                onDisplayedSlots = { if (it != null) { displayed = it; ready.countDown() } },
                                fastScrollAlwaysShown = true
                            )
                        }
                    }
                }
            }
            assertTrue("timeline never planned", ready.await(60, TimeUnit.SECONDS))
            SystemClock.sleep(2_000) // first screen settles; not measured
            val screen = checkNotNull(metrics)
            val result = JSONObject().put("bench", "thumbnail_fling").put("arm", arm)
                .put("rep", rep).put("photos", items.size).put("columns", density.columns)
                .put("screen", "${screen.widthPixels}x${screen.heightPixels}@${screen.densityDpi}")
            var anrCleared = 0
            fun phase(name: String, body: () -> Unit) {
                // #610: a slow emulator can show "Quickstep isn't responding" over
                // the app, which swallows the injected drag; press Wait first.
                anrCleared += clearSystemAnrDialogs()
                val stats = recordFrames(gridState, { displayed }, items, probe, body = body)
                result.put(name, stats)
            }
            // Ordinary scroll (3k px/s), a quick flick (8k) and a hard fling back up (30k).
            phase("scroll_3k") { scrollAtSpeed(scope, gridState, 3_000f, 5_000) }
            phase("fling_8k") {
                val shot = Thread {
                    SystemClock.sleep(1_500)
                    screenshot("$arm-${density.columns}-$rep")
                }
                shot.start()
                scrollAtSpeed(scope, gridState, 8_000f, 4_000)
                shot.join()
            }
            phase("fling_30k") { scrollAtSpeed(scope, gridState, -30_000f, 2_000) }
            phase("scrub") { dragScrubHandle(gridState, screen) }
            // Repeated gesture-end-to-sharp samples: a 1.5 s flick at 8k px/s,
            // alternating direction, each timed until every visible tile shows
            // a successful sharp request (or SETTLE_TIMEOUT_MS: incomplete).
            val settleReps = args.getString("atlas_thumbnail_fling_settle_reps")?.toIntOrNull()?.coerceIn(1, 40) ?: 10
            val settleNs = ArrayList<Long>()
            var incomplete = 0
            for (i in 0 until settleReps) {
                anrCleared += clearSystemAnrDialogs()
                val run = recordFrames(gridState, { displayed }, items, probe, settleNs) {
                    scrollAtSpeed(scope, gridState, if (i % 2 == 0) 8_000f else -8_000f, 1_500)
                }
                if (!run.getBoolean("sharp_settled")) incomplete++
            }
            val sortedNs = settleNs.sorted()
            fun settlePct(p: Int): Any = if (sortedNs.isEmpty()) JSONObject.NULL
                else Math.round(sortedNs[((sortedNs.size * p + 99) / 100 - 1).coerceIn(0, sortedNs.lastIndex)] / 1e5) / 10.0
            result.put("time_to_sharp", JSONObject().put("requested", settleReps)
                .put("settled", sortedNs.size).put("incomplete", incomplete)
                .put("timeout_ms", SETTLE_TIMEOUT_MS)
                .put("settled_ms", org.json.JSONArray(settleNs.map { Math.round(it / 1e5) / 10.0 }))
                .put("p50_ms", settlePct(50)).put("p95_ms", settlePct(95))
                .put("max_ms", if (sortedNs.isEmpty()) JSONObject.NULL else Math.round(sortedNs.last() / 1e5) / 10.0))
            result.put("micro", ThumbnailPipeline.stats.json())
            result.put("sharp", SharpThumbnails.stats.describeSince(copies))
            val read = SharpThumbnails.stats.read.get() - copies[0]
            check(if (arm.startsWith("sharp")) read > 0L || arm == "sharp_cold" else read == 0L) {
                "$arm: $read pictures from a sharp copy"
            }
            result.put("system_anr_dialogs_cleared", anrCleared)
            return result
        } finally {
            scope.cancel()
            scenario.close()
        }
    }

    /** Constant-speed scroll on the real frame clock; blocks until done. */
    private fun scrollAtSpeed(scope: CoroutineScope, state: LazyGridState, pxPerSecond: Float, millis: Long) {
        val done = CountDownLatch(1)
        instrumentation.runOnMainSync {
            scope.launch {
                try {
                    state.scroll {
                        var last = withFrameNanos { it }
                        val end = last + millis * 1_000_000L
                        while (last < end) {
                            val now = withFrameNanos { it }
                            scrollBy(pxPerSecond * (now - last) / 1e9f)
                            last = now
                        }
                    }
                } finally { done.countDown() }
            }
        }
        assertTrue(done.await(millis + 30_000, TimeUnit.MILLISECONDS))
    }

    /**
     * Real-time finger drag of the fast-scroll handle, top to bottom over 4 s,
     * a 0.5 s hold, then release (injected touch events, like a user).
     */
    private fun dragScrubHandle(state: LazyGridState, metrics: android.util.DisplayMetrics) {
        // The handle's touch track spans the full height at the right edge of
        // the full-screen gallery.
        val x = metrics.widthPixels - 10 * metrics.density
        val heightPx = metrics.heightPixels
        val top = heightPx * 0.12f
        val bottom = heightPx * 0.88f
        val downAt = SystemClock.uptimeMillis()
        val startIndex = state.firstVisibleItemIndex
        inject(MotionEvent.ACTION_DOWN, downAt, downAt, x, top)
        val steps = 240 // 4 s at ~60 Hz
        for (i in 1..steps) {
            SystemClock.sleep(16)
            inject(MotionEvent.ACTION_MOVE, downAt, SystemClock.uptimeMillis(), x,
                top + (bottom - top) * i / steps)
        }
        repeat(30) {
            SystemClock.sleep(16)
            inject(MotionEvent.ACTION_MOVE, downAt, SystemClock.uptimeMillis(), x, bottom)
        }
        inject(MotionEvent.ACTION_UP, downAt, SystemClock.uptimeMillis(), x, bottom)
        check(state.firstVisibleItemIndex != startIndex) {
            "scrub drag did not move the grid" + if (visibleSystemAnrRoot() != null) " (system ANR dialog on screen)" else ""
        }
    }

    /** Fail closed before emitting any after_warm timing row. A disk budget may
     * legitimately limit coverage; the newest sample must still decode at least
     * one actual fixture thumbnail after positive warmer work on a cleared store.
     */
    private fun requireWarmCoverage(warm: MicroThumbnailWarmer.Report, storeBytes: Long, reads: Int) {
        check(warm.checked > 0 && warm.generated > 0 && storeBytes > 0L && reads > 0) {
            "invalid warm arm: checked=${warm.checked}, generated=${warm.generated}, " +
                "failed=${warm.failed}, store_bytes=$storeBytes, readable_sample=$reads"
        }
    }

    private fun assertWarmCoverageRejected(warm: MicroThumbnailWarmer.Report, storeBytes: Long, reads: Int) {
        val failure = runCatching { requireWarmCoverage(warm, storeBytes, reads) }.exceptionOrNull()
        check(failure is IllegalStateException && failure.message?.startsWith("invalid warm arm:") == true) {
            "invalid warm witness was not rejected by the coverage guard"
        }
    }

    /**
     * Service time of one micro thumbnail on an idle system: file read plus
     * RGB_565 decode, 500 sequential reads, no grid on screen. Separates the
     * cost of the tier itself from queueing behind a busy emulator.
     */
    private fun quietMicroReads(store: nl.atlas.gallery.featuremedia.MicroThumbnailStore,
                                items: List<MediaRecord>): JSONObject {
        val options = android.graphics.BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val sample = items.take(500)
        val times = sample.mapNotNull { media ->
            val key = nl.atlas.gallery.featuremedia.microThumbnailDiskKey(media) ?: return@mapNotNull null
            val started = System.nanoTime()
            val bytes = store.read(key) ?: return@mapNotNull null
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                ?: return@mapNotNull null
            val nanos = System.nanoTime() - started
            bitmap.recycle()
            nanos
        }.sorted()
        fun pct(p: Int) = if (times.isEmpty()) 0.0
            else Math.round(times[((times.size * p + 99) / 100 - 1).coerceIn(0, times.lastIndex)] / 1e4) / 100.0
        return JSONObject().put("sampled", sample.size).put("reads", times.size)
            .put("p50_ms", pct(50)).put("p95_ms", pct(95))
    }

    /** Full-resolution screenshot as JPEG base64 lines on logcat (synthetic fixtures only). */
    private fun screenshot(label: String) {
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val bytes = ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it)
            it.toByteArray()
        }
        val size = "${bitmap.width}x${bitmap.height}"
        bitmap.recycle()
        val text = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val lines = text.chunked(3_000)
        Log.i(SHOT, "begin $label $size ${lines.size}")
        lines.forEachIndexed { i, line -> Log.i(SHOT, "$label $i $line") }
        Log.i(SHOT, "end $label")
    }

    private fun inject(action: Int, downAt: Long, at: Long, x: Float, y: Float) {
        val event = MotionEvent.obtain(downAt, at, action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        instrumentation.uiAutomation.injectInputEvent(event, true)
        event.recycle()
    }

    /**
     * Runs [body] (blocking, off the main thread) plus 1 s of settling while a
     * Choreographer callback samples every frame: interval and whether any
     * visible photo tile had no pixels. After the original 1 s settlement window,
     * those metrics freeze and only sharp-layer sampling continues up to
     * [SETTLE_TIMEOUT_MS].
     */
    private fun recordFrames(
        state: LazyGridState,
        displayed: () -> TimelineDisplayedSlots?,
        items: List<MediaRecord>,
        probe: TileImageProbe,
        settleSamples: MutableList<Long>? = null,
        body: () -> Unit
    ): JSONObject {
        val intervals = ArrayList<Long>(2048)
        val frames = AtomicInteger()
        val placeholderFrames = AtomicInteger()
        var greyTileFrames = 0L
        // Frames after the gesture ended (1 s settle): does the screen fill in?
        var settleFrames = 0
        // Time to sharp: gesture end until every visible photo tile shows a
        // Success of its own current sharp request (micro/fallback do not count).
        val gestureEndNanos = java.util.concurrent.atomic.AtomicLong(0L)
        val sharpSettledNanos = java.util.concurrent.atomic.AtomicLong(-1L)
        val sharpDone = CountDownLatch(1)
        val baseWindowOpen = java.util.concurrent.atomic.AtomicBoolean(true)
        val sharpSamplingOpen = java.util.concurrent.atomic.AtomicBoolean(true)
        val lastLayers = IntArray(TileLayer.values().size)
        var hadPostGestureLayerSample = false
        var settlePlaceholderFrames = 0
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val stopped = CountDownLatch(1)
        var lastNanos = 0L
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                val doneAt = gestureEndNanos.get()
                val inBaseWindow = baseWindowOpen.get() &&
                    (doneAt == 0L || frameTimeNanos - doneAt <= BASE_SETTLE_WINDOW_NS)
                if (inBaseWindow) {
                    if (lastNanos != 0L) intervals.add(frameTimeNanos - lastNanos)
                    lastNanos = frameTimeNanos
                }
                val slots = displayed()?.timeline?.slots
                var grey = 0
                val layers = IntArray(TileLayer.values().size)
                if (slots != null) {
                    for (cell in state.layoutInfo.visibleItemsInfo) {
                        val media = (slots.getOrNull(cell.index) as? TimelineSlot.Media)
                            ?.let { items.getOrNull(it.mediaIndex) } ?: continue
                        if (inBaseWindow && !probe.showsImage(media.uri)) grey++
                        layers[probe.layer(media.uri).ordinal]++
                    }
                }
                if (inBaseWindow) {
                    frames.incrementAndGet()
                    if (grey > 0) placeholderFrames.incrementAndGet()
                    if (doneAt > 0L) {
                        settleFrames++
                        if (grey > 0) settlePlaceholderFrames++
                    }
                    greyTileFrames += grey
                }
                if (doneAt > 0L && sharpSamplingOpen.get() && sharpSettledNanos.get() < 0L) {
                    val elapsedNs = (frameTimeNanos - doneAt).coerceAtLeast(0L)
                    if (elapsedNs <= SETTLE_TIMEOUT_NS) {
                        val visible = layers.sum()
                        System.arraycopy(layers, 0, lastLayers, 0, layers.size)
                        hadPostGestureLayerSample = true
                        if (visible > 0 && layers[TileLayer.SHARP.ordinal] == visible) {
                            sharpSettledNanos.set(elapsedNs)
                            sharpDone.countDown()
                        }
                    } else {
                        if (!hadPostGestureLayerSample) {
                            System.arraycopy(layers, 0, lastLayers, 0, layers.size)
                            hadPostGestureLayerSample = true
                        }
                        sharpSamplingOpen.set(false)
                        sharpDone.countDown()
                    }
                }
                if (running.get()) Choreographer.getInstance().postFrameCallback(this)
                else stopped.countDown()
            }
        }
        instrumentation.runOnMainSync { Choreographer.getInstance().postFrameCallback(callback) }
        body()
        val endAt = System.nanoTime()
        gestureEndNanos.set(endAt)
        Trace.beginAsyncSection("atlas.fling.settle", endAt.toInt())
        SystemClock.sleep(1_000)
        // Freeze the existing frame/placeholder/grey-tile metrics at the end of
        // the original 1 s settlement window; keep sampling only sharp layers up
        // to the strict SETTLE_TIMEOUT_MS deadline.
        baseWindowOpen.set(false)
        val remainingMs = ((endAt + SETTLE_TIMEOUT_NS - System.nanoTime()) / 1_000_000L).coerceAtLeast(0L)
        if (remainingMs > 0L) {
            sharpDone.await(remainingMs, TimeUnit.MILLISECONDS)
        }
        sharpSamplingOpen.set(false)
        Trace.endAsyncSection("atlas.fling.settle", endAt.toInt())
        running.set(false)
        stopped.await(5, TimeUnit.SECONDS)
        val sorted = intervals.sorted()
        fun pct(p: Int): Double = if (sorted.isEmpty()) 0.0
            else sorted[((sorted.size * p + 99) / 100 - 1).coerceIn(0, sorted.lastIndex)] / 1e6
        val n = frames.get().coerceAtLeast(1)
        val rawSettled = sharpSettledNanos.get()
        val settledNanos = if (rawSettled in 0L..SETTLE_TIMEOUT_NS) rawSettled else -1L
        return JSONObject()
            .put("frames", frames.get())
            .put("placeholder_frames", placeholderFrames.get())
            .put("placeholder_share_pct", Math.round(placeholderFrames.get() * 1000.0 / n) / 10.0)
            .put("grey_tiles_per_frame", Math.round(greyTileFrames * 100.0 / n) / 100.0)
            .put("frame_p50_ms", Math.round(pct(50) * 10) / 10.0)
            .put("frame_p95_ms", Math.round(pct(95) * 10) / 10.0)
            .put("frames_over_33ms", intervals.count { it > 33_000_000L })
            .put("settle_frames", settleFrames)
            .put("settle_placeholder_frames", settlePlaceholderFrames)
            .put("sharp_settled", settledNanos >= 0L)
            .put("time_to_sharp_ms", if (settledNanos >= 0L) Math.round(settledNanos / 1e5) / 10.0 else JSONObject.NULL)
            .put("end_layers", JSONObject().also { o ->
                TileLayer.values().forEach { o.put(it.name.lowercase(), lastLayers[it.ordinal]) }
            }).also { if (settleSamples != null && settledNanos >= 0L) settleSamples.add(settledNanos) }
    }

    private fun insertFixtures(folder: String, count: Int, inserted: MutableList<android.net.Uri>, large: Boolean) {
        // 16 distinct synthetic photos, re-used across rows (decode cost is per row).
        val variants = (0 until 16).map { if (large) syntheticPhonePhoto(it) else syntheticJpeg(it) }
        val now = System.currentTimeMillis()
        val pool = Executors.newFixedThreadPool(4)
        val failures = AtomicInteger()
        try {
            val futures = (0 until count).map { i ->
                pool.submit {
                    runCatching { inserted += insertOne(folder, i, now - i * 3_600_000L, variants[i % 16]) }
                        .onFailure { failures.incrementAndGet() }
                }
            }
            futures.forEach { it.get() }
        } finally {
            pool.shutdown()
        }
        check(failures.get() == 0) { "${failures.get()} synthetic inserts failed" }
    }

    private fun insertOne(folder: String, i: Int, taken: Long, bytes: ByteArray): android.net.Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "FLING_BENCH_$i.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, folder)
            put(MediaStore.Images.Media.DATE_TAKEN, taken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
        resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            put(MediaStore.Images.Media.DATE_TAKEN, taken)
        }, null, null)
        return uri
    }

    private fun syntheticJpeg(seed: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(1280, 960, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val random = Random(seed)
        canvas.drawColor(Color.HSVToColor(floatArrayOf(seed * 22.5f, 0.5f, 0.8f)))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(60) {
            paint.color = Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
            val x = random.nextFloat() * 1280; val y = random.nextFloat() * 960
            canvas.drawCircle(x, y, 20f + random.nextFloat() * 160f, paint)
        }
        return ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it))
            bitmap.recycle()
            it.toByteArray()
        }
    }

    /** As [syntheticJpeg] at 12 MP, with a fine grain: a flat picture decodes several times faster than a photo. */
    private fun syntheticPhonePhoto(seed: Int): ByteArray {
        val random = Random(seed)
        val grain = Bitmap.createBitmap(
            IntArray(256 * 256) { Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) },
            256, 256, Bitmap.Config.ARGB_8888)
        val small = syntheticJpeg(seed).let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
        val bitmap = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawBitmap(small, null, android.graphics.Rect(0, 0, 4000, 3000), Paint(Paint.FILTER_BITMAP_FLAG))
            drawPaint(Paint().apply {
                shader = BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                alpha = 20
            })
        }
        return ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it))
            listOf(small, grain, bitmap).forEach(Bitmap::recycle)
            it.toByteArray()
        }
    }

    private inline fun measure(block: () -> Unit): Long {
        val start = SystemClock.elapsedRealtime()
        block()
        return SystemClock.elapsedRealtime() - start
    }

    private companion object {
        const val TAG = "ATLAS_SCALE"
        val PHASES = listOf("scroll_3k", "fling_8k", "fling_30k", "scrub")
        const val SHOT = "ATLAS_SHOT"
        const val BASE_SETTLE_WINDOW_NS = 1_000_000_000L
        const val SETTLE_TIMEOUT_MS = 6_000L
        const val SETTLE_TIMEOUT_NS = SETTLE_TIMEOUT_MS * 1_000_000L
    }
}
