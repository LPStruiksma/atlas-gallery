package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.HangWatchdogRule
import nl.atlas.gallery.testkit.assertFullyVisible
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.io.File
import java.util.UUID

/*
 * BRAND-V01 (#785): viewer chrome and filmstrip in the Quiet Frame v3 look, on the real
 * MainActivity at S24+ size (1080x2340), light and dark, 100% and 200% system font, plus
 * "remove animations". Synthetic MediaStore rows only: four plain-colour PNGs and a short
 * generated H.264 clip (the oldest, so it is the last filmstrip item). No personal media,
 * People data or network. Renders are declared in scripts/ui-evidence.d/785-viewer-chrome.txt.
 *
 * Each journey checks what the design brief asks of the runtime build, not of a drawing:
 * every top and slab control is a >= 48 dp target that overlaps no other, the More menu rows
 * are >= 56 dp, the current filmstrip item carries one ring and one sphere, and a tap on the
 * photo hides and shows the chrome.
 */

@RunWith(AndroidJUnit4::class)
class BrandV01ViewerLight100EvidenceTest : BrandV01ViewerJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class BrandV01ViewerDark100EvidenceTest : BrandV01ViewerJourney(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class BrandV01ViewerLight200EvidenceTest : BrandV01ViewerJourney(dark = false, fontScale = 2f)

@RunWith(AndroidJUnit4::class)
class BrandV01ViewerDark200EvidenceTest : BrandV01ViewerJourney(dark = true, fontScale = 2f)

@RunWith(AndroidJUnit4::class)
class BrandV01ViewerReducedMotionEvidenceTest {
    private val fixtures = V01Fixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(HangWatchdogRule()).around(S24DisplayRule())
        .around(DisplayPrefsRule(dark = true)).around(fixtures).around(compose)

    /** With remove-animations on, a strip tap lands ring, sphere and photo at once. */
    @Test fun filmstripTapCutsWithoutLift() = withAnimatorScale("0") {
        val v = V01Viewer(compose, fixtures)
        v.open(fixtures.photos[0])
        // Run 47902671598 shard 0: the strip was still centring the opened item when
        // the finger went down. Let the layout settle before the tap.
        compose.awaitScreenStill("v01-785-reduced-motion-open")
        v.tapNeighbour()
        // The very next frame already shows the new current item (no 200 ms Lift).
        compose.waitForIdle()
        v.assertOneCurrentMarker()
        compose.awaitScreenStill("v01-785-reduced-motion")
        saveUiEvidence("v01-785-reduced-motion-dark-100.png")
    }
}

abstract class BrandV01ViewerJourney(private val dark: Boolean, private val fontScale: Float) {
    private val fixtures = V01Fixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(HangWatchdogRule()).around(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(compose)

    private val suffix get() = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"

    private fun shot(name: String) {
        compose.awaitScreenStill("v01-785-$name-$suffix")
        saveUiEvidence("v01-785-$name-$suffix.png")
    }

    @Test fun viewerChromeAndFilmstrip() {
        val v = V01Viewer(compose, fixtures)
        v.open(fixtures.photos[0])

        // a: chrome revealed. Plain glyphs on top, one lapis slab at the bottom.
        v.assertOneCurrentMarker()
        v.assertTargets("atlas-back", "atlas-viewer-find-similar", "atlas-viewer-more",
            "atlas-viewer-details-open", "atlas-viewer-favourite", "atlas-edit-photo",
            "atlas-share-media", "atlas-viewer-trash")
        compose.waitForNode(hasTestTag("atlas-viewer-action-slab"))
        shot("revealed")

        // b: one tap on the photo hides chrome and filmstrip; another brings them back.
        compose.tap(hasTestTag("atlas-viewer")) { !compose.exists(hasTestTag("atlas-viewer-top-chrome")) }
        compose.awaitThat("the filmstrip to hide with the chrome") {
            !compose.exists(hasTestTag("atlas-filmstrip"))
        }
        shot("hidden")
        // shot() waited for a still screen (>= 500 ms), so the next tap is not a double tap.
        compose.tap(hasTestTag("atlas-viewer")) { compose.exists(hasTestTag("atlas-viewer-top-chrome")) }
        compose.waitForNode(hasTestTag("atlas-filmstrip"))

        // c: More holds the existing AI Edit and Swap person, on 56 dp rows.
        compose.tap(hasTestTag("atlas-viewer-more")) { compose.exists(hasTestTag("atlas-viewer-ai-edit")) }
        compose.waitForNode(hasTestTag("atlas-viewer-swap-person"), 20_000L)
        v.assertMenuRows("atlas-viewer-ai-edit", "atlas-viewer-swap-person")
        shot("more")
        // A real Back key goes to the focused popup and closes only the menu (run
        // 47913847084: the activity's back dispatcher skipped the popup and left the viewer).
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.awaitThat("the More menu to close") { !compose.exists(hasTestTag("atlas-viewer-ai-edit")) }
        compose.waitForNode(hasTestTag("atlas-viewer-top-chrome"))

        // e: a tap on the neighbouring strip item moves the ring and sphere with it.
        // (Item order comes from MediaStore dates, so the neighbour is found from the counter.)
        compose.awaitScreenStill("v01-785-before-strip-tap-$suffix")
        v.tapNeighbour()
        v.assertOneCurrentMarker()
        shot("strip-tap")

        // d: a video. Seek row on a scrim, no More (AI Edit is photo-only). Run 47930326572:
        // the media scanner re-dates the generated clip, so find it by its label, not by place.
        compose.awaitScreenStill("v01-785-before-video-tap-$suffix")
        val video = v.videoStripTag()
        v.stripTap(video) { v.counter()?.startsWith("${video.removePrefix("atlas-thumbnail-").toInt() + 1} of ") == true }
        compose.waitForNode(hasTestTag("atlas-video-controls"), 30_000L)
        compose.awaitThat("More to be absent on a video") { !compose.exists(hasTestTag("atlas-viewer-more")) }
        v.assertOneCurrentMarker()
        v.assertTargets("atlas-back", "atlas-viewer-details-open", "atlas-video-play-pause",
            "atlas-viewer-favourite", "atlas-share-media", "atlas-viewer-trash")
        shot("video")
    }
}

/** Shared steps over the real app: open a photo, read the counter, check geometry. */
private class V01Viewer(
    private val compose: androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, MainActivity>,
    private val fixtures: V01Fixtures
) {
    fun open(uri: Uri) {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        val tile = hasTestTag("atlas-timeline-media-${ContentUris.parseId(uri)}")
        compose.waitForNode(tile)
        compose.tap(tile) { compose.exists(hasTestTag("atlas-filmstrip-sphere"), useUnmergedTree = true) }
        compose.waitForNode(hasTestTag("atlas-viewer-top-chrome"))
        compose.awaitThat("the viewer to list all ${fixtures.count} items") {
            counter()?.endsWith(" of ${fixtures.count}") == true
        }
    }

    fun counter(): String? = compose.onAllNodesWithTag("atlas-photo-counter").fetchSemanticsNodes()
        .firstOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString()

    /**
     * A real pointer DOWN/UP on a strip item. The kit's tap() refuses a node that moves
     * while the pointer is down, and a strip item does by design: on UP it becomes
     * current and the strip recentres on it (LapisSlabJourneyTest does the same). So
     * check it is whole on screen first, then require the outcome.
     */
    fun stripTap(tag: String, outcome: () -> Boolean) {
        compose.waitForNode(hasTestTag(tag))
        // Run 47938066074 (Dark 200%): the video sat four items away, half off the left
        // edge, so bring the item to the strip centre first. Never performScrollToNode
        // here (#1632): it repeats ScrollBy with no time limit until the node is whole,
        // but the viewer answers every finished strip scroll by selecting the centre item
        // and re-centring on it. A step shorter than half an item is undone, so the loop
        // never ends: shards hung 70 min drawing ~15 fps. ScrollToIndex is one request.
        // A strip scroll may already make the item current, which the outcome accepts.
        if (!wholeInStrip(tag)) {
            compose.onNodeWithTag("atlas-filmstrip")
                .performScrollToIndex(tag.removePrefix("atlas-thumbnail-").toInt())
            compose.awaitScreenStill("strip item $tag in view")
            if (outcome()) return
        }
        compose.onNodeWithTag(tag).assertFullyVisible()
        compose.onNodeWithTag(tag).performTouchInput { click(center) }
        compose.awaitThat("$tag to become the current item", 10_000L, outcome)
    }

    /** Whether the strip item [tag] lies whole inside the filmstrip's visible width. */
    private fun wholeInStrip(tag: String): Boolean {
        val strip = compose.onNodeWithTag("atlas-filmstrip").fetchSemanticsNode()
        val item = compose.onNodeWithTag(tag).fetchSemanticsNode()
        val left = item.positionOnScreen.x
        return left >= strip.positionOnScreen.x - 1f &&
            left + item.size.width <= strip.positionOnScreen.x + strip.size.width + 1f
    }

    /** The strip item whose label says it is a video (labels read "Video N of M: name"). */
    fun videoStripTag(): String {
        compose.awaitThat("a video item in the filmstrip") { videoTagOrNull() != null }
        return requireNotNull(videoTagOrNull())
    }

    private fun videoTagOrNull(): String? = compose.onAllNodes(SemanticsMatcher("filmstrip item") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("atlas-thumbnail-") == true
    }).fetchSemanticsNodes().firstOrNull { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            .any { it.startsWith("Video ") }
    }?.config?.getOrNull(SemanticsProperties.TestTag)

    /** 0-based index of the current item, read from the "N of M" counter. */
    fun currentIndex(): Int = requireNotNull(counter()?.substringBefore(" of ")?.toIntOrNull()) {
        "no N of M counter: ${counter()}"
    } - 1

    /** Taps the next strip item (the previous one at the end) and waits until it is current. */
    fun tapNeighbour() {
        val from = currentIndex()
        val to = if (from + 1 < fixtures.count) from + 1 else from - 1
        stripTap("atlas-thumbnail-$to") { counter() == "${to + 1} of ${fixtures.count}" }
    }

    fun assertOneCurrentMarker() {
        compose.waitForNode(hasTestTag("atlas-filmstrip-ring"), useUnmergedTree = true)
        assertEquals("one current-item sphere", 1,
            compose.onAllNodesWithTag("atlas-filmstrip-sphere", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("one current-item ring", 1,
            compose.onAllNodesWithTag("atlas-filmstrip-ring", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** Each tag is on screen, at least 48 x 48 dp, inside the display, and overlaps no other. */
    fun assertTargets(vararg tags: String) {
        val metrics = compose.activity.resources.displayMetrics
        val min = 48f * metrics.density - 1f
        val boxes = tags.map { tag ->
            compose.waitForNode(hasTestTag(tag))
            val n = compose.onNodeWithTag(tag).fetchSemanticsNode()
            val r = Rect(n.positionOnScreen.x, n.positionOnScreen.y,
                n.positionOnScreen.x + n.size.width, n.positionOnScreen.y + n.size.height)
            assertTrue("$tag is ${n.size.width}x${n.size.height} px, under 48 dp ($min px)",
                n.size.width >= min && n.size.height >= min)
            assertTrue("$tag $r leaves the ${metrics.widthPixels}x${metrics.heightPixels} display",
                r.left >= -1f && r.top >= -1f && r.right <= metrics.widthPixels + 1f &&
                    r.bottom <= metrics.heightPixels + 1f)
            tag to r
        }
        for (i in boxes.indices) for (j in i + 1 until boxes.size) {
            val (a, ra) = boxes[i]
            val (b, rb) = boxes[j]
            val overlap = ra.intersect(rb)
            assertTrue("$a $ra overlaps $b $rb", overlap.width <= 1f || overlap.height <= 1f)
        }
    }

    fun assertMenuRows(vararg tags: String) {
        val min = 56f * compose.activity.resources.displayMetrics.density - 1f
        var lastTop = -1f
        tags.forEach { tag ->
            val n = compose.onNodeWithTag(tag).fetchSemanticsNode()
            assertTrue("$tag row is ${n.size.height} px, under 56 dp", n.size.height >= min)
            assertTrue("$tag comes after the row above it", n.positionOnScreen.y > lastTop)
            lastTop = n.positionOnScreen.y
        }
    }
}

/** Synthetic MediaStore rows, newest first: four PNG photos, then a short clip. */
private class V01Fixtures : TestRule {
    lateinit var photos: List<Uri>
    lateinit var video: Uri
    val count get() = photos.size + 1
    private val created = mutableListOf<Uri>()

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val context = instrumentation.targetContext
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
            }
            clearGalleryInventoryCacheForTest(context)
            try {
                val now = System.currentTimeMillis()
                photos = List(4) { i -> png(context, i, now - (i + 1) * 60_000L) }
                val clip = File(context.cacheDir, "v01-" + UUID.randomUUID() + ".mp4")
                try {
                    encodeVideo(clip)
                    video = insert(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "v01-clip.mp4",
                        "video/mp4", "Movies/ATLAS-V01-785/", now - 10 * 60_000L) { out ->
                        clip.inputStream().use { it.copyTo(out) }
                    }
                } finally { clip.delete() }
                base.evaluate()
            } finally {
                created.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
            }
        }
    }

    /** A plain sky, sun and hill so the photo reads as a photo in the renders. */
    private fun png(context: Context, i: Int, taken: Long): Uri =
        insert(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "IMG_V01_785_$i.png", "image/png",
            "Pictures/ATLAS-V01-785/", taken) { out ->
            val w = 900
            val h = 1200
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(bitmap)
                canvas.drawColor(Color.HSVToColor(floatArrayOf(190f + i * 45f, .18f, .92f)))
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                paint.color = Color.rgb(240, 222, 180)
                canvas.drawCircle(w * .5f, h * .3f, w * .14f, paint)
                paint.color = Color.HSVToColor(floatArrayOf(140f + i * 45f, .35f, .55f))
                canvas.drawPath(android.graphics.Path().apply {
                    moveTo(0f, h * .75f); lineTo(w * .35f, h * .45f); lineTo(w * .55f, h * .6f)
                    lineTo(w * .75f, h * .48f); lineTo(w.toFloat(), h * .7f)
                    lineTo(w.toFloat(), h.toFloat()); lineTo(0f, h.toFloat()); close()
                }, paint)
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            } finally { bitmap.recycle() }
        }

    private fun insert(context: Context, collection: Uri, name: String, mime: String, path: String, taken: Long,
                       write: (java.io.OutputStream) -> Unit): Uri {
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, path)
            put(MediaStore.MediaColumns.DATE_TAKEN, taken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })) { "Could not create synthetic fixture $name in $collection" }
        created += uri
        requireNotNull(resolver.openOutputStream(uri)) { "No output stream for $uri" }.use(write)
        resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            put(MediaStore.MediaColumns.DATE_TAKEN, taken)
        }, null, null)
        return uri
    }

    /** 2 s offline H.264 clip at 10 fps (same encoder contract as the IDS-11 entry test). */
    private fun encodeVideo(file: File) {
        val frames = 20
        val fps = 10
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, SIDE, SIDE)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        format.setInteger(MediaFormat.KEY_BIT_RATE, 400_000)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var encoderStarted = false
        var track = -1
        val info = MediaCodec.BufferInfo()
        fun drain(ending: Boolean) {
            repeat(1_000) {
                val output = encoder.dequeueOutputBuffer(info, 20_000L)
                if (output == MediaCodec.INFO_TRY_AGAIN_LATER && !ending) return
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    check(!muxerStarted)
                    track = muxer.addTrack(encoder.outputFormat)
                    muxer.start()
                    muxerStarted = true
                } else if (output >= 0) {
                    val buffer = requireNotNull(encoder.getOutputBuffer(output))
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0) {
                        check(muxerStarted)
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buffer, info)
                    }
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    encoder.releaseOutputBuffer(output, false)
                    if (eos) return
                }
            }
            error("Synthetic video encoder did not reach EOS")
        }
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            encoderStarted = true
            for (frame in 0 until frames) {
                var input = encoder.dequeueInputBuffer(100_000L)
                while (input < 0) { drain(false); input = encoder.dequeueInputBuffer(100_000L) }
                requireNotNull(encoder.getInputImage(input)).use { fillYuv(it) }
                encoder.queueInputBuffer(input, 0, SIDE * SIDE * 3 / 2, frame.toLong() * 1_000_000L / fps, 0)
                drain(false)
            }
            var input = encoder.dequeueInputBuffer(100_000L)
            while (input < 0) { drain(false); input = encoder.dequeueInputBuffer(100_000L) }
            encoder.queueInputBuffer(input, 0, 0, frames.toLong() * 1_000_000L / fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
        } finally {
            if (muxerStarted) muxer.stop()
            muxer.release()
            if (encoderStarted) encoder.stop()
            encoder.release()
        }
    }

    private fun fillYuv(image: Image) {
        val value = byteArrayOf(150.toByte(), 110.toByte(), 140.toByte())
        image.planes.forEachIndexed { index, plane ->
            val side = if (index == 0) SIDE else SIDE / 2
            for (row in 0 until side) for (col in 0 until side) {
                plane.buffer.put(row * plane.rowStride + col * plane.pixelStride, value[index])
            }
        }
    }

    private companion object { const val SIDE = 240 }
}

