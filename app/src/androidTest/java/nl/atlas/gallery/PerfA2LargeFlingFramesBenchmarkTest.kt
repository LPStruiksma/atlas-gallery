package nl.atlas.gallery

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.SingletonImageLoader
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featureperf.BlockingGc
import nl.atlas.gallery.featureperf.GridFramePath
import nl.atlas.gallery.testkit.describeDevice
import nl.atlas.gallery.testkit.withAnimatorScale
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * PERF-A2A (#547): real MainActivity Pictures-grid fling timing with disposable
 * MediaStore images at 4 and 7 grid columns. Fixture insertion, publication
 * and thumbnail-memory reset happen BEFORE each measured series.
 *
 * Two independent measures per throw, both on the device's real clock:
 * FrameMetrics (what each drawn frame cost, split in stages) and vsync times
 * (how evenly the main thread ticked, the app's own passive counter's view).
 * Main-thread parts of the grid ([GridFramePath]) are matched to the frame
 * they ran in, so a long frame names what filled it.
 *
 * Emulator-only baseline, not proof of the S24+ <1% over-budget target.
 */
@RunWith(AndroidJUnit4::class)
class PerfA2LargeFlingFramesBenchmarkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    // Outer rule: never create or delete MediaStore entries on a physical device.
    private val emulatorOnly = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                assumeTrue("PERF-A2A only writes synthetic media on API 35 emulators",
                    Build.VERSION.SDK_INT == 35 &&
                        (Build.HARDWARE.contains("ranchu", true) ||
                            Build.HARDWARE.contains("goldfish", true)) &&
                        (Build.FINGERPRINT.contains("generic", true) ||
                            Build.PRODUCT.contains("sdk", true)))
                base.evaluate()
            }
        }
    }
    // Select density before activity launch, restore the prior preference.
    private val densityRule = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                val columns = when (description.methodName) {
                    "fourColumnFling" -> 4
                    "sevenColumnFling" -> 7
                    else -> error("Unknown PERF-A2A method " + description.methodName)
                }
                val prefs = context.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
                val previous = if (prefs.contains("photos")) prefs.getInt("photos", 4) else null
                check(prefs.edit().putInt("photos", columns).commit())
                try {
                    base.evaluate()
                } finally {
                    val edit = prefs.edit()
                    if (previous == null) edit.remove("photos") else edit.putInt("photos", previous)
                    check(edit.commit()) { "Cannot restore original grid density" }
                }
            }
        }
    }
    // Existing synthetic helper makes real 96x72 PNG MediaStore rows outside
    // measurement, grants access, clears stale catalogue, and deletes ONLY
    // its own inserted URIs even after an assertion failure.
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(FIXTURE_COUNT) { 1600 to 1200 },
        folderOf = { FIXTURE_FOLDER }
    )
    // #2158: no Compose test rule. Under it recomposition, gestures and the fling run
    // on the test clock, which stands still while a throw is captured: ten throws
    // scrolled 16k-56k px without one timed tile, and every interval was 16.67 ms.
    @get:Rule val chain: TestRule = RuleChain.outerRule(emulatorOnly)
        .around(S24DisplayRule()).around(densityRule).around(fixtures)

    @Test fun fourColumnFling() = benchmark(4)
    @Test fun sevenColumnFling() = benchmark(7)

    // CI turns animations off, and a fling then jumps to its end in one frame.
    private fun benchmark(columns: Int) = withAnimatorScale("1") {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            measure(activity, columns)
        }
    }

    private fun <T> onMain(block: () -> T): T {
        val out = AtomicReference<Result<T>>()
        instrumentation.runOnMainSync { out.set(runCatching(block)) }
        return out.get().getOrThrow()
    }

    /** Real-clock wait; the kit's awaitThat needs a Compose test rule. */
    private fun <T : Any> poll(what: String, timeoutMs: Long, read: () -> T?): T {
        val until = SystemClock.uptimeMillis() + timeoutMs
        val tick = CountDownLatch(1)
        while (true) {
            onMain(read)?.let { return it }
            check(SystemClock.uptimeMillis() < until) { "No $what within $timeoutMs ms; ${describeDevice()}" }
            tick.await(100, TimeUnit.MILLISECONDS)
        }
    }

    /** Every semantics node on screen in this activity. Main thread. */
    private fun nodes(activity: MainActivity): List<SemanticsNode> {
        val out = ArrayList<SemanticsNode>()
        fun collect(v: View) {
            if (v is ViewRootForTest) out += v.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
            else if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
        }
        collect(activity.window.decorView)
        return out
    }

    private fun tagOf(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.TestTag).orEmpty()

    private fun fixtureCount(vm: GalleryViewModel) = vm.publishedInventory.value.items.count {
        it.name.startsWith("IMG_HEADER_FIXTURE_") && it.relativePath == "Pictures/" + FIXTURE_FOLDER + "/"
    }

    /**
     * [scroll] is what a lazy grid tells accessibility, not a distance: first slot * 500 + the
     * pixels scrolled into it. Its maximum is no end of the list either, only [scroll] + 100
     * while the grid can go further (Compose `estimatedLazyMaxScrollOffset`).
     */
    private data class GridState(val scroll: Float, val tiles: Int, val bounds: Rect) {
        val place get() = "slot ${scroll.toInt() / 500} + ${scroll.toInt() % 500} px"
    }

    /** The grid stays rendered and displays IDs from a granted publication. Main thread. */
    private fun readGrid(activity: MainActivity, vm: GalleryViewModel, columns: Int): GridState {
        val all = nodes(activity)
        val grid = requireNotNull(all.firstOrNull { tagOf(it) == GRID_TAG }) { "Pictures grid is gone" }
        assertEquals("$columns columns", grid.config.getOrNull(SemanticsProperties.StateDescription))
        val range = requireNotNull(grid.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)) { "No scroll range" }
        val publication = vm.publishedInventory.value
        assertTrue("Images grant lost", publication.observedGrant?.images == true)
        assertTrue("Synthetic fixture lost", fixtureCount(vm) >= FIXTURE_COUNT)
        val visible = all.map(::tagOf).filter { it.startsWith(TILE_TAG) }
        assertTrue("No displayed media tiles", visible.isNotEmpty())
        val ids = publication.items.mapTo(HashSet<Long>()) { it.id }
        assertTrue("Visible tile does not match granted publication",
            visible.all { it.removePrefix(TILE_TAG).toLongOrNull() in ids })
        return GridState(range.value(), visible.size, grid.boundsInWindow)
    }

    private fun measure(activity: MainActivity, columns: Int) {
        val vm = onMain { ViewModelProvider(activity)[GalleryViewModel::class.java] }
        poll("published synthetic library", 90_000L) {
            true.takeIf {
                !vm.busy.value && vm.publishedInventory.value.observedGrant?.images == true &&
                    fixtureCount(vm) >= FIXTURE_COUNT
            }
        }
        poll("scrollable Pictures grid", 60_000L) {
            nodes(activity).firstOrNull { tagOf(it) == GRID_TAG }?.config
                ?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.takeIf { it.maxValue() > 50f }
        }
        // #1013: the throws are real touches, so another window on top (a system dialog)
        // takes them. Name it here instead of failing later on a grid that did not move.
        poll("focused ATLAS window", 20_000L) { true.takeIf { activity.hasWindowFocus() } }
        val hz = onMain { activity.display?.refreshRate } ?: 0f
        assertTrue("Display refresh rate unknown", hz > 0f)
        val vsyncMs = 1000.0 / hz
        val capture = Capture(instrumentation, activity)
        val measured = ArrayList<Throw>()
        val rows = ArrayList<JSONObject>()
        val stacks = HashMap<String, Int>()
        try {
            assertTrue("The grid never settled before the first throw", capture.awaitQuiet(500L, 20_000L))
            // First pass is memory-cleared, NOT guaranteed disk- or provider-cold.
            SingletonImageLoader.get(context).memoryCache?.clear()
            MicroThumbnails.memory.clear()
            var before = onMain { readGrid(activity, vm, columns) }
            val origin = IntArray(2)
            onMain { activity.window.decorView.getLocationOnScreen(origin) }
            val x = origin[0] + before.bounds.center.x
            val top = origin[1] + before.bounds.top + before.bounds.height * .30f
            val bottom = origin[1] + before.bounds.top + before.bounds.height * .76f
            // Five real throws, down and up in turn, so each has the photos the one before it
            // passed. Two more only to sample the main thread's stack, which slows it, so they
            // are not in the numbers.
            // #2240: the direction used to come from the scroll range, which picks "down" only
            // within 100 px of the top. An up throw ends just short of the top; at 100 px or more
            // the next one went up as well, and those last pixels need no new tile. #1444 was the
            // same mistake in the older fixed order (down, down, up, up): the second throw in one
            // direction started at the end of the list and could not scroll.
            for (index in 0 until MEASURED_THROWS + 2) {
                val down = index % 2 == 0
                val sampled = index >= MEASURED_THROWS
                val shot = capture.run(sampled) {
                    injectFling(x, if (down) bottom else top, if (down) top else bottom)
                }
                val after = onMain { readGrid(activity, vm, columns) }
                val moved = "throw ${index + 1} (${if (down) "down" else "up"}) from ${before.place} to ${after.place}"
                if (abs(after.scroll - before.scroll) <= 1f)
                    fail("Gesture did not scroll: $moved; ${describeDevice()}")
                // The witness the old benchmark lacked: the grid composed while it was timed.
                // A sampled throw is in no number, so it only logs (#2240); a measured one must compose.
                val composedTile = shot.sections.any { it.part == GridFramePath.TILE }
                val noTile = "$moved was timed but no tile was composed in it: ${shot.sections}"
                if (!sampled) assertTrue(noTile, composedTile)
                else if (!composedTile) Log.i("ATLAS_SCALE", "Sampled $noTile")
                assertTrue("Too few drawn frames on throw ${index + 1}: ${shot.frames.size}", shot.frames.size >= 4)
                if (sampled) shot.slowStacks(vsyncMs).forEach { (k, n) -> stacks.merge(k, n, Int::plus) }
                else {
                    measured += shot
                    rows += shot.json(vsyncMs)
                        .put("throw", index + 1)
                        .put("direction", if (down) "down_grid" else "up_grid")
                        .put("thumbnail_state", if (index == 0) "memory_cleared_disk_unknown" else "repeat_no_cache_clear")
                        .put("tiles_before", before.tiles).put("tiles_after", after.tiles)
                        .put("scroll_delta", rounded(after.scroll - before.scroll))
                }
                before = after
            }
        } finally {
            capture.close()
        }
        val display = context.resources.displayMetrics
        fun report(kind: String, json: JSONObject) {
            val line = "PERF-A2L " + json.put("kind", kind).put("columns", columns)
            Log.i("ATLAS_PERF602", line)
            println("ATLAS_SCALE $line")
        }
        report("setup", JSONObject().put("unit", "PERF-A2A-547").put("schema", 3)
            .put("clock", "real; no Compose test rule; animator scale 1")
            .put("fixture", "$FIXTURE_COUNT synthetic MediaStore PNGs 96x72, setup outside measurement")
            .put("api", Build.VERSION.SDK_INT).put("emulator", Build.PRODUCT)
            .put("cpus", Runtime.getRuntime().availableProcessors())
            .put("screen", "${display.widthPixels}x${display.heightPixels}@${display.densityDpi}")
            .put("refresh_hz", rounded(hz))
            .put("scroll_unit", "first slot * 500 + px into it, not a distance")
            .put("caveat", "software rendering: gpu, swap and total are not a phone's; judge main-thread work. " +
                "First throw memory cleared; disk cache and background work uncontrolled"))
        rows.forEach { report("throw", it) }
        fun pooled(shots: List<Throw>) = Throw(shots.flatMap { it.frames }, shots.flatMap { it.sections },
            shots.flatMap { it.intervals }, shots.flatMap { it.active }, emptyList(),
            shots.sumOf { it.gcMs }, shots.sumOf { it.gcs }, shots.sumOf { it.mainCpuMs })
        for ((kind, shots) in listOf("pooled" to measured, "repeated" to measured.drop(1))) {
            report(kind, pooled(shots).json(vsyncMs))
        }
        stacks.entries.sortedByDescending { it.value }.take(40).chunked(10).forEach { part ->
            report("slow_frame_stacks", JSONObject().apply { part.forEach { put(it.key, it.value) } })
        }
        assertEquals(MEASURED_THROWS, rows.size)
    }

    private fun injectFling(x: Float, startY: Float, endY: Float) {
        // Real-uptime touches through the system. Moves do not wait for the app: a finger
        // does not slow down for a late frame. Event times are the planned ones, so a busy
        // emulator that delivers them late still throws at the same speed.
        val automation = instrumentation.uiAutomation
        val downAt = SystemClock.uptimeMillis()
        val scheduled = Executors.newSingleThreadScheduledExecutor()
        val finished = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        try {
            for (step in 0..13) {
                scheduled.schedule(Runnable {
                    try {
                        if (failure.get() == null) {
                            val action = when (step) {
                                0 -> MotionEvent.ACTION_DOWN
                                13 -> MotionEvent.ACTION_UP
                                else -> MotionEvent.ACTION_MOVE
                            }
                            val y = when (step) {
                                0 -> startY
                                13 -> endY
                                else -> startY + (endY - startY) * step / 12f
                            }
                            val event = MotionEvent.obtain(downAt, downAt + step * 16L, action, x, y, 0)
                            try {
                                event.source = InputDevice.SOURCE_TOUCHSCREEN
                                check(automation.injectInputEvent(event, step == 13)) {
                                    "Real touchscreen injection failed at step $step"
                                }
                            } finally { event.recycle() }
                        }
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                    } finally {
                        if (step == 13) finished.countDown()
                    }
                }, step * 16L, TimeUnit.MILLISECONDS)
            }
            check(finished.await(10, TimeUnit.SECONDS)) { "Scheduled real-time gesture never finished" }
            failure.get()?.let { throw it }
        } finally {
            scheduled.shutdownNow()
        }
    }

    /** One drawn frame from FrameMetrics; milliseconds, [vsyncNs] on the System.nanoTime clock. */
    private data class Frame(
        val vsyncNs: Long, val delay: Double, val input: Double, val animation: Double, val layout: Double,
        val draw: Double, val sync: Double, val total: Double, val deadline: Double,
        val actualVsyncNs: Long, val commands: Double
    ) {
        /** Work the main thread did for this frame: what app code can make shorter. */
        val main get() = input + animation + layout + draw
        val mainEndNs get() = vsyncNs + ((delay + main) * 1e6).toLong()
    }

    private data class Interval(val startNs: Long, val ms: Double, val budgetMs: Double, val modeHz: Float?)
    private data class Section(val part: String, val endNs: Long, val wallNs: Long, val onMain: Boolean)
    private class Stack(val atNs: Long, val trace: Array<StackTraceElement>)

    private class Throw(
        val frames: List<Frame>, val sections: List<Section>, val intervals: List<Double>,
        val active: List<Interval>, val stacks: List<Stack>, val gcMs: Long, val gcs: Long, val mainCpuMs: Double
    ) {
        /** The frame whose main-thread work holds [ns], or null between frames. */
        private fun frameAt(ns: Long): Frame? =
            frames.lastOrNull { it.vsyncNs <= ns }?.takeIf { ns <= it.mainEndNs + 1_000_000L }

        private fun partsJson(list: List<Section>) = JSONObject().apply {
            list.groupBy { it.part }.forEach { (part, s) ->
                put(part, JSONObject().put("n", s.size).put("ms", rounded(s.sumOf { it.wallNs } / 1e6)))
            }
        }

        fun json(vsyncMs: Double): JSONObject {
            val byFrame = sections.filter { it.onMain }.groupBy { frameAt(it.endNs) }
            // A late frame can push the next callback out. Compare the same
            // drawn ticks, excluding callbacks with no corresponding draw.
            val drawn = frames.associateBy { it.actualVsyncNs }
            val matched = active.filter { it.startNs in drawn }
            val janky = matched.count { drawn.getValue(it.startNs).run { total > deadline } }
            val late = matched.count { gridFrameOverBudget(it.ms, it.budgetMs) }
            val longest = frames.sortedByDescending { it.main }.take(4)
            return JSONObject()
                .put("frames", frames.size)
                .put("janky_pct", pct(frames.count { it.total > it.deadline }, frames.size))
                .put("total_ms", spread(frames.map { it.total }))
                .put("main_ms", spread(frames.map { it.main }))
                .put("main_over_16_7ms_pct", pct(frames.count { it.main > 16.7 }, frames.size))
                .put("main_over_33ms_pct", pct(frames.count { it.main > 33.0 }, frames.size))
                .put("sync_upload_ms", spread(frames.map { it.sync }))
                .put("deadline_p50_ms", rounded(percentile(frames.map { it.deadline }, 50)))
                // Keep the schema 2 drawn-span proxy comparable. Active samples below
                // come directly from the production counter, with its per-tick budget.
                .put("passive_intervals", intervals.size)
                .put("passive_interval_ms", spread(intervals))
                .put("passive_over_budget_pct", pct(intervals.count { gridFrameOverBudget(it, vsyncMs) }, intervals.size))
                .put("active_intervals", active.size)
                .put("active_interval_ms", spread(active.map { it.ms }))
                .put("app_budget_ms", spread(active.map { it.budgetMs }))
                .put("display_modes_hz", JSONArray(active.mapNotNull { it.modeHz }.distinct()))
                .put("active_over_budget_pct", pct(active.count { gridFrameOverBudget(it.ms, it.budgetMs) }, active.size))
                .put("matched_n", matched.size)
                .put("matched_janky_pct", pct(janky, matched.size))
                .put("matched_over_budget_pct", pct(late, matched.size))
                // CPU, unlike wall time, leaves out waiting for the emulator's software renderer.
                .put("main_cpu_ms", rounded(mainCpuMs))
                .put("parts", partsJson(sections))
                .put("parts_between_frames", partsJson(byFrame[null].orEmpty()))
                .put("blocking_gc_ms", gcMs).put("blocking_gcs", gcs)
                .put("longest", JSONArray(longest.map { f ->
                    // Concurrent worker time can exceed elapsed time. Clip each
                    // decode to this frame's main work, excluding scheduling delay.
                    val startNs = f.vsyncNs + (f.delay * 1e6).toLong()
                    val decodeNs = sections.sumOf { s ->
                        if (s.onMain || s.part != GridFramePath.DECODE) 0L else
                            (minOf(s.endNs, f.mainEndNs) - maxOf(s.endNs - s.wallNs, startNs)).coerceAtLeast(0L)
                    }
                    val tick = matched.firstOrNull { it.startNs == f.actualVsyncNs }
                    JSONObject().put("mode_hz", tick?.modeHz).put("budget_ms", tick?.budgetMs)
                        .put("next_interval_ms", tick?.ms).put("commands_ms", rounded(f.commands))
                        .put("worker_decode_ms", rounded(decodeNs / 1e6))
                        .put("sync_ms", rounded(f.sync)).put("total_ms", rounded(f.total))
                        .put("deadline_ms", rounded(f.deadline))
                        .put("main", rounded(f.main)).put("input", rounded(f.input))
                        .put("animation", rounded(f.animation)).put("layout", rounded(f.layout))
                        .put("draw", rounded(f.draw)).put("parts", partsJson(byFrame[f].orEmpty()))
                }))
        }

        /** Where the main thread stood in frames whose own work passed one vsync: leaf and nearest app call. */
        fun slowStacks(vsyncMs: Double): Map<String, Int> {
            val out = HashMap<String, Int>()
            for (s in stacks) {
                if ((frameAt(s.atNs) ?: continue).main <= vsyncMs) continue
                fun name(e: StackTraceElement) =
                    e.className.substringAfterLast('.') + "." + e.methodName + ":" + e.lineNumber
                out.merge("all", 1, Int::plus)
                s.trace.firstOrNull()?.let { out.merge("leaf " + name(it), 1, Int::plus) }
                // Every distinct app or Compose call on the stack: inclusive counts.
                s.trace.filter { it.className.startsWith("nl.atlas.") || it.className.startsWith("coil3.") ||
                    it.methodName in LANDMARKS }.map(::name).distinct().forEach { out.merge("in $it", 1, Int::plus) }
            }
            return out
        }
    }

    /** FrameMetrics, vsync times, named parts and blocking GC around one throw, on real clocks. */
    private class Capture(
        private val instrumentation: android.app.Instrumentation, private val activity: MainActivity
    ) : AutoCloseable {
        private val lock = Any()
        private val frames = ArrayList<Frame>()
        private val sections = ArrayList<Section>()
        private val vsyncs = ArrayList<Long>()
        private val lastFrameAt = AtomicLong(SystemClock.uptimeMillis())
        private val thread = HandlerThread("atlas-bench-frames").apply { start() }
        private val listener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            lastFrameAt.set(SystemClock.uptimeMillis())
            fun ms(id: Int) = m.getMetric(id) / 1e6
            if (m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) != 1L) synchronized(lock) {
                frames += Frame(m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
                    ms(FrameMetrics.UNKNOWN_DELAY_DURATION), ms(FrameMetrics.INPUT_HANDLING_DURATION),
                    ms(FrameMetrics.ANIMATION_DURATION), ms(FrameMetrics.LAYOUT_MEASURE_DURATION),
                    ms(FrameMetrics.DRAW_DURATION), ms(FrameMetrics.SYNC_DURATION),
                    ms(FrameMetrics.TOTAL_DURATION), ms(FrameMetrics.DEADLINE),
                    m.getMetric(FrameMetrics.VSYNC_TIMESTAMP), ms(FrameMetrics.COMMAND_ISSUE_DURATION))
            }
        }
        @Volatile private var listening = false
        private val onVsync = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!listening) return
                synchronized(lock) { vsyncs += frameTimeNanos }
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        init {
            instrumentation.runOnMainSync {
                activity.window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
            }
        }

        /** True once nothing was drawn for [quietMs]; false when the screen kept drawing. */
        fun awaitQuiet(quietMs: Long, timeoutMs: Long): Boolean {
            val until = SystemClock.uptimeMillis() + timeoutMs
            val tick = CountDownLatch(1)
            while (SystemClock.uptimeMillis() < until) {
                // A blocked main thread draws nothing either: quiet counts from when it answers.
                val asked = SystemClock.uptimeMillis()
                instrumentation.runOnMainSync { }
                if (SystemClock.uptimeMillis() - asked > quietMs / 3) lastFrameAt.set(SystemClock.uptimeMillis())
                if (SystemClock.uptimeMillis() - lastFrameAt.get() >= quietMs) return true
                tick.await(30, TimeUnit.MILLISECONDS)
            }
            return false
        }

        private fun mainCpuMs(): Double {
            var ns = 0L
            instrumentation.runOnMainSync { ns = android.os.Debug.threadCpuTimeNanos() }
            return ns / 1e6
        }

        fun run(sampleStacks: Boolean, gesture: () -> Unit): Throw {
            val main = Looper.getMainLooper().thread
            val stacks = java.util.Collections.synchronizedList(ArrayList<Stack>())
            synchronized(lock) { frames.clear(); sections.clear(); vsyncs.clear() }
            val began = System.nanoTime()
            lastFrameAt.set(SystemClock.uptimeMillis())
            GridFramePath.sink = { part, wall ->
                val end = System.nanoTime()
                val here = Thread.currentThread() === main
                synchronized(lock) { sections += Section(part, end, wall, here) }
            }
            val active = ArrayList<Interval>()
            GridFramePath.intervalSink = { startNs, ms, budget, mode ->
                synchronized(lock) { active += Interval(startNs, ms, budget, mode) }
            }
            val gcBefore = BlockingGc.read()
            val cpuBefore = mainCpuMs()
            listening = true
            instrumentation.runOnMainSync { Choreographer.getInstance().postFrameCallback(onVsync) }
            val sampler = if (sampleStacks) Executors.newSingleThreadScheduledExecutor().apply {
                scheduleWithFixedDelay({ stacks += Stack(System.nanoTime(), main.stackTrace) }, 0, 4, TimeUnit.MILLISECONDS)
            } else null
            try {
                gesture()
                assertTrue("The fling was still drawing after 12 s", awaitQuiet(300L, 12_000L))
            } finally {
                listening = false
                GridFramePath.sink = null
                GridFramePath.intervalSink = null
                sampler?.shutdownNow()
            }
            val gcAfter = BlockingGc.read()
            val cpu = mainCpuMs() - cpuBefore
            synchronized(lock) {
                val drawn = frames.filter { it.vsyncNs >= began }.sortedBy { it.vsyncNs }
                // The passive callback also ticks while the screen rests: keep the drawn span.
                val from = drawn.firstOrNull()?.vsyncNs ?: 0L
                val to = drawn.lastOrNull()?.vsyncNs ?: 0L
                return Throw(drawn, sections.toList(), vsyncs.filter { it in from..to }
                    .zipWithNext { a, b -> (b - a) / 1e6 }.filter { it > 0 },
                    active.toList(), synchronized(stacks) { stacks.toList() },
                    if (gcBefore == null || gcAfter == null) -1 else gcAfter.timeMs - gcBefore.timeMs,
                    if (gcBefore == null || gcAfter == null) -1 else gcAfter.count - gcBefore.count, cpu)
            }
        }

        override fun close() {
            listening = false
            GridFramePath.sink = null
            GridFramePath.intervalSink = null
            instrumentation.runOnMainSync {
                runCatching { activity.window.removeOnFrameMetricsAvailableListener(listener) }
            }
            thread.quitSafely()
        }
    }

    private companion object {
        const val GRID_TAG = "atlas-timeline-grid"
        const val TILE_TAG = "atlas-timeline-media-"
        const val FIXTURE_FOLDER = "ATLAS-PERF-A2A-547"
        const val FIXTURE_COUNT = 1_000
        const val MEASURED_THROWS = 5

        /** Compose steps worth naming in an inclusive stack count. */
        val LANDMARKS = setOf("performRecompose", "subcompose", "premeasure", "compose", "applyChanges",
            "measureAndLayout", "sendApplyNotifications", "dispatchDraw", "applySemantics", "onRemembered",
            "createAndMeasure", "measureLazyGrid", "disposeUnusedSlotsInTree", "resumeWith")

        fun rounded(n: Number): Double = kotlin.math.round(n.toDouble() * 100.0) / 100.0
        fun pct(part: Int, whole: Int): Double = if (whole == 0) -1.0 else rounded(100.0 * part / whole)
        fun percentile(nums: List<Double>, p: Int): Double =
            if (nums.isEmpty()) -1.0 else nums.sorted()[((nums.size - 1) * p + 50) / 100]
        fun spread(ms: List<Double>) = JSONObject().put("p50", rounded(percentile(ms, 50)))
            .put("p95", rounded(percentile(ms, 95))).put("p99", rounded(percentile(ms, 99)))
            .put("max", rounded(ms.maxOrNull() ?: -1.0))
    }
}
