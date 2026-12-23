package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.advanceVirtualTime
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.leaveAndReturn
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * MOTION-1 (#583) in the real [MainActivity], with MediaStore, the real detector and
 * Media3's own player: a hold plays the clip inside a motion photo in the still's
 * place, lifting the finger brings back the very same still, the button plays it once,
 * and a damaged clip says why. Five invented photos, made here and deleted afterwards:
 * a Google JPEG, a Samsung JPEG, a Samsung HEIC, a photo without a clip and one whose
 * clip is garbage after its first box. The stills are blue and the clips green, so a frame shows which one
 * is on screen. The rules are proven on the JVM (ViewerMotionPhotoJvmTest).
 */
@RunWith(AndroidJUnit4::class)
class ViewerMotionPhoto583JourneyTest {
    private val photos = MotionPhotos()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule())
        .around(S24DisplayRule()).around(photos).around(compose)

    private val longPress = ViewConfiguration.getLongPressTimeout().toLong()
    private val doubleTap = ViewConfiguration.getDoubleTapTimeout().toLong()
    private val play = hasTestTag(BUTTON) and hasContentDescription("Play motion photo")
    private val stop = hasTestTag(BUTTON) and hasContentDescription("Stop motion photo")

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        compose.onNodeWithTag("atlas-viewer").performTouchInput(block)
        compose.waitForIdle()
    }
    private fun hold() { touch { down(Offset(width * .5f, height * .42f)) }; compose.advanceVirtualTime(longPress + 50) }
    private fun back() = compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    private fun there(tag: String) = compose.exists(hasTestTag(tag), useUnmergedTree = true)
    private fun photo(i: Int) = compose.exists(hasTestTag("atlas-photo-surface") and
        hasContentDescription("Photo viewer: ${photos.name(i)}"))

    /** Opens the first photo with its details under it, as the app does, or with them put away. */
    private fun open(details: Boolean = false) {
        compose.awaitThat("the photos on the timeline", timeoutMs = 60_000L) {
            photos.ids.all { compose.exists(hasTestTag("atlas-timeline-media-$it")) } }
        val vm = androidx.lifecycle.ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        var epoch = vm.publishedInventory.value.epoch
        var since = SystemClock.uptimeMillis()
        compose.awaitThat("the catalogue stops republishing", timeoutMs = 60_000L) {
            val now = vm.publishedInventory.value.epoch
            if (now != epoch) { epoch = now; since = SystemClock.uptimeMillis() }
            !vm.busy.value && SystemClock.uptimeMillis() - since >= 1_500L
        }
        compose.tap(hasTestTag("atlas-timeline-media-${photos.ids[GOOGLE]}"))
        compose.awaitThat("the first photo") { photo(GOOGLE) }
        if (details) return
        compose.showViewerFullScreen()
        compose.awaitThat("the photo alone") { !there("atlas-viewer-details") && there("atlas-viewer-bottom-chrome") }
        compose.advanceVirtualTime(600)
    }
    private fun next(i: Int) {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.PageRight))
            .performSemanticsAction(SemanticsActions.PageRight) { it() }
        compose.awaitThat("photo $i", timeoutMs = 30_000L) { photo(i) }
        compose.advanceVirtualTime(600)
    }
    private fun awaitButton(what: String) = compose.awaitThat("the button of $what", timeoutMs = 30_000L) { compose.exists(play) }
    private fun awaitClip(what: String) = compose.awaitThat("$what covers its still", timeoutMs = 30_000L) {
        compose.exists(SemanticsMatcher.expectValue(ViewerMotionShownKey, 1f), useUnmergedTree = true) }
    private fun awaitStill(why: String) = compose.awaitThat("the still again: $why") { !there(CLIP) }

    /** What [clipColour] last read, or why it read nothing: a clip that is not green says what it was. */
    private var clipSeen = "nothing read yet"
    /** The colour in the middle of the frame the player put on the clip's own surface. */
    private fun clipColour(): Int? {
        var colour: Int? = null
        compose.activityRule.scenario.onActivity { activity ->
            fun find(view: View): List<TextureView> = (view as? TextureView)?.let(::listOf)
                ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { find(group.getChildAt(it)) } }.orEmpty()
            val views = find(activity.window.decorView)
            colour = views.firstOrNull()?.getBitmap(30, 40)?.let { it.getPixel(15, 5).also { _ -> it.recycle() } }
            clipSeen = "colour ${colour?.let(Integer::toHexString)} of " +
                views.map { "${it.width}x${it.height} available=${it.isAvailable} alpha=${it.alpha}" }
        }
        return colour
    }
    private fun awaitGreen(what: String) {
        val since = SystemClock.elapsedRealtime()
        val seen = linkedMapOf<String, Long>()
        var pictured = false
        try {
            compose.awaitThat("$what shows its own green frames") {
                val green = clipColour()?.let { Color.green(it) > Color.red(it) + 60 && Color.green(it) > Color.blue(it) + 60 } == true
                val after = SystemClock.elapsedRealtime() - since
                seen.getOrPut(clipSeen) { after }
                // The clip is six seconds long: this is what the glass shows in the middle of it.
                if (!green && !pictured && after > 2_000L) { pictured = true; saveUiEvidence("motion-583-not-green.png") }
                green
            }
        } catch (late: AssertionError) {
            throw AssertionError("$what was never green; read, with the first moment in ms: $seen", late)
        } finally { Log.i("ATLAS_583", "$what: $seen") }
    }

    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInWindow

    /** The middle of the window, where only the photo is, as it is on the glass. */
    private fun glass(): IntArray {
        val shot = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        val pixels = shot.copy(Bitmap.Config.ARGB_8888, false)
        shot.recycle()
        return IntArray(20 * 20) { i ->
            pixels.getPixel(pixels.width * (5 + i % 20 * 45 / 10) / 100, pixels.height * (30 + i / 20 * 15 / 10) / 100)
        }.also { pixels.recycle() }
    }
    private fun difference(a: IntArray, b: IntArray) = a.indices.maxOf { i ->
        maxOf(abs(Color.red(a[i]) - Color.red(b[i])), abs(Color.green(a[i]) - Color.green(b[i])),
            abs(Color.blue(a[i]) - Color.blue(b[i]))) }

    @Test fun aHoldPlaysTheClipInTheStillsPlaceAndLiftingBringsTheStillBack() {
        open()
        awaitButton("the Google photo")
        compose.advanceVirtualTime(600)
        saveUiEvidence("motion-583-still.png")
        val before = glass()

        hold()
        awaitClip("the Google clip")
        awaitGreen("the Google clip")
        // 3:4 in a window that is taller: as wide as the window, half-way down, like the still.
        val window = bounds("atlas-viewer"); val clip = bounds(CLIP)
        assertEquals("$clip in $window", window.width, clip.width, 2f)
        assertEquals("$clip", 4f / 3f, clip.height / clip.width, .01f)
        assertEquals("$clip in $window", window.center.y, clip.center.y, 2f)
        saveUiEvidence("motion-583-held.png")
        val during = glass()
        touch { up() }
        awaitStill("lifted")
        compose.advanceVirtualTime(doubleTap + 300)
        assertTrue("the controls stay", there("atlas-viewer-bottom-chrome"))
        saveUiEvidence("motion-583-lifted.png")
        val after = glass()
        Log.i("ATLAS_583", "largest colour step: still to clip ${difference(before, during)}, before to after ${difference(before, after)}")
        assertTrue("the clip was another picture", difference(before, during) > 60)
        assertTrue("the same still, in the same place: ${difference(before, after)}", difference(before, after) <= 6)

        // Home while the finger is still down: the still, and no clip on return.
        hold()
        awaitClip("the clip again")
        compose.leaveAndReturn()
        compose.awaitThat("the still is back", timeoutMs = 30_000L) { photo(GOOGLE) && !there(CLIP) }
        touch { cancel() }
        awaitButton("the Google photo after coming back")

        // To the end with the finger down: one time, no loop.
        hold()
        awaitClip("a last time")
        compose.awaitThat("the end of the clip", timeoutMs = 30_000L) { !there(CLIP) }
        compose.advanceVirtualTime(longPress * 3)
        assertTrue("no second time", !there(CLIP))
        touch { up() }
    }

    @Test fun theButtonPlaysEveryKindOnceAndBackEndsIt() {
        open(details = true)
        awaitButton("the Google photo")
        compose.advanceVirtualTime(800)
        saveUiEvidence("motion-583-details.png")
        compose.showViewerFullScreen()
        compose.awaitThat("the photo alone") { !there("atlas-viewer-details") && there("atlas-viewer-bottom-chrome") }
        compose.advanceVirtualTime(600)

        compose.tap(play)
        awaitClip("the Google clip")
        assertTrue(compose.exists(stop))
        awaitGreen("the Google clip")
        saveUiEvidence("motion-583-playing.png")
        compose.awaitThat("it ends by itself", timeoutMs = 30_000L) { compose.exists(play) && !there(CLIP) }

        for ((i, kind) in listOf(SAMSUNG to "the Samsung JPEG", HEIC to "the Samsung HEIC")) {
            next(i)
            awaitButton(kind)
            compose.tap(play)
            awaitClip(kind)
            awaitGreen(kind)
            if (i == HEIC) saveUiEvidence("motion-583-heic-playing.png")
            back()
            awaitStill("Back")
            assertTrue("Back ended the clip, not the viewer", photo(i))
        }

        next(PLAIN)
        // Far longer than any lookup before it took.
        val since = SystemClock.elapsedRealtime()
        compose.awaitThat("three seconds in which a button could come") {
            there(BUTTON) || SystemClock.elapsedRealtime() - since > 3_000L }
        assertTrue("no button on an ordinary photo", !there(BUTTON))
        hold()
        assertTrue(!there(CLIP))
        touch { up() }
    }

    @Test fun aDamagedClipSaysWhyAndLeavesTheStill() {
        open()
        for (i in SAMSUNG..DAMAGED) next(i)
        awaitButton("the photo with a damaged clip")
        compose.tap(play)
        compose.awaitThat("the reason", timeoutMs = 30_000L) {
            there(FAILURE) && compose.exists(hasText("Motion photo can't be played", substring = true)) }
        saveUiEvidence("motion-583-damaged.png")
        assertTrue(!there(CLIP))
        assertTrue(photo(DAMAGED))
        val words = compose.onNodeWithTag(FAILURE).fetchSemanticsNode().config
            .getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty().joinToString { it.text }
        Log.i("ATLAS_583", "damaged clip: $words")
        assertTrue(words, "ERROR_CODE_" in words.replace("\u200B", ""))
    }

    /** Five photos at the top of the timeline. */
    private class MotionPhotos : TestRule {
        private val run = java.util.UUID.randomUUID().toString().take(8)
        private val uris = mutableListOf<Uri>()
        private lateinit var context: Context
        val ids get() = uris.map(ContentUris::parseId)
        fun name(i: Int) = "ATLAS_583_${run}_$i.${if (i == HEIC) "heic" else "jpg"}"

        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                context = instrumentation.targetContext
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                    instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
                clearGalleryInventoryCacheForTest(context)
                val clip = File.createTempFile("motion-583-", ".mp4", context.cacheDir)
                try {
                    encode(clip)
                    val mp4 = clip.readBytes()
                    val heic = instrumentation.context.assets.open("editor/synthetic-quadrant-64x48.heic").use { it.readBytes() }
                    // It begins like a clip, or Atlas would not offer it; the rest is noise.
                    val first = ByteBuffer.wrap(mp4).getInt()
                    check(String(mp4, 4, 4) == "ftyp" && first in 8..1_024) { "the clip begins with $first bytes of ${String(mp4, 4, 4)}" }
                    val noise = mp4.copyOf(first) + ByteArray(mp4.size - first).also { java.util.Random(583).nextBytes(it) }
                    val noon = java.time.LocalDate.now().plusDays(3).atTime(12, 0)
                        .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                    val files = listOf(google(mp4), still(1) + trailer(mp4),
                        // HEIC keeps the clip in the file and only its place in the trailer.
                        heic + mp4 + trailer("mpv2".toByteArray() + ByteBuffer.allocate(8).putInt(heic.size).putInt(mp4.size).array()),
                        still(3), google(noise))
                    // MediaStore drops a date the file itself does not hold. What counts then is the second of
                    // writing, so all five have to fall in one; on the edge of two they are written again.
                    for (attempt in 1..5) {
                        removeAll()
                        files.forEachIndexed { i, bytes -> insert(bytes, i, noon - i * 60_000L) }
                        if (uris.map(::writtenAt).distinct().size == 1) break
                    }
                    base.evaluate()
                } finally {
                    clip.delete()
                    removeAll()
                }
            }
        }

        private fun removeAll() {
            uris.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
            uris.clear()
        }

        private fun writtenAt(uri: Uri): Long = context.contentResolver.query(
            uri, arrayOf(MediaStore.MediaColumns.DATE_MODIFIED), null, null, null)!!.use { it.moveToFirst(); it.getLong(0) }

        private fun insert(bytes: ByteArray, i: Int, taken: Long) {
            val resolver = context.contentResolver
            val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name(i))
                put(MediaStore.MediaColumns.MIME_TYPE, if (i == HEIC) "image/heic" else "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-SYNTHETIC-$run/")
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })) { "MediaStore refused ${name(i)}" }.also { uris += it }
            requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            check(resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
            }, null, null) == 1) { "${name(i)} stayed pending" }
        }

        /** A blue 3:4 still with lighter bars, so that a shift would show. */
        private fun still(i: Int): ByteArray {
            val bitmap = Bitmap.createBitmap(900, 1_200, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(24 + i * 8, 52, 118 + i * 12))
            val paint = Paint().apply { color = Color.rgb(150, 170, 215) }
            for (row in 0 until 6) canvas.drawRect(90f + row * 60, 90f + row * 180, 330f + row * 90, 170f + row * 180, paint)
            return ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
                .toByteArray().also { bitmap.recycle() }
        }

        /** The still, then the clip, and an XMP directory that names its length. */
        private fun google(clip: ByteArray): ByteArray {
            val jpeg = still(0)
            val xmp = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray() + """
                <x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description xmlns:Camera="http://ns.google.com/photos/1.0/camera/"
                  xmlns:Container="http://ns.google.com/photos/1.0/container/"
                  xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
                  Camera:MotionPhoto="1" Camera:MotionPhotoVersion="1">
                <Container:Directory><rdf:Seq>
                <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary"/></rdf:li>
                <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto"
                  Item:Length="${clip.size}"/></rdf:li>
                </rdf:Seq></Container:Directory></rdf:Description></rdf:RDF></x:xmpmeta>
            """.trimIndent().toByteArray()
            val size = xmp.size + 2
            return jpeg.copyOf(2) + byteArrayOf(0xff.toByte(), 0xe1.toByte(), (size shr 8).toByte(), size.toByte()) + xmp +
                jpeg.copyOfRange(2, jpeg.size) + clip
        }

        /** Samsung's trailer with one MotionPhoto_Data block, as in MotionPhotoLookupDeviceTest. */
        private fun trailer(data: ByteArray): ByteArray {
            val name = "MotionPhoto_Data".toByteArray()
            val block = 8 + name.size + data.size
            return ByteBuffer.allocate(block + 32).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x0a30 shl 16).putInt(name.size).put(name).put(data)
                .put("SEFH".toByteArray()).putInt(101).putInt(1).putInt(0x0a30 shl 16).putInt(block).putInt(block)
                .putInt(24).put("SEFT".toByteArray()).array()
        }

        /** Six seconds of a green 3:4 picture with a bright bar that crosses it. */
        private fun encode(file: File) {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, 600_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val info = MediaCodec.BufferInfo()
            var track = -1
            var started = false
            fun drain(ending: Boolean) {
                repeat(2_000) {
                    val index = encoder.dequeueOutputBuffer(info, 20_000L)
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!ending) return }
                    else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                    } else if (index >= 0) {
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!config && info.size > 0) {
                            check(track >= 0) { "a frame came before the format" }
                            muxer.writeSampleData(track, requireNotNull(encoder.getOutputBuffer(index)), info)
                        }
                        encoder.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
                error("the synthetic clip never reached its end")
            }
            fun input(): Int {
                var index = encoder.dequeueInputBuffer(100_000L)
                while (index < 0) { drain(false); index = encoder.dequeueInputBuffer(100_000L) }
                return index
            }
            try {
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start(); started = true
                for (frame in 0 until FRAMES) {
                    val index = input()
                    requireNotNull(encoder.getInputImage(index)).use { draw(it, frame) }
                    encoder.queueInputBuffer(index, 0, WIDTH * HEIGHT * 3 / 2, frame * 1_000_000L / FPS, 0)
                    drain(false)
                }
                encoder.queueInputBuffer(input(), 0, 0, FRAMES * 1_000_000L / FPS, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drain(true)
            } finally {
                if (track >= 0) muxer.stop()
                muxer.release()
                if (started) encoder.stop()
                encoder.release()
            }
        }

        /** Green ground; the bar keeps to the lower half, below the point [clipColour] reads. */
        private fun draw(image: Image, frame: Int) {
            val bar = WIDTH * frame / FRAMES
            image.planes.forEachIndexed { plane, at ->
                val shrink = if (plane == 0) 1 else 2
                val ground = when (plane) { 0 -> 90; 1 -> 90; else -> 60 }
                for (row in 0 until HEIGHT / shrink) for (col in 0 until WIDTH / shrink) {
                    val lit = plane == 0 && row > HEIGHT / 2 && col in bar until bar + WIDTH / 10
                    at.buffer.put(row * at.rowStride + col * at.pixelStride, (if (lit) 220 else ground).toByte())
                }
            }
        }

        private companion object { const val WIDTH = 240; const val HEIGHT = 320; const val FPS = 10; const val FRAMES = 60 }
    }

    private companion object {
        const val GOOGLE = 0
        const val SAMSUNG = 1
        const val HEIC = 2
        const val PLAIN = 3
        const val DAMAGED = 4
        const val BUTTON = "atlas-motion-button"
        const val CLIP = "atlas-motion-clip"
        const val FAILURE = "atlas-motion-failure"
    }
}
