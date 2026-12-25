package nl.atlas.gallery

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.graphics.PointF
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.benchmark.BenchmarkReport
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.withAnimatorScale
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.Collections

/**
 * FEEL-1 (#1803): frame-time budget of the five journeys the motion language
 * is judged on (grid fling, grid pinch, viewer swipe, details open/close,
 * filmstrip scrub), on the running Activity with animations ON, plus a
 * screen recording of each. These hide a photo's details first; a sixth (#142)
 * opens it with them, as it opens now, and swipes on.
 *
 * Measurement: the platform's FrameMetrics per drawn frame on the Activity
 * window, in real time: UiAutomation input uses device uptime and the
 * Compose clock is stepped at actual display-frame cadence throughout touch
 * injection and settle. A frame is janky when its TOTAL_DURATION
 * passes its own DEADLINE (API 31+; the frame interval before that). The
 * report is one JSON object written to the UI-evidence folder
 * (`feel1-frame-budget.json`) and logged on `ATLAS_SCALE`.
 *
 * This test is a measurement, not a gate: it fails only when a journey could
 * not run or recorded no frames, never on a jank number. Journeys over the
 * 5 % budget are filed as their own perf units under #119 from the report.
 * Recordings come from `screenrecord`, which drops presented frames on the
 * hosted emulator (atlas-emulator-capture facts, #1471) and, while it runs,
 * makes every frame late (baseline run on #1818: 100 % janky, median 254 ms).
 * So the journeys run twice: first measured with no recorder, then
 * recorded with no measurement. The recordings show the movement, the JSON
 * measures it.
 *
 * Synthetic, locally drawn MediaStore pictures only; removed after the test.
 */
@RunWith(AndroidJUnit4::class)
class Feel1FrameBudgetTest {
    private val fixtures = SyntheticHeaderFixtures(
        // Enough tiles that a fling travels, mixed shapes for the ratio rows.
        sizes = List(90) { if (it % 3 == 0) 120 to 90 else if (it % 3 == 1) 90 to 120 else 100 to 100 },
        folderOf = { "ATLAS-Feel-1803" },
        nameOf = { step, _ -> "IMG_FEEL_1803_$step.png" }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    // The pinch journey changes the saved Pictures density (it can end in the
    // original-ratio rows); the next test in the shard would start there
    // (#1817 run 48461993088: LapisSlabDarkJourneyTest's scrub thumb did not
    // move). Clear it, and the saved sort, before and after this test.
    private val freshPicturesPrefs = object : ExternalResource() {
        private fun clear() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            for (name in listOf("atlas_featuregrid_density", "atlas_media_sort")) {
                context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
            }
        }
        override fun before() = clear()
        override fun after() = clear()
    }

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(freshPicturesPrefs).around(fixtures).around(compose)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val frameMs: Long by lazy {
        val hz = compose.activity.display?.refreshRate ?: 0f
        check(hz > 0f) { "Unknown display refresh rate $hz" }
        (1000f / hz).toLong().coerceAtLeast(1L)
    }

    private class FrameRecorder(private val window: Window) {
        private val thread = HandlerThread("feel1-frame-metrics").apply { start() }
        private val totals = Collections.synchronizedList(ArrayList<Double>())
        private val deadlines = Collections.synchronizedList(ArrayList<Double>())
        @Volatile private var lastFrameAt = 0L
        private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            // Skip the first frame after a window change: it includes layout of the whole tree.
            if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
            lastFrameAt = android.os.SystemClock.uptimeMillis()
            totals += metrics.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000.0
            deadlines += if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                metrics.getMetric(FrameMetrics.DEADLINE) / 1_000_000.0 else 16.7
        }

        /** True once no frame has been drawn for [ms]: the movement has settled. */
        fun quietFor(ms: Long): Boolean =
            android.os.SystemClock.uptimeMillis() - lastFrameAt >= ms

        fun start() {
            totals.clear(); deadlines.clear()
            lastFrameAt = android.os.SystemClock.uptimeMillis()
            window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
        }

        fun frameCount(): Int = synchronized(totals) { totals.size }

        fun stop(): Pair<DoubleArray, DoubleArray> {
            window.removeOnFrameMetricsAvailableListener(listener)
            return synchronized(totals) {
                synchronized(deadlines) { totals.toDoubleArray() to deadlines.toDoubleArray() }
            }
        }

