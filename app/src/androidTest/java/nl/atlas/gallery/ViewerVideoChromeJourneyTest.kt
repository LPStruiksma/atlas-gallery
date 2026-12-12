package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.view.Window
import android.os.Build
import android.os.SystemClock
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import java.io.PrintWriter
import java.io.StringWriter
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * #18. Entirely invented, locally encoded red/blue MP4 and PNG. Never reads
 * personal media or adds video to MediaStore. Captures Samsung-size frames
 * from both themes, including the frame shown while a seek thumb is held.
 */
@RunWith(AndroidJUnit4::class)
class ViewerVideoChromeJourneyTest {
    private val compose = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun photoAndVideoShareFilmstripAndVideoHasPlayPauseSeekPreview() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val video = File.createTempFile("viewer-video-18-", ".mp4", context.cacheDir)
        val photo = File.createTempFile("viewer-photo-18-", ".png", context.cacheDir)
        try {
            encodeSolidColourVideo(video)
            Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).also { bitmap ->
                bitmap.eraseColor(Color.CYAN)
                photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            val items = listOf(
                MediaRecord(18L, Uri.fromFile(video).toString(), "Invented red-blue clip",
                    "DCIM/ATLAS-SYNTHETIC/", video.length(), 0L, true),
                MediaRecord(19L, Uri.fromFile(photo).toString(), "Invented cyan still",
                    "DCIM/ATLAS-SYNTHETIC/", photo.length(), 1L, false)
            )
            val dark = mutableStateOf(true)
            var window: Window? = null
            var insetSample: Viewer609InsetSample? = null
            val recorder = Viewer609Recorder(compose) { window }
            val cutoutForensics = LandscapeCutoutForensics()
            compose.setContent {
                val view = LocalView.current
                SideEffect { window = view.context.testActivityForVideoEvidence()?.window }
                AtlasGalleryTheme(dark = dark.value) {
                    Box(Modifier.fillMaxSize()) {
                        Viewer609InsetProbe { insetSample = it }
                        GalleryViewer(items, items[0].uri, onBack = {})
                    }
                }
            }
            awaitPlayer()
            awaitFrameStrip()
            val originalStripY = compose.onNodeWithTag("atlas-filmstrip")
                .fetchSemanticsNode().boundsInRoot.center.y
            for (theme in listOf("dark", "light")) {
                compose.runOnIdle { dark.value = theme == "dark" }
                compose.onNodeWithTag("atlas-video-play-pause")
                    .assertHasClickAction()
                    .assert(hasContentDescription("Play video"))
                // VIDEO-V2/V3 (#961): the frame strip replaces the seek bar;
                // Save frame sits left of the compact play pill.
                compose.onNodeWithTag("atlas-video-frame-strip").assertIsDisplayed()
                compose.onNodeWithTag("atlas-video-frame-run").assertIsDisplayed()
                compose.onNodeWithTag("atlas-video-save-frame").assertHasClickAction()
                    .assert(hasContentDescription("Save frame as photo"))
                compose.onAllNodesWithTag("atlas-video-seek").assertCountEquals(0)
                saveUiEvidence("viewer-video-$theme-still.png")
                recorder.capture("video/short/$theme/portrait/still",
                    "viewer-video-$theme-still.png", insetSample)
                val videoFocus = hasTestTag("atlas-video-surface") and hasClickAction()
                compose.onNode(videoFocus).performSemanticsAction(
                    androidx.compose.ui.semantics.SemanticsActions.OnClick)
                compose.onNodeWithTag("atlas-filmstrip").assertDoesNotExist()
                saveUiEvidence("viewer-609-video-$theme-portrait-hidden.png")
                recorder.capture("video/short/$theme/portrait/hidden",
                    "viewer-609-video-$theme-portrait-hidden.png", insetSample)
                compose.onNode(videoFocus).performSemanticsAction(
                    androidx.compose.ui.semantics.SemanticsActions.OnClick)
                compose.onNodeWithTag("atlas-filmstrip").assertExists()

                var landscapeFailure: Throwable? = null
                try {
                    cutoutForensics.capture("pre-rotation", window, insetSample, theme = theme)
                    rotateViewerEvidenceLandscape()
                    compose.waitUntil(10_000L) {
                        compose.onNodeWithTag("atlas-viewer").fetchSemanticsNode().boundsInRoot
                            .let { it.width > it.height }
                    }
                    val landscapeViewerBounds = compose.onNodeWithTag("atlas-viewer")
                        .fetchSemanticsNode().boundsInWindow
                    cutoutForensics.capture(
                        "after-landscape-rotation-and-viewer-geometry",
                        window,
                        insetSample,
                        viewerBounds = landscapeViewerBounds,
                        theme = theme
                    )
                    assertVideoControlsClearLandscapeCutout(
                        requireNotNull(window), cutoutForensics, theme) { insetSample }
                    saveUiEvidence("viewer-142-video-landscape-cutout-$theme.png")
                    recorder.capture("video/short/$theme/landscape/shown",
                        "viewer-142-video-landscape-cutout-$theme.png", insetSample)
                } catch (failure: Throwable) {
                    landscapeFailure = failure
                    val boundaryError = runCatching {
                        cutoutForensics.capture("failure-cleanup-boundary", window, insetSample, failure, theme = theme)
                    }.exceptionOrNull()
                    boundaryError?.let { failure.addSuppressed(it) }
                    // The Gradle test report keeps the failure message; the emulator-side
                    // JSON file is not pulled when the run is red (Review of #1358).
                    throw AssertionError(
                        failure.message + "\nATLAS_CUTOUT_FORENSICS_JSON=" + cutoutForensics.json() +
                            (boundaryError?.let { "\nBOUNDARY_CAPTURE_ERROR=" + android.util.Log.getStackTraceString(it) } ?: ""),
                        failure
                    )
                } finally {
                    if (landscapeFailure == null) runCatching {
                        cutoutForensics.capture("failure-cleanup-boundary", window, insetSample, theme = theme)
                        cutoutForensics.logJson()
                    }.onFailure {
                        android.util.Log.e("ATLAS_CUTOUT_FORENSICS", "Boundary capture failed", it)
                    }
                    restoreViewerEvidencePortrait()
                }
                compose.waitUntil(10_000L) {
                    compose.onNodeWithTag("atlas-viewer").fetchSemanticsNode().boundsInRoot
                        .let { it.height > it.width }
                }

                compose.onNodeWithTag("atlas-video-play-pause").performClick()
                compose.waitUntil(10_000L) {
                    compose.onAllNodes(hasContentDescription("Pause video"))
                        .fetchSemanticsNodes().isNotEmpty()
                }
                saveUiEvidence("viewer-video-$theme-playing.png")
                recorder.capture("video/short/$theme/portrait/playing",
                    "viewer-video-$theme-playing.png", insetSample)

                compose.onNodeWithTag("atlas-video-play-pause").performClick()
                compose.waitUntil(10_000L) {
                    compose.onAllNodes(hasContentDescription("Play video"))
                        .fetchSemanticsNodes().isNotEmpty()
                }
                saveUiEvidence("viewer-video-$theme-paused.png")
                recorder.capture("video/short/$theme/portrait/paused",
                    "viewer-video-$theme-paused.png", insetSample)

                // VIDEO-V2 (#961): drag the frame strip. The run slides under
                // the fixed playhead; the main view seeks; release lands where
                // the finger left it and the video stays paused.
                val timeBefore = videoTimeText()
                compose.onNodeWithTag("atlas-video-frame-strip").performTouchInput {
                    down(Offset(width * 0.5f, height * 0.6f))
                    moveTo(Offset(width * 0.42f, height * 0.6f))
                    moveTo(Offset(width * 0.30f, height * 0.6f))
                    moveTo(Offset(width * 0.18f, height * 0.6f))
                }
                compose.waitUntil(10_000L) { videoTimeText() != timeBefore }
                saveUiEvidence("viewer-video-$theme-seek.png")
                recorder.capture("video/short/$theme/portrait/seek-preview",
                    "viewer-video-$theme-seek.png", insetSample)
                val draggedTime = videoTimeText()
                compose.onNodeWithTag("atlas-video-frame-strip").performTouchInput { up() }
                compose.waitForIdle()
                compose.waitUntil(10_000L) {
                    compose.onAllNodes(hasContentDescription("Play video"))
                        .fetchSemanticsNodes().isNotEmpty()
                }
                // The exact seek on release may settle on the neighbouring
                // frame (run 47981218576 read 0:04 then 0:03), so allow one
                // second; a jump back towards the drag start fails.
                fun seconds(text: String?): Int = text.orEmpty().substringBefore(" /").trim()
                    .split(":").let { p -> (p.getOrNull(0)?.toIntOrNull() ?: -100) * 60 +
                        (p.getOrNull(1)?.toIntOrNull() ?: 0) }
                val settled = videoTimeText()
                assertTrue("release keeps the dragged position: dragged=$draggedTime settled=$settled",
                    kotlin.math.abs(seconds(settled) - seconds(draggedTime)) <= 1)
                // TalkBack path: the strip is one adjustable node (0 .. duration ms).
                for ((endpoint, target) in listOf("start" to 0f, "end" to 1e9f)) {
                    compose.onNodeWithTag("atlas-video-frame-strip")
                        .performSemanticsAction(
                            androidx.compose.ui.semantics.SemanticsActions.SetProgress) {
                            it(target)
                        }
                    compose.waitForIdle()
                    val file = "viewer-609-video-$theme-seek-$endpoint.png"
                    saveUiEvidence(file)
                    recorder.capture("video/short/$theme/portrait/seek-$endpoint",
                        file, insetSample)
                }
                // A Material3 SetProgress action can leave the synthetic player
                // seeking or positioned at the end of this four-second clip.
                // Remount between themes to isolate the second theme's playback
                // checks from the first theme's endpoint evidence.
                if (theme == "dark") {
                    compose.onNodeWithTag("atlas-video-strip-neighbour-1").performClick()
                    compose.waitUntil(10_000L) {
                        compose.onAllNodesWithTag("atlas-viewer-video-player")
                            .fetchSemanticsNodes().isEmpty()
                    }
                    compose.onNodeWithTag("atlas-thumbnail-0").performClick()
                    awaitPlayer()
                    awaitFrameStrip()
                }
            }

            // Delayed mount and teardown still work when the pager changes.
            compose.onNodeWithTag("atlas-video-strip-neighbour-1").performClick()
            compose.waitUntil(10_000L) {
                compose.onAllNodesWithTag("atlas-viewer-video-player")
                    .fetchSemanticsNodes().isEmpty()
            }
            val photoStripY = compose.onNodeWithTag("atlas-filmstrip")
                .fetchSemanticsNode().boundsInRoot.center.y
            assertTrue("Filmstrip moved between photo/video", kotlin.math.abs(originalStripY - photoStripY) < 4f)
            compose.onNodeWithTag("atlas-thumbnail-0").performClick()
            awaitPlayer()
            compose.waitUntil(10_000L) {
                compose.onAllNodes(hasContentDescription("Play video"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            recorder.publish("viewer-609-video.json", listOf(
                "Long-duration video not produced by this four-second H.264 fixture: NOT_CAPTURED",
                "Codec unavailable/error video UI: NOT_CAPTURED (requires an independent codec fixture)",
                "Media3 AndroidView gesture hit rectangles: not exposed by Compose semantics",
                "System TalkBack spoken focus order: NOT_CAPTURED; descriptions are measured"
            ))
        } finally {
            video.delete()
            photo.delete()
        }
    }

    private fun cutoutInsets(window: Window) = ViewCompat.getRootWindowInsets(window.decorView)
        ?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout())

    private fun assertVideoControlsClearLandscapeCutout(
        window: Window,
        forensics: LandscapeCutoutForensics,
        theme: String,
        insetSample: () -> Viewer609InsetSample?
    ) {
        // The window turns landscape before the rotated insets are dispatched: a single
        // read right after width > height saw Insets{0,0,0,0} (run 44287993296). Wait
        // for the side cutout, then for Compose to lay out with it.
        val sideInsetWait = runCatching {
            compose.waitUntil(10_000L) {
                cutoutInsets(window)?.let { it.left > 0 || it.right > 0 } == true
            }
        }
        compose.waitForIdle()
        val viewerBounds = compose.onNodeWithTag("atlas-viewer")
            .fetchSemanticsNode().boundsInWindow
        forensics.capture(
            "after-existing-10-second-side-inset-wait",
            window,
            insetSample(),
            sideInsetWait.exceptionOrNull(),
            viewerBounds,
            theme
        )
        val insets = cutoutInsets(window)
            ?: error("Landscape display-cutout insets unavailable")
        assertTrue("Pixel emulator profile must expose a landscape cutout: $insets",
            insets.left > 0 || insets.right > 0)
        val controls = compose.onNodeWithTag("atlas-video-controls")
            .fetchSemanticsNode().boundsInWindow
        assertTrue("Video controls overlap left cutout: $controls / $insets",
            controls.left >= insets.left)
        assertTrue("Video controls overlap right cutout: $controls / $insets",
            controls.right <= window.decorView.width - insets.right)
    }

    @Test fun disposingPlayerClearsLiveReaderAndCheckpointsPosition() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val video = File.createTempFile("viewer-release-18-", ".mp4", context.cacheDir)
        try {
            encodeSolidColourVideo(video)
            val visible = mutableStateOf(true)
            var live: (() -> Long)? = null
            var checkpoint: Long? = null
            compose.setContent {
                if (visible.value) VideoPage(
                    uri = Uri.fromFile(video).toString(),
                    onLivePosition = { live = it },
                    onSavePosition = { checkpoint = it }
                )
            }
            compose.runOnIdle { assertNotNull("player mounted", live) }
            compose.runOnIdle { visible.value = false }
            compose.runOnIdle {
                assertNull("reader must be removed on disposal", live)
                assertNotNull("checkpoint must be stored before release", checkpoint)
                assertTrue("checkpoint is nonnegative", checkpoint!! >= 0L)
            }
        } finally {
            video.delete()
        }
    }

