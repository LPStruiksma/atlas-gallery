package nl.atlas.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.motionScales
import nl.atlas.gallery.testkit.withAnimatorScale
import nl.atlas.gallery.testkit.withRealMotion
import org.junit.rules.ExternalResource
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * FLOW-EV (#1593). Read-only motion samples of the *running* Atlas
 * Activity, using deleted-after-test synthetic MediaStore pictures. Each
 * contact sheet has six full-resolution 1080x2340 screenshots at 0/40/80/120/160/240 ms.
 * We deliberately assert only successful capture, never a preferred pose,
 * easing curve or animation. A cut produces six near-identical panels.
 *
 * No workflow edit or ambient animation setting leak: the CI emulator can
 * keep disable-animations=true, while this test restores animator scale.
 */
@RunWith(AndroidJUnit4::class)
class MotionTourEvidenceTest {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(12) { if (it % 2 == 0) 120 to 90 else 90 to 120 },
        folderOf = { "ATLAS-Motion-Tour-1593" },
        // PNG MediaStore DATE_TAKEN can be dropped on a rescan. The shared
        // fixture accepts a date-bearing camera name so the gallery filename
        // date fallback recovers the same anniversary as DATE_TAKEN.
        nameOf = { step, taken ->
            val day = java.time.Instant.ofEpochMilli(taken)
                .atZone(ZoneId.systemDefault()).toLocalDate()
            "IMG_${day.toString().replace("-", "")}_120000_FLOW_EV_$step.png"
        },
        // The real Stories planner requires at least three On-this-day items
        // from previous years. Twelve consecutive recent dates produce an
        // empty Stories route, not a story tile to capture.
        takenOf = { step, _ ->
            // The first item must also be in a prior year. A current-year
            // anniversary is not eligible for the On-this-day story.
            LocalDate.now(ZoneId.systemDefault()).minusYears(step.toLong() + 1L)
                .atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
    )
    private val compose = createAndroidComposeRule<MainActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var videoUri: Uri? = null
    private var videoFile: File? = null
    private val syntheticVideoFixture = object : ExternalResource() {
        override fun before() = createSyntheticVideoFixture()
        override fun after() = removeSyntheticVideoFixture()
    }
    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(VideoAutoplayRule(on = false)).around(fixtures)
            .around(syntheticVideoFixture).around(compose)

    private fun createSyntheticVideoFixture() {
        val file = File.createTempFile("atlas-flow-ev-1593-", ".mp4", context.cacheDir)
        videoFile = file
        try {
            encodeSyntheticVideo(file)
            val uri = requireNotNull(context.contentResolver.insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "atlas-motion-tour-1593.mp4")
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/ATLAS-Motion-Tour-1593/")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                })) { "Synthetic motion-tour video MediaStore insert returned null" }
            videoUri = uri
            requireNotNull(context.contentResolver.openOutputStream(uri)) {
                "Synthetic motion-tour video output stream unavailable for $uri"
            }.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            }
            val published = context.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null)
            check(published == 1) {
                "Synthetic motion-tour video publication updated $published rows for $uri"
            }
        } catch (failure: Throwable) {
            try {
                removeSyntheticVideoFixture()
            } catch (cleanupFailure: Throwable) {
                failure.addSuppressed(cleanupFailure)
            }
            Log.e("ATLAS_MOTION_TOUR", "Synthetic video fixture creation failed", failure)
            throw AssertionError(
                "Synthetic motion-tour video fixture creation failed: ${Log.getStackTraceString(failure)}",
                failure
            )
        }
    }

    private fun removeSyntheticVideoFixture() {
        videoUri?.let { uri ->
            val deleted = context.contentResolver.delete(uri, null, null)
            check(deleted == 1 || deleted == 0) {
                "Synthetic motion-tour video cleanup deleted $deleted rows for $uri"
            }
        }
        videoFile?.let { file ->
            check(!file.exists() || file.delete()) {
                "Synthetic motion-tour video temp-file cleanup failed for ${file.absolutePath}"
            }
        }
    }

    @Test fun contactSheets() = withAnimatorScale("1") {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        // Navigation operates on the real Activity, not a component mock.
        // Every sample resets its entry state before the next named journey.
        // Prepare real-Activity navigation with auto advance enabled; freeze
        // only for the user gesture that the sheet is intended to show.
        journey("grid-viewer", prepare = {
            goPictures()
            compose.waitForNode(mediaTile())
        }) {
            compose.onNode(firstPhotoTile()).performClick()
        }
        journey("viewer-swipe", prepare = {
            openFirstPhoto()
        }) {
            // On the photo: the middle of the screen belongs to the sheet (#142).
            compose.onNodeWithTag("atlas-main-pager").performTouchInput {
                swipe(Offset(width * .9f, height * .25f), Offset(width * .1f, height * .25f), 160L)
            }
        }
        journey("viewer-details", prepare = {
            openFirstPhoto()
            compose.showViewerFullScreen()
        }) {
            compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        }
        journey("album-back", prepare = {
            compose.openAlbumsSection()
            val album = hasTestTag("atlas-album-card") and
                hasText("ATLAS-Motion-Tour-1593", substring = true) and
                // The card's own description names the folder ("…, Pictures, 12 photos").
                // The cover thumbnail's description is absent until its bitmap loads.
                hasContentDescription("Pictures, 12 photos", substring = true)
            compose.waitForNode(album)
            compose.onNode(album).performClick()
        }) {
            compose.onNodeWithTag("atlas-header-back").performClick()
        }
        journey("pictures-collections") {
            compose.onNodeWithTag("atlas-nav-albums").performClick()
        }
        journey("open-search") {
            compose.onNodeWithTag("atlas-nav-search").performClick()
        }
        journey("selection", prepare = {
            goPictures()
            compose.waitForNode(mediaTile())
        }) {
            compose.onNode(firstPhotoTile()).performTouchInput { longClick() }
        }
        journey("open-sort", prepare = {
            goPictures()
        }) {
            compose.onNodeWithTag("atlas-photos-sort").performClick()
        }
        journey("settings-back", prepare = {
            goPictures()
            compose.onNodeWithTag("atlas-header-more").performClick()
            compose.waitForNode(hasTestTag("atlas-library-status"))
            compose.onNodeWithTag("atlas-library-status").performClick()
            compose.waitForNode(hasTestTag("atlas-settings-screen"))
        }) {
            compose.onNodeWithTag("atlas-header-back").performClick()
        }
        val syntheticVideo = requireNotNull(videoUri) {
            "Synthetic MediaStore video fixture was not created"
        }
        val videoId = requireNotNull(syntheticVideo.lastPathSegment?.toLongOrNull()) {
            "Synthetic video URI has no numeric MediaStore id: $syntheticVideo"
        }
        journey("video-seek", prepare = {
            goPictures()
            val videoTile = hasTestTag("atlas-timeline-media-$videoId")
            compose.waitForNode(videoTile)
            compose.onNode(videoTile).performClick()
            compose.waitForNode(hasTestTag("atlas-video-frame-strip"))
            compose.waitForNode(hasTestTag("atlas-video-play-pause"))
            compose.waitUntil(20_000L) {
                runCatching {
                    compose.onNodeWithTag("atlas-video-frame-strip").fetchSemanticsNode()
                        .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null
                }.getOrDefault(false)
            }
            compose.onNodeWithTag("atlas-video-play-pause")
                .assert(hasContentDescription("Play video"))
        }) {
            // Exercise a real Media3 play/pause cycle, then seek through the
            // actual slider semantics; no mock player or media record is used.
            compose.onNodeWithTag("atlas-video-play-pause").performClick()
            // The viewer publishes the play intent to its icon from a 180 ms
            // Compose coroutine poll. This journey has frozen the Compose clock
            // to sample frames deterministically, so advance that clock rather
            // than waiting in real time for a virtual-time coroutine.
            compose.mainClock.advanceTimeBy(200L)
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-video-play-pause")
                .assert(hasContentDescription("Pause video"))
            compose.onNodeWithTag("atlas-video-play-pause").performClick()
            compose.mainClock.advanceTimeBy(200L)
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-video-play-pause")
                .assert(hasContentDescription("Play video"))
            val seekRange = requireNotNull(compose.onNodeWithTag("atlas-video-frame-strip")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)) {
                "Synthetic video frame strip exposes no adjustable progress range"
            }.range
            compose.onNodeWithTag("atlas-video-frame-strip").performSemanticsAction(
                androidx.compose.ui.semantics.SemanticsActions.SetProgress
            ) { setProgress ->
                setProgress(seekRange.start + (seekRange.endInclusive - seekRange.start) * 0.72f)
            }
        }
        journey("story-start", prepare = {
            compose.openAlbumsSection()
            compose.onNodeWithTag("atlas-header-more").performClick()
            compose.waitForNode(hasTestTag("atlas-albums-menu-stories"))
            compose.onNodeWithTag("atlas-albums-menu-stories").performClick()
            compose.waitForNode(hasTestTag("atlas-stories-grid"))
        }) {
            compose.onNodeWithTag("atlas-story-on_this_day").performClick()
        }
    }

    /**
     * REAL-USE-1 (#1925), autodev#2365: the owner pinches Pictures with
     * animations on, from the day rows into the square columns and back. CI
     * runs with every scale at 0, so FLOW-EV never saw that path. This pass
     * turns window, transition and animator scale to 1 (withRealMotion) and
     * records one sheet for the pinch in from the day rows and one for the
     * spread back. Like the tour, it asserts capture and the starting view,
     * never a pose; the grid shown before and after each pinch is logged.
     */
    @Test fun dayRowsPinchWithRealMotion(): Unit = withRealMotion {
        context.getSharedPreferences("atlas_featuregrid_density", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        try {
            Log.i("ATLAS_MOTION_TOUR", "day-rows pinch with motion scales ${motionScales()}")
            compose.waitForNode(hasTestTag("atlas-nav-photos"))
            journey("day-rows-pinch-in", prepare = {
                goPictures()
                // Spread until Pictures shows the day rows (the default can be squares).
                var spreads = 0
                while (!shownGrid().contains("atlas-ratio-gallery") && spreads++ < 4) {
                    compose.waitForNode(gridMatcher())
                    pinchPictures(spread = true)
                    compose.waitForIdle()
                }
                compose.waitForNode(hasTestTag("atlas-ratio-gallery"))
                Log.i("ATLAS_MOTION_TOUR", "day-rows-pinch-in starts on ${shownGrid()}")
            }) { pinchPictures(spread = false) }
            Log.i("ATLAS_MOTION_TOUR", "day-rows-pinch-in ends on ${shownGrid()}")
            journey("day-rows-pinch-out", prepare = {
                compose.waitForNode(gridMatcher())
                Log.i("ATLAS_MOTION_TOUR", "day-rows-pinch-out starts on ${shownGrid()}")
            }) { pinchPictures(spread = true) }
            Log.i("ATLAS_MOTION_TOUR", "day-rows-pinch-out ends on ${shownGrid()}")
        } finally {
            context.getSharedPreferences("atlas_featuregrid_density", android.content.Context.MODE_PRIVATE)
                .edit().clear().commit()
        }
    }

    // A pinch can leave Pictures in the original-ratio day rows (atlas-ratio-gallery).
    private fun gridMatcher() = hasTestTag("atlas-timeline-grid") or hasTestTag("atlas-feature-grid") or
        hasTestTag("atlas-ratio-gallery")

    private fun shownGrid(): String = listOf("atlas-ratio-gallery", "atlas-timeline-grid", "atlas-feature-grid")
        .filter { compose.onAllNodes(hasTestTag(it)).fetchSemanticsNodes().isNotEmpty() }
        .joinToString("+").ifEmpty { "no grid" }

    /** Two fingers on the grid's centre line, far apart to close together, or the reverse. */
    private fun pinchPictures(spread: Boolean) {
        val grid = compose.onNode(gridMatcher()).fetchSemanticsNode().boundsInRoot
        compose.onRoot().performTouchInput {
            val mid = grid.center
            val far = grid.width * .4f
            val near = 40f
            val (from, to) = if (spread) near to far else far to near
            pinch(mid - Offset(from, 0f), mid - Offset(to, 0f),
                mid + Offset(from, 0f), mid + Offset(to, 0f), 400L)
        }
    }

    /** 3 s offline H.264 clip with two synthetic colour phases, encoded on-device. */
    private fun encodeSyntheticVideo(file: File) {
        val side = 240
        val frames = 30
        val fps = 10
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, side, side)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        format.setInteger(MediaFormat.KEY_BIT_RATE, 400_000)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var encoderStarted = false
        var muxerStarted = false
        var track = -1
        val info = MediaCodec.BufferInfo()

        fun drain(ending: Boolean) {
            repeat(1_000) {
                val output = encoder.dequeueOutputBuffer(info, 20_000L)
                if (output == MediaCodec.INFO_TRY_AGAIN_LATER && !ending) return
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    check(!muxerStarted) { "Synthetic video encoder changed output format twice" }
                    track = muxer.addTrack(encoder.outputFormat)
                    muxer.start()
                    muxerStarted = true
                } else if (output >= 0) {
                    val buffer = requireNotNull(encoder.getOutputBuffer(output)) {
                        "Synthetic video encoder returned null output buffer at index $output"
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0) {
                        check(muxerStarted && track >= 0) {
                            "Synthetic video encoded samples before muxer track initialization"
                        }
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buffer, info)
                    }
                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    encoder.releaseOutputBuffer(output, false)
                    if (end) return
                }
            }
            error("Synthetic video encoder did not reach EOS; ending=$ending")
        }

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            encoderStarted = true
            for (frame in 0 until frames) {
                var input = encoder.dequeueInputBuffer(100_000L)
                while (input < 0) {
                    drain(false)
                    input = encoder.dequeueInputBuffer(100_000L)
                }
                requireNotNull(encoder.getInputImage(input)) {
                    "Synthetic video encoder input image unavailable at frame $frame"
                }.use { fillSyntheticYuv(it, frame < frames / 2) }
                encoder.queueInputBuffer(input, 0, side * side * 3 / 2,
                    frame.toLong() * 1_000_000L / fps, 0)
                drain(false)
            }
            var input = encoder.dequeueInputBuffer(100_000L)
            while (input < 0) {
                drain(false)
                input = encoder.dequeueInputBuffer(100_000L)
            }
            encoder.queueInputBuffer(input, 0, 0, frames.toLong() * 1_000_000L / fps,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
        } finally {
            if (muxerStarted) muxer.stop()
            muxer.release()
            if (encoderStarted) encoder.stop()
            encoder.release()
        }
    }

    private fun fillSyntheticYuv(image: Image, cyan: Boolean) {
        val values = if (cyan) byteArrayOf(170.toByte(), 128.toByte(), 40.toByte())
            else byteArrayOf(106.toByte(), 202.toByte(), 222.toByte())
        image.planes.forEachIndexed { index, plane ->
            val columns = if (index == 0) image.width else image.width / 2
            val rows = if (index == 0) image.height else image.height / 2
            for (row in 0 until rows) for (column in 0 until columns) {
                plane.buffer.put(row * plane.rowStride + column * plane.pixelStride, values[index])
            }
        }
    }

    private fun journey(name: String, prepare: () -> Unit = {}, trigger: () -> Unit) {
        resetToPictures()
        val frames = mutableListOf<Bitmap>()
        try {
            // Complete navigation and layout before time-zero. A trigger is
            // deliberately isolated from setup so its transition is sampled.
            prepare()
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            // Compose's test interactions may synchronize and advance the
            // clock themselves; see the exact-head emulator sheets before
            // treating these offsets as verified motion timing.
            trigger()
            val times = listOf(0L, 40L, 80L, 120L, 160L, 240L)
            var previous = 0L
            for (at in times) {
                val delta = at - previous
                if (delta > 0) compose.mainClock.advanceTimeBy(delta)
                // No waitForIdle(): it can settle the animation and turn the
                // contact sheet into six final-state screenshots.
                frames += requireNotNull(InstrumentationRegistry.getInstrumentation()
                    .uiAutomation.takeScreenshot()) {
                    "Motion tour $name: screenshot acquisition failed at $at ms"
                }
                previous = at
            }
            publishSheet(name, frames)
            Log.i("ATLAS_MOTION_TOUR", "$name: captured ${frames.size} frames at $times ms")
        } catch (failure: Throwable) {
            Log.e("ATLAS_MOTION_TOUR", "Capture failed for $name", failure)
            throw AssertionError("Motion tour $name capture failed: ${Log.getStackTraceString(failure)}",
                failure)
        } finally {
            compose.mainClock.autoAdvance = true
            frames.forEach { it.recycle() }
        }
    }

    private fun publishSheet(name: String, frames: List<Bitmap>) {
        check(frames.size == 6) { "$name: expected six captured frames, got ${frames.size}" }
        val tileWidth = 360
        val tileHeight = 780
        val bitmap = Bitmap.createBitmap(tileWidth * 3, tileHeight * 2,
            Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            frames.forEachIndexed { index, image ->
                check(image.width == 1080 && image.height == 2340) {
                    "$name frame $index: ${image.width}x${image.height}, expected 1080x2340"
                }
                val x = (index % 3) * tileWidth
                val y = (index / 3) * tileHeight
                canvas.drawBitmap(image, null,
                    android.graphics.Rect(x, y, x + tileWidth, y + tileHeight), paint)
            }
            val bytes = ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    "$name: PNG encoding failed"
                }
                out.toByteArray()
            }
            writeUiEvidenceFile(uiEvidenceDisplayName("motion-tour-$name.png"), bytes)
        } finally {
            bitmap.recycle()
        }
    }

    private fun firstPhotoTile() = mediaTile() and
        hasContentDescription("_FLOW_EV_1.png", substring = true)

    private fun mediaTile() = SemanticsMatcher("synthetic visible media tile") { node ->
        val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
        tag.startsWith("atlas-timeline-media-") || tag.startsWith("atlas-grid-media-")
    }

    private fun openFirstPhoto() {
        goPictures()
        compose.waitForNode(mediaTile())
        compose.onNode(firstPhotoTile()).performClick()
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
    }

    private fun goPictures() {
        if (compose.onAllNodes(hasTestTag("atlas-nav-photos"))
            .fetchSemanticsNodes().isEmpty()) systemBack()
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        compose.waitForNode(hasTestTag("atlas-timeline-grid") or hasTestTag("atlas-feature-grid"))
    }

    private fun resetToPictures() {
        compose.mainClock.autoAdvance = true
        repeat(5) {
            if (compose.onAllNodes(hasTestTag("atlas-nav-photos"))
                .fetchSemanticsNodes().isNotEmpty()) {
                goPictures()
                return
            }
            systemBack()
        }
        error("Cannot return to Pictures for motion tour; ${compose.screenDump("reset")}")
    }

    private fun systemBack() {
        compose.activityRule.scenario.onActivity {
            it.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
    }

}
