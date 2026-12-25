package nl.atlas.gallery.featuregrid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Debug
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.pow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.atlas.gallery.AtlasEvidenceHarness
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.benchmark.BenchmarkReport
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.microThumbnailDiskKey
import nl.atlas.gallery.featureperf.GridFramePath
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.withAnimatorScale
import nl.atlas.gallery.uiEvidenceDisplayName
import nl.atlas.gallery.uiEvidenceProblem
import nl.atlas.gallery.writeUiEvidenceFile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * PINCH-FLOW-2 (#1913): in a library of 5,000 invented pictures, each with its own colour code,
 * every cell of the month (12 columns) and the year (28 columns) shows its own photo while the
 * fingers are still down, on the first frame after the pinch and one frame later. The code is read
 * back from the same Android screenshots that are published as evidence.
 */
@RunWith(AndroidJUnit4::class)
class PinchPhotoContinuityEvidenceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val layer = hasTestTag("atlas-pinch-cross-layer")
    private val tile = SemanticsMatcher("photo") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(TILE) == true
    }

    private class Shot(val name: String, val pixels: Bitmap)

    /** The pinch waits until the photos beside this level are in memory, as after looking at the screen for a moment. */
    @Test fun everyPhotoIsThereAfterAPause() = journey(mode = "warm-slow", steps = 14, warm = true)

    /** The pinch starts at once: what is missing may fill in later, but never with another photo. */
    @Test fun aPinchThatDoesNotWaitNeverShowsAnotherPhoto() = journey(mode = "cold-fast", steps = 4, warm = false)

    private fun journey(mode: String, steps: Int, warm: Boolean) = withAnimatorScale("1") {
        val dir = File(context.cacheDir, "pinch-1913-$mode-${System.nanoTime()}")
        val photos = makePhotos(dir)
        val epoch = System.nanoTime()
        val enabled = ThumbnailPipeline.enabled
        val reads = Collections.synchronizedList(ArrayList<Double>())
        val report = JSONObject().put("mode", mode).put("photos", photos.size)
        try {
            ThumbnailPipeline.enabled = true
            MicroThumbnails.install(context)
            MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
            val store = checkNotNull(MicroThumbnails.store)
            runBlocking { withTimeout(15_000L) { store.awaitBudget() } }
            // The app's background warmer has been here: a small copy of every readable photo is on disk.
            photos.forEachIndexed { id, photo ->
                if (readable(id)) check(store.write(microThumbnailDiskKey(photo)!!, File(Uri.parse(photo.uri).path!!).readBytes()))
            }
            GridFramePath.sink = { part, nanos -> if (part == GridFramePath.MICRO_READ) reads += nanos / 1e6 }
            report.put("memory_before", memory())
            compose.setContent {
                AtlasEvidenceHarness(dark = !warm) {
                    CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch) {
                        AtlasTimelineGallery(items = photos, sort = TimelineSort.NEWEST, gridState = rememberLazyGridState(),
                            onOpen = {}, viewKey = "pinch-1913-$epoch", catalogueEpoch = epoch,
                            entryDensity = GridDensity.SMALL, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            for ((from, to) in listOf(7 to 12, 12 to 28, 28 to 12)) {
                compose.awaitThat("$from columns with the levels beside it ready", 60_000L) {
                    columns(from) && compose.exists(SemanticsMatcher.expectValue(
                        if (warm) CrossNeighboursWarmed else CrossNeighboursPlanned, true))
                }
                report.put("$from-$to", pinch(mode, from, to, steps, warm))
            }
            report.put("memory_after", memory()).put("small_copy_read_ms", JSONObject().put("count", reads.size).apply {
                val all = synchronized(reads) { reads.toDoubleArray() }
                if (all.isNotEmpty()) for (p in listOf(50, 95)) put("p$p", BenchmarkReport.round1(BenchmarkReport.percentile(all, p.toDouble())))
            })
            assertTrue("a year of small copies stays small: $report", MicroThumbnails.tiny.sizeBytes() <= 16L * 1024 * 1024)
        } finally {
            compose.mainClock.autoAdvance = true
            GridFramePath.sink = null
            ThumbnailPipeline.enabled = enabled
            // One line survives in the job log whatever the outcome.
            "1913-pinch-photo $mode json $report".let { println("${BenchmarkReport.TAG} $it"); Log.i(BenchmarkReport.TAG, it) }
            photos.forEach { photo -> microThumbnailDiskKey(photo)?.let { MicroThumbnails.store?.remove(it) } }
            dir.deleteRecursively()
        }
    }

    private fun pinch(mode: String, from: Int, to: Int, steps: Int, warm: Boolean): JSONObject {
        val grid = compose.onNodeWithTag("atlas-timeline-grid")
        val bounds = grid.fetchSemanticsNode().boundsInWindow
        // Near the right-hand edge, the longest way to the new column.
        val at = Offset(bounds.width * .9f, bounds.height * .45f)
        val direction = if (to > from) -1f else 1f
        val shots = ArrayList<Shot>()
        val result = JSONObject()
        fun fingers(part: Float) = grid.performTouchInput {
            val span = SPAN * 1.5f.pow(direction * part)
            updatePointerTo(0, at - Offset(0f, span)); updatePointerTo(1, at + Offset(0f, span)); move()
        }
        try {
            grid.performTouchInput { down(0, at - Offset(0f, SPAN)); down(1, at + Offset(0f, SPAN)) }
            for (i in 1..steps) fingers(.5f * i / steps)
            val read = ThumbnailPipeline.stats.run { diskHits.get() + generated.get() }
            assertTrue("both levels are drawn from $from to $to", compose.exists(layer, true))
            shots += shot("blend")
            for (i in 1..steps) fingers(.5f + .5f * i / steps)
            // The fingers rest: a year of photos takes the emulator longer to draw than to compose.
            compose.awaitScreenStill("$mode-$from-$to-held-target")
            shots += shot("held-target")
            val during = ThumbnailPipeline.stats.run { diskHits.get() + generated.get() } - read

            compose.mainClock.autoAdvance = false
            grid.performTouchInput { up(0); up(1) }
            var frames = 0
            while (compose.exists(layer, true) || !columns(to)) {
                check(frames++ < 60) { "the pinch from $from to $to did not settle in 60 frames" }
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
            val cells = tiles()
            shots += shot("first")
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            shots += shot("plus16")
            compose.mainClock.autoAdvance = true

            // Fully open and settled show the same picture, so one set of cells reads all three.
            for (shot in shots.drop(1)) {
                val seen = read(shot.pixels, cells)
                result.put(shot.name, seen)
                assertEquals("another photo in ${shot.name} from $from to $to: $seen", 0, seen.getInt("wrong"))
                if (warm) assertEquals("empty cells in ${shot.name} from $from to $to: $seen", 0, seen.getInt("empty"))
            }
            result.put("read_while_held", during)
            if (warm) assertEquals("nothing is read from storage while the fingers are down", 0L, during)
            return result
        } finally {
            compose.mainClock.autoAdvance = true
            for (shot in shots) {
                val png = ByteArrayOutputStream().also { shot.pixels.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                val name = "pinch-1913-$mode-$from-$to-${shot.name}.png"
                // A blank or wrong-sized frame stays as a trace, never as passing evidence.
                writeUiEvidenceFile(uiEvidenceDisplayName(
                    if (uiEvidenceProblem(shot.pixels) == null) name else "diagnostic-$name"), png)
                shot.pixels.recycle()
            }
        }
    }

    private fun columns(count: Int) =
        compose.exists(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "$count columns"))

    /** Media id and place on the screen of every photo that is fully visible. */
    private fun tiles(): List<Pair<Int, Rect>> {
        val origin = IntArray(2).also { on -> instrumentation.runOnMainSync {
            val inWindow = IntArray(2)
            compose.activity.window.decorView.run { getLocationOnScreen(on); getLocationInWindow(inWindow) }
            on[0] -= inWindow[0]; on[1] -= inWindow[1]
        } }
        return compose.onAllNodes(tile, useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
            val r = node.boundsInWindow.translate(Offset(origin[0].toFloat(), origin[1].toFloat()))
            val id = node.config[SemanticsProperties.TestTag].removePrefix(TILE).toInt()
            (id to r).takeIf { r.width >= 23f && kotlin.math.abs(r.width - r.height) <= 2f }
        }
    }

    /** Until the last frame stands on the screen, a screenshot shows the one before it. The pixels decide, not this wait. */
    private fun awaitDrawn() {
        val drawn = CountDownLatch(1)
        instrumentation.runOnMainSync {
            compose.activity.window.decorView.run {
                viewTreeObserver.registerFrameCommitCallback { drawn.countDown() }
                invalidate()
            }
        }
        drawn.await(5, TimeUnit.SECONDS)
    }

    private fun shot(name: String): Shot {
        awaitDrawn()
        val raw = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        if (raw.config != Bitmap.Config.HARDWARE) return Shot(name, raw)
        return Shot(name, checkNotNull(raw.copy(Bitmap.Config.ARGB_8888, false)).also { raw.recycle() })
    }

    private fun read(image: Bitmap, cells: List<Pair<Int, Rect>>): JSONObject {
        assertTrue("a full screen of photos: ${cells.size}", cells.size >= 60)
        var own = 0
        var wrong = 0
        var empty = 0
        var unreadable = 0
        val examples = ArrayList<String>()
        for ((id, cell) in cells) when (val seen = code(image, cell)) {
            id -> own++
            null -> if (readable(id)) { empty++; if (examples.size < 12) examples += "$id at $cell" } else unreadable++
            else -> { wrong++; if (examples.size < 12) examples += "$seen in the place of $id" }
        }
        return JSONObject().put("cells", cells.size).put("own_photo", own).put("wrong", wrong)
            .put("empty", empty).put("unreadable_originals", unreadable).put("examples", examples.toString())
    }

    private fun memory() = JSONObject().put("native_heap_bytes", Debug.getNativeHeapAllocatedSize())
        .put("pss_kb", Debug.getPss()).put("micro_bytes", MicroThumbnails.memory.sizeBytes())
        .put("tiny_bytes", MicroThumbnails.tiny.sizeBytes())

    /** 64 x 64 JPEGs of 4 x 4 blocks, blue or orange: the photo's own number with a check. */
    private fun makePhotos(dir: File): List<MediaRecord> {
        check(dir.mkdirs())
        val image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint()
        return List(5_000) { id ->
            val file = File(dir, "$id.jpg")
            if (readable(id)) {
                for (i in 0 until 16) {
                    paint.color = if (marker(id) and (1 shl i) == 0) Color.rgb(32, 90, 222) else Color.rgb(235, 117, 25)
                    val left = (i % 4 * 16).toFloat()
                    val top = (i / 4 * 16).toFloat()
                    canvas.drawRect(left, top, left + 16f, top + 16f, paint)
                }
                file.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            }
            MediaRecord(id.toLong(), Uri.fromFile(file).toString(), "Invented $id", "DCIM/ATLAS-TEST/", file.length(),
                1_700_000_000_000L - (id / 160L) * 86_400_000L, false, providerVersion = "synthetic-1913-${dir.name}",
                generationModified = 1L, widthPixels = 64, heightPixels = 64)
        }.also { image.recycle() }
    }

    /** A few originals are gone, as in any real library: their cells stay empty, and are counted apart. */
    private fun readable(id: Int) = id % 127 != 63

    private fun marker(id: Int): Int = id or ((((id xor (id shr 3) xor (id shr 6)) * 5 + 3) and 7) shl 13)

    /** The photo number drawn in [cell], null when it is no complete, valid code. */
    private fun code(image: Bitmap, cell: Rect): Int? {
        var bits = 0
        for (i in 0 until 16) {
            val x = (cell.left + cell.width * (i % 4 + .5f) / 4f).toInt()
            val y = (cell.top + cell.height * (i / 4 + .5f) / 4f).toInt()
            if (x !in 0 until image.width || y !in 0 until image.height) return null
            val c = image.getPixel(x, y)
            val delta = Color.red(c) - Color.blue(c)
            if (delta > 90) bits = bits or (1 shl i) else if (delta > -90) return null
        }
        return (bits and 8191).takeIf { it < 5_000 && marker(it) == bits }
    }

    private companion object {
        const val TILE = "atlas-timeline-media-"
        const val SPAN = 300f
    }
}
