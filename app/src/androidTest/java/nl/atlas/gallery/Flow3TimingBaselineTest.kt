package nl.atlas.gallery

import android.content.Context
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import nl.atlas.gallery.featuregrid.ORIGINAL_PROPORTIONS_ACTION
import nl.atlas.gallery.testkit.assertFullyVisible
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.tap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitThat
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/*
 * FLOW-3 (#593) timing BASELINE arm. Disposable branch from main, never merged:
 * the same timing method, fixture and rules as the candidate's
 * GalleryViewerSharedTransitionJourneyTest.viewerOpenTimingFromSyntheticGridTile,
 * run on main's production code in the same build-apk emulator job type.
 */
@RunWith(AndroidJUnit4::class)
class Flow3TimingBaselineLightTest : Flow3TimingBaselineTest(dark = false)

@RunWith(AndroidJUnit4::class)
class Flow3TimingBaselineDarkTest : Flow3TimingBaselineTest(dark = true)

abstract class Flow3TimingBaselineTest(private val dark: Boolean) {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val fixtures = TestRule { base, description ->
        SyntheticHeaderFixtures(sizes = listOf(4032 to 3024),
            folderOf = { "ATLAS-Flow3-Timing" }).apply(base, description)
    }
    private val mode = if (dark) "dark" else "light"

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(Flow3BaselineNightRule(dark)).around(Flow3BaselineScaleRule()).around(fixtures).around(compose)

    private val tile = SemanticsMatcher("authorized photo tile") { node ->
        val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
        tag.startsWith("atlas-timeline-media-") || tag.startsWith("atlas-grid-media-")
    }

