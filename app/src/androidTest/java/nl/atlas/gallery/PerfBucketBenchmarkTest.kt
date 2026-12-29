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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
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
 * passes, so connectedAndroidTest skips them. The fixture itself is seeded, owned and cleaned
 * up by PerfA1CachedFirstFrameBenchmarkTest (250000 rows); nothing here writes the provider.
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

    // ---------------------------------------------------------------- fixture checks (untimed)

    private fun loadAll(): List<MediaRecord> {
        var attempt = 0
        while (true) {
            attempt++
            try { return GalleryRepository(target).load() }
            catch (e: GalleryProviderSnapshotChanged) {
                if (attempt >= 20) throw e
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
        var wrong = 0
        val examples = ArrayList<String>()
        for (row in fixture) {
            val index = row.name.removePrefix(prefix).removeSuffix(".png").toInt()
            val expected = perfA1ScaleTakenMillis(index, rows)
            if (row.takenAtMillis != expected) {
                wrong++
                if (examples.size < 5) examples += "${row.name} id=${row.id} taken=${row.takenAtMillis} expected=$expected"
            }
        }
        assertEquals("Provider replaced DATE_TAKEN on $wrong rows: $examples", 0, wrong)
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
        BucketExpectation(rows, months, position / (rows - 1).toFloat(),
            YearMonth.from(Instant.ofEpochMilli(targetMillis).atZone(ZoneOffset.UTC)).toString(),
            targetMillis, destIds).write(BucketExpectation.file(target))
        log("event=fixture_verified rows=$rows distinct_ids=${byId.size} wrong_dates=0 " +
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
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: Activity
            scenario.onActivity { activity = it }
            val witness = onMain { PerfBucketFrameWitness(activity.window).also { it.start() } }
            // Fresh publication is the app's own event; the host reads its timestamp, and the cached
            // completed frame comes from the production probe (ATLAS_PERF_A1), not from here.
            poll("fresh publication", 300_000L, 250L) {
                if (perfA1Log().contains("event=refreshed pid=$pid grant=1")) Unit else null
            }
            scrub("current", activity, witness, expect, pid)
            report("current", witness, pid)
        }
        heap.finish("current", pid)
    }

    /** The counts-first prototype, started cold inside this fresh process. */
    @Test fun prototypeColdAndScrub() {
        phase("prototype")
        val expect = BucketExpectation.read(target)
        val countsMode = args.getString("atlasPerfBucketCounts") ?: "grouped"
        assertTrue("Unknown counts mode $countsMode", countsMode in setOf("grouped", "projection_scan"))
        val heap = PerfBucketHeapSampler().also { it.start() }
        val pid = Process.myPid()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var activity: ComponentActivity
            scenario.onActivity { activity = it }
            val witness = onMain { PerfBucketFrameWitness(activity.window).also { it.start() } }
            fun sinceStartMs() =
                (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()).toDouble()

            val before = PerfBucketQueries.versionAndGeneration(target)
            val counts = if (countsMode == "grouped") PerfBucketQueries.groupedMonthCounts(target.contentResolver)
                else PerfBucketQueries.projectionScanMonthCounts(target.contentResolver)
            val countsReadyMs = sinceStartMs()
            if (counts is BucketCounts.Unsupported) {
                log("event=counts arm=prototype pid=$pid mode=$countsMode status=unsupported " +
                    "diagnostic=\"${counts.diagnostic.replace('\n', ' ')}\"")
                log("event=outcome arm=prototype pid=$pid outcome=unsupported_counts mode=$countsMode")
                heap.finish("prototype", pid)
                return
            }
            counts as BucketCounts.Counts
            val total = counts.months.sumOf { it.count }
            log("event=counts arm=prototype pid=$pid mode=${counts.mode} status=ok months=${counts.months.size} " +
                "total=$total ms=${fmt(countsReadyMs)} query_ms=${fmt(counts.queryMs)}")
            assertEquals("Provider counts differ from the verified fixture", expect.total, total)
            assertEquals("Provider month counts differ from the verified fixture",
                expect.months.toMap(), counts.months.associate { it.key to it.count })
            // Publication = counts under the same coherent-snapshot rule the catalogue keeps:
            // MediaStore version and generation unchanged around the counts. No rows beyond windows.
            val after = PerfBucketQueries.versionAndGeneration(target)
            val coherent = before == after
            val timeline = BucketTimeline(counts.months)
            val model = BucketWindows(target, timeline)
            onMain { activity.setContent { BucketTimelineScreen(model, witness) } }
            val publishedMs = sinceStartMs()
            log("event=publication arm=prototype pid=$pid ms=${fmt(publishedMs)} coherent=${if (coherent) 1 else 0} " +
                "version_generation=$after rows_loaded=0 flat_items=${timeline.flatCount}")
            assertTrue("MediaStore version/generation moved during the counts query", coherent)

            val first = witness.awaitCompletion("photo", 60_000L)
            if (first == null) {
                log("event=first_photo_frame arm=prototype pid=$pid outcome=unmeasured " + witness.summary())
            } else {
                log("event=first_photo_frame arm=prototype pid=$pid ms=${fmt(first.elapsedNs / 1e6)} " +
                    "completed_by=${first.by} window_queries=${model.windowQueries} ${witness.summary()}")
            }
            scrub("prototype", activity, witness, expect, pid)
            report("prototype", witness, pid)
        }
        heap.finish("prototype", pid)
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

    /** Ids of decoded photo tiles on screen: tag atlas-ratio-media-<id>-photo. Main thread. */
    private fun visiblePhotoIds(activity: Activity): List<Long> = nodes(activity).mapNotNull {
        val t = tagOf(it)
        if (t.startsWith("atlas-ratio-media-") && t.endsWith("-photo"))
            t.removePrefix("atlas-ratio-media-").substringBefore('-').toLongOrNull() else null
    }.sorted()

    private class Ev(val atMs: Long, val action: Int, val x: Float, val y: Float)

    /** Real touchscreen events through the system, planned times as in PERF-A2A. Returns DOWN/UP nanoTimes. */
    private fun inject(events: List<Ev>): Pair<Long, Long> {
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
                                if (ev.action == MotionEvent.ACTION_DOWN) downNs.set(System.nanoTime())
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

    private class Bounds(val left: Float, val top: Float, val width: Float, val height: Float)

    private fun boundsOf(activity: Activity, wanted: String): Bounds? = onMain {
        nodes(activity).firstOrNull { tagOf(it) == wanted }?.boundsInWindow
            ?.let { Bounds(it.left, it.top, it.width, it.height) }
    }

    /**
     * Grab the scrub handle with a real touch, drag it to the date ten years back, release,
     * and measure grab -> settled rendered frame.
     *
     * Settled: the visible decoded photo tiles are the same, non-empty, and all inside the
     * verified destination (identities from the provider, checked outside this process) for
     * three consecutive frames. That state is then forced into one more drawn frame
     * (invalidate) whose completion is the result: FrameMetrics of the same vsync, or the
     * same-draw frame-commit callback when FrameMetrics stays silent for a second. A
     * placeholder, a draw callback alone or an unrelated completed frame never counts.
     */
    private fun scrub(arm: String, activity: Activity, witness: PerfBucketFrameWitness,
                      expect: BucketExpectation, pid: Int) {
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
        val grabX = loc[0] + thumb.left + thumb.width / 2f
        val grabY = loc[1] + thumb.top + thumb.height / 2f
        val endY = loc[1] + trackNow.top + thumb.height / 2f +
            expect.destFraction * (trackNow.height - thumb.height)

        // Per-frame settle detection, on the main thread.
        val stableRun = IntArray(1)
        val runStartNs = AtomicLong(0L)
        val lastSignature = AtomicReference<List<Long>>(emptyList())
        val forcedAt = AtomicLong(0L)
        val visibleAtForce = AtomicReference<List<Long>>(emptyList())
        witness.frameHook = { _ ->
            if (forcedAt.get() == 0L) {
                val ids = visiblePhotoIds(activity)
                val valid = ids.isNotEmpty() && ids.all { it in expect.destIds }
                if (valid && ids == lastSignature.get()) {
                    stableRun[0]++
                } else {
                    stableRun[0] = if (valid) 1 else 0
                    runStartNs.set(System.nanoTime())
                }
                lastSignature.set(ids)
                if (stableRun[0] >= 3) {
                    forcedAt.set(runStartNs.get())
                    visibleAtForce.set(ids)
                    witness.forceLabel = "settled"
                    activity.window.decorView.invalidate()
                }
            }
        }
        // Detection above is live from the grab itself, as the metric is.
        val (downNs, upNs) = inject(path(grabX, grabY, endY, 12, 16L))
        val settled = witness.awaitCompletion("settled", 60_000L)
        witness.frameHook = null
        val ids = visibleAtForce.get()
        val destinationOk = ids.isNotEmpty() && ids.all { it in expect.destIds }
        if (settled == null || !destinationOk) {
            log("event=scrub arm=$arm pid=$pid outcome=${if (settled == null) "unmeasured" else "invalid"} " +
                "reason=${if (settled == null) "no_completed_settled_frame" else "wrong_destination"} " +
                "visible_decoded=${ids.size} dest_month=${expect.destMonth} ${witness.summary()}")
            return
        }
        log("event=scrub arm=$arm pid=$pid outcome=ok " +
            "grab_to_settled_ms=${fmt((settled.completedNanoTime - downNs) / 1e6)} " +
            "release_to_settled_ms=${fmt((settled.completedNanoTime - upNs) / 1e6)} " +
            "grab_to_stable_state_ms=${fmt((forcedAt.get() - downNs) / 1e6)} " +
            "completed_by=${settled.by} visible_decoded=${ids.size} destination_ok=1 dest_month=${expect.destMonth} " +
            "dest_fraction=${fmt(expect.destFraction.toDouble())} dest_ids_allowed=${expect.destIds.size} " +
            "first_visible_id=${ids.first()} last_visible_id=${ids.last()} ${witness.summary()}")
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val TEN_YEARS_BACK_DAYS = 3_650L
    }
}

/** Month counts, destination and identities, verified outside every timed sample. */
internal class BucketExpectation(
    val total: Int, val months: Map<String, Int>, val destFraction: Float,
    val destMonth: String, val destTargetMillis: Long, val destIds: Set<Long>
) {
    fun write(file: File) {
        file.writeText(buildString {
            append("total=").append(total).append('\n')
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
            return BucketExpectation(value("total").toInt(), months, value("dest_fraction").toFloat(),
                value("dest_month"), value("dest_target").toLong(),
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
 * No nearest-vsync guess is ever accepted. All state is main-thread.
 */
internal class PerfBucketFrameWitness(private val window: Window) {
    class Completion(val label: String, val vsyncNs: Long, val completedNanoTime: Long,
                     val elapsedNs: Long, val by: String)

    private val handler = Handler(Looper.getMainLooper())
    private val choreographer = Choreographer.getInstance()
    private val originElapsedNs = Process.getStartElapsedRealtime() * 1_000_000L
    private val pending = LinkedHashMap<Long, String>()
    private val completionLock = ReentrantLock()
    private val completionArrived = completionLock.newCondition()
    val completions = CopyOnWriteArrayList<Completion>()
    @Volatile private var currentVsyncNs = -1L
    private var metricCallbacks = 0
    private var commitFallbacks = 0
    private var invalidCompletions = 0
    private var draws = 0
    private var started = false
    @Volatile var wantPhoto = true
    /** Called on the main thread at the start of every frame. */
    @Volatile var frameHook: ((Long) -> Unit)? = null
    /** Main thread: the next frame to start drawing is recorded under this label. */
    @Volatile var forceLabel: String? = null

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            currentVsyncNs = frameTimeNanos
            frameHook?.invoke(frameTimeNanos)
            choreographer.postFrameCallback(this)
        }
    }

    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        val vsync = currentVsyncNs
        val force = forceLabel
        if (force != null && vsync > 0L) {
            forceLabel = null
            pending[vsync] = force
        }
        if (vsync > 0L) window.decorView.viewTreeObserver.registerFrameCommitCallback { committed(vsync) }
        true
    }

    private val listener = Window.OnFrameMetricsAvailableListener { _, frame, _ ->
        metricCallbacks++
        val vsync = frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP)
        val label = pending.remove(vsync)
        if (label != null) {
            val total = frame.getMetric(FrameMetrics.TOTAL_DURATION)
            val intended = frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            if (total > 0L && intended > 0L) {
                val completed = intended + total
                val elapsed = SystemClock.elapsedRealtimeNanos() - (System.nanoTime() - completed) - originElapsedNs
                finish(Completion(label, vsync, completed, elapsed, "metrics"))
            } else {
                invalidCompletions++
            }
        }
    }

    private fun finish(c: Completion) {
        if (c.label == "photo") {
            if (!wantPhoto) return
            wantPhoto = false
        }
        completionLock.withLock {
            completions += c
            completionArrived.signalAll()
        }
    }

    private fun committed(vsync: Long) {
        if (!pending.containsKey(vsync)) return
        val commitNs = System.nanoTime()
        val elapsed = SystemClock.elapsedRealtimeNanos() - originElapsedNs
        handler.postDelayed({
            val label = pending.remove(vsync)
            if (label != null) {
                commitFallbacks++
                finish(Completion(label, vsync, commitNs, elapsed, "commit"))
            }
        }, 1_000L)
    }

    /** Main thread, from a draw callback after the content: this frame drew a decoded photo. */
    fun noteDraw(label: String) {
        if (label == "photo" && !wantPhoto) return
        draws++
        val vsync = currentVsyncNs
        if (vsync > 0L && !pending.containsKey(vsync)) {
            if (pending.size >= 120) pending.remove(pending.keys.first())
            pending[vsync] = label
        }
    }

    fun start() {
        if (started) return
        started = true
        choreographer.postFrameCallback(frameCallback)
        window.addOnFrameMetricsAvailableListener(listener, handler)
        window.decorView.viewTreeObserver.addOnPreDrawListener(preDraw)
    }

    fun awaitCompletion(label: String, timeoutMs: Long): Completion? {
        val until = SystemClock.uptimeMillis() + timeoutMs
        completionLock.withLock {
            while (true) {
                completions.firstOrNull { it.label == label }?.let { return it }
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
