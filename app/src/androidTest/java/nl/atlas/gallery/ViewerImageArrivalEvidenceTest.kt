package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.captureWhole
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs

/**
 * FLOW-6 (#715): frame strips of image arrival in the real viewer, from a
 * warmed grid tile (the photo the user just tapped) through the 800 px
 * preview to the 2400 px base, frame by frame on the paused test clock, and
 * a video's poster giving way to its first live frame. Each frame's photo
 * area must stay lit (no blank or grey frame) and keep its Fit bounds R (no
 * scale pop). Invented pictures only (gradient + grid, solid-colour video);
 * no MediaStore, no user media. Strips and numbers go to the UI evidence and
 * the ATLAS_FLOW6 log.
 */
@RunWith(AndroidJUnit4::class)
class ViewerImageArrivalEvidenceTest {
    private val rule = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(rule)

    private class Frame(
        val ms: Long, val arrival: String, val bounds: Rect?, val lum: Double, var bitmap: Bitmap?,
        /** #1938: share of the whole screen that is black, to tell a window blank from a photo-area gap. */
        val black: Double = -1.0,
        /**
         * #2037: for a blank display shot, the same moment read from the app
         * window's own layers (PixelCopy, SurfaceView included): its centre
         * brightness and lit bounds, or null when not read.
         */
        val window: String? = null,
        val windowLit: Boolean = false
    )

    // CI emulators run at animator scale 0; the fade is only drawn with animations on.
    @Test fun warmPhotoSharpensWithoutABlinkOrSizePopLight() = withAnimatorScale("1") { warmPhoto(dark = false) }

    @Test fun warmPhotoSharpensWithoutABlinkOrSizePopDark() = withAnimatorScale("1") { warmPhoto(dark = true) }

    /** Remove animations: the base cuts in, still only once decoded, with no dimmed frame. */
    @Test fun warmPhotoCutsUnderRemoveAnimations() = withAnimatorScale("0") {
        warmPhoto(dark = true, shapes = listOf(Triple("landscape", 4032, 3024)), expected = "cut", tag = "reduced")
    }

    private fun warmPhoto(
        dark: Boolean,
        shapes: List<Triple<String, Int, Int>> = listOf(Triple("landscape", 4032, 3024), Triple("panorama", 6000, 1200)),
        expected: String = "dissolve", tag: String = if (dark) "dark" else "light"
    ) {
        val theme = tag
        for ((shape, w, h) in shapes) {
            val photo = syntheticPhoto("flow6-$shape", w, h)
            val epoch = 1L
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val loader = SingletonImageLoader.get(context)
            val memory = loader.memoryCache!!
            memory.clear()
            // The tapped grid tile is in memory, nothing else (as after a tap).
            runBlocking { loader.execute(mediaPreviewRequest(context, photo, GRID_PIXELS, epoch)) }
            check(memory[MemoryCache.Key(photo.presentationCacheKeyOrNull(GRID_PIXELS, epoch)!!)] != null) {
                "grid tile not cached"
            }
            val frames = captureOpen(photo, epoch, dark)
            val lit = frames.dropWhile { it.bounds == null }
            assertTrue("$shape/$theme: the photo never appeared", lit.isNotEmpty())
            val final = lit.last()
            val arrivedAt = lit.indexOfFirst { it.arrival.isNotEmpty() }
            assertTrue("$shape/$theme: the 2400 px base never arrived", arrivedAt >= 0)
            assertEquals("$shape/$theme: how the base arrived over the warm preview",
                expected, lit[arrivedAt].arrival)
            // P0: the borrowed tile is on screen within the first frames (the
            // test clock's first frame may precede Coil's synchronous placeholder).
            val blankLead = frames.size - lit.size
            assertTrue("$shape/$theme: $blankLead blank frames before the photo showed", blankLead <= 2)
            val fb = requireNotNull(final.bounds)
            for (f in lit) {
                val b = requireNotNull(f.bounds) { "$shape/$theme: blank frame at +${f.ms} ms after the photo showed" }
                assertTrue("$shape/$theme: frame +${f.ms} ms dimmed to ${"%.1f".format(f.lum)} " +
                    "(final ${"%.1f".format(final.lum)})", f.lum >= final.lum * 0.9)
                assertTrue("$shape/$theme: frame +${f.ms} ms bounds $b differ from final $fb",
                    abs(b.left - fb.left) <= 3 && abs(b.right - fb.right) <= 3 &&
                        abs(b.top - fb.top) <= 3 && abs(b.bottom - fb.bottom) <= 3)
            }
            Log.i("ATLAS_FLOW6", "photo $shape $theme: ${frames.size} frames ($blankLead blank first), base arrived at " +
                "+${lit[arrivedAt].ms} ms (${lit[arrivedAt].arrival}); per frame ms/arrival/bounds/lum: " +
                frames.joinToString { "${it.ms}/${it.arrival.ifEmpty { "-" }}/${it.bounds?.toShortString()}/" +
                    "%.1f".format(it.lum) })
            // Strip: the frame before the base, each fade frame, and the settled frame.
            val strip = (listOf(lit[(arrivedAt - 1).coerceAtLeast(0)]) +
                lit.drop(arrivedAt).take(AtlasMotion.IMAGE_ARRIVAL_MS / 16 + 2) + listOf(final)).distinct()
            saveStrip("flow6-715-photo-$shape-$theme", strip, fb)
            frames.forEach { it.bitmap?.recycle() }
        }
    }