    /**
     * PERF-3 on the actual grid -> MainActivity viewer path, not the isolated
     * GalleryViewer arm switch. Synthetic 12 MP PNG, one first open and four
     * repeats; no cold-cache or physical-device claim. A real touchscreen
     * event is required here because timing a Compose test-kit tap includes
     * its layout preflight and virtual-clock manipulation.
     */
    @Test fun viewerOpenTimingFromSyntheticGridTile() {
        val timingTile = SemanticsMatcher("synthetic 12 MP timing tile") { node ->
            tile.matches(node) && node.config.getOrNull(SemanticsProperties.ContentDescription)
                .orEmpty().any { it.startsWith("IMG_HEADER_FIXTURE_1.") }
        }
        compose.waitForNode(timingTile)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val window = compose.activity.window
        val frames = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, Long>>())
        val dropped = java.util.concurrent.atomic.AtomicInteger()
        val thread = android.os.HandlerThread("flow3-frame-metrics").apply { start() }
        val listener = android.view.Window.OnFrameMetricsAvailableListener { _, metrics, lost ->
            dropped.addAndGet(lost)
            val start = metrics.getMetric(android.view.FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            val duration = metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION)
            if (start > 0L && duration > 0L) frames.add(start to duration)
        }
        data class Open(val start: Long, val end: Long, val first: Long, val sharp: Long,
            val cachedBeforeTap: List<String>, val previewMemoryHit: Boolean?)
        val opens = mutableListOf<Open>()
        val focused = SemanticsMatcher("timing photo with both PERF-3 stamps") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                .any { it.startsWith("Photo viewer: IMG_HEADER_FIXTURE_1.") } &&
                (node.config.getOrNull(ViewerPhotoFirstFrameAtKey) ?: 0L) > 0L &&
                (node.config.getOrNull(ViewerPhotoSharpAtKey) ?: 0L) > 0L
        }
        // #1605 timing diagnostic: which sizes of the timing photo are in the
        // memory cache at the tap (PERF-3 borrows the sharpest one as the
        // first frame), keyed by the photo's own MediaStore URI.
        val fixtureUri = instrumentation.targetContext.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ? AND ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
            arrayOf("IMG_HEADER_FIXTURE_1.%", "Pictures/ATLAS-Flow3-Timing/%"), null
        )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)).toString() else null }
        fun cachedSizes(): List<String> {
            val uri = fixtureUri ?: return listOf("uri-not-found")
            val cache = coil3.SingletonImageLoader.get(instrumentation.targetContext).memoryCache
                ?: return listOf("no-memory-cache")
            val keys = cache.keys.map { it.key }
            val id = uri.substringAfterLast('/')
            val mine = keys.filter { it.startsWith("atlas-media-v2|") &&
                it.contains("|${id.length}:$id|") }.map { it.substringAfterLast('|') }.sorted()
            // Empty: say what the cache holds, so a wrong match is visible.
            return mine.ifEmpty { listOf("none-of-${keys.size}:$uri") +
                keys.filter { it.startsWith("atlas-media-v2|") }.take(2).map { it.take(140) } }
        }
        try {
            instrumentation.runOnMainSync {
                window.addOnFrameMetricsAvailableListener(listener, android.os.Handler(thread.looper))
            }
            repeat(5) {
                // Merged tree: the tile merges its child's description.
                val target = compose.onNode(timingTile).assertFullyVisible()
                compose.waitForIdle()
                val bounds = target.fetchSemanticsNode().boundsInWindow
                val origin = IntArray(2)
                instrumentation.runOnMainSync { window.decorView.getLocationOnScreen(origin) }
                val x = bounds.center.x + origin[0]
                val y = bounds.center.y + origin[1]
                val cachedBeforeTap = cachedSizes()
                val start = System.nanoTime()
                val downAt = android.os.SystemClock.uptimeMillis()
                for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                    val event = android.view.MotionEvent.obtain(
                        downAt, android.os.SystemClock.uptimeMillis(), action, x, y, 0)
                    try {
                        event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                        check(instrumentation.uiAutomation.injectInputEvent(event, true)) {
                            "FLOW-3 real timing tap rejected"
                        }
                    } finally { event.recycle() }
                }
                compose.awaitThat("the tapped synthetic photo has first and sharp callbacks", 60_000L) {
                    compose.onAllNodes(focused, useUnmergedTree = true).fetchSemanticsNodes().size == 1
                }
                val config = compose.onNode(focused, useUnmergedTree = true).fetchSemanticsNode().config
                val first = config[ViewerPhotoFirstFrameAtKey]
                val sharp = config[ViewerPhotoSharpAtKey]
                val previewMemoryHit = config.getOrNull(ViewerPhotoPreviewMemoryHitKey)
                compose.awaitThat("the shared entry overlay has completed") {
                    compose.onAllNodes(hasTestTag("atlas-shared-photo-enter")).fetchSemanticsNodes().isEmpty()
                }
                compose.waitForIdle()
                val end = System.nanoTime()
                assertTrue("PERF-3 callback stamps must belong to this open",
                    first in start..end && sharp in start..end)
                opens += Open(start, end, first, sharp, cachedBeforeTap, previewMemoryHit)
                compose.tap(hasTestTag("atlas-back")) {
                    compose.onAllNodes(hasTestTag("atlas-viewer")).fetchSemanticsNodes().isEmpty()
                }
                // The returning tile is revealed once the exit lands; wait for it
                // (merged tree, as above) instead of sampling the first idle frame.
                compose.awaitThat("the timing tile is shown again after Back") {
                    runCatching { compose.onNode(timingTile).assertIsDisplayed() }.isSuccess
                }
            }
        } finally {
            instrumentation.runOnMainSync { window.removeOnFrameMetricsAvailableListener(listener) }
            thread.quitSafely()
            thread.join(5000L)
            check(!thread.isAlive) { "FLOW-3 frame metrics listener did not stop" }
        }
        val captured = synchronized(frames) { frames.toList() }
        fun ms(ns: Long) = ns / 1e6
        fun p90(values: List<Long>): Double =
            ms(values.sorted()[kotlin.math.ceil(values.size * .90).toInt() - 1])
        for ((index, open) in opens.withIndex()) {
            val durations = captured.filter { (vsync, _) -> vsync in open.start..open.end }
                .map { it.second }
            assertTrue("FLOW-3 open " + (index + 1) + " has no real Window frame metrics", durations.isNotEmpty())
            val report = org.json.JSONObject()
                .put("theme", mode)
                .put("trial", index + 1)
                .put("cache", if (index == 0) "first_open_grid_visible" else "repeat_same_photo")
                .put("first_callback_ms", ms(open.first - open.start))
                .put("sharp_2400_callback_ms", ms(open.sharp - open.start))
                .put("frame_count", durations.size)
                .put("frame_p90_ms", p90(durations))
                .put("frame_total_ms", org.json.JSONArray(durations.map { ms(it) }))
                .put("listener_drops_all_trials", dropped.get())
                .put("refresh_hz", compose.activity.display?.refreshRate ?: 0f)
                .put("cached_sizes_before_tap", org.json.JSONArray(open.cachedBeforeTap))
                .put("preview_memory_hit", open.previewMemoryHit?.toString() ?: "not-reported")
            android.util.Log.i("ATLAS_SCALE", "FLOW3_OPEN_TIMING " + report)
            println("FLOW3_OPEN_TIMING " + report)
        }
        assertTrue("Expected five independent open windows", opens.size == 5)
    }
}

private class Flow3BaselineScaleRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val animator = shellBase("settings get global animator_duration_scale").trim()
                val transition = shellBase("settings get global transition_animation_scale").trim()
                shellBase("settings put global animator_duration_scale 1")
                shellBase("settings put global transition_animation_scale 1")
                try { base.evaluate() }
                finally {
                    restoreBase("animator_duration_scale", animator)
                    restoreBase("transition_animation_scale", transition)
                }
            }
        }
}

private fun restoreBase(key: String, oldValue: String) {
    if (oldValue == "null" || oldValue.isBlank())
        shellBase("settings delete global $key")
    else shellBase("settings put global $key $oldValue")
}

private class Flow3BaselineNightRule(private val dark: Boolean) : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val before = shellBase("cmd uimode night").substringAfter(":").trim()
                shellBase("cmd uimode night " + if (dark) "yes" else "no")
                try { base.evaluate() }
                finally {
                    if (before in setOf("yes", "no", "auto"))
                        shellBase("cmd uimode night $before")
                }
            }
        }
}

private fun shellBase(command: String): String {
    val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
        .executeShellCommand(command)
    return ParcelFileDescriptor.AutoCloseInputStream(pfd)
        .use { it.readBytes().decodeToString() }
}
