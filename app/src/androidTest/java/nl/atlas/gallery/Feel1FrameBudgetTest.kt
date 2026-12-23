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
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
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
 * window, in real time (the Compose clock runs free, so frames are paced by
 * the display, as on a phone). A frame is janky when its TOTAL_DURATION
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
            journey.gesture()
            // Let flings and settles finish, still measured: done when no
            // frame has been drawn for 400 ms (a static screen draws none).
            compose.awaitThat("${journey.name} settled", 10_000L) { recorder.quietFor(400L) }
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
    private fun film(recordings: JSONObject, recorder: FrameRecorder, journey: Journey) {
        resetToPictures()
        journey.prepare()
        compose.waitForIdle()
        val stopRecording = record(journey.name)
        var note = "not stopped"
        try {
            // The recorder only serves the settle wait here; its numbers are dropped.
            recorder.start()
            journey.gesture()
            compose.awaitThat("${journey.name} settled (recorded)", 10_000L) { recorder.quietFor(400L) }
            recorder.stop()
            note = stopRecording()
            recordings.put(journey.name, note)
        } catch (failure: Throwable) {
            runCatching { recorder.stop() }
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
                        compose.onNode(gridMatcher()).performTouchInput { swipeUp(durationMillis = 120L) }
                    }
                    repeat(2) {
                        compose.onNode(gridMatcher()).performTouchInput {
                            swipe(topCenter.copy(y = height * .2f), bottomCenter.copy(y = height * .8f), 120L)
                        }
                    }
                },
                Journey("grid-pinch", prepare = { compose.waitForNode(mediaTile()) }) {
                    val grid = compose.onNode(gridMatcher()).fetchSemanticsNode().boundsInRoot
                    compose.onRoot().performTouchInput {
                        val mid = grid.center
                        val reach = grid.width * .4f
                        // Pinch in (smaller tiles), then spread back out.
                        pinch(mid - Offset(reach, 0f), mid - Offset(40f, 0f),
                            mid + Offset(reach, 0f), mid + Offset(40f, 0f), 400L)
                    }
                    compose.awaitThat("pinch in settled", 10_000L) { recorder.quietFor(400L) }
                    compose.onRoot().performTouchInput {
                        val mid = grid.center
                        val reach = grid.width * .4f
                        pinch(mid - Offset(40f, 0f), mid - Offset(reach, 0f),
                            mid + Offset(40f, 0f), mid + Offset(reach, 0f), 400L)
                    }
                },
                Journey("viewer-swipe", prepare = ::openFirstPhoto) {
                    repeat(3) {
                        compose.onNodeWithTag("atlas-main-pager").performTouchInput { swipeLeft(durationMillis = 160L) }
                        compose.awaitThat("viewer swipe settled", 10_000L) { recorder.quietFor(400L) }
                    }
                },
                Journey("details-open-close", prepare = ::openFirstPhoto) {
                    // Start above the filmstrip and action bar (they sit at 80-90 %
                    // of the screen), as ViewerInteractionTest.swipeUpOnPhotoOpensDetails.
                    compose.onNodeWithTag("atlas-main-pager").performTouchInput {
                        swipe(center.copy(y = height * .6f), center.copy(y = height * .2f), 250L)
                    }
                    compose.waitForNode(hasTestTag("atlas-viewer-details"))
                    compose.awaitThat("details opened", 10_000L) { recorder.quietFor(400L) }
                    // From the handle: the rows under it only scroll (#142).
                    val handle = compose.onNodeWithTag("atlas-viewer-sheet-handle").fetchSemanticsNode().size.height
                    compose.onNodeWithTag("atlas-viewer-details").performTouchInput {
                        swipe(center.copy(y = handle / 2f), center.copy(y = height * .9f), 250L)
                    }
                },
                // As a photo opens for a person: its details under it, and there while paging (#142).
                Journey("viewer-sheet-swipe", prepare = { compose.waitForNode(mediaTile()) }) {
                    compose.onAllNodes(mediaTile())[0].performClick()
                    compose.waitForNode(hasTestTag("atlas-viewer-details"))
                    compose.awaitThat("photo opened with its details", 10_000L) { recorder.quietFor(400L) }
                    repeat(3) {
                        compose.onNodeWithTag("atlas-main-pager").performTouchInput {
                            swipe(Offset(width * .85f, height * .25f), Offset(width * .15f, height * .25f), 160L)
                        }
                        compose.awaitThat("swipe with details settled", 10_000L) { recorder.quietFor(400L) }
                    }
                    assertTrue("the details stay while paging", compose.onAllNodes(hasTestTag("atlas-viewer-details"))
                        .fetchSemanticsNodes().isNotEmpty())
                },
                Journey("filmstrip-scrub", prepare = ::openFirstPhoto) {
                    compose.onNodeWithTag("atlas-filmstrip").performTouchInput {
                        swipe(centerRight.copy(x = width * .85f), centerLeft.copy(x = width * .15f), 140L)
                    }
                    compose.awaitThat("strip fling settled", 10_000L) { recorder.quietFor(400L) }
                    compose.onNodeWithTag("atlas-filmstrip").performTouchInput {
                        swipe(centerLeft.copy(x = width * .2f), centerRight.copy(x = width * .8f), 600L)
                    }
                }
            )
            journeys.forEach { measure(report, recorder, it) }
            val recordings = JSONObject()
            journeys.forEach { film(recordings, recorder, it) }
            val json = JSONObject()
                .put("unit", "feel-1-1803")
                .put("schema", 2)
                .put("inputs", "90 synthetic MediaStore PNGs, 1080x2340, animator scale 1, real-time clock")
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