        fun quit() = thread.quitSafely()
    }

    private fun stats(name: String, totals: DoubleArray, deadlines: DoubleArray, minimumFrames: Int): JSONObject {
        val janky = totals.indices.count { totals[it] > deadlines.getOrElse(it) { 16.7 } }
        return JSONObject()
            .put("journey", name)
            .put("frames", totals.size)
            .put("sampled_frames", totals.size)
            .put("expected_min_frames_60hz", minimumFrames)
            .put("sampling", if (totals.size < minimumFrames) "under-sampled" else "complete")
            .put("janky_frames", janky)
            .put("janky_pct", if (totals.isEmpty()) -1.0 else BenchmarkReport.round1(100.0 * janky / totals.size))
            .put("median_ms", BenchmarkReport.round1(BenchmarkReport.percentile(totals, 50.0)))
            .put("p90_ms", BenchmarkReport.round1(BenchmarkReport.percentile(totals, 90.0)))
            .put("p99_ms", BenchmarkReport.round1(BenchmarkReport.percentile(totals, 99.0)))
            .put("median_deadline_ms", BenchmarkReport.round1(BenchmarkReport.percentile(deadlines, 50.0)))
            .put("over_16ms_pct", pctOver(totals, 16.7))
            .put("over_33ms_pct", pctOver(totals, 33.3))
            .put("over_budget", totals.size >= minimumFrames && 100.0 * janky / totals.size > 5.0)
    }

    private fun pctOver(totals: DoubleArray, ms: Double): Double =
        if (totals.isEmpty()) -1.0 else BenchmarkReport.round1(100.0 * totals.count { it > ms } / totals.size)

    /** Starts `screenrecord` into the UI-evidence folder; returns its stop. */
    private fun record(name: String): () -> String {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun run(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand(command)).use { it.readBytes().decodeToString() }.trim()
        run("mkdir -p $UI_EVIDENCE_DEVICE_DIR")
        val path = "$UI_EVIDENCE_DEVICE_DIR/feel1-$name.mp4"
        run("rm -f $path")
        // Not read to the end: the recorder runs until SIGINT finalises the file.
        val recording = automation.executeShellCommand(
            "screenrecord --time-limit 20 --bit-rate 6000000 $path")
        compose.awaitThat("screenrecord is running", 5_000L) {
            run("pidof screenrecord").isNotEmpty()
        }
        return {
            run("pkill -INT screenrecord")
            ParcelFileDescriptor.AutoCloseInputStream(recording).use { it.readBytes() }
            "$path ${run("stat -c %s $path")} bytes"
        }
    }

    private class Journey(
        val name: String, val prepare: () -> Unit,
        val minimumFrames60Hz: Int, val gesture: (FrameRecorder) -> Unit
    )

    /** View-space semantics bounds translated into touchscreen screen coordinates. */
    private fun screenRect(tag: SemanticsMatcher): android.graphics.RectF {
        val bounds = compose.onNode(tag).fetchSemanticsNode().boundsInWindow
        val origin = IntArray(2)
        compose.activity.window.decorView.getLocationOnScreen(origin)
        return android.graphics.RectF(
            origin[0] + bounds.left, origin[1] + bounds.top,
            origin[0] + bounds.right, origin[1] + bounds.bottom
        )
    }

    /** PerfA2's real-uptime UiAutomation injection, generalized for two pointers. */
    private fun injectGesture(paths: List<Pair<PointF, PointF>>, durationMs: Long) {
        require(paths.size in 1..2)
        val automation = instrumentation.uiAutomation
        val downAt = SystemClock.uptimeMillis()
        val steps = ceil(durationMs.toDouble() / frameMs).toInt().coerceAtLeast(2)
        val executor = Executors.newSingleThreadScheduledExecutor()
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val ids = paths.indices.map { index ->
            MotionEvent.PointerProperties().apply {
                id = index
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }.toTypedArray()
        fun inject(action: Int, count: Int, step: Int) {
            val coordinates = Array(count) { index ->
                val (from, to) = paths[index]
                val fraction = step.toFloat() / steps
                MotionEvent.PointerCoords().apply {
                    x = from.x + (to.x - from.x) * fraction
                    y = from.y + (to.y - from.y) * fraction
                    pressure = 1f
                    size = 1f
                }
            }
            val event = MotionEvent.obtain(
                downAt, SystemClock.uptimeMillis(), action, count,
                ids.copyOfRange(0, count), coordinates, 0, 0, 1f, 1f, 0, 0,
                InputDevice.SOURCE_TOUCHSCREEN, 0
            )
            try {
                check(automation.injectInputEvent(event, true)) {
                    "Real touchscreen injection failed at step $step action $action"
                }
            } finally { event.recycle() }
        }
        try {
            for (step in 0..steps) {
                executor.schedule({
                    try {
                        if (failure.get() == null) {
                            when {
                                step == 0 -> {
                                    inject(MotionEvent.ACTION_DOWN, 1, step)
                                    if (paths.size == 2) inject(
                                        MotionEvent.ACTION_POINTER_DOWN or
                                            (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, step
                                    )
                                }
                                step == steps -> {
                                    if (paths.size == 2) inject(
                                        MotionEvent.ACTION_POINTER_UP or
                                            (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, step
                                    )
                                    inject(MotionEvent.ACTION_UP, 1, step)
                                }
                                else -> inject(MotionEvent.ACTION_MOVE, paths.size, step)
                            }
                        }
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                    } finally {
                        if (step == steps) done.countDown()
                    }
                }, step * frameMs, TimeUnit.MILLISECONDS)
            }
            // The test clock is manual during measurement/recording. Advance
            // it at display uptime while UiAutomation injects its real-time
            // events, or touch movement and its rendered frames become detached.
            val gestureDeadline = SystemClock.uptimeMillis() + durationMs + 10_000L
            while (done.count > 0L && SystemClock.uptimeMillis() < gestureDeadline) {
                val tickAt = SystemClock.uptimeMillis()
                compose.mainClock.advanceTimeByFrame()
                val remaining = frameMs - (SystemClock.uptimeMillis() - tickAt)
                if (remaining > 0L) done.await(remaining, TimeUnit.MILLISECONDS)
            }
            check(done.count == 0L) {
                "Real-uptime gesture did not finish in ${durationMs + 10_000L} ms"
            }
            failure.get()?.let { throw it }
        } finally { executor.shutdownNow() }
    }

    private fun swipe(tag: SemanticsMatcher, fromX: Float, fromY: Float,
                      toX: Float, toY: Float, durationMs: Long) {
        val r = screenRect(tag)
        fun point(x: Float, y: Float) = PointF(r.left + r.width() * x, r.top + r.height() * y)
        injectGesture(listOf(point(fromX, fromY) to point(toX, toY)), durationMs)
    }

    /**
     * Ten seconds of the app's own clock, which goes on one frame per turn of this loop. Counted in real time, a
     * slow machine was given up on while a fling still ran: with the screen recorder on, 155 frames of it took
     * 10 s, and it opened the next photos until the end (red once on #2391, the replay green).
     */
    private fun awaitMeasuredSettle(recorder: FrameRecorder, name: String) {
        val clock = compose.mainClock
        val startedAt = clock.currentTime
        val deadline = SystemClock.uptimeMillis() + 60_000L
        // FrameMetrics quiet time alone is insufficient with a manually advanced
        // Compose clock: a fling may still have pending spring frames even when
        // no real window frame has been rendered for 400 ms.
        var quietSince = 0L
        var lastCount = -1
        while (clock.currentTime - startedAt < 10_000L && SystemClock.uptimeMillis() < deadline) {
            // Drive the test clock continuously, but never call Espresso's
            // waitForIdle while real-uptime frame callbacks are arriving:
            // Espresso can time out on an active Choreographer frame stream.
            clock.advanceTimeByFrame()
            val now = SystemClock.uptimeMillis()
            val count = recorder.frameCount()
            if (count != lastCount || !recorder.quietFor(400L)) {
                quietSince = 0L
                lastCount = count
            } else if (count > 0) {
                if (quietSince == 0L) quietSince = now
                if (now - quietSince >= 400L) return
            }
            val remaining = deadline - SystemClock.uptimeMillis()
            if (remaining > 0L) {
                java.util.concurrent.locks.LockSupport.parkNanos(
                    minOf(frameMs, remaining) * 1_000_000L
                )
            }
        }
        error("$name did not settle within ${clock.currentTime - startedAt} ms of the app's clock, " +
            "${SystemClock.uptimeMillis() - deadline + 60_000L} ms of real time; frames=${recorder.frameCount()}")
    }

    /** Measured pass: FrameMetrics only, no screen recorder running. */
    private fun measure(report: JSONArray, recorder: FrameRecorder, journey: Journey) {
        resetToPictures()
        journey.prepare()
        compose.waitForIdle()
        val priorAutoAdvance = compose.mainClock.autoAdvance
        compose.mainClock.autoAdvance = false
        try {
            recorder.start()
            journey.gesture(recorder)
            awaitMeasuredSettle(recorder, journey.name)
            val (totals, deadlines) = recorder.stop()
            val row = stats(journey.name, totals, deadlines, journey.minimumFrames60Hz)
            Log.i(BenchmarkReport.TAG, "feel1 ${journey.name} $row")
            assertTrue("${journey.name} recorded no frames: $row", totals.isNotEmpty())
            report.put(row)
        } catch (failure: Throwable) {
            runCatching { recorder.stop() }
            Log.e(BenchmarkReport.TAG, "feel1 ${journey.name} failed", failure)
            throw AssertionError("FEEL-1 journey ${journey.name} failed: ${Log.getStackTraceString(failure)}", failure)
        } finally {
            compose.mainClock.autoAdvance = priorAutoAdvance
        }
    }

    /** Recorded pass: the same journey on video, not measured. */
    private fun film(recordings: JSONObject, recorder: FrameRecorder, journey: Journey) {
        resetToPictures()
        journey.prepare()
        compose.waitForIdle()
        val stopRecording = record(journey.name)
        var note = "not stopped"
        val priorAutoAdvance = compose.mainClock.autoAdvance
        compose.mainClock.autoAdvance = false
        try {
            // The recorder only serves the settle wait here; its numbers are dropped.
            recorder.start()
            journey.gesture(recorder)
            awaitMeasuredSettle(recorder, "${journey.name} recorded")
            recorder.stop()
            note = stopRecording()
            recordings.put(journey.name, note)
        } catch (failure: Throwable) {
            runCatching { recorder.stop() }
            if (note == "not stopped") runCatching { stopRecording() }
            Log.e(BenchmarkReport.TAG, "feel1 ${journey.name} recording failed", failure)
            throw AssertionError("FEEL-1 recording ${journey.name} failed: ${Log.getStackTraceString(failure)}", failure)
        } finally {
            compose.mainClock.autoAdvance = priorAutoAdvance
        }
    }

    @Test fun fiveJourneysFrameBudgetAndRecordings() = withAnimatorScale("1") {
        val recorder = FrameRecorder(compose.activity.window)
        val report = JSONArray()
        try {
            compose.waitForNode(hasTestTag("atlas-nav-photos"))
            val journeys = listOf(
                Journey("grid-fling", { compose.waitForNode(mediaTile()) }, 30) { recorder ->
                    repeat(3) {
                        swipe(gridMatcher(), .5f, .8f, .5f, .2f, 120L)
                        awaitMeasuredSettle(recorder, "grid fling up")
                    }
                    repeat(2) {
                        swipe(gridMatcher(), .5f, .2f, .5f, .8f, 120L)
                        awaitMeasuredSettle(recorder, "grid fling down")
                    }
                },
                Journey("grid-pinch", { compose.waitForNode(mediaTile()) }, 48) { recorder ->
                    val r = screenRect(gridMatcher())
                    val cx = r.centerX(); val cy = r.centerY()
                    val reach = r.width() * .4f
                    injectGesture(listOf(
                        PointF(cx - reach, cy) to PointF(cx - 40f, cy),
                        PointF(cx + reach, cy) to PointF(cx + 40f, cy)
                    ), 400L)
                    awaitMeasuredSettle(recorder, "pinch in")
                    injectGesture(listOf(
                        PointF(cx - 40f, cy) to PointF(cx - reach, cy),
                        PointF(cx + 40f, cy) to PointF(cx + reach, cy)
                    ), 400L)
                },
                Journey("viewer-swipe", ::openFirstPhoto, 30) { recorder ->
                    repeat(3) {
                        swipe(hasTestTag("atlas-main-pager"), .85f, .5f, .15f, .5f, 160L)
                        awaitMeasuredSettle(recorder, "viewer swipe")
                    }
                },
                Journey("details-open-close", ::openFirstPhoto, 30) { recorder ->
                    swipe(hasTestTag("atlas-main-pager"), .5f, .6f, .5f, .2f, 250L)
                    // Advance the manually driven animation to its rendered
                    // open state before querying the details-sheet semantics.
                    awaitMeasuredSettle(recorder, "details open")
                    compose.waitForNode(hasTestTag("atlas-viewer-details"))
                    // From the handle: the rows under it only scroll (#142).
                    val sheet = screenRect(hasTestTag("atlas-viewer-details"))
                    val handle = screenRect(hasTestTag("atlas-viewer-sheet-handle"))
                    injectGesture(listOf(PointF(sheet.centerX(), handle.centerY()) to
                        PointF(sheet.centerX(), sheet.top + sheet.height() * .9f)), 250L)
                },
                // As a photo opens for a person: its details under it, and there while paging (#142).
                Journey("viewer-sheet-swipe", { compose.waitForNode(mediaTile()) }, 30) { recorder ->
                    compose.onAllNodes(mediaTile())[0].performClick()
                    awaitMeasuredSettle(recorder, "photo opens with its details")
                    compose.waitForNode(hasTestTag("atlas-viewer-details"))
                    repeat(3) {
                        swipe(hasTestTag("atlas-main-pager"), .85f, .25f, .15f, .25f, 160L)
                        awaitMeasuredSettle(recorder, "swipe with details")
                    }
                    assertTrue("the details stay while paging", compose.onAllNodes(hasTestTag("atlas-viewer-details"))
                        .fetchSemanticsNodes().isNotEmpty())
                },
                Journey("filmstrip-scrub", ::openFirstPhoto, 44) { recorder ->
                    swipe(hasTestTag("atlas-filmstrip"), .85f, .5f, .15f, .5f, 140L)
                    awaitMeasuredSettle(recorder, "filmstrip fling")
                    swipe(hasTestTag("atlas-filmstrip"), .2f, .5f, .8f, .5f, 600L)
                }
            )
            journeys.forEach { measure(report, recorder, it) }
            val recordings = JSONObject()
            journeys.forEach { film(recordings, recorder, it) }
            val json = JSONObject()
                .put("unit", "feel-1-1803")
                .put("schema", 3)
                .put("inputs", "90 synthetic MediaStore PNGs, 1080x2340, animator scale 1, real-time clock")
                .put("emulator", BenchmarkReport.isEmulator())
                .put("budget", "janky_pct <= 5 (frame TOTAL_DURATION > its DEADLINE)")
                .put("journeys", report)
                .put("recordings", recordings)
                .put("method", "real-uptime frame-spaced UiAutomation gestures; FrameMetrics until full settle; measured without screenrecord, recorded separately")
            Log.i(BenchmarkReport.TAG, "feel1 json $json")
            println("${BenchmarkReport.TAG} feel1 json $json")
            writeUiEvidenceFile("feel1-frame-budget.json", json.toString(2).toByteArray())
        } finally {
            recorder.quit()
        }
    }

    // A pinch can leave Pictures in the original-ratio rows (atlas-ratio-gallery).
    private fun gridMatcher() = hasTestTag("atlas-timeline-grid") or hasTestTag("atlas-feature-grid") or
        hasTestTag("atlas-ratio-gallery")

    private fun mediaTile() = SemanticsMatcher("synthetic visible media tile") { node ->
        val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
        tag.startsWith("atlas-timeline-media-") || tag.startsWith("atlas-grid-media-") ||
            tag.startsWith("atlas-ratio-media-")
    }

    private fun openFirstPhoto() {
        compose.waitForNode(mediaTile())
        compose.onAllNodes(mediaTile())[0].performClick()
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
        compose.showViewerFullScreen()
        compose.waitForNode(hasTestTag("atlas-filmstrip"))
    }

    /**
     * At 4 columns the 90 fixtures are short enough that grid-fling's second
     * downward drag starts at the top, and a top pull opens the Pictures atlas
     * (the designed gesture). Its month panel then covers the first tiles, so
     * the next journey's tap would land on a month. Close it between journeys.
     */
    private fun closeAtlasMonths() {
        if (compose.onAllNodes(hasTestTag("pictures-atlas-close")).fetchSemanticsNodes().isEmpty()) return
        compose.onNodeWithTag("pictures-atlas-close").performClick()
        compose.awaitThat("atlas months closed", 10_000L) {
            compose.onAllNodes(hasTestTag("pictures-atlas-months")).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun resetToPictures() {
        repeat(5) {
            if (compose.onAllNodes(hasTestTag("atlas-nav-photos")).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithTag("atlas-nav-photos").performClick()
                compose.waitForNode(gridMatcher())
                closeAtlasMonths()
                return
            }
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
        error("Cannot return to Pictures for FEEL-1; ${compose.screenDump("reset")}")
    }
}
