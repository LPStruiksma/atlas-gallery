package nl.atlas.gallery

import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.core.view.allViews
import androidx.media3.ui.PlayerView
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.onMainThread
import nl.atlas.gallery.testkit.tap
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.abs

/** Runs inside the daily test's rule chain, including its MediaStore library and real activity. */
internal fun AcceptanceDailyJourneyTest.runM3Journey() {
    val base = "M3-${UUID.randomUUID()}"
    val video = hasContentDescription("Video viewer: $base.mp4")
    val photo = hasContentDescription("Photo viewer: $base.jpg")
    val playPause = hasTestTag("atlas-video-play-pause")
    val more = hasTestTag("atlas-viewer-more-menu")
    val details = hasTestTag("atlas-viewer-details")

    fun publish(bytes: ByteArray, isVideo: Boolean): Uri {
        val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uri = requireNotNull(resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, if (isVideo) "$base.mp4" else "$base.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, if (isVideo) "video/mp4" else "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/$base/")
            put(MediaStore.MediaColumns.DATE_TAKEN, System.currentTimeMillis())
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })) { "MediaStore refused $base in $collection" }
        created += uri
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
        check(resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null) == 1) { "Could not publish $uri" }
        return uri
    }

    // Keep creation failures inside each affected step, including the original encoder error.
    val clip = runCatching {
        val file = File.createTempFile(base, ".mp4", instrumentation.targetContext.cacheDir)
        try {
            ViewerVideoChromeJourneyTest().encodeSolidColourVideo(file)
            file
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }
    val movie by lazy { runCatching { publish(longVideo(clip.getOrThrow()), true) } }
    val still by lazy { runCatching { publish(motionJpeg(clip.getOrThrow().readBytes()), false) } }

    fun open(isVideo: Boolean) {
        if (compose.exists(more)) dismissWithBack(compose, more)
        if (compose.exists(details)) dismissWithBack(compose, details)
        val viewer = if (isVideo) video else photo
        if (!compose.exists(viewer)) {
            pictures()
            val uri = (if (isVideo) movie else still).getOrThrow()
            compose.tap(showPhoto(uri, isVideo)) { compose.exists(viewer) }
            compose.awaitWindowSettled()
        }
        if (isVideo) compose.awaitThat("Media3 prepared $base.mp4") { (playback()?.duration ?: 0L) > 0L }
    }

    fun controls() {
        if (!compose.exists(playPause)) {
            compose.onNode(video).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForNode(playPause, 5_000L)
        }
    }

    fun playing(want: Boolean) {
        controls()
        if (checkNotNull(playback()) { "No attached player for $base" }.playing != want) compose.tap(playPause)
        compose.awaitThat("$base playing=$want") { playback()?.playing == want }
    }

    fun hold(whileHeld: () -> Unit) {
        // The pager remains mounted even if the embedded clip replaces the still.
        val node = compose.onNodeWithTag("atlas-main-pager")
        node.performTouchInput { down(center) }
        try {
            compose.mainClock.advanceTimeBy(700L)
            whileHeld()
        } finally {
            node.performTouchInput { up() }
        }
    }

    fun frames(): List<Uri> {
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return requireNotNull(resolver.query(images, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("${base}_frame_%.jpg"), null)).use { c ->
            buildList { while (c.moveToNext()) add(ContentUris.withAppendedId(images, c.getLong(0))) }
        }
    }

    // Sample the rendered picture, including the SurfaceView. A black or covered player cannot pass.
    fun picture(y: Float = .5f): Int {
        val image = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        return try { image.getPixel(image.width / 2, (image.height * y).toInt()) }
        finally { image.recycle() }
    }

    fun checkDetails(isVideo: Boolean) {
        open(isVideo)
        val viewer = if (isVideo) video else photo
        compose.onNodeWithTag("atlas-main-pager").performTouchInput {
            swipeUp(startY = height * .65f, endY = height * .15f)
        }
        compose.awaitThat("Details open over $viewer") { compose.exists(details) && compose.exists(viewer) }
        compose.awaitWindowSettled()
        val panel = compose.onNode(details).fetchSemanticsNode().boundsInWindow
        val height = compose.onNodeWithTag("atlas-viewer").fetchSemanticsNode().boundsInWindow.height
        check(panel.top > 0 && panel.top < height) { "Details $panel leaves no picture or is off screen ($height)" }
        val pixel = picture(panel.top / (2 * height))
        check(if (isVideo) red(pixel) || blue(pixel) else cyan(pixel)) {
            "Expected $viewer above Details $panel, saw ARGB ${pixel.toUInt().toString(16)}"
        }
        back()
        compose.awaitThat("only Details closed, still on $viewer") {
            !compose.exists(details) && !compose.exists(hasTestTag("atlas-details-drag-preview")) && compose.exists(viewer)
        }
    }

    try {
        step(1, "Open a video and watch the position advance") {
            open(true)
            val before = checkNotNull(playback()) { "No attached player for $base" }
            compose.awaitThat("playing beyond $before", 5_000L) {
                playback()?.let { it.playing && it.position > before.position } == true
            }
        }
        step(2, "Hold for 2× and release to the previous speed") {
            open(true)
            playing(true)
            val before = checkNotNull(playback()) { "No attached player for $base" }
            check(before.speed != 2f) { "Already at 2× before hold: $before" }
            hold {
                compose.awaitThat("playing at 2× while held, started at $before", 3_000L) {
                    playback()?.let { it.playing && it.speed == 2f && it.position > before.position } == true
                }
            }
            compose.awaitThat("release restores ${before.speed}×") {
                playback()?.let { it.playing && it.speed == before.speed } == true
            }
        }
        step(3, "Double-tap right and left to seek ten seconds each way") {
            open(true)
            playing(false)
            val start = checkNotNull(playback()) { "No attached player for $base" }
            check(start.duration - start.position > 10_000L) { "No room for a ten-second seek: $start" }
            fun seek(x: Float, target: Long) {
                compose.onNode(video).performTouchInput { doubleClick(Offset(width * x, center.y)) }
                compose.awaitThat("double-tap at $x reached $target ms from $start", 3_000L) {
                    playback()?.let { !it.playing && abs(it.position - target) < 100L } == true
                }
            }
            seek(.8f, start.position + 10_000L)
            seek(.2f, start.position)
        }
        step(4, "Choose 1.5× and keep it through pause and resume") {
            open(true)
            playing(true)
            compose.tap(hasTestTag("atlas-viewer-more")) { compose.exists(more) }
            compose.tap(hasText("Playback speed", substring = true)) { compose.exists(hasText("1.5×")) }
            compose.tap(hasText("1.5×"))
            compose.awaitThat("1.5× applied to $base") { playback()?.speed == 1.5f }
            playing(false)
            playing(true)
            check(compose.exists(video) && playback()?.speed == 1.5f) { "$base after resume: ${playback()}" }
        }
        step(5, "Save the current frame and keep the original video") {
            open(true)
            playing(false)
            val uri = movie.getOrThrow()
            fun bytes() = requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
            val original = bytes()
            val save = hasTestTag("atlas-video-save-frame")
            if (!compose.exists(save)) {
                compose.onNode(isSelected() and hasContentDescription("$base.mp4", substring = true))
                    .performTouchInput { longClick() }
            }
            check(frames().isEmpty()) { "Frame already exists for $base: ${frames()}" }
            compose.tap(save)
            compose.awaitThat("new frame beside $uri") { frames().isNotEmpty() }
            val frame = frames().single()
            pictures()
            showPhoto(frame)
            check(bytes().contentEquals(original)) { "$uri changed after saving $frame" }
        }
        step(6, "See the motion mark in Pictures and the viewer") {
            pictures()
            val tile = showPhoto(still.getOrThrow())
            val mark = hasContentDescription("Motion photo", substring = true, ignoreCase = true)
            compose.awaitThat("motion mark on $tile", 5_000L) {
                compose.exists(tile and (mark or hasAnyDescendant(mark)), useUnmergedTree = true)
            }
            open(false)
            compose.awaitThat("motion mark in the viewer for $base.jpg", 5_000L) {
                compose.exists(mark and hasAnyAncestor(hasTestTag("atlas-viewer")) and
                    !hasAnyAncestor(hasTestTag("atlas-filmstrip")), useUnmergedTree = true)
            }
        }
        step(7, "Hold the motion photo to play and release to the still") {
            open(false)
            compose.awaitThat("cyan still before holding") { cyan(picture()) }
            hold {
                compose.awaitThat("red first half of the embedded clip", 3_000L) { red(picture()) }
                compose.awaitThat("blue second half of the embedded clip", 4_000L) { blue(picture()) }
            }
            compose.awaitThat("cyan still restored on release", 1_000L) { compose.exists(photo) && cyan(picture()) }
        }
        step(8, "Pull up Details and close only Details on a photo and a video") {
            val failures = listOf(false, true).mapNotNull { isVideo ->
                runCatching { checkDetails(isVideo) }.exceptionOrNull()
            }
            if (failures.isNotEmpty()) {
                val error = AssertionError("Details failed on ${failures.size} of 2 items")
                failures.forEach { error.addSuppressed(it) }
                throw error
            }
        }
        runCatching { report("acceptance-m3-journey.jsonl", "journey: atlas-m3 passed", "ATLAS_DIAG") }
            .onFailure { Log.e("ATLAS_DIAG", "Writing acceptance-m3-journey.jsonl", it) }
    } finally {
        clip.getOrNull()?.delete()
        runCatching { created.addAll(frames()) }.onFailure { Log.w("ATLAS_DIAG", "Finding $base frames", it) }
        created.forEach { uri ->
            runCatching { resolver.delete(uri, null, null) }.onFailure { Log.w("ATLAS_DIAG", "Cleanup $uri", it) }
        }
    }
}