    /** VIDEO-V2 (#961): the current video's frame strip is up and bound to the player. */
    private fun awaitFrameStrip() {
        compose.waitUntil(20_000L) {
            compose.onAllNodesWithTag("atlas-video-frame-strip")
                .fetchSemanticsNodes().isNotEmpty() &&
                runCatching {
                    compose.onNodeWithTag("atlas-video-play-pause").assertIsEnabled()
                }.isSuccess
        }
    }

    private fun videoTimeText(): String? =
        compose.onAllNodesWithTag("atlas-video-time", useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
            ?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)
            ?.joinToString("") { it.text }

    /**
     * VIDEO-V3 (#961): Save frame writes a new photo through MediaStore at the
     * source's full size, beside the video, and leaves the video untouched.
     */
    @Test fun saveFrameWritesFullSizePhotoBesideTheVideo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val video = File.createTempFile("viewer-save-frame-961-", ".mp4", context.cacheDir)
        val resolver = context.contentResolver
        val baseName = "Invented save-frame clip 961"
        fun savedRows(): List<Triple<android.net.Uri, Int, Int>> {
            val rows = mutableListOf<Triple<android.net.Uri, Int, Int>>()
            resolver.query(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(android.provider.MediaStore.Images.Media._ID,
                    android.provider.MediaStore.Images.Media.WIDTH,
                    android.provider.MediaStore.Images.Media.HEIGHT),
                "${android.provider.MediaStore.Images.Media.DISPLAY_NAME} LIKE ?",
                arrayOf("${baseName}_frame_%"), null)?.use { c ->
                while (c.moveToNext()) rows += Triple(
                    android.content.ContentUris.withAppendedId(
                        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)),
                    c.getInt(1), c.getInt(2))
            }
            return rows
        }
        try {
            savedRows().forEach { resolver.delete(it.first, null, null) }
            encodeSolidColourVideo(video)
            val videoBytes = video.readBytes()
            val items = listOf(MediaRecord(961L, Uri.fromFile(video).toString(), "$baseName.mp4",
                "DCIM/ATLAS-SYNTHETIC/", video.length(), 1_700_000_000_000L, true))
            compose.setContent {
                AtlasGalleryTheme(dark = true) { GalleryViewer(items, items[0].uri, onBack = {}) }
            }
            awaitPlayer()
            awaitFrameStrip()
            compose.onNodeWithTag("atlas-video-frame-strip").performSemanticsAction(
                androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(2_000f) }
            // The render shows the strip with its own frames, not placeholders.
            compose.waitUntil(15_000L) {
                compose.onAllNodesWithTag("atlas-video-frame-image-0", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            saveUiEvidence("viewer-video-save-frame-ready.png")
            compose.onNodeWithTag("atlas-video-save-frame").performClick()
            compose.waitUntil(15_000L) { savedRows().isNotEmpty() }
            val rows = savedRows()
            assertEquals("exactly one new photo", 1, rows.size)
            val (_, w, h) = rows.single()
            // encodeSolidColourVideo writes 128 x 96.
            assertEquals("saved at the source width", 128, w)
            assertEquals("saved at the source height", 96, h)
            resolver.openInputStream(rows.single().first)!!.use { input ->
                val decoded = android.graphics.BitmapFactory.decodeStream(input)
                assertEquals(128, decoded.width)
                assertEquals(96, decoded.height)
                decoded.recycle()
            }
            assertTrue("the video file is unchanged", videoBytes.contentEquals(video.readBytes()))
            android.util.Log.i("ATLAS_961", "SAVE_FRAME rows=${rows.size} size=${w}x$h")
        } finally {
            savedRows().forEach { resolver.delete(it.first, null, null) }
            video.delete()
        }
    }

    private fun awaitPlayer() {
        compose.waitUntil(20_000L) {
            compose.onAllNodesWithTag("atlas-viewer-video-player")
                .fetchSemanticsNodes().isNotEmpty() &&
            compose.onAllNodesWithTag("atlas-video-play-pause")
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** Same bounded local H.264 fixture strategy as VideoKeyframeSamplerTest. */
    internal fun encodeSolidColourVideo(file: File) {
        val width = 128
        val height = 96
        val fps = 12
        val frameCount = 48
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        format.setInteger(MediaFormat.KEY_BIT_RATE, 300_000)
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
                        check(!muxerStarted)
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
                requireNotNull(encoder.getInputImage(slot)).use { fillColour(it, frame < frameCount / 2) }
                encoder.queueInputBuffer(slot, 0, width * height * 3 / 2,
                    frame.toLong() * 1_000_000L / fps, 0)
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

    private fun fillColour(image: Image, red: Boolean) {
        val values = if (red) listOf(76, 85, 255) else listOf(29, 255, 107)
        image.planes.forEachIndexed { index, plane ->
            val columns = if (index == 0) image.width else image.width / 2
            val rows = if (index == 0) image.height else image.height / 2
            for (row in 0 until rows) for (column in 0 until columns) {
                plane.buffer.put(row * plane.rowStride + column * plane.pixelStride,
                    values[index].toByte())
            }
        }
    }
}


/**
 * Capture-only investigation for atlas-gallery#1354. Each phase is written
 * immediately so a later assertion failure cannot discard the evidence.
 * Shell output is retained untrimmed with the appended command exit status.
 */
private class LandscapeCutoutForensics {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val phases = JSONArray()
    private val report = JSONObject()
        .put("schema", "atlas-landscape-cutout-forensics/1")
        .put("issue", 1354)
        .put("commands", JSONArray(listOf(
            "wm size",
            "wm density",
            "cmd overlay list",
            "dumpsys display",
            "dumpsys window displays"
        )))
        .put("phases", phases)

    private fun exceptionText(error: Throwable): String {
        val output = StringWriter()
        error.printStackTrace(PrintWriter(output))
        return output.toString()
    }

    private fun sides(left: Int, top: Int, right: Int, bottom: Int) =
        JSONObject().put("left", left).put("top", top)
            .put("right", right).put("bottom", bottom)

    private fun rect(rect: android.graphics.Rect) =
        JSONObject().put("left", rect.left).put("top", rect.top)
            .put("right", rect.right).put("bottom", rect.bottom)

    private fun cutout(value: android.view.DisplayCutout?): JSONObject {
        if (value == null) return JSONObject().put("state", "NULL_AT_CAPTURE")
        val boxes = JSONArray()
        value.boundingRects.forEach { boxes.put(rect(it)) }
        return JSONObject()
            .put("state", "READ")
            .put("safe_insets_px", sides(
                value.safeInsetLeft, value.safeInsetTop, value.safeInsetRight, value.safeInsetBottom
            ))
            .put("bounding_rects_px", boxes)
    }

    private fun platformInsets(value: WindowInsets?): JSONObject {
        if (value == null) return JSONObject().put("state", "NULL_AT_CAPTURE")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return JSONObject().put("state", "API_NOT_SUPPORTED")
                .put("api", Build.VERSION.SDK_INT)
        }
        val displayCutoutInsets = value.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
        return JSONObject()
            .put("state", "READ")
            .put("to_string", value.toString())
            .put("display_cutout_insets_ignoring_visibility_px", sides(
                displayCutoutInsets.left, displayCutoutInsets.top,
                displayCutoutInsets.right, displayCutoutInsets.bottom
            ))
            .put("display_cutout", cutout(value.displayCutout))
    }

    private fun shell(command: String): JSONObject {
        val script = command +
            " 2>&1\n__atlas_cutout_status=\$?\nprintf '\\n__ATLAS_EXIT_STATUS__=%s\\n' \"\$__atlas_cutout_status\"\nexit\n"
        return try {
            // executeShellCommand execs argv directly (no shell); run a real sh and feed it the script.
            val (stdout, stdin) = instrumentation.uiAutomation.executeShellCommandRw("sh")
                .let { it[0] to it[1] }
            android.os.ParcelFileDescriptor.AutoCloseOutputStream(stdin)
                .use { it.write(script.toByteArray(Charsets.UTF_8)) }
            val raw = android.os.ParcelFileDescriptor.AutoCloseInputStream(stdout)
                .use { it.readBytes().decodeToString() }
            val marker = "__ATLAS_EXIT_STATUS__="
            val markerAt = raw.lastIndexOf(marker)
            val status = if (markerAt >= 0) {
                raw.substring(markerAt + marker.length).trimEnd('\r', '\n', ' ')
            } else {
                "STATUS_MARKER_MISSING"
            }
            JSONObject()
                .put("command", command)
                .put("raw_output", raw)
                .put("exit_status", status)
        } catch (failure: Throwable) {
            JSONObject()
                .put("command", command)
                .put("execution_error", exceptionText(failure))
        }
    }

    private fun recordState(into: JSONObject, key: String, read: () -> JSONObject) {
        try {
            into.put(key, read())
        } catch (failure: Throwable) {
            into.put(key, JSONObject()
                .put("state", "READ_FAILED")
                .put("exception", exceptionText(failure)))
        }
    }

    fun json(): String = report.toString(2)

    fun logJson() {
        json().chunked(3000).forEachIndexed { i, part ->
            android.util.Log.i("ATLAS_CUTOUT_FORENSICS_JSON", "part=$i $part")
        }
    }

    fun capture(
        phase: String,
        window: Window?,
        insetSample: Viewer609InsetSample?,
        failure: Throwable? = null,
        viewerBounds: androidx.compose.ui.geometry.Rect? = null,
        theme: String? = null
    ) {
        val startedAtMillis = System.currentTimeMillis()
        val startedAtElapsedNanos = SystemClock.elapsedRealtimeNanos()
        val frame = JSONObject()
            .put("phase", phase)
            .put("theme", theme ?: JSONObject.NULL)
            .put("captured_at_epoch_millis", startedAtMillis)
            .put("captured_at_elapsed_realtime_nanos", startedAtElapsedNanos)
            .put("phase_exception", failure?.let { exceptionText(it) } ?: JSONObject.NULL)

        if (viewerBounds == null) {
            frame.put("viewer_geometry", JSONObject().put("state", "NOT_SAMPLED_AT_PHASE"))
        } else {
            frame.put("viewer_geometry", JSONObject()
                .put("state", "READ")
                .put("left_px", viewerBounds.left.toDouble())
                .put("top_px", viewerBounds.top.toDouble())
                .put("right_px", viewerBounds.right.toDouble())
                .put("bottom_px", viewerBounds.bottom.toDouble())
                .put("width_px", viewerBounds.width.toDouble())
                .put("height_px", viewerBounds.height.toDouble()))
        }

        if (insetSample == null) {
            frame.put("compose_probe", JSONObject().put("state", "NULL_AT_CAPTURE"))
        } else {
            frame.put("compose_probe", JSONObject()
                .put("state", "READ")
                .put("pixels_per_dp", insetSample.pixelsPerDp.toDouble())
                .put("safe_drawing_px", JSONArray(insetSample.safe.toList()))
                .put("status_bars_px", JSONArray(insetSample.status.toList()))
                .put("navigation_bars_px", JSONArray(insetSample.navigation.toList()))
                .put("display_cutout_px", JSONArray(insetSample.cutout.toList())))
        }

        val commands = JSONArray()
        listOf(
            "wm size",
            "wm density",
            "cmd overlay list",
            "dumpsys display",
            "dumpsys window displays"
        ).forEach { commands.put(shell(it)) }
        frame.put("shell_commands", commands)

        if (window == null) {
            frame.put("window", JSONObject().put("state", "NULL_AT_CAPTURE"))
        } else {
            val decor = window.decorView
            frame.put("window", JSONObject()
                .put("state", "READ")
                .put("decor", JSONObject()
                    .put("attached_to_window", decor.isAttachedToWindow)
                    .put("has_window_focus", decor.hasWindowFocus())
                    .put("is_focused", decor.isFocused)
                    .put("width_px", decor.width)
                    .put("height_px", decor.height)
                    .put("display_rotation", decor.display?.rotation ?: JSONObject.NULL)
                    .put("configuration_orientation", decor.resources.configuration.orientation)
                    .put("root_window_insets", platformInsets(decor.rootWindowInsets))
                    .put("root_view_window_insets", platformInsets(decor.rootView.rootWindowInsets)))
            )

            recordState(frame, "current_window_metrics") {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    JSONObject().put("state", "API_NOT_SUPPORTED")
                        .put("api", Build.VERSION.SDK_INT)
                } else {
                    val manager = requireNotNull(decor.context.getSystemService(WindowManager::class.java)) {
                        "WindowManager service unavailable during cutout diagnostics"
                    }
                    val metrics = manager.currentWindowMetrics
                    JSONObject()
                        .put("state", "READ")
                        .put("bounds_px", rect(metrics.bounds))
                        .put("window_insets", platformInsets(metrics.windowInsets))
                }
            }

            recordState(frame, "androidx_root_window_insets") {
                val root = ViewCompat.getRootWindowInsets(decor)
                if (root == null) {
                    JSONObject().put("state", "NULL_AT_CAPTURE")
                } else {
                    val cutoutInsets = root.getInsetsIgnoringVisibility(
                        WindowInsetsCompat.Type.displayCutout()
                    )
                    JSONObject()
                        .put("state", "READ")
                        .put("to_string", root.toString())
                        .put("display_cutout_insets_ignoring_visibility_px", sides(
                            cutoutInsets.left, cutoutInsets.top,
                            cutoutInsets.right, cutoutInsets.bottom
                        ))
                }
            }
        }

        phases.put(frame)
        writeUiEvidenceFile(
            "viewer-cutout-forensics.json",
            (report.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        )
        android.util.Log.i(
            "ATLAS_CUTOUT_FORENSICS",
            "Captured phase=" + phase + " index=" + phases.length()
        )
    }
}

private tailrec fun android.content.Context.testActivityForVideoEvidence(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.testActivityForVideoEvidence()
    else -> null
}
