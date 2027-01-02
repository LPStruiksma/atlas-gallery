package nl.atlas.gallery.featuregrid

import androidx.compose.ui.test.hasTestTag
import kotlin.math.abs
import nl.atlas.gallery.redrawResumedWindows
import androidx.compose.ui.graphics.toPixelMap
import nl.atlas.gallery.testkit.captureWhole
import nl.atlas.gallery.testkit.awaitScreenStill
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.AtlasEvidenceHarness
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.benchmark.BenchmarkReport
import nl.atlas.gallery.displayAspectRatioOrNull
import nl.atlas.gallery.saveUiEvidence
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import coil3.SingletonImageLoader
import nl.atlas.gallery.featuremedia.MicroThumbnails

/**
 * BRAND-L8 (#661) rendered proof on the S24+ frame with invented, locally
 * drawn images (never real photos): the three real-shape day stops in light
 * and dark, panoramas, tall portraits and videos mixed in, day headings at
 * 100 % and 200 % font, selection, the held sphere, a pinch between day stops
 * that keeps the pinched photo, and fling frame times on a 150k library.
 * Month and year squares are unchanged; their proof is MonthYearOverviewEvidenceTest.
 */
@RunWith(AndroidJUnit4::class)
class DayRowsEvidenceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The screenshot/gesture tests keep their virtual Compose clock. The
    // benchmark must launch its own Activity with the normal Android frame clock.
    private val clockRule = TestRule { base, description ->
        if (description.methodName == "flingFrameTimesOn150kLibrary") base
        else compose.apply(base, description)
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(clockRule)

    // The sheet's day sample (tools/design/lapis_screens.py DAY_RATIOS): a 4.2
    // panorama, 0.45 and 0.56 portraits, squares and landscapes.
    private val ratios = floatArrayOf(1.5f, 0.75f, 1.0f, 4.2f, 0.56f, 1.33f, 1.78f, 0.8f,
        1.5f, 0.45f, 1.0f, 1.33f, 2.4f, 0.75f, 1.5f, 1.0f)

    /**
     * Each image is a hue with a 4 px white frame and a diagonal: a crop would
     * cut the frame, a letterbox would show bars beside it. Nine a day, too few for a large photo.
     */
    private fun fixtures(count: Int, distinct: Int = minOf(count, ratios.size * 4), perDay: Int = 9): List<MediaRecord> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "atlas-l8-661").apply { mkdirs() }
        val frame = Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 8f }
        val sizes = (0 until distinct).map { i ->
            val ratio = ratios[i % ratios.size]
            val w = if (ratio >= 1f) 240 else (240 * ratio).toInt()
            val h = if (ratio >= 1f) (240 / ratio).toInt() else 240
            val image = File(dir, "l8-$i-${w}x$h.png")
            if (!image.exists()) {
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.HSVToColor(floatArrayOf((i * 37f) % 360f, .5f, .75f)))
                canvas.drawRect(4f, 4f, w - 4f, h - 4f, frame)
                canvas.drawLine(0f, 0f, w.toFloat(), h.toFloat(), frame)
                FileOutputStream(image).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            Triple(image, w, h)
        }
        return (0 until count).map { i ->
            val (file, w, h) = sizes[i % sizes.size]
            val uri = if (sizes.size == count) Uri.fromFile(file).toString()
                else Uri.fromFile(file).buildUpon().fragment("$i").build().toString()
            MediaRecord(i.toLong(), uri, "Day $i", "DCIM/ATLAS-TEST/", 1_000L + i,
                1_700_000_000_000L - (i / perDay) * 86_400_000L, isVideo = i % 9 == 6,
                providerVersion = SYNTHETIC_PROVIDER_VERSION, generationModified = 1L,
                widthPixels = w, heightPixels = h)
        }
    }

    private var stop by mutableStateOf(GalleryZoomStop.LARGE)
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var selected by mutableStateOf<Set<String>?>(null)

    private fun show(items: List<MediaRecord>, sphere: Boolean = false) {
        compose.setContent {
            AtlasEvidenceHarness(dark = dark) {
                val base = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                    AtlasRatioGallery(
                        items = items,
                        aspectRatioOf = { it.displayAspectRatioOrNull() },
                        onOpen = {},
                        modifier = Modifier.fillMaxSize(),
                        state = rememberLazyListState(),
                        catalogueEpoch = 661L,
                        onCompactGridRequested = {},
                        selectedMediaUris = selected,
                        onSelectionChange = { selected = it },
                        onMediaToggle = { media ->
                            selected = selected?.let { if (media.uri in it) it - media.uri else it + media.uri }
                        },
                        dayStop = stop,
                        onDayStopChange = { stop = it },
                        dateMillisOf = { it.takenAtMillis },
                        fastScrollAlwaysShown = sphere
                    )
                }
            }
        }
    }

    private val tile = SemanticsMatcher("day tile") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("atlas-ratio-media-") == true
    }

    private fun awaitStop(expected: GalleryZoomStop) {
        compose.waitUntil(30_000L) {
            compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
                dayStopDescription(expected))).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(tile).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    /**
     * Before a capture: every tile fully inside the list has drawn its photo.
     * The sample point (3/4 across, 1/4 down) is off the fixture's diagonal
     * stripe, so a loaded tile shows its colour there, never the ground.
     */
    private fun captureWhenTilesDrawn(name: String) {
        // #570: an emulator frame can stay stale; redraw at most every 500 ms.
        var lastRedraw = android.os.SystemClock.uptimeMillis()
        compose.waitUntil(30_000L) {
            val list = compose.onAllNodes(hasTestTag("atlas-ratio-gallery"))
                .fetchSemanticsNodes().firstOrNull()?.boundsInRoot ?: return@waitUntil false
            val nodes = compose.onAllNodes(tile).fetchSemanticsNodes()
            nodes.indices.all { i ->
                val b = nodes[i].boundsInRoot
                val inside = b.left >= list.left - 0.5f && b.right <= list.right + 0.5f &&
                    b.top >= list.top - 0.5f && b.bottom <= list.bottom + 0.5f &&
                    b.height >= nodes[i].size.height - 1f
                if (!inside) return@all true
                val px = compose.onAllNodes(tile)[i].captureWhole().toPixelMap()
                // A 5x5 grid, not one point: the held sphere, a selection circle or
                // the frame can cover any single spot. A placeholder is grey all over.
                val coloured = (1..5).sumOf { gx ->
                    (1..5).count { gy ->
                        val c = px[px.width * gx / 6, px.height * gy / 6]
                        abs(c.red - c.green) >= 0.06f || abs(c.green - c.blue) >= 0.06f
                    }
                }
                coloured >= 13
            }.also {
                val now = android.os.SystemClock.uptimeMillis()
                if (!it && now - lastRedraw >= 500L) { lastRedraw = now; redrawResumedWindows() }
            }
        }
        compose.awaitScreenStill(name)
        saveUiEvidence(name)
    }

    /** Every composed tile has its photo's shape (whole pixels aside) and fits the screen. */
    private fun assertRealShapes(items: List<MediaRecord>, label: String): Int {
        val width = compose.onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode().size.width
        val nodes = compose.onAllNodes(tile).fetchSemanticsNodes()
        for (node in nodes) {
            val id = node.config[SemanticsProperties.TestTag].removePrefix("atlas-ratio-media-")
                .substringBefore('-').toInt()
            val ratio = checkNotNull(items[id].displayAspectRatioOrNull())
            val size = node.size
            assertTrue("$label tile $id within the screen", size.width <= width)
            assertEquals("$label tile $id keeps its ${"%.2f".format(ratio)} shape", ratio.toDouble(),
                size.width.toDouble() / size.height, ratio * 0.02 + 2.0 / size.height)
        }
        return nodes.size
    }

    @Test fun dayStopsShowWholePhotosAtTheirRealShape() {
        val items = fixtures(144)
        show(items)
        for (theme in listOf(false, true)) {
            dark = theme
            for (each in listOf(GalleryZoomStop.ORIGINAL, GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM)) {
                stop = each
                awaitStop(each)
                val shown = assertRealShapes(items, "$each")
                assertTrue("$each shows photos", shown > 0)
                captureWhenTilesDrawn("brand-l8-${each.name.lowercase()}-${if (theme) "dark" else "light"}.png")
            }
        }
        // Panorama (item 3) and the tall 0.45 portrait (item 9) at ORIGINAL: full width / centred.
        dark = false
        stop = GalleryZoomStop.ORIGINAL
        awaitStop(GalleryZoomStop.ORIGINAL)
        val gallery = compose.onNodeWithTag("atlas-ratio-gallery")
        gallery.performScrollToNodeTagged("atlas-ratio-media-9-photo")
        val root = gallery.fetchSemanticsNode().boundsInRoot
        val tall = compose.onNodeWithTag("atlas-ratio-media-9-photo").fetchSemanticsNode().boundsInRoot
        assertTrue("tall portrait is narrower than the screen", tall.width < root.width * 0.9f)
        assertEquals("tall portrait is centred", tall.left - root.left, root.right - tall.right, 3f)
        captureWhenTilesDrawn("brand-l8-original-tall-portrait.png")
        stop = GalleryZoomStop.LARGE
        awaitStop(GalleryZoomStop.LARGE)
        gallery.performScrollToNodeTagged("atlas-ratio-media-3-photo")
        val pano = compose.onNodeWithTag("atlas-ratio-media-3-photo").fetchSemanticsNode().boundsInRoot
        val margins = with(compose.density) { (2 * DAY_INSET_DP).dp.toPx() }
        assertEquals("panorama takes one full row between the page's margins", root.width - margins, pano.width, 3f)
        captureWhenTilesDrawn("brand-l8-large-panorama.png")
    }

    /** #2028: 24 photos and 3 videos a day; the first landscape photo opens it, as wide as the page. */
    @Test fun aBigDayOpensWithOneLargePhoto() {
        show(fixtures(81, perDay = 27))
        for (each in listOf(GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM)) for (theme in listOf(false, true)) {
            dark = theme
            stop = each
            awaitStop(each)
            val root = compose.onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode().boundsInRoot
            val hero = compose.onNodeWithTag("atlas-ratio-media-0-photo").fetchSemanticsNode().boundsInRoot
            val dp = compose.density.density
            assertEquals("$each hero width", root.width - 2 * DAY_INSET_DP * dp, hero.width, 3f)
            assertEquals("$each hero height", (if (each == GalleryZoomStop.LARGE) 228f else 180f) * dp, hero.height, 3f)
            captureWhenTilesDrawn("day-2028-${each.name.lowercase()}-${if (theme) "dark" else "light"}.png")
        }
        dark = false
        selected = setOf("not here")
        compose.onNodeWithTag("atlas-ratio-media-0-photo").performClick()
        compose.waitUntil(10_000L) { selected?.size == 2 }
        captureWhenTilesDrawn("day-2028-hero-selected.png")
    }

    @Test fun headingsSelectionAndSphereAtLargeFontAndBothThemes() {
        val items = fixtures(144)
        show(items, sphere = true)
        selected = setOf(items[1].uri, items[4].uri, items[10].uri)
        for ((theme, scale) in listOf(false to 1f, true to 2f)) {
            dark = theme
            fontScale = scale
            stop = GalleryZoomStop.LARGE
            awaitStop(GalleryZoomStop.LARGE)
            val heading = compose.onAllNodes(SemanticsMatcher("heading") {
                it.config.getOrNull(SemanticsProperties.TestTag) == "atlas-day-heading"
            }).fetchSemanticsNodes()
            assertTrue("day headings are drawn", heading.isNotEmpty())
            compose.onNodeWithTag("atlas-ratio-media-1-photo")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
            compose.onNodeWithTag("atlas-ratio-media-2-photo")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
            captureWhenTilesDrawn("brand-l8-large-selection-${if (theme) "dark-200" else "light-100"}.png")
        }
    }

    @Test fun pinchBetweenDayStopsKeepsThePinchedPhoto() {
        val items = fixtures(144)
        show(items)
        stop = GalleryZoomStop.MEDIUM
        awaitStop(GalleryZoomStop.MEDIUM)
        val gallery = compose.onNodeWithTag("atlas-ratio-gallery")
        val root = gallery.fetchSemanticsNode().boundsInRoot
        // The photo under the middle of the screen, a third of the way down.
        val midX = root.center.x
        val target = compose.onAllNodes(tile).fetchSemanticsNodes()
            .filter { it.boundsInRoot.top > root.top + root.height * 0.3f &&
                midX in it.boundsInRoot.left..it.boundsInRoot.right }
            .minBy { it.boundsInRoot.top }
        val targetTag = target.config[SemanticsProperties.TestTag]
        val focus = Offset(midX, target.boundsInRoot.center.y) - root.topLeft
        captureWhenTilesDrawn("brand-l8-pinch-1-medium.png")
        // One stop out: a 1.5x spread (GalleryZoomGesture).
        gallery.performTouchInput {
            pinch(start0 = focus - Offset(100f, 0f), end0 = focus - Offset(150f, 0f),
                start1 = focus + Offset(100f, 0f), end1 = focus + Offset(150f, 0f),
                durationMillis = 400L)
        }
        awaitStop(GalleryZoomStop.LARGE)
        compose.waitUntil(10_000L) {
            compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, targetTag))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val after = compose.onNodeWithTag(targetTag).fetchSemanticsNode().boundsInRoot
        assertTrue("the pinched photo stays under the fingers ($focus, now $after)",
            focus.y + root.top in after.top - 2f..after.bottom + 2f)
        captureWhenTilesDrawn("brand-l8-pinch-2-large.png")
    }

    private data class FrameSample(val durationNs: Long, val deadlineNs: Long, val vsyncNs: Long,
        val firstDraw: Boolean, val dropped: Int)

    private class FrameRecorder(private val window: Window, private val refreshBudgetNs: Long) {
        private val thread = HandlerThread("frame-metrics-1440").apply { start() }
        private val handler = Handler(thread.looper)
        private val samples = Collections.synchronizedList(ArrayList<FrameSample>())
        private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
            val deadline = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                metrics.getMetric(FrameMetrics.DEADLINE) else -1L
            samples += FrameSample(metrics.getMetric(FrameMetrics.TOTAL_DURATION),
                if (deadline > 0) deadline else refreshBudgetNs,
                metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
                metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L, dropped)
        }

        private var attached = false

        fun start() {
            samples.clear()
            window.addOnFrameMetricsAvailableListener(listener, handler)
            attached = true
        }

        fun stop(): List<FrameSample> {
            window.removeOnFrameMetricsAvailableListener(listener)
            attached = false
            // Drain the callback queue, not a fixed sleep. Timestamp filtering
            // below also excludes frames begun outside the gesture interval.
            val drained = CountDownLatch(1)
            check(handler.post { drained.countDown() })
            check(drained.await(10, TimeUnit.SECONDS)) { "FrameMetrics handler did not drain" }
            return synchronized(samples) { samples.toList() }
        }

        fun quit() {
            if (attached) window.removeOnFrameMetricsAvailableListener(listener)
            thread.quitSafely()
        }
    }

    private companion object {
        const val MIN_FRAMES = 300
        const val MAX_THROWS = 80
    }

    /**
     * #1440: real uptime, real touchscreen flings, real window render durations.
     * Each arm starts at the top on the same synthetic catalogue with memory
     * caches cleared. Disk cache is not controlled; this is emulator comparison,
     * not the S24+ gate. Jank percentages never fail the emulator test.
     */
    @Test fun flingFrameTimesOn150kLibrary() {
        val items = fixtures(150_000, distinct = 64)
        val report = JSONObject().put("unit", "661-day-rows-fling").put("schema", 2)
            .put("inputs", "150000 synthetic records, 64 distinct images, 1080x2340")
            .put("emulator", BenchmarkReport.isEmulator())
            .put("source", "FrameMetrics TOTAL_DURATION / DEADLINE (refresh-period fallback)")
            .put("cache_policy", "memory cleared per arm; disk cache uncontrolled")
        try {
            for (each in listOf(null, GalleryZoomStop.ORIGINAL, GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM)) {
                val name = each?.name?.lowercase() ?: "squares_4"
                val result = measureArm(items, each, name)
                report.put(name, result)
                assertTrue("$name insufficient usable physical frames: $result",
                    result.getInt("frames") >= MIN_FRAMES)
            }
            val baseline = report.getJSONObject("squares_4").getDouble("jank_pct")
            val deltas = JSONObject()
            for (name in listOf("original", "large", "medium")) {
                deltas.put(name, report.getJSONObject(name).getDouble("jank_pct") - baseline)
            }
            report.put("delta_vs_squares_pp", deltas)
        } finally {
            // Keep completed arms even when a later arm fails to measure.
            println("${BenchmarkReport.TAG} 661-day-rows json $report")
            Log.i(BenchmarkReport.TAG, "661-day-rows json $report")
        }
    }

    private fun measureArm(items: List<MediaRecord>, dayStop: GalleryZoomStop?, name: String): JSONObject {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        SingletonImageLoader.get(instrumentation.targetContext).memoryCache?.clear()
        MicroThumbnails.memory.clear()
        MicroThumbnails.tiny.clear()
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        lateinit var activity: ComponentActivity
        lateinit var list: LazyListState
        lateinit var grid: LazyGridState
        var bounds = Rect.Zero
        var ready = false
        val samples = ArrayList<FrameSample>()
        var throws = 0
        var invalid = 0
        var dropped = 0
        try {
            scenario.onActivity { host ->
                activity = host
                host.setContent {
                    AtlasEvidenceHarness(dark = false) {
                        val modifier = Modifier.fillMaxSize().onGloballyPositioned {
                            bounds = it.boundsInWindow()
                        }
                        if (dayStop == null) {
                            grid = rememberLazyGridState()
                            AtlasTimelineGallery(items = items, sort = TimelineSort.NEWEST,
                                gridState = grid, onOpen = {}, modifier = modifier,
                                viewKey = "661-fling-squares", catalogueEpoch = 661L,
                                entryDensity = GridDensity.MEDIUM,
                                onDisplayedSlots = { ready = it != null })
                        } else {
                            list = rememberLazyListState()
                            AtlasRatioGallery(items = items,
                                aspectRatioOf = { it.displayAspectRatioOrNull() },
                                onOpen = {}, modifier = modifier, state = list,
                                catalogueEpoch = 661L, dayStop = dayStop,
                                dateMillisOf = { it.takenAtMillis },
                                onLayoutReady = { ready = true })
                        }
                    }
                }
            }
            fun visible() = if (dayStop == null) grid.layoutInfo.visibleItemsInfo.size
                else list.layoutInfo.visibleItemsInfo.size
            fun position() = if (dayStop == null) grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset
                else list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
            fun scrolling() = if (dayStop == null) grid.isScrollInProgress else list.isScrollInProgress
            awaitRealFrames("$name catalogue and viewport ready", 120_000L) {
                ready && bounds.width > 0 && bounds.height > 0 && visible() > 0 &&
                    activity.window.decorView.hasWindowFocus() && !scrolling()
            }
            var hz = 0f
            var viewport = Rect.Zero
            val origin = IntArray(2)
            @Suppress("DEPRECATION")
            scenario.onActivity {
                hz = it.windowManager.defaultDisplay.refreshRate
                viewport = bounds
                it.window.decorView.getLocationOnScreen(origin)
            }
            check(hz > 0f) { "$name invalid refresh rate: $hz" }
            val budgetNs = (1_000_000_000.0 / hz).toLong()
            val recorder = FrameRecorder(activity.window, budgetNs)
            try {
                while (samples.size < MIN_FRAMES && throws < MAX_THROWS) {
                    var before = 0 to 0
                    var after = 0 to 0
                    scenario.onActivity { before = position() }
                    recorder.start()
                    val started = System.nanoTime()
                    injectFling(origin[0] + viewport.center.x,
                        origin[1] + viewport.top + viewport.height * .76f,
                        origin[1] + viewport.top + viewport.height * .30f)
                    awaitRealFrames("$name throw ${throws + 1} moved and settled", 30_000L) {
                        position() != before && !scrolling()
                    }
                    val ended = System.nanoTime()
                    val captured = recorder.stop()
                    scenario.onActivity { after = position() }
                    dropped += captured.sumOf { it.dropped }
                    val during = captured.filter { it.vsyncNs in started..ended && !it.firstDraw }
                    val usable = during.filter { it.durationNs >= 0L && it.deadlineNs > 0L }
                    invalid += during.size - usable.size
                    samples.addAll(usable)
                    throws++
                    val round = JSONObject().put("arm", name).put("throw", throws)
                        .put("from", before.toString()).put("to", after.toString())
                        .put("frames", usable.size).put("callbacks", captured.size)
                        .put("dropped_callbacks", captured.sumOf { it.dropped })
                    Log.i(BenchmarkReport.TAG, "661-day-rows throw $round")
                    println("${BenchmarkReport.TAG} 661-day-rows throw $round")
                }
            } finally {
                recorder.quit()
            }
            val ms = samples.map { it.durationNs / 1_000_000.0 }.toDoubleArray()
            val janky = samples.count { it.durationNs > it.deadlineNs }
            return JSONObject().put("frames", ms.size).put("refresh_hz", hz.toDouble())
                .put("refresh_period_ms", budgetNs / 1_000_000.0)
                .put("p50_ms", BenchmarkReport.round1(BenchmarkReport.percentile(ms, 50.0)))
                .put("p90_ms", BenchmarkReport.round1(BenchmarkReport.percentile(ms, 90.0)))
                .put("p99_ms", BenchmarkReport.round1(BenchmarkReport.percentile(ms, 99.0)))
                .put("janky_frames", janky)
                .put("jank_pct", if (ms.isEmpty()) -1.0 else 100.0 * janky / ms.size)
                .put("dropped_callbacks", dropped).put("invalid_frames", invalid)
                .put("throws", throws)
        } finally {
            scenario.close()
        }
    }

    // Poll the actual UI frame clock; require the condition on two successive
    // real frames so the input release has been processed before ending capture.
    private fun awaitRealFrames(label: String, timeoutMs: Long, condition: () -> Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val callback = object : Choreographer.FrameCallback {
            var consecutive = 0
            override fun doFrame(frameTimeNanos: Long) {
                try {
                    consecutive = if (condition()) consecutive + 1 else 0
                    if (consecutive >= 2) done.countDown()
                    else Choreographer.getInstance().postFrameCallback(this)
                } catch (t: Throwable) {
                    failure.set(t)
                    done.countDown()
                }
            }
        }
        instrumentation.runOnMainSync { Choreographer.getInstance().postFrameCallback(callback) }
        try {
            check(done.await(timeoutMs, TimeUnit.MILLISECONDS)) { "Timed out: $label" }
            failure.get()?.let { throw it }
        } finally {
            instrumentation.runOnMainSync { Choreographer.getInstance().removeFrameCallback(callback) }
        }
    }

    // Match the existing PERF-A2A real touchscreen throw: 13 steps, 16 ms apart.
    private fun injectFling(x: Float, startY: Float, endY: Float) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val executor = Executors.newSingleThreadScheduledExecutor()
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val downAt = SystemClock.uptimeMillis()
        try {
            for (step in 0..13) {
                executor.schedule(Runnable {
                    try {
                        if (failure.get() == null) {
                            val action = when (step) {
                                0 -> MotionEvent.ACTION_DOWN
                                13 -> MotionEvent.ACTION_UP
                                else -> MotionEvent.ACTION_MOVE
                            }
                            val y = startY + (endY - startY) * minOf(step, 12) / 12f
                            val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, x, y, 0)
                            try {
                                event.source = InputDevice.SOURCE_TOUCHSCREEN
                                check(automation.injectInputEvent(event, true)) {
                                    "Touch injection refused: step=$step action=$action x=$x y=$y"
                                }
                            } finally { event.recycle() }
                        }
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                    } finally {
                        if (step == 13) done.countDown()
                    }
                }, step * 16L, TimeUnit.MILLISECONDS)
            }
            check(done.await(10, TimeUnit.SECONDS)) { "Real touchscreen fling did not complete" }
            failure.get()?.let { throw it }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performScrollToNodeTagged(tag: String) {
        performScrollToNode(androidx.compose.ui.test.hasTestTag(tag))
        compose.waitForIdle()
    }
}