private data class Playback(val playing: Boolean, val position: Long, val duration: Long, val speed: Float)

// Read the actual player on its application thread. Only phone gestures change it.
private fun AcceptanceDailyJourneyTest.playback(): Playback? {
    val activity = compose.activity
    return onMainThread {
        activity.window.decorView.allViews.filterIsInstance<PlayerView>().mapNotNull { it.player }
            .singleOrNull()?.let { Playback(it.isPlaying, it.currentPosition, it.duration, it.playbackParameters.speed) }
    }
}

private fun cyan(c: Int) = Color.green(c) > 160 && Color.blue(c) > 160 && Color.red(c) < 90
private fun red(c: Int) = Color.red(c) > 160 && Color.green(c) < 90 && Color.blue(c) < 90
private fun blue(c: Int) = Color.blue(c) > 160 && Color.green(c) < 90 && Color.red(c) < 90

// Remux the four-second red/blue fixture ten times without another encode.
private fun longVideo(source: File): ByteArray {
    val output = File.createTempFile("M3-long-", ".mp4", source.parentFile)
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(source.absolutePath)
        extractor.selectTrack(0)
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val track = muxer.addTrack(extractor.getTrackFormat(0))
            val buffer = ByteBuffer.allocateDirect(source.length().toInt())
            val info = MediaCodec.BufferInfo()
            muxer.start()
            repeat(10) { loop ->
                extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                while (extractor.sampleTime >= 0) {
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    val sync = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                    info.set(0, size, loop * 4_000_000L + extractor.sampleTime,
                        if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(track, buffer, info)
                    if (!extractor.advance()) break
                }
            }
            muxer.stop()
        } finally { muxer.release() }
        return output.readBytes()
    } finally {
        extractor.release()
        output.delete()
    }
}

// MotionPhotoLookupDeviceTest's Google XMP layout with a playable embedded MP4.
private fun motionJpeg(clip: ByteArray): ByteArray {
    val bitmap = Bitmap.createBitmap(128, 96, Bitmap.Config.ARGB_8888)
    val out = ByteArrayOutputStream()
    try {
        bitmap.eraseColor(Color.CYAN)
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) { "Could not encode cyan JPEG" }
    } finally { bitmap.recycle() }
    val jpeg = out.toByteArray()
    val xmp = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray() + """
        <x:xmpmeta xmlns:x="adobe:ns:meta/">
          <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
            <rdf:Description xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
              GCamera:MicroVideo="1" GCamera:MicroVideoOffset="${clip.size}"/>
          </rdf:RDF>
        </x:xmpmeta>
    """.trimIndent().toByteArray()
    return ByteBuffer.allocate(jpeg.size + xmp.size + 4 + clip.size).put(jpeg, 0, 2)
        .putShort(0xffe1.toShort()).putShort((xmp.size + 2).toShort()).put(xmp)
        .put(jpeg, 2, jpeg.size - 2).put(clip).array()
}
