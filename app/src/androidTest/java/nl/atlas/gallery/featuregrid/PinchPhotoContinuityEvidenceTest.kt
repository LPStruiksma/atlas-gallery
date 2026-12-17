package nl.atlas.gallery.featuregrid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.atlas.gallery.AtlasEvidenceHarness
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.benchmark.BenchmarkReport
import nl.atlas.gallery.featuremedia.MicroDecodeKind
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.microThumbnailDiskKey
import nl.atlas.gallery.featuremedia.microThumbnailMemoryKey
import nl.atlas.gallery.presentationCacheKeyOrNull
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.withAnimatorScale
import nl.atlas.gallery.uiEvidenceDisplayName
import nl.atlas.gallery.uiEvidenceProblem
import nl.atlas.gallery.writeUiEvidenceFile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * #1913: run the existing square timeline with 5,000 uniquely identifiable
 * invented files and a real two-finger journey. PNGs are the same raw
 * Android frames scored by the identity oracle.
 */
@RunWith(AndroidJUnit4::class)
class PinchPhotoContinuityEvidenceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val gridTag = "atlas-timeline-grid"
    private val tilePrefix = "atlas-timeline-media-"
    private val overlay = SemanticsMatcher.expectValue(
        SemanticsProperties.TestTag, "atlas-pinch-cross-layer")
    private val tile = SemanticsMatcher("synthetic timeline photo identity") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(tilePrefix) == true
    }

    private data class Tile(val id: Int, val bounds: Rect)
    private data class Cache(val micro: Set<String>, val sharp: Set<MemoryCache.Key>)
    private data class Capture(val pixels: Bitmap, val clockMs: Long, val elapsedNanos: Long,
        val visible: List<Tile>, val cacheBefore: Cache, val cacheAfter: Cache)
    private data class Decode(val kind: MicroDecodeKind, val startNs: Long, val durationNs: Long)

    @Test fun coldFastPinch() = journey(warm = false)
    @Test fun warmSlowPinch() = journey(warm = true)

    private fun journey(warm: Boolean) = withAnimatorScale("1") {
        val mode = if (warm) "warm-slow" else "cold-fast"
        val dir = File(context.cacheDir, "pinch-1913-$mode-${System.nanoTime()}")
        val photos = makeFixtures(dir)
        val epoch = System.nanoTime().coerceAtLeast(1L)
        val oldEnabled = ThumbnailPipeline.enabled
        val oldProbe = MicroThumbnails.decodeProbe
        val decode = Collections.synchronizedList(mutableListOf<Decode>())
        val report = JSONObject().put("case", mode).put("photos", photos.size)
            .put("viewport", "1080x2340 @450dpi").put("emulator", BenchmarkReport.isEmulator())
            .put("clock", "first destination/no overlay and exactly one virtual vsync later; " +
                "device screenshot/IO elapsed reported separately, not physical +16ms")
        val journeys = JSONArray()
        val mounted = mutableStateOf(false)
        var hasContent = false
        try {
            ThumbnailPipeline.enabled = true
            MicroThumbnails.install(context)
            MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
            check(MicroThumbnails.active) { "the real micro-thumbnail tier is required" }
            val store = checkNotNull(MicroThumbnails.store)
            runBlocking { withTimeout(15_000L) { store.awaitBudget() } }
            val diskKeys = photos.map { checkNotNull(microThumbnailDiskKey(it)) }
            val microKeys = photos.map { checkNotNull(microThumbnailMemoryKey(it, epoch)) }
            check(diskKeys.toSet().size == photos.size && microKeys.toSet().size == photos.size)
            check(diskKeys.none(store::contains)) { "synthetic fixture was not cold at start" }
            check(microKeys.none(MicroThumbnails.memory.evidenceKeys()::contains))
            if (warm) {
                // Use the real disk cache, seeded only from these invented
                // source bytes, then use its normal decoder to prime RAM.
                photos.forEachIndexed { id, photo ->
                    if (!missingOriginal(id)) {
                        val bytes = File(checkNotNull(Uri.parse(photo.uri).path)).readBytes()
                        check(store.write(diskKeys[id], bytes)) { "could not seed synthetic micro $id" }
                    }
                }
                runBlocking {
                    withTimeout(30_000L) {
                        for (id in 0 until 256) if (!missingOriginal(id)) {
                            checkNotNull(MicroThumbnails.load(photos[id], epoch, generate = false))
                        }
                    }
                }
                check(microKeys.take(256).count(MicroThumbnails.memory.evidenceKeys()::contains) >= 240)
            }
            report.put("seeded_ram", microKeys.count(MicroThumbnails.memory.evidenceKeys()::contains))
            MicroThumbnails.decodeProbe = { kind, start, duration -> decode.add(Decode(kind, start, duration)) }
            report.put("memory_before", memory())
            mounted.value = true
            compose.setContent {
                if (mounted.value) AtlasEvidenceHarness(dark = !warm) {
                    CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch) {
                        AtlasTimelineGallery(items = photos, sort = TimelineSort.NEWEST,
                            gridState = rememberLazyGridState(), onOpen = {},
                            viewKey = "pinch-1913-$mode-$epoch", catalogueEpoch = epoch,
                            entryDensity = GridDensity.SMALL, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            hasContent = true
            awaitGrid(7)
            for ((from, to) in listOf(7 to 12, 12 to 28, 28 to 12)) {
                journeys.put(pinch(mode, warm, from, to, photos, epoch))
            }
            // Same-emulator frame metrics are supporting diagnostics. Use
            // an unobserved (no screenshot) scroll and pinch for comparison.
            report.put("frame_metrics", perfComparison(warm))
        } finally {
            compose.mainClock.autoAdvance = true
            MicroThumbnails.decodeProbe = oldProbe
            ThumbnailPipeline.enabled = oldEnabled
            val samples = synchronized(decode) { decode.toList() }
            val byKind = JSONObject()
            for (kind in MicroDecodeKind.entries) {
                byKind.put(kind.name.lowercase(), milliseconds(samples.filter { it.kind == kind }
                    .map { it.durationNs / 1e6 }))
            }
            report.put("micro_bitmap_decodes", byKind).put("memory_after", memory())
            for (i in 0 until journeys.length()) {
                val turn = journeys.getJSONObject(i)
                val from = turn.getLong("held_start_ns")
                val to = turn.getLong("held_end_ns")
                turn.put("micro_decode_starts_during_hold", samples.count { it.startNs in from until to })
            }
            try {
                // Each line fits Android's logcat ceiling and survives the
                // standard instrumentation output, which only pulls allowlisted
                // JSON filenames and the numbered PNGs from this directory.
                evidenceLine(mode, "summary", report)
                for (i in 0 until journeys.length()) {
                    val turn = journeys.getJSONObject(i)
                    val path = turn.getString("path")
                    for (phase in listOf("hold_target", "first", "plus16")) {
                        evidenceLine(mode, "$path:$phase", turn.getJSONObject(phase))
                    }
                    evidenceLine(mode, "$path:timing", JSONObject()
                        .put("capture_gap_ms", turn.getDouble("settled_device_capture_gap_ms"))
                        .put("micro_decode_starts_during_hold", turn.getInt("micro_decode_starts_during_hold")))
                }
                report.put("transitions", journeys)
                writeUiEvidenceFile("pinch-1913-$mode.json", report.toString(2).encodeToByteArray())
            } finally {
                // Unmount before removing just this fixture's sources/micro
                // files. Never clear another test's store or change a grant
                // through the owner/device/MediaStore surface.
                if (hasContent) {
                    compose.runOnIdle { mounted.value = false }
                    compose.waitForIdle()
                }
                photos.forEach { photo ->
                    microThumbnailDiskKey(photo)?.let { MicroThumbnails.store?.remove(it) }
                }
                dir.deleteRecursively()
            }
        }
        check(journeys.length() == 3)
        for (i in 0 until journeys.length()) {
            val transition = journeys.getJSONObject(i)
            check(transition.getInt("micro_decode_starts_during_hold") == 0) {
                "decoder started during the held gesture: $transition"
            }
            for (name in listOf("hold_target", "first", "plus16")) {
                val frame = transition.getJSONObject(name)
                check(frame.getInt("wrong_id") == 0 && frame.getInt("eligible_blank") == 0) {
                    "wrong or blank cache-eligible photo on $mode $name: $frame"
                }
                check(frame.getInt("correct_photo") > 0) { "no photos painted on $mode $name: $frame" }
                if (warm) check(frame.getInt("eligible_micro") > 0) {
                    "warm $name did not exercise the micro tier: $frame"
                }
            }
        }
    }

    private fun evidenceLine(mode: String, phase: String, json: JSONObject) {
        val line = "1913-pinch-photo $mode $phase json $json"
        println("${BenchmarkReport.TAG} $line")
        Log.i(BenchmarkReport.TAG, line)
    }

    private fun foundColumns(columns: Int) = compose.onAllNodes(SemanticsMatcher.expectValue(
        SemanticsProperties.StateDescription, "$columns columns"))
        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun crossShown() = compose.onAllNodes(overlay, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun awaitGrid(columns: Int) = compose.awaitThat("$columns columns and cached cross geometry") {
        foundColumns(columns) && compose.onAllNodes(
            SemanticsMatcher.expectValue(CrossNeighboursPlanned, true))
            .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    }

    private fun tiles(): List<Tile> = compose.onAllNodes(tile, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .mapNotNull { node ->
            val bounds = node.boundsInWindow
            val id = node.config.getOrNull(SemanticsProperties.TestTag)
                ?.removePrefix(tilePrefix)?.toIntOrNull()
            if (id == null) null else Tile(id, bounds)
        }

    private fun originOffset(): Offset {
        val screen = IntArray(2)
        val window = IntArray(2)
        instrumentation.runOnMainSync {
            val decor = compose.activity.window.decorView
            decor.getLocationOnScreen(screen)
            decor.getLocationInWindow(window)
        }
        return Offset((screen[0] - window[0]).toFloat(), (screen[1] - window[1]).toFloat())
    }

    private fun pinch(mode: String, warm: Boolean, from: Int, to: Int,
        photos: List<MediaRecord>, epoch: Long): JSONObject {
        awaitGrid(from)
        val n = if (warm) 14 else 4
        val grid = compose.onNodeWithTag(gridTag)
        val bounds = grid.fetchSemanticsNode().boundsInWindow
        val focus = tiles().filter { it.bounds.width >= 23f && it.bounds.height >= 23f }
            .minBy { (it.bounds.center - Offset(bounds.right - bounds.width * .09f,
            bounds.top + bounds.height * .45f)).getDistance() }.bounds.center - bounds.topLeft
        val screenOrigin = originOffset()
        val sharper = listOf(from, to).map { columns ->
            val gap = (3f * context.resources.displayMetrics.density).roundToInt()
            val side = GridViewportGeometry(bounds.width.roundToInt(), bounds.height.roundToInt(),
                gap, gap, photos.size).cellSidePx(columns)
            gridPreviewRequestPixels(side, side)
        }.distinct()
        val fromSpan = 200f
        var span = fromSpan
        fun move(stops: Float, steps: Int) {
            val start = span
            val end = fromSpan * 1.5f.pow(-stops)
            for (i in 1..steps) {
                val step = start + (end - start) * i / steps
                grid.performTouchInput {
                    moveTo(0, focus - Offset(0f, step))
                    moveTo(1, focus + Offset(0f, step))
                }
            }
            span = end
        }
        val direction = if (to > from) 1 else -1
        val shots = ArrayList<Capture>(4)
        val heldStart: Long
        val heldEnd: Long
        try {
            grid.performTouchInput { down(0, focus - Offset(0f, span)); down(1, focus + Offset(0f, span)) }
            move(.50f * direction, n)
            check(crossShown()) { "real two-finger input did not activate cross layers at $from->$to" }
            // A fractional blend has no single correct colour where the
            // layers overlap. Capture it, then probe near the exact stop.
            heldStart = System.nanoTime()
            shots += capture(emptyList())
            move(direction.toFloat(), n)
            check(crossShown()) { "overlay absent while fingers are still down at $from->$to" }
            shots += capture(emptyList())
            heldEnd = System.nanoTime()

            compose.mainClock.autoAdvance = false
            grid.performTouchInput { up(0); up(1) }
            repeat(60) {
                if (shots.size < 3) {
                    compose.mainClock.advanceTimeByFrame()
                    compose.waitForIdle()
                    if (!crossShown()) {
                        // Never advance through a blank/incorrect layout and
                        // call a later image the first frame.
                        check(foundColumns(to)) { "first no-overlay frame did not show $to columns" }
                        shots += capture(tiles())
                    }
                }
            }
            check(shots.size == 3) { "did not capture the first settled $to-column frame" }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            check(foundColumns(to) && !crossShown())
            shots += capture(tiles())
            check(shots[3].clockMs - shots[2].clockMs == 16L) { "not an adjacent virtual frame" }
            compose.mainClock.autoAdvance = true

            // At the integer stop the ghost is at its rest pose and the same
            // committed cell map applies. Verify exact tile IDs, independently
            // of matching colours elsewhere on the screen. A partial blend is
            // preserved separately and isn't scored against a single layer.
            val report = JSONObject().put("path", "$from->$to").put("held_start_ns", heldStart)
                .put("settled_device_capture_gap_ms", (shots[3].elapsedNanos - shots[2].elapsedNanos) / 1e6)
                .put("held_end_ns", heldEnd)
                .put("hold_target", score(shots[1], shots[2].visible, photos, epoch, sharper, screenOrigin))
                .put("first", score(shots[2], shots[2].visible, photos, epoch, sharper, screenOrigin))
                .put("plus16", score(shots[3], shots[3].visible, photos, epoch, sharper, screenOrigin))
            return report
        } finally {
            compose.mainClock.autoAdvance = true
            val names = listOf("blend", "held-target", "first", "plus16")
            try {
                for ((index, shot) in shots.withIndex()) {
                    val bytes = ByteArrayOutputStream()
                    check(shot.pixels.compress(Bitmap.CompressFormat.PNG, 100, bytes))
                    val problem = uiEvidenceProblem(shot.pixels)
                    val filename = "pinch-1913-$mode-$from-$to-${names[index]}.png"
                    // Keep a blank/wrong-sized frame as forensics, not a passing UI capture.
                    if (problem != null) Log.w(BenchmarkReport.TAG, "1913 $filename: $problem")
                    writeUiEvidenceFile(uiEvidenceDisplayName(
                        if (problem == null) filename else "diagnostic-$filename"), bytes.toByteArray())
                }
            } finally {
                shots.forEach { it.pixels.recycle() }
            }
        }
    }

    private fun snapshot() = Cache(MicroThumbnails.memory.evidenceKeys(),
        SingletonImageLoader.get(context).memoryCache?.keys?.toSet().orEmpty())

    private fun capture(visible: List<Tile>): Capture {
        val before = snapshot()
        val elapsed = System.nanoTime()
        val shot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        val after = snapshot()
        val pixels = if (shot.config == Bitmap.Config.HARDWARE) {
            checkNotNull(shot.copy(Bitmap.Config.ARGB_8888, false)).also { shot.recycle() }
        } else shot
        check(pixels.width == 1080 && pixels.height == 2340)
        return Capture(pixels, compose.mainClock.currentTime, elapsed, visible, before, after)
    }

    private fun score(shot: Capture, visible: List<Tile>, photos: List<MediaRecord>, epoch: Long,
        sharper: List<Int>, offset: Offset): JSONObject {
        var right = 0
        var wrong = 0
        var blank = 0
        var micro = 0
        var sharp = 0
        var missed = 0
        var failed = 0
        var changed = 0
        val examples = JSONArray()
        val inFrame = visible.filter { tile ->
            val r = tile.bounds.translate(offset)
            r.width >= 23f && r.height >= 23f && kotlin.math.abs(r.width - r.height) <= 2f &&
                r.left >= 0f && r.top >= 0f && r.right < shot.pixels.width && r.bottom < shot.pixels.height
        }.distinctBy { it.id }
        check(inFrame.size >= 24) { "coverage sample is not a real populated viewport" }
        for (tile in inFrame) {
            val media = photos[tile.id]
            val key = checkNotNull(microThumbnailMemoryKey(media, epoch))
            val sharpKeys = sharper.map { MemoryCache.Key(checkNotNull(media.presentationCacheKeyOrNull(it, epoch))) }
            val hasMicro = key in shot.cacheBefore.micro && key in shot.cacheAfter.micro
            val hasSharp = sharpKeys.any { it in shot.cacheBefore.sharp && it in shot.cacheAfter.sharp }
            val cacheChanged = (key in shot.cacheBefore.micro) != (key in shot.cacheAfter.micro) ||
                sharpKeys.any { (it in shot.cacheBefore.sharp) != (it in shot.cacheAfter.sharp) }
            if (hasMicro) micro++
            if (hasSharp) sharp++
            if (cacheChanged) changed++
            val observed = readId(shot.pixels, tile.bounds.translate(offset))
            when {
                observed == tile.id -> right++
                observed != null -> {
                    wrong++
                    if (examples.length() < 12) examples.put("${tile.id}:wrong:$observed")
                }
                hasMicro || hasSharp -> {
                    blank++
                    if (examples.length() < 12) examples.put("${tile.id}:eligible_blank")
                }
                cacheChanged -> Unit // real IO raced the screenshot: neither success nor known miss
                else -> { missed++; if (missingOriginal(tile.id)) failed++ }
            }
        }
        return JSONObject().put("visible_full_tiles", inFrame.size).put("excluded_partial_tiles",
            visible.size - inFrame.size)
            .put("eligible_micro", micro).put("eligible_sharp", sharp).put("correct_photo", right)
            .put("wrong_id", wrong).put("eligible_blank", blank).put("genuine_ram_miss", missed)
            .put("intentional_failed_source", failed).put("cache_changed_during_capture", changed)
            .put("examples", examples).put("clock_ms", shot.clockMs).put("uptime_ns", shot.elapsedNanos)
    }

    private fun perfComparison(warm: Boolean): JSONObject {
        awaitGrid(12)
        val grid = compose.onNodeWithTag(gridTag)
        val scroll = frameTimes { grid.performTouchInput { swipeUp() } }
        awaitGrid(12)
        val center = grid.fetchSemanticsNode().boundsInWindow.center -
            grid.fetchSemanticsNode().boundsInWindow.topLeft
        val pinch = frameTimes {
            grid.performTouchInput {
                down(0, center - Offset(0f, 200f))
                down(1, center + Offset(0f, 200f))
            }
            val steps = if (warm) 12 else 4
            for (i in 1..steps) grid.performTouchInput {
                val span = 200f - 68f * i / steps
                moveTo(0, center - Offset(0f, span))
                moveTo(1, center + Offset(0f, span))
            }
            grid.performTouchInput { up(0); up(1) }
            awaitGrid(28)
        }
        val scrollP90 = BenchmarkReport.percentile(scroll.toDoubleArray(), 90.0)
        val pinchP90 = BenchmarkReport.percentile(pinch.toDoubleArray(), 90.0)
        check(scroll.isNotEmpty() && pinch.isNotEmpty()) { "missing real Android frame metrics" }
        return JSONObject().put("scroll", milliseconds(scroll)).put("pinch", milliseconds(pinch))
            .put("two_x_scroll_or_50ms", maxOf(scrollP90 * 2, 50.0))
            .put("within_existing_pinch_relative_budget", pinchP90 <= maxOf(scrollP90 * 2, 50.0))
            .put("perf_a1a_process_cold", "separate CI proof; this in-process gesture is not a substitute")
    }

    private fun frameTimes(action: () -> Unit): List<Double> {
        val samples = Collections.synchronizedList(mutableListOf<Double>())
        val thread = HandlerThread("frame-metrics-1913").apply { start() }
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val nanos = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            if (nanos > 0) samples.add(nanos / 1e6)
        }
        val window = compose.activity.window
        try {
            window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
            action()
            compose.waitForIdle()
        } finally {
            window.removeOnFrameMetricsAvailableListener(listener)
            thread.quitSafely()
            thread.join(2_000L)
        }
        return synchronized(samples) { samples.toList() }
    }

    private fun milliseconds(values: List<Double>) = JSONObject().put("count", values.size).also {
        if (values.isNotEmpty()) {
            for (p in listOf(50, 90, 95)) it.put("p${p}_ms",
                BenchmarkReport.round1(BenchmarkReport.percentile(values.toDoubleArray(), p.toDouble())))
            it.put("over_16_7ms", values.count { value -> value > 16.7 })
        }
    }

    private fun memory(): JSONObject {
        val heap = Runtime.getRuntime()
        return JSONObject().put("java_heap_bytes", heap.totalMemory() - heap.freeMemory())
            .put("native_heap_bytes", Debug.getNativeHeapAllocatedSize())
            .put("pss_kb", Debug.getPss())
    }

    private fun makeFixtures(dir: File): List<MediaRecord> {
        check(dir.mkdirs()) { "synthetic sandbox was not created" }
        val image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint()
        return try {
            (0 until 5_000).map { id ->
                val file = File(dir, "$id.jpg")
                if (!missingOriginal(id)) {
                    val code = marker(id)
                    for (i in 0 until 16) {
                        val left = (i % 4 * 16).toFloat()
                        val top = (i / 4 * 16).toFloat()
                        paint.color = if (code and (1 shl i) == 0) Color.rgb(32, 90, 222)
                            else Color.rgb(235, 117, 25)
                        canvas.drawRect(left, top, left + 16f, top + 16f, paint)
                    }
                    file.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
                }
                MediaRecord(id.toLong(), Uri.fromFile(file).toString(), "Invented $id", "DCIM/ATLAS-TEST/",
                    file.length(), 1_700_000_000_000L - (id / 160L) * 86_400_000L, false,
                    providerVersion = "synthetic-pinch-1913-${dir.name}", generationModified = 1L,
                    widthPixels = 64, heightPixels = 64)
            }
        } finally { image.recycle() }
    }

    private fun missingOriginal(id: Int) = id % 127 == 63

    private fun marker(id: Int): Int =
        id or ((((id xor (id shr 3) xor (id shr 6)) * 5 + 3) and 7) shl 13)

    private fun readId(image: Bitmap, box: Rect): Int? {
        var bits = 0
        for (i in 0 until 16) {
            val x = (box.left + box.width * ((i % 4 + .5f) / 4f)).toInt()
            val y = (box.top + box.height * ((i / 4 + .5f) / 4f)).toInt()
            if (x !in 0 until image.width || y !in 0 until image.height) return null
            val c = image.getPixel(x, y)
            val delta = Color.red(c) - Color.blue(c)
            if (delta > 90) bits = bits or (1 shl i) else if (delta > -90) return null
        }
        val id = bits and 8191
        return id.takeIf { it < 5_000 && marker(it) == bits }
    }
}
