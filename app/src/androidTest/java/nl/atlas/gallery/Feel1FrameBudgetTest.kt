package nl.atlas.gallery

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
 * screen recording of each.
 *
 * Measurement: the platform's FrameMetrics per drawn frame on the Activity
 * window. Each gesture is stepped: one input step, then one 16 ms Compose
 * frame that is laid out and drawn, and the release settles the same way
 * (as ViewerDetailsMotionFrameTimeTest). With the clock running free the
 * test batched the input and finished animations between drawn frames, so a
 * fling or settle showed only a few frames (Codex on #1817). A frame is janky when its TOTAL_DURATION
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
 * So the five journeys run twice: first measured with no recorder, then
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

    private class FrameRecorder(private val window: Window) {
        private val thread = HandlerThread("feel1-frame-metrics").apply { start() }
        private val totals = Collections.synchronizedList(ArrayList<Double>())
        private val deadlines = Collections.synchronizedList(ArrayList<Double>())
        private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            // Skip the first frame after a window change: it includes layout of the whole tree.
            if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
            totals += metrics.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000.0
            deadlines += if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                metrics.getMetric(FrameMetrics.DEADLINE) / 1_000_000.0 else 16.7
        }

        fun start() {
            totals.clear(); deadlines.clear()
            window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
        }

        fun stop(): Pair<DoubleArray, DoubleArray> {
            window.removeOnFrameMetricsAvailableListener(listener)
            return synchronized(totals) {
                synchronized(deadlines) { totals.toDoubleArray() to deadlines.toDoubleArray() }
            }
        }

        fun quit() = thread.quitSafely()
    }

    private fun stats(name: String, totals: DoubleArray, deadlines: DoubleArray): JSONObject {
        val janky = totals.indices.count { totals[it] > deadlines.getOrElse(it) { 16.7 } }
        return JSONObject()
            .put("journey", name)
            .put("frames", totals.size)
            .put("janky_frames", janky)
            .put("janky_pct", if (totals.isEmpty()) -1.0 else BenchmarkReport.round1(100.0 * janky / totals.size))
            .put("median_ms", BenchmarkReport.round1(BenchmarkReport.percentile(totals, 50.0)))
            .put("p90_ms", BenchmarkReport.round1(BenchmarkReport.percentile(totals, 90.0)))
            .put("p99_ms", BenchmarkReport.round1(BenchmarkReport.percentile(totals, 99.0)))
            .put("median_deadline_ms", BenchmarkReport.round1(BenchmarkReport.percentile(deadlines, 50.0)))
            .put("over_16ms_pct", pctOver(totals, 16.7))
            .put("over_33ms_pct", pctOver(totals, 33.3))
            .put("over_budget", totals.isNotEmpty() && 100.0 * janky / totals.size > 5.0)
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

    private class Journey(val name: String, val prepare: () -> Unit, val gesture: () -> Unit)

    /** Measured pass: FrameMetrics only, no screen recorder running. */
    private fun measure(report: JSONArray, recorder: FrameRecorder, journey: Journey) {
        resetToPictures()
        journey.prepare()
        compose.waitForIdle()
        try {
            recorder.start()
            // The gesture steps every frame of its movement and settle itself.
            journey.gesture()
            val (totals, deadlines) = recorder.stop()
            val row = stats(journey.name, totals, deadlines)
            Log.i(BenchmarkReport.TAG, "feel1 ${journey.name} $row")
            assertTrue("${journey.name} recorded no frames: $row", totals.isNotEmpty())
            report.put(row)
        } catch (failure: Throwable) {
            runCatching { recorder.stop() }
            Log.e(BenchmarkReport.TAG, "feel1 ${journey.name} failed", failure)
            throw AssertionError("FEEL-1 journey ${journey.name} failed: ${Log.getStackTraceString(failure)}", failure)
        }
    }

    /** Recorded pass: the same journey on video, not measured. */
    private fun film(recordings: JSONObject, journey: Journey) {
        resetToPictures()
        journey.prepare()
        compose.waitForIdle()
        val stopRecording = record(journey.name)
        var note = "not stopped"
        try {
            journey.gesture()
            note = stopRecording()
            recordings.put(journey.name, note)
        } catch (failure: Throwable) {
            if (note == "not stopped") runCatching { stopRecording() }
            Log.e(BenchmarkReport.TAG, "feel1 ${journey.name} recording failed", failure)
            throw AssertionError("FEEL-1 recording ${journey.name} failed: ${Log.getStackTraceString(failure)}", failure)
        }
    }

    @Test fun fiveJourneysFrameBudgetAndRecordings() = withAnimatorScale("1") {
        val recorder = FrameRecorder(compose.activity.window)
        val report = JSONArray()
        try {
            compose.waitForNode(hasTestTag("atlas-nav-photos"))
            val journeys = listOf(
                Journey("grid-fling", prepare = { compose.waitForNode(mediaTile()) }) {
                    repeat(3) {
                        stepped(compose.onNode(gridMatcher()), steps = 8, settle = 20,
                            { w, h -> Offset(w / 2, h * .8f) to Offset(w / 2, h * .2f) })
                    }
                    repeat(2) {
                        stepped(compose.onNode(gridMatcher()), steps = 8, settle = 60,
                            { w, h -> Offset(w / 2, h * .2f) to Offset(w / 2, h * .8f) })
                    }
                },
                Journey("grid-pinch", prepare = { compose.waitForNode(mediaTile()) }) {
                    val grid = compose.onNode(gridMatcher()).fetchSemanticsNode().boundsInRoot
                    val mid = grid.center
                    val reach = grid.width * .4f
                    // Pinch in (smaller tiles), then spread back out.
                    stepped(compose.onRoot(), steps = 25, settle = 40,
                        { _, _ -> mid - Offset(reach, 0f) to mid - Offset(40f, 0f) },
                        { _, _ -> mid + Offset(reach, 0f) to mid + Offset(40f, 0f) })
                    stepped(compose.onRoot(), steps = 25, settle = 40,
                        { _, _ -> mid - Offset(40f, 0f) to mid - Offset(reach, 0f) },
                        { _, _ -> mid + Offset(40f, 0f) to mid + Offset(reach, 0f) })
                },
                Journey("viewer-swipe", prepare = ::openFirstPhoto) {
                    repeat(3) {
                        stepped(compose.onNodeWithTag("atlas-main-pager"), steps = 10, settle = 30,
                            { w, h -> Offset(w * .8f, h / 2) to Offset(w * .2f, h / 2) })
                    }
                },
                Journey("details-open-close", prepare = ::openFirstPhoto) {
                    // Start above the filmstrip and action bar (they sit at 80-90 %
                    // of the screen), as ViewerInteractionTest.swipeUpOnPhotoOpensDetails.
                    stepped(compose.onNodeWithTag("atlas-main-pager"), steps = 16, settle = 45,
                        { w, h -> Offset(w / 2, h * .6f) to Offset(w / 2, h * .2f) })
                    compose.waitForNode(hasTestTag("atlas-viewer-details"))
                    stepped(compose.onNodeWithTag("atlas-viewer-details"), steps = 16, settle = 45,
                        { w, h -> Offset(w / 2, h * .2f) to Offset(w / 2, h * .9f) })
                },
                Journey("filmstrip-scrub", prepare = ::openFirstPhoto) {
                    stepped(compose.onNodeWithTag("atlas-filmstrip"), steps = 9, settle = 40,
                        { w, h -> Offset(w * .85f, h / 2) to Offset(w * .15f, h / 2) })
                    stepped(compose.onNodeWithTag("atlas-filmstrip"), steps = 38, settle = 40,
                        { w, h -> Offset(w * .2f, h / 2) to Offset(w * .8f, h / 2) })
                }
            )
            journeys.forEach { measure(report, recorder, it) }
            val recordings = JSONObject()
            journeys.forEach { film(recordings, it) }
            val json = JSONObject()
                .put("unit", "feel-1-1803")
                .put("schema", 3)
                .put("inputs", "90 synthetic MediaStore PNGs, 1080x2340, animator scale 1, Compose clock stepped one drawn 16 ms frame per input or settle step")
                .put("emulator", BenchmarkReport.isEmulator())
                .put("budget", "janky_pct <= 5 (frame TOTAL_DURATION > its DEADLINE)")
                .put("journeys", report)
                .put("recordings", recordings)
                .put("method", "measured pass without screenrecord, then a separate recorded pass")
            Log.i(BenchmarkReport.TAG, "feel1 json $json")
            println("${BenchmarkReport.TAG} feel1 json $json")
            writeUiEvidenceFile("feel1-frame-budget.json", json.toString(2).toByteArray())
        } finally {
            recorder.quit()
        }
    }

    /**
     * One finger per path (start to end in the node's own pixels from its
     * width and height): down, [steps] moves of 16 ms, up, then [settle]
     * frames, each move and settle step followed by one drawn Compose frame.
     */
    private fun stepped(
        node: SemanticsNodeInteraction, steps: Int, settle: Int,
        vararg paths: (Float, Float) -> Pair<Offset, Offset>,
    ) {
        fun frame() {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        compose.mainClock.autoAdvance = false
        try {
            node.performTouchInput {
                paths.forEachIndexed { id, path -> down(id, path(width.toFloat(), height.toFloat()).first) }
            }
            frame()
            for (step in 1..steps) {
                node.performTouchInput {
                    paths.forEachIndexed { id, path ->
                        val (from, to) = path(width.toFloat(), height.toFloat())
                        updatePointerTo(id, from + (to - from) * (step.toFloat() / steps))
                    }
                    move(delayMillis = 16L)
                }
                frame()
            }
            node.performTouchInput { paths.indices.forEach { up(it) } }
            repeat(settle) { frame() }
        } finally {
            compose.mainClock.autoAdvance = true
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
        compose.waitForNode(hasTestTag("atlas-filmstrip"))
    }

    private fun resetToPictures() {
        repeat(5) {
            if (compose.onAllNodes(hasTestTag("atlas-nav-photos")).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithTag("atlas-nav-photos").performClick()
                compose.waitForNode(gridMatcher())
                return
            }
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
        error("Cannot return to Pictures for FEEL-1; ${compose.screenDump("reset")}")
    }
}