/** THROWAWAY (#1632 repro): an item exactly half off the strip edge. */
@RunWith(AndroidJUnit4::class)
class Repro1632StripScrollTest {
    private val fixtures = V01Fixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(HangWatchdogRule(60_000L)).around(S24DisplayRule())
        .around(DisplayPrefsRule(dark = true)).around(fixtures).around(compose)

    private fun halfOffTarget(v: V01Viewer): String {
        compose.awaitScreenStill("repro-open")
        val c = v.currentIndex()
        val t = if (c + 4 < fixtures.count) c + 4 else c - 4
        org.junit.Assume.assumeTrue("current $c leaves no item 4 away", t in 0 until fixtures.count)
        android.util.Log.i("ATLAS_HANG", "repro current=$c target=$t")
        return "atlas-thumbnail-$t"
    }

    @Test fun oldPerformScrollToNode() {
        val v = V01Viewer(compose, fixtures)
        v.open(fixtures.photos[0])
        val tag = halfOffTarget(v)
        compose.onNodeWithTag("atlas-filmstrip").performScrollToNode(hasTestTag(tag))
        android.util.Log.i("ATLAS_HANG", "repro performScrollToNode returned")
    }

    @Test fun newStripTap() {
        val v = V01Viewer(compose, fixtures)
        v.open(fixtures.photos[0])
        val tag = halfOffTarget(v)
        val to = tag.removePrefix("atlas-thumbnail-").toInt()
        v.stripTap(tag) { v.counter() == "${to + 1} of ${fixtures.count}" }
    }
}