    /** A cold open (nothing cached) never fades from black: the base cuts in once ready. */
    @Test fun coldPhotoCutsInOnceReady() {
        val photo = syntheticPhoto("flow6-cold", 4032, 3024)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        SingletonImageLoader.get(context).memoryCache!!.clear()
        rule.setContent {
            AtlasGalleryTheme(dark = true) {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 2L,
                    LocalViewerInstantOpen provides false) {
                    GalleryViewer(listOf(photo), photo.uri, onBack = {})
                }
            }
        }
        rule.mainClock.autoAdvance = true
        rule.awaitThat("the cold page's 2400 px base arrived", 30_000L) {
            !stamp(ViewerPhotoArrivalKey).isNullOrEmpty()
        }
        val arrival = stamp(ViewerPhotoArrivalKey) ?: ""
        Log.i("ATLAS_FLOW6", "cold open arrival: '$arrival'")
        assertTrue("cold open: expected a cut or a dissolve over the decoded preview, got '$arrival'",
            arrival == "cut" || arrival == "dissolve")
    }

    /** V0-V4: the poster stays until the first live frame, then dissolves over it; never black between. */
    @Test fun videoPosterDissolvesOverTheFirstLiveFrame() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "flow6-715-video.mp4")
        encodeSolidVideo(file)
        val video = MediaRecord(9715L, Uri.fromFile(file).toString(), "synthetic-flow6.mp4",
            "DCIM/ATLAS-SYNTHETIC/", file.length(), 1_700_000_000_000L, isVideo = true)
        withAnimatorScale("1") { videoShots(video) }
    }

    private fun videoShots(video: MediaRecord) {
        // #1938: the host window's pixel format before the viewer and while it
        // plays (a SurfaceView's first attach used to switch it, with a relayout).
        var hostView: android.view.View? = null
        fun windowFormat() = hostView?.context?.viewerHostActivity()?.window?.attributes?.format
        rule.setContent {
            hostView = androidx.compose.ui.platform.LocalView.current
            AtlasGalleryTheme(dark = true) { GalleryViewer(listOf(video), video.uri, onBack = {}) }
        }
        val formats = mutableListOf("open=${windowFormat()}")
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val shots = mutableListOf<Frame>()
        val start = SystemClock.uptimeMillis()
        // Phases: the window before the viewer has drawn, the page's still
        // poster (before the player mounts), the player's first-frame poster
        // (V0-V3, tag below), then live (V4).
        var posterSeenAt = -1L
        var posterGoneAt = -1L
        // Compose's clock only moves when the test moves it: one frame per shot,
        // so the page's 180 ms settle and the 200 ms dissolve run, while
        // Media3 decodes in real time between shots.
        rule.mainClock.autoAdvance = false
        while (SystemClock.uptimeMillis() - start < 25_000L) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            val shot = automation.takeScreenshot() ?: continue
            val copy = shot.copy(Bitmap.Config.ARGB_8888, false).also { shot.recycle() }
            val ms = SystemClock.uptimeMillis() - start
            val posterNode = rule.onAllNodes(posterMatcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            if (posterNode && posterSeenAt < 0) posterSeenAt = ms
            if (!posterNode && posterSeenAt >= 0 && posterGoneAt < 0) posterGoneAt = ms
            val bounds = photoBounds(copy)
            val phase = when {
                // #2270: the first shot can still be the host window's white ground, lit over
                // its whole height (a poster has black above and below it). Read as the poster
                // it set the brightness no real poster could reach.
                posterSeenAt < 0 && bounds != null && bounds.height() >= copy.height - 1 -> "launch"
                posterSeenAt < 0 -> "still"
                posterGoneAt < 0 -> "player-poster"
                else -> "live"
            }
            if (phase == "player-poster" && formats.size == 1) formats += "mount=${windowFormat()}"
            val lum = centreLum(copy)
            // #2037: the hosted emulator's display capture cannot read the
            // video decoder's buffers ("Failed to find ColorBuffer" on every
            // shot once the player mounts; the teal test video always reads
            // black there). So a blank display shot before the poster is gone
            // is read again from the app window's own layers. Lit there means
            // the app showed the poster and only the display capture was black.
            val stillLum = shots.filter { it.arrival == "still" }.maxOfOrNull { it.lum } ?: 0.0
            val window = if (phase != "live" && stillLum > 3.0 && (bounds == null || lum < stillLum * 0.6))
                windowRead() else null
            shots += Frame(ms, phase, bounds, lum, copy, blackShare(copy),
                window = window?.first, windowLit = window != null &&
                    window.second != null && window.third >= stillLum * 0.6)
            if (posterGoneAt >= 0 && ms - posterGoneAt > 600) break
            // Keep pixels for the last 40 shots only (a full frame is ~10 MB).
            shots.getOrNull(shots.size - 41)?.let { it.bitmap?.recycle(); it.bitmap = null }
        }
        rule.mainClock.autoAdvance = true
        assertTrue("the player's first-frame poster never showed in 25 s", posterSeenAt >= 0)
        assertTrue("the video's first frame never replaced the poster in 25 s", posterGoneAt >= 0)
        // From the first frame showing the poster (a cold poster decode first
        // shows only the play icon on black, which is not this unit's arrival).
        val posterLum = shots.filter { it.arrival == "still" }.maxOfOrNull { it.lum } ?: 0.0
        val lit = shots.dropWhile { it.arrival == "launch" || it.bounds == null || it.lum < posterLum * 0.6 }
        assertTrue("video: the poster never showed", lit.isNotEmpty())
        Log.i("ATLAS_FLOW6", "video: player poster from +$posterSeenAt ms, removed at +$posterGoneAt ms; " +
            "window format ${formats.joinToString()}; per shot ms/phase/bounds/lum/screen-black: " +
            lit.joinToString { "${it.ms}/${it.arrival}/${it.bounds?.toShortString()}/" + "%.1f/%.2f".format(it.lum, it.black) })
        // #1939 (chatgpt/dev): the old first-dimmed-shot heuristic took a black
        // frame during player mounting for the dissolve's start. Keep the two
        // apart: first prove the poster stays painted from the first lit still
        // through the mount, then measure only the fade after it.
        val firstMounted = lit.indexOfFirst { it.arrival == "player-poster" }
        val lastOpaqueMounted = lit.indexOfLast {
            it.arrival == "player-poster" && it.bounds != null && it.lum >= posterLum * 0.97
        }
        val live = lit.last().lum
        val between = lit.drop(lastOpaqueMounted + 1).takeWhile {
            it.arrival == "player-poster" && abs(it.lum - live) > 3.0
        }
        // Save the first mounted frame (a black gap included) and the fade
        // BEFORE asserting, so a failure keeps its frame evidence.
        val strip = (listOfNotNull(lit.getOrNull(firstMounted), lit.getOrNull(lastOpaqueMounted)) +
            lit.drop((lastOpaqueMounted - 1).coerceAtLeast(0)).take(9) + listOf(lit.last())).distinct()
        saveStrip("flow6-715-video-dark", strip, requireNotNull(lit.first().bounds))
        // The live frame itself: on a phone it is the video's first picture.
        // The hosted emulator's software H.264 decoder renders a paused first
        // frame black (main's viewer-video-dark-still shows the same), so its
        // brightness is logged here, not asserted; the phone canary owns it.
        Log.i("ATLAS_FLOW6", "video: poster lum %.1f, live lum %.1f, dissolve shots %d".format(
            posterLum, live, between.size))
        assertTrue("video: no lit still poster was captured", posterLum > 3.0)
        assertTrue("video: the player's poster never mounted", firstMounted >= 0)
        assertTrue("video: no fully painted poster after mounting", lastOpaqueMounted >= firstMounted)
        // V0/V1: from the first lit still through the player's mount, every
        // shot shows the poster (#1938: a blank here is the window relayout).
        val displayGaps = lit.subList(0, lastOpaqueMounted + 1)
            .filter { it.bounds == null || it.lum < posterLum * 0.6 }
        // #2037: display-only blanks (window lit) are the emulator's capture,
        // logged in full; a blank the window shows too fails.
        displayGaps.filter { it.windowLit }.forEach {
            Log.w("ATLAS_FLOW6", "video: display capture blank at +${it.ms} ms ${it.arrival} " +
                "screen-black ${"%.2f".format(it.black)}, app window lit (${it.window}); not a gap (#2037)")
        }
        val mountGaps = displayGaps.filter { !it.windowLit }
        assertTrue("video: blank frame before or during player mount at " +
            "${mountGaps.map { "+${it.ms} ms ${it.arrival} screen-black ${"%.2f".format(it.black)} " +
                "window ${it.window ?: "not read"}" }}; window format ${formats.joinToString()}",
            mountGaps.isEmpty())
        // #1938 guard, independent of capture: mounting the player keeps the
        // window's pixel format (a switch relayouts the window with a blank frame).
        assertEquals("video: the window format changed at player mount (#1938)",
            formats.first().substringAfter('='), formats.getOrNull(1)?.substringAfter('='))
        // Once the still reached full strength it stays there until the player mounts.
        val stillFull = lit.indexOfFirst { it.lum >= posterLum * 0.97 }
        assertTrue("video: the poster dimmed before the player mounted",
            lit.subList(stillFull.coerceIn(0, firstMounted), firstMounted).none { it.lum < posterLum * 0.97 })
        // V3: a dissolve, not a cut: at least two intermediate shots, even when
        // the hosted emulator renders the final live frame black.
        assertTrue("video: the poster cut instead of dissolving: ${between.map { "%.0f".format(it.lum) }}",
            between.size >= 2 || abs(posterLum - live) <= 3.0)
        shots.forEach { it.bitmap?.recycle() }
    }

    /**
     * #2037: the app window's own pixels now (PixelCopy of its layers, the
     * video SurfaceView included): a description, the lit bounds and the
     * centre brightness; the description names a failed read.
     */
    private fun windowRead(): Triple<String, Rect?, Double> = runCatching {
        val copy = rule.onRoot().captureWhole().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        val b = photoBounds(copy)
        val l = centreLum(copy)
        copy.recycle()
        Triple("centre lum %.1f bounds %s".format(l, b?.toShortString()), b, l)
    }.getOrElse { Triple("window read failed: ${it.stackTraceToString()}", null, 0.0) }

    private val posterMatcher = SemanticsMatcher("video first-frame poster") {
        it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag) ==
            "atlas-viewer-video-first-frame-poster"
    }

    private var shown by mutableStateOf<MediaRecord?>(null)
    private var contentSet = false

    /** Opens [photo] on the paused clock and grabs every frame until the base has settled. */
    private fun captureOpen(photo: MediaRecord, epoch: Long, dark: Boolean): List<Frame> {
        rule.mainClock.autoAdvance = false
        if (!contentSet) {
            contentSet = true
            rule.setContent {
                AtlasGalleryTheme(dark = dark) {
                    CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch) {
                        shown?.let { media ->
                            androidx.compose.runtime.key(media.uri) {
                                GalleryViewer(listOf(media), media.uri, onBack = {})
                            }
                        }
                    }
                }
            }
        }
        // One frame with nothing open, so each open starts as a fresh viewer.
        shown = null
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        shown = photo
        val frames = mutableListOf<Frame>()
        val deadline = SystemClock.uptimeMillis() + 30_000L
        var settledFrames = 0
        var ms = 0L
        while (SystemClock.uptimeMillis() < deadline) {
            rule.mainClock.advanceTimeByFrame()
            ms += 16
            val image = rule.onRoot().captureWhole().asAndroidBitmap()
            val bitmap = image.copy(Bitmap.Config.ARGB_8888, false)
            val arrival = stamp(ViewerPhotoArrivalKey) ?: ""
            // Before the base arrives keep pixels for the first and latest frame only.
            frames.lastOrNull()?.takeIf { frames.size > 1 && it.arrival.isEmpty() }
                ?.let { it.bitmap?.recycle(); it.bitmap = null }
            frames += Frame(ms, arrival, photoBounds(bitmap), centreLum(bitmap), bitmap)
            if (arrival.isNotEmpty() && ++settledFrames > AtlasMotion.IMAGE_ARRIVAL_MS / 16 + 6) break
        }
        rule.mainClock.autoAdvance = true
        check(frames.isNotEmpty())
        return frames
    }

    private fun <T> stamp(key: SemanticsPropertyKey<T>): T? = rule.onAllNodes(
        SemanticsMatcher("$key") { it.config.getOrNull(key) != null }).fetchSemanticsNodes()
        .firstOrNull()?.config?.getOrNull(key)

    /** The lit photo rectangle, walking out from the centre until the black ground; null when the centre is dark. */
    private fun photoBounds(b: Bitmap): Rect? {
        val cx = b.width / 2
        val cy = b.height / 2
        fun lit(x: Int, y: Int) = b.getPixel(x, y).let { Color.red(it) + Color.green(it) + Color.blue(it) > 45 }
        if (!lit(cx, cy)) return null
        fun walk(dx: Int, dy: Int): Int {
            var x = cx
            var y = cy
            var dark = 0
            while (x + dx in 0 until b.width && y + dy in 0 until b.height) {
                x += dx; y += dy
                if (lit(x, y)) dark = 0 else if (++dark >= 4) return if (dx != 0) x - 4 * dx else y - 4 * dy
            }
            return if (dx != 0) x else y
        }
        return Rect(walk(-1, 0), walk(0, -1), walk(1, 0), walk(0, 1))
    }

    /** Share (0-1) of the whole screen, sampled every 20 px, that is black (#1938). */
    private fun blackShare(b: Bitmap): Double {
        var black = 0
        var n = 0
        for (y in 0 until b.height step 20) for (x in 0 until b.width step 20) {
            val c = b.getPixel(x, y)
            if (Color.red(c) + Color.green(c) + Color.blue(c) <= 24) black++
            n++
        }
        return black.toDouble() / n
    }

    /** Mean brightness (0-255) of the middle third of the screen. */
    private fun centreLum(b: Bitmap): Double {
        var sum = 0.0
        var n = 0
        for (y in b.height / 3 until b.height * 2 / 3 step 9) for (x in b.width / 3 until b.width * 2 / 3 step 9) {
            val c = b.getPixel(x, y)
            sum += (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000.0
            n++
        }
        return sum / n
    }

    /** One 1080 px wide sheet: each frame cropped to the photo bounds, labelled with its time. */
    private fun saveStrip(name: String, all: List<Frame>, bounds: Rect) {
        val frames = all.filter { it.bitmap != null }
        check(frames.isNotEmpty()) { "$name: no frame pixels kept" }
        val crop = Rect(bounds).apply { inset(-24, -24) }
        crop.intersect(0, 0, frames.first().bitmap!!.width, frames.first().bitmap!!.height)
        val cols = 2
        val cellW = 540
        val cellH = (cellW * crop.height() / crop.width().toFloat()).toInt().coerceAtLeast(40) + 44
        val rows = (frames.size + cols - 1) / cols
        val sheet = Bitmap.createBitmap(cellW * cols, cellH * rows, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.rgb(24, 24, 28))
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 28f }
        frames.forEachIndexed { i, f ->
            val left = (i % cols) * cellW
            val top = (i / cols) * cellH
            canvas.drawBitmap(f.bitmap!!, crop, Rect(left, top + 44, left + cellW, top + cellH), null)
            canvas.drawText("+${f.ms} ms ${f.arrival.ifEmpty { "" }} lum ${"%.0f".format(f.lum)}",
                left + 12f, top + 32f, text)
        }
        val png = ByteArrayOutputStream().also { check(sheet.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        sheet.recycle()
        writeUiEvidenceFile(uiEvidenceDisplayName("$name.png"), png.toByteArray())
    }

    private fun syntheticPhoto(name: String, w: Int, h: Int): MediaRecord {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "$name-${w}x$h.jpg")
        if (!file.exists() || file.length() == 0L) {
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
            val canvas = Canvas(bitmap)
            val paint = Paint()
            paint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
                Color.rgb(60, 130, 210), Color.rgb(235, 175, 70), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null
            paint.color = Color.WHITE
            paint.strokeWidth = 6f
            for (x in 0 until w step 96) canvas.drawLine(x.toFloat(), 0f, x.toFloat(), h.toFloat(), paint)
            for (y in 0 until h step 96) canvas.drawLine(0f, y.toFloat(), w.toFloat(), y.toFloat(), paint)
            val partial = File(file.path + ".part")
            partial.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            bitmap.recycle()
            check(partial.renameTo(file))
        }
        return MediaRecord(name.hashCode().toLong() and 0xFFFFFFL, Uri.fromFile(file).toString(), "Synthetic $name",
            "DCIM/", file.length(), 1_700_000_000_000L, isVideo = false,
            modifiedAtSeconds = 1_700_000_000L, providerVersion = "synthetic-flow6",
            generationModified = 1L, widthPixels = w, heightPixels = h)
    }

    /** 2 s of solid teal H.264 at 12 fps (poster and live frames look the same). */
    private fun encodeSolidVideo(file: File) {
        val width = 320
        val height = 240
        val fps = 12
        val frameCount = 24
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        format.setInteger(MediaFormat.KEY_BIT_RATE, 400_000)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var encoderStarted = false
        var muxerStarted = false
        var track = -1
        val info = MediaCodec.BufferInfo()
        fun drain(expectEnd: Boolean) {
            var attempts = 0
            while (attempts++ < 500) {
                when (val index = encoder.dequeueOutputBuffer(info, 20_000L)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> if (!expectEnd) return
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    else -> if (index >= 0) {
                        val encoded = requireNotNull(encoder.getOutputBuffer(index))
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0) {
                            check(muxerStarted && track >= 0)
                            encoded.position(info.offset)
                            encoded.limit(info.offset + info.size)
                            muxer.writeSampleData(track, encoded, info)
                        }
                        val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        encoder.releaseOutputBuffer(index, false)
                        if (end) return
                    }
                }
            }
            error("Synthetic video encoder did not reach EOS")
        }
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            encoderStarted = true
            for (frame in 0 until frameCount) {
                var slot = encoder.dequeueInputBuffer(100_000L)
                while (slot < 0) {
                    drain(false)
                    slot = encoder.dequeueInputBuffer(100_000L)
                }
                requireNotNull(encoder.getInputImage(slot)).use { fillTeal(it) }
                encoder.queueInputBuffer(slot, 0, width * height * 3 / 2, frame.toLong() * 1_000_000L / fps, 0)
                drain(false)
            }
            var eos = encoder.dequeueInputBuffer(100_000L)
            while (eos < 0) {
                drain(false)
                eos = encoder.dequeueInputBuffer(100_000L)
            }
            encoder.queueInputBuffer(eos, 0, 0, frameCount.toLong() * 1_000_000L / fps,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
        } finally {
            if (muxerStarted) muxer.stop()
            muxer.release()
            if (encoderStarted) encoder.stop()
            encoder.release()
        }
    }

    /** YUV for a mid teal (about RGB 40, 170, 160). */
    private fun fillTeal(image: Image) {
        val values = listOf(125, 145, 80)
        image.planes.forEachIndexed { index, plane ->
            val columns = if (index == 0) image.width else image.width / 2
            val rows = if (index == 0) image.height else image.height / 2
            val buffer = plane.buffer
            for (row in 0 until rows) for (column in 0 until columns) {
                buffer.put(row * plane.rowStride + column * plane.pixelStride, values[index].toByte())
            }
        }
    }

    private companion object {
        const val GRID_PIXELS = 352
    }
}
