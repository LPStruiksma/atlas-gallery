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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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
import java.time.ZoneId
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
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
    private data class DecodeStart(val kind: MicroDecodeKind, val startNs: Long)
    private class PointerWindow {
        @Volatile var downNs = 0L
        @Volatile var upNs = 0L
    }
    private val observedGesture = AtomicReference<PointerWindow?>()

    // Observe actual Compose delivery at the parent, including DOWN and the
    // last UP; do not infer a quiet window from screenshot boundaries.
    private val observePointerWindow = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val trace = observedGesture.get()
                if (trace != null && trace.downNs == 0L && event.changes.any { it.pressed })
                    trace.downNs = System.nanoTime()
                val after = awaitPointerEvent(PointerEventPass.Final)
                if (trace != null && trace.downNs > 0L && trace.upNs == 0L &&
                    after.changes.none { it.pressed }) trace.upNs = System.nanoTime()
            }
        }
    }

    private fun requireDecoderWitness(durationsNs: List<Long>) {
        check(durationsNs.size >= 12 && durationsNs.all { it > 0L }) {
            "missing real positive micro-decoder calibration samples: ${durationsNs.size}/12"
        }
    }

    @Test fun missingOrInertProbeCannotPassCalibration() {
        for (samples in listOf(emptyList(), List(12) { 0L }, List(11) { 1L })) {
            check(runCatching { requireDecoderWitness(samples) }.isFailure)
        }
        requireDecoderWitness(List(12) { 1L })
    }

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
        val decodeStarts = Collections.synchronizedList(mutableListOf<DecodeStart>())
        val oldStartProbe = MicroThumbnails.decodeStartProbe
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
                        val source = File(checkNotNull(Uri.parse(photo.uri).path))
                        val bytes = if (id < photos.size - 12) source.readBytes() else {
                            val decoded = checkNotNull(android.graphics.BitmapFactory.decodeFile(
                                source.absolutePath, android.graphics.BitmapFactory.Options().apply {
                                    inSampleSize = 12
                                }))
                            val micro = Bitmap.createScaledBitmap(decoded, 128, 128, true)
                            try {
                                ByteArrayOutputStream().also {
                                    check(micro.compress(Bitmap.CompressFormat.JPEG, 80, it))
                                }.toByteArray()
                            } finally {
                                if (micro !== decoded) micro.recycle()
                                decoded.recycle()
                            }
                        }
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
            MicroThumbnails.decodeStartProbe = { kind, start -> decodeStarts.add(DecodeStart(kind, start)) }
            MicroThumbnails.decodeProbe = { kind, start, duration -> decode.add(Decode(kind, start, duration)) }
            report.put("memory_before", memory())
            mounted.value = true
            compose.setContent {
                if (mounted.value) AtlasEvidenceHarness(dark = !warm) {
                    CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch) {
                        AtlasTimelineGallery(items = photos, sort = TimelineSort.NEWEST,
                            gridState = rememberLazyGridState(), onOpen = {},
                            viewKey = "pinch-1913-$mode-$epoch", catalogueEpoch = epoch,
                            entryDensity = GridDensity.SMALL,
                            modifier = Modifier.fillMaxSize().then(observePointerWindow))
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
            // Independently demand live callbacks from 12 untouched fixture
            // identities. Exclude these from the measured journey samples.
            compose.runOnIdle { mounted.value = false }
            compose.waitForIdle()
            hasContent = false
            val controlFrom = System.nanoTime()
            report.put("calibration_started_ns", controlFrom)
            val untouched = (photos.size - 12) until photos.size
            val liveKeys = MicroThumbnails.memory.evidenceKeys()
            check(untouched.none { microKeys[it] in liveKeys })
            check(untouched.all { store.contains(diskKeys[it]) == warm })
            runBlocking {
                withTimeout(20_000L) {
                    for (id in untouched) checkNotNull(
                        MicroThumbnails.load(photos[id], epoch, generate = !warm))
                }
            }
            val controlTo = System.nanoTime()
            val kind = if (warm) MicroDecodeKind.DISK_BITMAP else MicroDecodeKind.SOURCE_BITMAP
            val positive = synchronized(decode) { decode.filter { it.kind == kind &&
                it.startNs in controlFrom until controlTo }.map { it.durationNs } }
            val starts = synchronized(decodeStarts) { decodeStarts.count { it.kind == kind &&
                it.startNs in controlFrom until controlTo } }
            report.put("calibration", milliseconds(positive.map { it / 1e6 })
                .put("kind", kind.name).put("starts", starts)
                .put("fixture", if (warm) "12 seeded micro-scale JPEGs" else "12 untouched 1536px JPEG originals"))
            check(starts >= 12)
            requireDecoderWitness(positive)
        } finally {
            compose.mainClock.autoAdvance = true
            MicroThumbnails.decodeStartProbe = oldStartProbe
            MicroThumbnails.decodeProbe = oldProbe
            val starts = synchronized(decodeStarts) { decodeStarts.toList() }
            ThumbnailPipeline.enabled = oldEnabled
            val samples = synchronized(decode) { decode.toList() }
            val byKind = JSONObject()
            for (kind in MicroDecodeKind.entries) {
                byKind.put(kind.name.lowercase(), milliseconds(samples.filter { it.kind == kind &&
                    it.startNs < report.optLong("calibration_started_ns", Long.MAX_VALUE) }
                    .map { it.durationNs / 1e6 }))
            }
            report.put("micro_bitmap_decodes", byKind).put("memory_after", memory())
            for (i in 0 until journeys.length()) {
                val turn = journeys.getJSONObject(i)
                val from = turn.getLong("held_start_ns")
                val to = turn.getLong("held_end_ns")
                turn.put("micro_decode_starts_during_hold", starts.count { it.startNs in from..to })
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
                        .put("first_physical_vsync_witness", "NOT_MEASURED: compositor frame identity not bound to screenshot")
                        .put("physical_plus_16ms", "NOT_MEASURED: Compose adjacent virtual vsync only")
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
                check(frame.getInt("wrong_id") == 0 && frame.getInt("eligible_blank") == 0 &&
                    frame.getInt("inconclusive_blank") == 0) {
                    "wrong or blank cache-eligible photo on $mode $name: $frame"
                }
                // A few painted cells amid mostly misses cannot establish
                // viewport coverage, even when those misses are legitimate.
                check(2 * frame.getInt("correct_photo") >= frame.getInt("visible_full_tiles")) {
                    "insufficient painted coverage to judge $mode $name: $frame"
                }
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
        val anchor = tiles().filter { it.bounds.width >= 23f && it.bounds.height >= 23f }
            .minBy { (it.bounds.center - Offset(bounds.right - bounds.width * .09f,
            bounds.top + bounds.height * .45f)).getDistance() }
        val focus = anchor.bounds.center - bounds.topLeft
        val screenOrigin = originOffset()
        val gap = (3f * context.resources.displayMetrics.density).roundToInt()
        val viewport = GridViewportGeometry(bounds.width.roundToInt(), bounds.height.roundToInt(),
            gap, gap, photos.size)
        fun sharpSizes(levels: List<GridDensity>) = levels.map {
            val side = viewport.cellSidePx(it.columns)
            gridPreviewRequestPixels(side, side)
        }.distinct()
        val target = GridDensity.fromColumns(to)
        val heldSharp = sharpSizes(listOf(GridDensity.fromColumns(from), target))
        val settledSharp = sharpSizes(GridDensity.entries.filter {
            kotlin.math.abs(it.ordinal - target.ordinal) <= 1
        })
        val heldTiles = expectedRestingTarget(photos, target, viewport, bounds, anchor.id, focus.y)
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
        val pointer = PointerWindow()
        check(observedGesture.compareAndSet(null, pointer))
        try {
            grid.performTouchInput { down(0, focus - Offset(0f, span)); down(1, focus + Offset(0f, span)) }
            move(.50f * direction, n)
            check(crossShown()) { "real two-finger input did not activate cross layers at $from->$to" }
            // A fractional blend has no single correct colour where the
            // layers overlap. Capture it, then probe near the exact stop.
            shots += capture(emptyList())
            move(direction.toFloat(), n)
            check(crossShown()) { "overlay absent while fingers are still down at $from->$to" }
            shots += capture(heldTiles)
            compose.mainClock.autoAdvance = false
            grid.performTouchInput { up(0); up(1) }
            check(pointer.downNs > 0L && pointer.upNs > pointer.downNs) {
                "complete actual pointer window not witnessed"
            }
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

            // Held target uses its own anchored geometry, independent of
            // either live first-frame map. The fractional blend stays visual.
            val report = JSONObject().put("path", "$from->$to").put("held_start_ns", pointer.downNs)
                .put("settled_device_capture_gap_ms", (shots[3].elapsedNanos - shots[2].elapsedNanos) / 1e6)
                .put("held_end_ns", pointer.upNs)
                .put("hold_target", score(shots[1], shots[1].visible, photos, epoch, heldSharp, screenOrigin))
                .put("first", score(shots[2], shots[2].visible, photos, epoch, settledSharp, screenOrigin))
                .put("plus16", score(shots[3], shots[3].visible, photos, epoch, settledSharp, screenOrigin))
            return report
        } finally {
            observedGesture.compareAndSet(pointer, null)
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

    private fun expectedRestingTarget(photos: List<MediaRecord>, density: GridDensity,
        viewport: GridViewportGeometry, bounds: Rect, anchor: Int, focusY: Float): List<Tile> {
        val index = buildGridTimelineIndex(photos.size, { photos[it].takenAtMillis },
            { photos[it].uri }, TimelineSort.NEWEST, density, ZoneId.systemDefault(), Locale.getDefault())
        val headerPx = (42f * context.resources.displayMetrics.density).roundToInt()
        val geometry = planTimelineVisualRows(index, density.columns, viewport, headerPx)
        val target = geometry.targetMedia(anchor, .5f, focusY)
        val inner = viewport.widthPx - 2 * viewport.horizontalInsetPx
        val widths = composeGridColumnSlots(inner, viewport.gapPx, density.columns)
        return crossVisibleCells(geometry, widths, geometry.scrollTopFor(target),
            viewport.horizontalInsetPx, 0, inner, viewport.heightPx).mapNotNull { cell ->
            val media = index.slots[cell.slotIndex] as? TimelineSlot.Media ?: return@mapNotNull null
            val left = bounds.left + cell.left
            val top = bounds.top + cell.top
            val right = left + cell.width
            val bottom = top + cell.height
            if (left < bounds.left || top < bounds.top || right > bounds.right || bottom > bounds.bottom)
                null else Tile(photos[media.mediaIndex].id.toInt(), Rect(left, top, right, bottom))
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
        var inconclusive = 0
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
                cacheChanged -> inconclusive++ // cache state during the capture is not known
                else -> { missed++; if (missingOriginal(tile.id)) failed++ }
            }
        }
        return JSONObject().put("visible_full_tiles", inFrame.size).put("excluded_partial_tiles",
            visible.size - inFrame.size)
            .put("eligible_micro", micro).put("eligible_sharp", sharp).put("correct_photo", right)
            .put("wrong_id", wrong).put("eligible_blank", blank).put("genuine_ram_miss", missed)
            .put("intentional_failed_source", failed).put("cache_changed_during_capture", changed)
            .put("inconclusive_blank", inconclusive)
            .put("examples", examples).put("clock_ms", shot.clockMs).put("uptime_ns", shot.elapsedNanos)
    }

    private data class TimedFrame(val vsyncNs: Long, val durationMs: Double)
    private data class Frames(val accepted: List<TimedFrame>, val dropped: Int, val windowNs: Long)

    private fun perfComparison(warm: Boolean): JSONObject {
        val grid = compose.onNodeWithTag(gridTag)
        val scroll = mutableListOf<Frames>()
        val pinch = mutableListOf<Frames>()
        fun pinchOne(direction: Int) {
            val bounds = grid.fetchSemanticsNode().boundsInWindow
            val center = bounds.center - bounds.topLeft
            grid.performTouchInput {
                down(0, center - Offset(0f, 200f))
                down(1, center + Offset(0f, 200f))
            }
            val steps = if (warm) 12 else 4
            val target = 200f * 1.5f.pow(-direction.toFloat())
            for (i in 1..steps) grid.performTouchInput {
                val span = 200f + (target - 200f) * i / steps
                moveTo(0, center - Offset(0f, span))
                moveTo(1, center + Offset(0f, span))
            }
            grid.performTouchInput { up(0); up(1) }
        }
        repeat(3) {
            awaitGrid(12)
            val before = tiles().minOf { it.id }
            scroll += frameTimes {
                grid.performTouchInput { swipeUp() }
                compose.awaitThat("12-column scroll changes the top visible identity") {
                    (tiles().minOfOrNull { it.id } ?: before) > before
                }
            }
            awaitGrid(12)
            pinch += frameTimes {
                pinchOne(1)
                compose.awaitThat("measured 12->28 pinch commits") { foundColumns(28) && !crossShown() }
            }
            awaitGrid(28)
            pinchOne(-1) // Reset outside every measured window.
            awaitGrid(12)
        }
        val scrollMs = scroll.flatMap { it.accepted.map(TimedFrame::durationMs) }
        val pinchMs = pinch.flatMap { it.accepted.map(TimedFrame::durationMs) }
        val adequate = listOf(scroll, pinch).all { windows ->
            windows.size == 3 && windows.all { it.accepted.size >= 3 && it.dropped == 0 } &&
                windows.sumOf { it.accepted.size } >= 12
        }
        val result = JSONObject().put("scroll", milliseconds(scrollMs)).put("pinch", milliseconds(pinchMs))
            .put("sample_counts", JSONArray((scroll + pinch).map { it.accepted.size }))
            .put("dropped_callbacks", JSONArray((scroll + pinch).map { it.dropped }))
            .put("window_ms", JSONArray((scroll + pinch).map { it.windowNs / 1e6 }))
            .put("same_run_scroll_reference", "PinchCrossFlowEvidenceTest.hugeLibraryPinchFrameTimes: " +
                "same-emulator scroll-relative p90 budget (2x or 50ms), not PERF-A acceptance")
            .put("perf_a_before_after", "UNMET: matched old-and-new PERF-A runs for this 5k workflow not present")
            .put("perf_a1a_process_cold", "separate CI proof; this in-process gesture is not a substitute")
        if (adequate) {
            val scrollP90 = BenchmarkReport.percentile(scrollMs.toDoubleArray(), 90.0)
            val pinchP90 = BenchmarkReport.percentile(pinchMs.toDoubleArray(), 90.0)
            val threshold = maxOf(scrollP90 * 2, 50.0)
            result.put("within_711_scroll_relative_p90_diagnostic", pinchP90 <= threshold)
                .put("711_scroll_relative_threshold_ms", threshold)
        } else result.put("711_scroll_relative_p90_diagnostic",
            "INCONCLUSIVE: insufficient on-window frame samples or dropped callbacks")
        return result
    }

    private fun frameTimes(action: () -> Unit): Frames {
        val samples = Collections.synchronizedList(mutableListOf<TimedFrame>())
        val thread = HandlerThread("frame-metrics-1913").apply { start() }
        val dropped = java.util.concurrent.atomic.AtomicInteger()
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, lost ->
            dropped.addAndGet(lost)
            val vsync = metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            val nanos = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            if (vsync > 0 && nanos > 0) samples.add(TimedFrame(vsync, nanos / 1e6))
        }
        val window = compose.activity.window
        var start = 0L
        var end = 0L
        try {
            window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
            start = System.nanoTime()
            action()
            end = System.nanoTime()
        } finally {
            window.removeOnFrameMetricsAvailableListener(listener)
            thread.quitSafely()
            thread.join(2_000L)
        }
        return Frames(synchronized(samples) {
            samples.filter { it.vsyncNs in start..end }.distinctBy { it.vsyncNs }
        }, dropped.get(), end - start)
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
        val original = Bitmap.createBitmap(1536, 1536, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val originalCanvas = Canvas(original)
        val paint = Paint()
        return try {
            (0 until 5_000).map { id ->
                val file = File(dir, "$id.jpg")
                val isControl = id >= 5_000 - 12
                if (!missingOriginal(id)) {
                    val code = marker(id)
                    for (i in 0 until 16) {
                        val left = (i % 4 * 16).toFloat()
                        val top = (i / 4 * 16).toFloat()
                        paint.color = if (code and (1 shl i) == 0) Color.rgb(32, 90, 222)
                            else Color.rgb(235, 117, 25)
                        canvas.drawRect(left, top, left + 16f, top + 16f, paint)
                    }
                    val source = if (!isControl) image else original.also {
                        originalCanvas.drawBitmap(image, null, android.graphics.Rect(0, 0, 1536, 1536), paint)
                        for (row in 0 until 1536 step 6) {
                            paint.color = Color.argb(40, row % 255, id % 255, (row + id) % 255)
                            originalCanvas.drawRect(0f, row.toFloat(), 1536f, row + 2f, paint)
                        }
                    }
                    file.outputStream().use { check(source.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
                }
                MediaRecord(id.toLong(), Uri.fromFile(file).toString(), "Invented $id", "DCIM/ATLAS-TEST/",
                    file.length(), 1_700_000_000_000L - (id / 160L) * 86_400_000L, false,
                    providerVersion = "synthetic-pinch-1913-${dir.name}", generationModified = 1L,
                    widthPixels = if (isControl) 1536 else 64,
                    heightPixels = if (isControl) 1536 else 64)
            }
        } finally { original.recycle(); image.recycle() }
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
