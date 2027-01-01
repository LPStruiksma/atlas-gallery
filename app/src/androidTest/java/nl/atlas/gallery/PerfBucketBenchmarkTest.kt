package nl.atlas.gallery

import android.app.Activity
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.TileImageProbe
import nl.atlas.gallery.testkit.describeDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PERF-BUCKET (#591): current Pictures timeline versus a test-only counts-first prototype
 * on the same 250,000-row synthetic MediaStore fixture. Opt-in and emulator-only: every test
 * needs the atlasPerfBucketPhase argument, which only scripts/run_perf_bucket_emulator.sh
 * passes, so connectedAndroidTest skips them. The fixture itself is owned and cleaned up by
 * PerfA1CachedFirstFrameBenchmarkTest (250000 rows); nothing here writes the provider.
 *
 * The host force-stops the app, then starts ONE instrumentation per sample, so every sample
 * is a new process whose start is the shared origin for both arms and for the heap sampler.
 * Fixture checks run in a separate instrumentation, outside any timed sample.
 */
@RunWith(AndroidJUnit4::class)
class PerfBucketBenchmarkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val prefix = "IMG_PERFA1A_"
    private val inventoryFile = File(target.noBackupFilesDir, "gallery-inventory.bin")
    private val marker = File(target.noBackupFilesDir, "atlas-perf-a1-enabled")
    private val tag = "ATLAS_PERF_BUCKET"

    private fun phase(expected: String) {
        assumeTrue("PERF-BUCKET is host-invoked only, never part of connectedDebugAndroidTest",
            args.getString("atlasPerfBucketPhase") == expected)
        assertTrue("Only an Android emulator may run PERF-BUCKET",
            Build.HARDWARE in setOf("ranchu", "goldfish") ||
                Build.FINGERPRINT.contains("generic") || Build.FINGERPRINT.contains("emulator"))
        assertEquals("PERF-BUCKET runs the 250k fixture only", "250000",
            args.getString("atlasPerfA1FixtureCount"))
        assertTrue("Images grant is needed", readGalleryMediaGrant(target).images)
        assertTrue("Fixture ownership marker missing", marker.isFile)
    }

    private fun log(message: String) = Log.i(tag, message)

    private fun fixtureIndex(name: String): Int {
        val tail = name.removePrefix(prefix)
        val dot = tail.lastIndexOf('.')
        require(dot > 0) { "Unexpected fixture filename: $name" }
        val ext = tail.substring(dot)
        require(ext == ".jpg" || ext == ".png") { "Unexpected fixture extension: $name" }
        return tail.substring(0, dot).toInt()
    }

    // ---------------------------------------------------------------- fixture checks (untimed)

    private fun loadAll(): List<MediaRecord> {
        val deadline = SystemClock.elapsedRealtime() + 120_000L
        while (true) {
            try { return GalleryRepository(target).load() }
            catch (e: GalleryProviderSnapshotChanged) {
                if (SystemClock.elapsedRealtime() >= deadline) throw e
                // Wait for a provider notification when possible; rescan after a bounded
                // timeout if publication raced observer registration (same pattern as PERF-A1A).
                val changed = CountDownLatch(1)
                val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) { changed.countDown() }
                }
                target.contentResolver.registerContentObserver(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
                try {
                    changed.await(500L, TimeUnit.MILLISECONDS)
                } finally {
                    target.contentResolver.unregisterContentObserver(observer)
                }
            }
        }
    }

    /** Verify MediaStore's raw DATE_TAKEN column directly so SQL bucket queries see real values. */
    private fun verifyProviderRawDateTaken(rows: Int) {
        val cursor = requireNotNull(target.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.Images.Media.DATE_TAKEN),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf(PerfBucketQueries.FOLDER, PerfBucketQueries.NAME_LIKE),
            null
        )) { "MediaStore returned null cursor when verifying raw DATE_TAKEN" }
        var seen = 0
        var missingOrWrong = 0
        val examples = ArrayList<String>()
        cursor.use {
            while (it.moveToNext()) {
                seen++
                val name = it.getString(0)
                val index = fixtureIndex(name)
                val expected = perfA1ScaleTakenMillis(index, rows)
                val rawTaken = if (it.isNull(1)) null else it.getLong(1)
                if (rawTaken != expected) {
                    missingOrWrong++
                    if (examples.size < 5) examples += "$name raw_datetaken=$rawTaken expected=$expected"
                }
            }
        }
        assertEquals("Direct MediaStore query row count mismatch", rows, seen)
        assertEquals("MediaStore raw DATE_TAKEN missing or wrong on $missingOrWrong rows: $examples", 0, missingOrWrong)
    }

    /**
     * Provider dates, identities, cache contents and grants of the whole fixture, never a
     * sample: MediaStore may replace an insert-time DATE_TAKEN during publication (#1468).
     * Writes the expectation the timed samples read, so they load no catalogue themselves.
     */
    @Test fun verifyFixtureDatesIdentitiesCacheAndGrants() {
        phase("verify")
        val rows = PERF_BUCKET_FIXTURE_ROWS
        val zoneOffsetNow = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(PERF_BUCKET_NEWEST_MILLIS))
        assertEquals("Month buckets are UTC: the emulator zone must be UTC", 0, zoneOffsetNow.totalSeconds)
        val all = loadAll()
        val fixture = all.filter { it.relativePath == "Pictures/ATLAS-PerfA1A/" && it.name.startsWith(prefix) }
        assertEquals("Fixture rows granted", rows, fixture.size)
        assertEquals("No foreign media may share the library with the fixture", all.size, fixture.size)
        val byId = fixture.associateBy { it.id }
        assertEquals("Distinct provider identities", rows, byId.size)
        val uriPrefix = fixture.first().uri.substringBeforeLast('/') + "/"
        assertTrue("All fixture rows must share one volume URI prefix ($uriPrefix)",
            fixture.all { it.uri == "$uriPrefix${it.id}" })
        var wrong = 0
        val examples = ArrayList<String>()
        for (row in fixture) {
            val index = fixtureIndex(row.name)
            val expected = perfA1ScaleTakenMillis(index, rows)
            if (row.takenAtMillis != expected) {
                wrong++
                if (examples.size < 5) examples += "${row.name} id=${row.id} taken=${row.takenAtMillis} expected=$expected"
            }
        }
        assertEquals("Provider replaced DATE_TAKEN on $wrong rows: $examples", 0, wrong)
        verifyProviderRawDateTaken(rows)
        val newest = fixture.maxOf { it.takenAtMillis }
        val oldest = fixture.minOf { it.takenAtMillis }
        assertEquals(PERF_BUCKET_NEWEST_MILLIS, newest)
        assertTrue("Fixture must span more than ten years", newest - oldest > 10 * 365 * 86_400_000L)

        val snapshot = GalleryInventoryCacheFile(inventoryFile).read()
        assertNotNull("Synthetic cached catalogue missing", snapshot)
        assertEquals("Cached inventory must hold every grant-correct tile", rows,
            requireNotNull(snapshot).items.count { byId[it.id]?.uri == it.uri })

        val months = java.util.TreeMap<String, Int>(compareByDescending<String> { it })
        for (row in fixture) {
            val key = YearMonth.from(Instant.ofEpochMilli(row.takenAtMillis).atZone(ZoneOffset.UTC)).toString()
            months[key] = (months[key] ?: 0) + 1
        }
        assertTrue("More than ten years of months", months.size > 120)
        assertEquals(rows, months.values.sum())

        val targetMillis = PERF_BUCKET_NEWEST_MILLIS - TEN_YEARS_BACK_DAYS * DAY_MS
        val sorted = fixture.sortedWith(compareByDescending<MediaRecord> { it.takenAtMillis }.thenByDescending { it.id })
        val position = sorted.indexOfFirst { it.takenAtMillis <= targetMillis }
        assertTrue("Destination inside the fixture", position > 0)
        val destIds = fixture.filter { kotlin.math.abs(it.takenAtMillis - targetMillis) <= 45 * DAY_MS }
            .mapTo(HashSet()) { it.id }
        assertTrue(destIds.size > 1_000)
        BucketExpectation(rows, uriPrefix, months, position / (rows - 1).toFloat(),
            YearMonth.from(Instant.ofEpochMilli(targetMillis).atZone(ZoneOffset.UTC)).toString(),
            targetMillis, destIds).write(BucketExpectation.file(target))
        log("event=fixture_verified rows=$rows distinct_ids=${byId.size} wrong_dates=0 raw_datetaken_ok=1 " +
            "oldest_days_back=${(newest - oldest) / DAY_MS} months=${months.size} cache_items=$rows grant_images=1 " +
            "dest_month=${BucketExpectation.read(target).destMonth} dest_position=$position " +
            "dest_ids=${destIds.size} version_generation=${PerfBucketQueries.versionAndGeneration(target)}")
    }

    // ---------------------------------------------------------------- the two timed arms

    /** Today's Pictures timeline, started cold inside this fresh process. */
    @Test fun currentTimelineColdAndScrub() {
        phase("current")
        val expect = BucketExpectation.read(target)
        val heap = PerfBucketHeapSampler().also { it.start() }
        val pid = Process.myPid()
        val tileProbe = TileImageProbe()
        ThumbnailPipeline.probe = tileProbe
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var activity: Activity
                scenario.onActivity { activity = it }
                val witness = onMain { PerfBucketFrameWitness(activity.window).also { it.start() } }
                try {
                    // Fresh publication is the app's own startup trace + event=refreshed; the host
                    // reads event=startup phase=refresh elapsed_ns directly, and the cached
                    // completed frame comes from the production probe (ATLAS_PERF_A1).
                    poll("fresh publication", 300_000L, 250L) {
                        val logText = perfA1Log()
                        if (logText.contains("event=refreshed pid=$pid grant=1") &&
                            logText.contains("event=startup phase=refresh pid=$pid")) Unit else null
                    }
                    scrub(
                        arm = "current",
                        activity = activity,
                        witness = witness,
                        expect = expect,
                        pid = pid,
                        isDecoded = { id -> tileProbe.showsImage(expect.uriFor(id)) },
                        requireDrawWithContentIds = false,
                        extraFailureFields = { "" }
                    )
                    report("current", witness, pid)
                } finally {
                    onMain { witness.stop() }
                }
            }
        } finally {
            ThumbnailPipeline.probe = null
            heap.finish("current", pid)
        }
    }

    /** The counts-first prototype, started cold inside this fresh process. */
    @Test fun prototypeColdAndScrub() {
        phase("prototype")
        val expect = BucketExpectation.read(target)
        val countsMode = args.getString("atlasPerfBucketCounts") ?: "grouped"
        assertTrue("Unknown counts mode $countsMode", countsMode in setOf("grouped", "projection_scan"))
        val heap = PerfBucketHeapSampler().also { it.start() }
        val pid = Process.myPid()
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                lateinit var activity: ComponentActivity
                scenario.onActivity { activity = it }
                val witness = onMain { PerfBucketFrameWitness(activity.window).also { it.start() } }
                try {
                    fun sinceStartMs() =
                        (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()).toDouble()

                    val before = PerfBucketQueries.versionAndGeneration(target)
                    val counts = if (countsMode == "grouped") PerfBucketQueries.groupedMonthCounts(target.contentResolver)
                        else PerfBucketQueries.projectionScanMonthCounts(target.contentResolver)
                    val countsReadyMs = sinceStartMs()
                    if (counts is BucketCounts.Unsupported) {
                        recordUnsupportedCounts(pid, countsMode, counts.summary, counts.fullTrace)
                        return
                    }
                    counts as BucketCounts.Counts
                    val actualMap = counts.months.associate { it.key to it.count }
                    val total = counts.months.sumOf { it.count }
                    val distributionMatches = total == expect.total &&
                        counts.months.size == actualMap.size &&
                        actualMap == expect.months
                    if (!distributionMatches) {
                        val expectedMap = expect.months
                        val missing = (expectedMap.keys - actualMap.keys).take(10)
                        val extra = (actualMap.keys - expectedMap.keys).take(10)
                        val diffCounts = expectedMap.keys.intersect(actualMap.keys)
                            .filter { expectedMap[it] != actualMap[it] }
                            .take(10)
                            .map { "$it:got=${actualMap[it]}/want=${expectedMap[it]}" }
                        val sampleReturned = counts.months.take(20).joinToString(", ") { "${it.key}:${it.count}" }
                        val summary = "provider $countsMode counts mismatch: returned_rows=${counts.months.size} " +
                            "returned_total=$total expected_months=${expectedMap.size} expected_total=${expect.total}"
                        val fullDetail = buildString {
                            append(summary).append('\n')
                            append("distinct_months=").append(actualMap.size).append('\n')
                            append("returned_sample=[").append(sampleReturned).append("]\n")
                            append("missing_months=").append(missing).append('\n')
                            append("extra_months=").append(extra).append('\n')
                            append("count_mismatches=").append(diffCounts)
                        }
                        if (countsMode == "grouped") {
                            // A provider that ignores GROUP BY while honoring COUNT(*) returns one
                            // aggregate row (or wrong groups). Classify this as unsupported_counts
                            // with full raw evidence so the runner can record it and measure the
                            // labelled projection_scan alternative.
                            recordUnsupportedCounts(pid, countsMode, summary, fullDetail)
                            return
                        } else {
                            logFullDiagnosticLines(tag, "counts_diagnostic",
                                "arm=prototype pid=$pid mode=$countsMode", fullDetail)
                            assertEquals(fullDetail, expectedMap, actualMap)
                        }
                    }

                    log("event=counts arm=prototype pid=$pid mode=${counts.mode} status=ok months=${counts.months.size} " +
                        "total=$total ms=${fmt(countsReadyMs)} query_ms=${fmt(counts.queryMs)}")
                    // Skeleton publication = counts validated under the same coherent-snapshot rule
                    // (MediaStore version and generation unchanged around the counts) and laid out
                    // with zero full-catalogue rows loaded. Reported separately from current's full
                    // catalogue refresh.
                    val after = PerfBucketQueries.versionAndGeneration(target)
                    val coherent = before == after
                    val timeline = BucketTimeline(counts.months)
                    val model = BucketWindows(target, timeline)
                    onMain { activity.setContent { BucketTimelineScreen(model, witness) } }
                    val publishedMs = sinceStartMs()
                    log("event=skeleton_publication arm=prototype pid=$pid ms=${fmt(publishedMs)} " +
                        "coherent=${if (coherent) 1 else 0} version_generation=$after rows_loaded=0 " +
                        "flat_items=${timeline.flatCount}")
                    assertTrue("MediaStore version/generation moved during the counts query", coherent)

                    val first = witness.awaitFirstPhotoCompletion(60_000L)
                    if (first == null) {
                        log("event=first_uncached_photo_frame arm=prototype pid=$pid outcome=unmeasured " +
                            "window_queries=${model.windowQueries} thumb_failures=${model.decodeFailures.size} " +
                            "window_failures=${model.windowFailures.size} ${witness.summary()}")
                    } else {
                        log("event=first_uncached_photo_frame arm=prototype pid=$pid ms=${fmt(first.elapsedNs / 1e6)} " +
                            "completed_by=${first.by} window_queries=${model.windowQueries} " +
                            "thumb_failures=${model.decodeFailures.size} window_failures=${model.windowFailures.size} " +
                            witness.summary())
                    }
                    scrub(
                        arm = "prototype",
                        activity = activity,
                        witness = witness,
                        expect = expect,
                        pid = pid,
                        isDecoded = { id -> model.thumbs.containsKey(id) && witness.hasDrawnDecoded(id) },
                        requireDrawWithContentIds = true,
                        extraFailureFields = {
                            " thumb_down=${witness.thumbDown} thumb_failures=${model.decodeFailures.size} window_failures=${model.windowFailures.size}"
                        }
                    )
                    report("prototype", witness, pid)
                } finally {
                    onMain { witness.stop() }
                }
            }
        } finally {
            heap.finish("prototype", pid)
        }
    }

    private fun recordUnsupportedCounts(pid: Int, countsMode: String, summary: String, fullTrace: String) {
        logFullDiagnosticLines(tag, "counts_diagnostic", "arm=prototype pid=$pid mode=$countsMode", fullTrace)
        val oneLine = summary.replace('\n', ' ').replace('"', '\'')
        log("event=counts arm=prototype pid=$pid mode=$countsMode status=unsupported diagnostic=\"$oneLine\"")
        log("event=outcome arm=prototype pid=$pid outcome=unsupported_counts mode=$countsMode")
    }

    // ---------------------------------------------------------------- measurement helpers

    private fun fmt(v: Double) = String.format(Locale.US, "%.3f", v)

    private fun report(arm: String, witness: PerfBucketFrameWitness, pid: Int) =
        log("event=witness arm=$arm pid=$pid ${witness.summary()}")

    private fun <T> onMain(block: () -> T): T {
        val out = AtomicReference<Result<T>>()
        instrumentation.runOnMainSync { out.set(runCatching(block)) }
        return out.get().getOrThrow()
    }

    /** Real-clock poll; the kit's awaitThat needs a Compose test rule (which pins Compose to the test clock, #2158). */
    private fun <T : Any> pollOrNull(timeoutMs: Long, stepMs: Long, read: () -> T?): T? {
        val until = SystemClock.uptimeMillis() + timeoutMs
        val tick = CountDownLatch(1)
        while (true) {
            read()?.let { return it }
            if (SystemClock.uptimeMillis() >= until) return null
            tick.await(stepMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun <T : Any> poll(what: String, timeoutMs: Long, stepMs: Long, read: () -> T?): T =
        checkNotNull(pollOrNull(timeoutMs, stepMs, read)) {
            "No $what within $timeoutMs ms; ${describeDevice()}"
        }

    private fun perfA1Log(): String {
        val fd = instrumentation.uiAutomation.executeShellCommand("logcat -d -v raw -s ATLAS_PERF_A1:I")
        return ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText() }
    }

    private fun nodes(activity: Activity): List<SemanticsNode> {
        val out = ArrayList<SemanticsNode>()
        fun collect(v: View) {
            if (v is ViewRootForTest) out += v.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
            else if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
        }
        collect(activity.window.decorView)
        return out
    }

    private fun tagOf(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.TestTag).orEmpty()

    private class VisibleTileSnapshot(
        val photoIds: List<Long>,
        val pendingOrSkeletonCount: Int
    )

    /**
     * Visible tiles intersecting the gallery bounds. Main thread.
     * NOTE: On production AtlasRatioGallery, the testTag "atlas-ratio-media-<id>-photo" is
     * attached to the tile Box BEFORE MediaPreview decodes anything, so callers MUST also check
     * decoded-image evidence ([isDecoded]) rather than treating the tag alone as a decoded photo.
     */
    private fun visibleTiles(activity: Activity): VisibleTileSnapshot {
        val all = nodes(activity)
        val gallery = all.firstOrNull { tagOf(it) == "atlas-ratio-gallery" }?.boundsInWindow
        val ids = ArrayList<Long>()
        var pending = 0
        for (n in all) {
            val t = tagOf(n)
            val isPhotoTag = t.startsWith("atlas-ratio-media-") && t.endsWith("-photo")
            val isPendingTag = t == "atlas-bucket-skeleton" ||
                (t.startsWith("atlas-ratio-media-") && t.endsWith("-pending"))
            if (!isPhotoTag && !isPendingTag) continue
            val b = n.boundsInWindow
            if (b.width <= 1f || b.height <= 1f) continue
            if (gallery != null && (b.bottom <= gallery.top || b.top >= gallery.bottom ||
                    b.right <= gallery.left || b.left >= gallery.right)) continue
            if (isPhotoTag) {
                t.removePrefix("atlas-ratio-media-").substringBefore('-').toLongOrNull()?.let { ids += it }
            } else {
                pending++
            }
        }
        return VisibleTileSnapshot(ids.sorted(), pending)
    }

    private class Ev(val atMs: Long, val action: Int, val x: Float, val y: Float)

    /** Real touchscreen events through the system, planned times as in PERF-A2A. Returns DOWN/UP nanoTimes. */
    private fun inject(events: List<Ev>, onDown: ((Long) -> Unit)? = null): Pair<Long, Long> {
        val automation = instrumentation.uiAutomation
        val downAt = SystemClock.uptimeMillis()
        val downNs = AtomicLong(0L)
        val upNs = AtomicLong(0L)
        val scheduled = Executors.newSingleThreadScheduledExecutor()
        val finished = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        try {
            events.forEachIndexed { step, ev ->
                scheduled.schedule(Runnable {
                    try {
                        if (failure.get() == null) {
                            val event = MotionEvent.obtain(downAt, downAt + ev.atMs, ev.action, ev.x, ev.y, 0)
                            try {
                                event.source = InputDevice.SOURCE_TOUCHSCREEN
                                if (ev.action == MotionEvent.ACTION_DOWN) {
                                    val now = System.nanoTime()
                                    downNs.set(now)
                                    onDown?.invoke(now)
                                }
                                check(automation.injectInputEvent(event, ev.action == MotionEvent.ACTION_UP)) {
                                    "Real touchscreen injection failed at step $step"
                                }
                                if (ev.action == MotionEvent.ACTION_UP) upNs.set(System.nanoTime())
                            } finally { event.recycle() }
                        }
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                    } finally {
                        if (step == events.lastIndex) finished.countDown()
                    }
                }, ev.atMs, TimeUnit.MILLISECONDS)
            }
            check(finished.await(20, TimeUnit.SECONDS)) { "Scheduled real-time gesture never finished" }
            failure.get()?.let { throw it }
        } finally { scheduled.shutdownNow() }
        return downNs.get() to upNs.get()
    }

    private fun path(x: Float, fromY: Float, toY: Float, steps: Int, stepMs: Long): List<Ev> {
        val out = ArrayList<Ev>()
        for (i in 0..steps) {
            val y = fromY + (toY - fromY) * i / steps
            out += Ev(i * stepMs, if (i == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE, x, y)
        }
        // A finger that rests before it lifts: no fling, so the scrub ends where it was put.
        val last = steps * stepMs
        for (j in 1..3) out += Ev(last + j * 60L, MotionEvent.ACTION_MOVE, x, toY)
        out += Ev(last + 220L, MotionEvent.ACTION_UP, x, toY)
        return out
    }

    private data class Bounds(val left: Float, val top: Float, val width: Float, val height: Float)

    private fun boundsOf(activity: Activity, wanted: String): Bounds? = onMain {
        nodes(activity).firstOrNull { tagOf(it) == wanted }?.boundsInWindow
            ?.let { Bounds(it.left, it.top, it.width, it.height) }
    }

    /**
     * Grab the scrub handle with a real touch, drag it to the date ten years back, release,
     * and measure grab -> settled rendered frame.
     *
     * Settled: an actual drawn frame (onDraw in current with TileImageProbe proving every visible
     * destination tile shows decoded image pixels; drawWithContent in prototype proving every
     * visible destination tile drew its decoded ImageBitmap) where all visible tiles are non-empty,
     * zero skeleton/pending tiles remain, all visible IDs are in the verified destination set, and
     * all visible IDs are decoded — followed by three consecutive unchanged Choreographer frames
     * after the gesture completes. The measured completion is the FrameMetrics (or same-draw
     * frame-commit fallback) of that exact drawn vsync; no synthetic invalidate() is used.
     */
    private fun scrub(
        arm: String,
        activity: Activity,
        witness: PerfBucketFrameWitness,
        expect: BucketExpectation,
        pid: Int,
        isDecoded: (Long) -> Boolean,
        requireDrawWithContentIds: Boolean,
        extraFailureFields: () -> String
    ) {
        // Untimed: scroll a little so the handle shows (production hides it while idle), then
        // grab it at once: the swipe rests before it lifts, so nothing flings on.
        var track: Bounds? = null
        for (attempt in 1..4) {
            val grid = poll("bounds of atlas-ratio-gallery", 60_000L, 50L) {
                boundsOf(activity, "atlas-ratio-gallery")
            }
            val loc = IntArray(2)
            onMain { activity.window.decorView.getLocationOnScreen(loc) }
            val x = loc[0] + grid.left + grid.width * 0.4f
            val y = loc[1] + grid.top + grid.height * 0.6f
            inject(path(x, y, y - 240f, 10, 16L).filter { it.action != MotionEvent.ACTION_UP } +
                Ev(400L, MotionEvent.ACTION_UP, x, y - 240f))
            track = pollOrNull(1_000L, 20L) { boundsOf(activity, "atlas-fast-scroll-hit-active") }
            if (track != null) break
        }
        requireNotNull(track) { "The scrub handle never showed; ${describeDevice()}" }
        val trackNow = boundsOf(activity, "atlas-fast-scroll-hit-active") ?: track
        val thumb = poll("scrub grab area (atlas-fast-scroll-thumb-hit)", 60_000L, 50L) {
            boundsOf(activity, "atlas-fast-scroll-thumb-hit")
        }
        val loc = IntArray(2)
        onMain { activity.window.decorView.getLocationOnScreen(loc) }
        val windowState = onMain {
            "has_focus=${activity.hasWindowFocus()} insets=${activity.window.decorView.rootWindowInsets}"
        }
        val grabX = loc[0] + thumb.left + thumb.width / 2f
        val grabY = loc[1] + thumb.top + thumb.height / 2f
        val endY = loc[1] + trackNow.top + thumb.height / 2f +
            expect.destFraction * (trackNow.height - thumb.height)

        log("event=scrub_target arm=$arm pid=$pid thumb=$thumb track=$trackNow " +
            "grab_x=$grabX grab_y=$grabY end_y=$endY $windowState")

        // Main-thread settle detection tied directly to real decoded destination draws.
        val scrubStartNs = AtomicLong(Long.MAX_VALUE)
        val upInjected = AtomicBoolean(false)
        val settledVsync = AtomicLong(-1L)
        val settledIds = AtomicReference<List<Long>>(emptyList())
        val settledStateNs = AtomicLong(0L)
        val settledLatch = CountDownLatch(1)
        val lastDiag = AtomicReference<String?>(null)

        var candidateVsync = -1L
        var candidateIds: List<Long> = emptyList()
        var candidateStartNs = 0L
        var stableRun = 0

        onMain {
            witness.trackAllDraws = true
            witness.afterDrawHook = { vsync ->
                if (settledVsync.get() <= 0L && System.nanoTime() >= scrubStartNs.get()) {
                    val snap = visibleTiles(activity)
                    val inDest = snap.photoIds.count { it in expect.destIds }
                    val decoded = snap.photoIds.count { isDecoded(it) }
                    val allDecodedDest = snap.photoIds.isNotEmpty() &&
                        snap.pendingOrSkeletonCount == 0 &&
                        inDest == snap.photoIds.size &&
                        decoded == snap.photoIds.size
                    if (allDecodedDest) {
                        val targetVsync = if (requireDrawWithContentIds) {
                            val latestDraw = snap.photoIds.maxOf { witness.lastDrawnVsync(it) }
                            if (latestDraw > 0L && witness.isTrackedOrCompleted(latestDraw)) latestDraw else -1L
                        } else {
                            vsync
                        }
                        if (targetVsync > 0L && (candidateVsync <= 0L || snap.photoIds != candidateIds)) {
                            candidateVsync = targetVsync
                            candidateIds = snap.photoIds
                            candidateStartNs = System.nanoTime()
                            stableRun = 1
                        }
                    } else {
                        candidateVsync = -1L
                        candidateIds = emptyList()
                        stableRun = 0
                    }
                    lastDiag.set("visible=${snap.photoIds.size} decoded=$decoded in_dest=$inDest " +
                        "pending=${snap.pendingOrSkeletonCount} candidate_vsync=$candidateVsync stable=$stableRun")
                }
            }
            witness.frameHook = { _ ->
                if (settledVsync.get() <= 0L && System.nanoTime() >= scrubStartNs.get() && candidateVsync > 0L) {
                    val snap = visibleTiles(activity)
                    val inDest = snap.photoIds.count { it in expect.destIds }
                    val decoded = snap.photoIds.count { isDecoded(it) }
                    val stillMatches = snap.photoIds == candidateIds &&
                        snap.pendingOrSkeletonCount == 0 &&
                        snap.photoIds.isNotEmpty() &&
                        inDest == snap.photoIds.size &&
                        decoded == snap.photoIds.size
                    if (stillMatches) {
                        stableRun++
                        if (stableRun >= 3 && upInjected.get()) {
                            settledVsync.set(candidateVsync)
                            settledIds.set(candidateIds)
                            settledStateNs.set(candidateStartNs)
                            settledLatch.countDown()
                        }
                    } else {
                        candidateVsync = -1L
                        candidateIds = emptyList()
                        stableRun = 0
                    }
                    lastDiag.set("visible=${snap.photoIds.size} decoded=$decoded in_dest=$inDest " +
                        "pending=${snap.pendingOrSkeletonCount} candidate_vsync=$candidateVsync stable=$stableRun")
                }
            }
        }

        val downNs: Long
        val upNs: Long
        val settled: PerfBucketFrameWitness.Completion?
        try {
            val pair = inject(path(grabX, grabY, endY, 12, 16L)) { down -> scrubStartNs.set(down) }
            downNs = pair.first
            upNs = pair.second
            upInjected.set(true)
            settledLatch.await(60_000L, TimeUnit.MILLISECONDS)
            val targetVsync = settledVsync.get()
            settled = if (targetVsync > 0L) witness.awaitVsyncCompletion(targetVsync, 60_000L) else null
        } finally {
            onMain {
                witness.frameHook = null
                witness.afterDrawHook = null
                witness.trackAllDraws = false
            }
        }

        val ids = settledIds.get()
        val destinationOk = ids.isNotEmpty() && ids.all { it in expect.destIds }
        if (settled == null || !destinationOk) {
            val focus = instrumentation.uiAutomation.executeShellCommand("dumpsys window windows")
            val focusedWindow = ParcelFileDescriptor.AutoCloseInputStream(focus).bufferedReader().useLines { lines ->
                lines.filter { "mCurrentFocus" in it }.joinToString().ifEmpty { "unavailable" }
            }
            val reason = when {
                lastDiag.get() == null -> "no_scrub_draw"
                settledVsync.get() <= 0L -> "no_decoded_destination_settle"
                settled == null -> "no_completed_settled_frame"
                else -> "wrong_destination"
            }
            log("event=scrub arm=$arm pid=$pid outcome=${if (settled == null) "unmeasured" else "invalid"} " +
                "reason=$reason visible_decoded=${ids.size} dest_month=${expect.destMonth} " +
                "${lastDiag.get() ?: "settle_hooks_evaluated=0"}${extraFailureFields()} ${witness.summary()} " +
                "focused_window=$focusedWindow")
            return
        }
        log("event=scrub arm=$arm pid=$pid outcome=ok " +
            "grab_to_settled_ms=${fmt((settled.completedNanoTime - downNs) / 1e6)} " +
            "release_to_settled_ms=${fmt((settled.completedNanoTime - upNs) / 1e6)} " +
            "grab_to_stable_state_ms=${fmt((settledStateNs.get() - downNs) / 1e6)} " +
            "completed_by=${settled.by} settled_vsync_ns=${settled.vsyncNs} " +
            "visible_decoded=${ids.size} destination_ok=1 dest_month=${expect.destMonth} " +
            "dest_fraction=${fmt(expect.destFraction.toDouble())} dest_ids_allowed=${expect.destIds.size} " +
            "first_visible_id=${ids.first()} last_visible_id=${ids.last()}${extraFailureFields()} ${witness.summary()}")
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val TEN_YEARS_BACK_DAYS = 3_650L
    }
}

/** Month counts, destination and identities, verified outside every timed sample. */
internal class BucketExpectation(
    val total: Int, val uriPrefix: String, val months: Map<String, Int>, val destFraction: Float,
    val destMonth: String, val destTargetMillis: Long, val destIds: Set<Long>
) {
    fun uriFor(id: Long): String = "$uriPrefix$id"

    fun write(file: File) {
        file.writeText(buildString {
            append("total=").append(total).append('\n')
            append("uri_prefix=").append(uriPrefix).append('\n')
            append("dest_fraction=").append(destFraction).append('\n')
            append("dest_month=").append(destMonth).append('\n')
            append("dest_target=").append(destTargetMillis).append('\n')
            months.forEach { (k, v) -> append("month=").append(k).append(':').append(v).append('\n') }
            append("dest_ids=").append(destIds.joinToString(",")).append('\n')
        })
    }

    companion object {
        fun file(context: android.content.Context) = File(context.noBackupFilesDir, "atlas-perf-bucket-expect.txt")

        fun read(context: android.content.Context): BucketExpectation {
            val lines = file(context).readLines()
            fun value(key: String) = lines.first { it.startsWith("$key=") }.substringAfter('=')
            val months = java.util.TreeMap<String, Int>(compareByDescending<String> { it })
            lines.filter { it.startsWith("month=") }.forEach {
                val (k, v) = it.substringAfter('=').split(':')
                months[k] = v.toInt()
            }
            return BucketExpectation(value("total").toInt(), value("uri_prefix"), months,
                value("dest_fraction").toFloat(), value("dest_month"), value("dest_target").toLong(),
                value("dest_ids").split(',').filter { it.isNotEmpty() }.mapTo(HashSet()) { it.toLong() })
        }
    }
}

/** PERF-6 method: a 2 ms sampler of used Java heap, on its own thread, over the whole sample. */
internal class PerfBucketHeapSampler {
    private val stop = CountDownLatch(1)
    private val highWater = AtomicLong(0L)
    private var baseline = 0L
    private var thread: Thread? = null

    private fun used(): Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }

    fun start() {
        System.gc()
        baseline = used()
        highWater.set(baseline)
        thread = Thread({
            while (stop.count != 0L) {
                highWater.accumulateAndGet(used(), ::maxOf)
                try {
                    if (stop.await(2, TimeUnit.MILLISECONDS)) break
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "perfbucket-heap-sampler").also { it.isDaemon = true; it.start() }
    }

    fun finish(arm: String, pid: Int) {
        highWater.accumulateAndGet(used(), ::maxOf)
        stop.countDown()
        thread?.join(5_000)
        val limit = Runtime.getRuntime().maxMemory()
        val peak = highWater.get()
        Log.i("ATLAS_PERF_BUCKET", "event=heap arm=$arm pid=$pid baseline_mib=${baseline / 1048576} " +
            "sampled_peak_mib=${peak / 1048576} sampled_peak_bytes=$peak max_heap_mib=${limit / 1048576} " +
            "sampled_peak_fraction=${String.format(Locale.US, "%.4f", peak.toDouble() / limit)} sample_interval_ms=2")
    }
}

/**
 * Completed-frame attribution, as PerfA1FrameProbe does it (see MainActivity.kt): a draw is
 * recorded under the Choreographer vsync of its frame, and only FrameMetrics for that exact
 * vsync completes it; if FrameMetrics stays silent for one second, the frame-commit callback
 * of that same draw does ("commit", an upper bound that includes the trip to the main thread).
 * No nearest-vsync guess and no synthetic invalidate() is ever accepted.
 */
internal class PerfBucketFrameWitness(private val window: Window) {
    class Completion(val vsyncNs: Long, val completedNanoTime: Long, val elapsedNs: Long, val by: String)

    private val handler = Handler(Looper.getMainLooper())
    private val choreographer = Choreographer.getInstance()
    private val originElapsedNs = Process.getStartElapsedRealtime() * 1_000_000L
    private val trackedVsyncs = LinkedHashSet<Long>()
    private val firstPhotoCandidateVsyncs = LinkedHashSet<Long>()
    private val lastDrawnVsyncById = HashMap<Long, Long>()
    private val completedByVsync = LinkedHashMap<Long, Completion>()
    private val completionLock = ReentrantLock()
    private val completionArrived = completionLock.newCondition()
    @Volatile private var firstPhotoCompletion: Completion? = null
    @Volatile private var currentVsyncNs = -1L
    private var lastOnDrawVsyncNs = -1L
    private var metricCallbacks = 0
    private var commitFallbacks = 0
    private var invalidCompletions = 0
    private var draws = 0
    private var started = false
    @Volatile var trackAllDraws = false
    /** Called on the main thread at the start of every Choreographer frame. */
    @Volatile var frameHook: ((Long) -> Unit)? = null
    /** Called on the main thread immediately after ViewRootImpl.performDraw() for a drawn vsync. */
    @Volatile var afterDrawHook: ((Long) -> Unit)? = null

    private fun trackVsync(vsync: Long) {
        if (vsync <= 0L) return
        if (trackedVsyncs.add(vsync) && trackedVsyncs.size > 600) {
            val oldest = trackedVsyncs.iterator()
            if (oldest.hasNext()) {
                oldest.next()
                oldest.remove()
            }
        }
    }

    private fun recordCompletion(c: Completion) {
        completionLock.withLock {
            if (completedByVsync.containsKey(c.vsyncNs)) return
            completedByVsync[c.vsyncNs] = c
            if (completedByVsync.size > 600) {
                val oldest = completedByVsync.keys.iterator()
                if (oldest.hasNext()) {
                    oldest.next()
                    oldest.remove()
                }
            }
            if (firstPhotoCompletion == null && firstPhotoCandidateVsyncs.contains(c.vsyncNs)) {
                firstPhotoCompletion = c
            }
            completionArrived.signalAll()
        }
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!started) return
            currentVsyncNs = frameTimeNanos
            frameHook?.invoke(frameTimeNanos)
            choreographer.postFrameCallback(this)
        }
    }

    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        val vsync = currentVsyncNs
        if (vsync > 0L) {
            window.decorView.viewTreeObserver.registerFrameCommitCallback { committed(vsync) }
        }
        true
    }

    private val onDraw = ViewTreeObserver.OnDrawListener {
        val vsync = currentVsyncNs
        if (vsync > 0L && vsync != lastOnDrawVsyncNs) {
            lastOnDrawVsyncNs = vsync
            if (trackAllDraws) {
                trackVsync(vsync)
                // Run immediately after performTraversals() returns, ahead of any queued
                // image-load callbacks, so tileProbe reflects exactly what this vsync drew.
                handler.postAtFrontOfQueue { afterDrawHook?.invoke(vsync) }
            }
        }
    }

    private val listener = Window.OnFrameMetricsAvailableListener { _, frame, _ ->
        metricCallbacks++
        val vsync = frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP)
        if (trackedVsyncs.remove(vsync)) {
            val total = frame.getMetric(FrameMetrics.TOTAL_DURATION)
            val intended = frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            if (total > 0L && intended > 0L) {
                val completed = intended + total
                val elapsed = SystemClock.elapsedRealtimeNanos() - (System.nanoTime() - completed) - originElapsedNs
                recordCompletion(Completion(vsync, completed, elapsed, "metrics"))
            } else {
                invalidCompletions++
            }
        }
    }

    private fun committed(vsync: Long) {
        if (!trackedVsyncs.contains(vsync)) return
        val commitNs = System.nanoTime()
        val elapsed = SystemClock.elapsedRealtimeNanos() - originElapsedNs
        handler.postDelayed({
            if (started && trackedVsyncs.remove(vsync)) {
                commitFallbacks++
                recordCompletion(Completion(vsync, commitNs, elapsed, "commit"))
            }
        }, 1_000L)
    }

    @Volatile var thumbDown = false

    /** Main thread, from BucketTile's drawWithContent: this vsync drew decoded photo [id]. */
    fun noteDecodedPhotoDraw(id: Long) {
        draws++
        val vsync = currentVsyncNs
        if (vsync > 0L) {
            lastDrawnVsyncById[id] = vsync
            trackVsync(vsync)
            if (firstPhotoCompletion == null) {
                completionLock.withLock { firstPhotoCandidateVsyncs.add(vsync) }
            }
        }
    }

    /** Main thread: true iff [id] actually executed drawWithContent with a decoded ImageBitmap. */
    fun hasDrawnDecoded(id: Long): Boolean = lastDrawnVsyncById.containsKey(id)

    /** Main thread: latest vsync on which decoded photo [id] executed drawWithContent, or -1L. */
    fun lastDrawnVsync(id: Long): Long = lastDrawnVsyncById[id] ?: -1L

    /** Main thread: true iff [vsync] is currently tracked or already has a recorded Completion. */
    fun isTrackedOrCompleted(vsync: Long): Boolean =
        trackedVsyncs.contains(vsync) || completionLock.withLock { completedByVsync.containsKey(vsync) }

    fun start() {
        if (started) return
        started = true
        choreographer.postFrameCallback(frameCallback)
        window.addOnFrameMetricsAvailableListener(listener, handler)
        window.decorView.viewTreeObserver.addOnPreDrawListener(preDraw)
        window.decorView.viewTreeObserver.addOnDrawListener(onDraw)
    }

    fun stop() {
        if (!started) return
        started = false
        choreographer.removeFrameCallback(frameCallback)
        window.removeOnFrameMetricsAvailableListener(listener)
        val vto = window.decorView.viewTreeObserver
        if (vto.isAlive) {
            vto.removeOnPreDrawListener(preDraw)
            vto.removeOnDrawListener(onDraw)
        }
        handler.removeCallbacksAndMessages(null)
    }

    fun awaitFirstPhotoCompletion(timeoutMs: Long): Completion? {
        val until = SystemClock.uptimeMillis() + timeoutMs
        completionLock.withLock {
            while (true) {
                firstPhotoCompletion?.let { return it }
                val remaining = until - SystemClock.uptimeMillis()
                if (remaining <= 0L) return null
                completionArrived.await(remaining, TimeUnit.MILLISECONDS)
            }
        }
    }

    fun awaitVsyncCompletion(vsyncNs: Long, timeoutMs: Long): Completion? {
        val until = SystemClock.uptimeMillis() + timeoutMs
        completionLock.withLock {
            while (true) {
                completedByVsync[vsyncNs]?.let { return it }
                val remaining = until - SystemClock.uptimeMillis()
                if (remaining <= 0L) return null
                completionArrived.await(remaining, TimeUnit.MILLISECONDS)
            }
        }
    }

    fun summary(): String =
        "metric_cb=$metricCallbacks commit_completions=$commitFallbacks invalid_completions=$invalidCompletions " +
            "photo_draws=$draws"
}
