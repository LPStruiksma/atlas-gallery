package nl.atlas.gallery

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import android.content.ContentValues
import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.provider.MediaStore
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import nl.atlas.gallery.testkit.assertFullyVisible
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.featurestories.LocalStoryCompletionObserver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurestories.StoryPlaybackState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** #1288 synthetic mixed-media Story tap regression. */
@RunWith(AndroidJUnit4::class)
class StoryTapNavigationTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val created = mutableListOf<Uri>()
    private val clip = File(context.cacheDir, "story-tap-1288-" + UUID.randomUUID() + ".mp4")
    private lateinit var first: Uri
    private lateinit var video: Uri
    private lateinit var last: Uri
    private var grant: String? by mutableStateOf(GRANT)
    private var fontScale by mutableStateOf(1f)
    private val playback = StoryPlaybackState()
    private var opened: String? = null
    private var backs = 0
    private var released = 0
    private var completion: (() -> Unit)? = null
    private val observeCompletion: (() -> Unit) -> Unit = { completion = it }
    private var dispatcher: OnBackPressedDispatcher? = null

    @Before fun createMedia() {
        first = publishPhoto("stories-first.png", 0xff24b6c9.toInt())
        encodeVideo(clip)
        video = publishVideo(clip)
        last = publishPhoto("stories-last.png", 0xfff9b24b.toInt())
    }

    @After fun removeMedia() {
        created.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
        clip.delete()
    }

    @Test fun lightPhysicalNavigation() = journey("light", false)
    @Test fun darkPhysicalNavigation() = journey("dark", true)

    private fun journey(mode: String, dark: Boolean) {
        mount(dark)
        compose.tap(hasTestTag("atlas-story-manual"))
        compose.tap(hasTestTag("atlas-story-pause"))
        expect(0, false)
        evidence("photo-before", mode)
        stageTap(0.15f)
        expect(0, false)
        evidence("first-left", mode)
        assertStageGeometry()
        compose.runOnIdle { fontScale = 2f }
        compose.waitForIdle()
        assertStageGeometry()
        barTap("atlas-story-top-bar", 0.1f, 0.1f)
        expect(0, false)
        compose.runOnIdle { fontScale = 1f }
        compose.waitForIdle()
        assertStageGeometry()
        barTap("atlas-story-top-bar", 0.1f, 0.1f)
        barTap("atlas-story-bottom-bar", 0.04f, 0.5f)
        expect(0, false)
        stageTap(0.35f)
        expect(1, false)
        await(hasTestTag("atlas-story-video-first-frame"))
        await(hasTestTag("atlas-story-video-poster-ready"))
        evidence("photo-after", mode)
        stageTap(0.32f)
        expect(0, false)
        compose.runOnIdle { assertEquals(1, released) }
        stageTap(0.8f)
        expect(1, false)
        compose.tap(hasTestTag("atlas-story-pause"))
        expect(1, true)
        await(hasTestTag("atlas-story-video-first-frame"))
        await(hasTestTag("atlas-story-video-is-playing"))
        evidence("video-playing", mode)
        // Both bars must exclude window-dispatched touches over the active TextureView.
        barTap("atlas-story-top-bar", 0.1f, 0.1f)
        barTap("atlas-story-bottom-bar", 0.5f, 0.04f)
        expect(1, true)
        compose.runOnIdle { assertEquals(1, released) }
        stageTap(0.15f)
        expect(0, true)
        compose.runOnIdle { assertEquals(2, released) }
        stageTap(0.8f)
        expect(1, true)
        await(hasTestTag("atlas-story-video-first-frame"))
        await(hasTestTag("atlas-story-video-is-playing"))
        stageTap(0.8f)
        expect(2, true)
        compose.runOnIdle { assertEquals(3, released) }
        compose.tap(hasTestTag("atlas-story-pause"))
        expect(2, false)
        evidence("last-before", mode)
        stageTap(0.15f)
        expect(1, false)
        await(hasTestTag("atlas-story-video-first-frame"))
        await(hasTestTag("atlas-story-video-poster-ready"))
        evidence("video-paused", mode)
        compose.tap(hasTestTag("atlas-story-open-gallery"))
        compose.runOnIdle { assertEquals(video.toString(), opened) }
        expect(1, false)
        compose.tap(hasTestTag("atlas-story-previous"))
        expect(0, false)
        compose.tap(hasTestTag("atlas-story-next"))
        expect(1, false)
        compose.tap(hasTestTag("atlas-story-next"))
        expect(2, false)
        stageTap(0.8f)
        compose.awaitThat("manual last exit") { playback.position == null }
        compose.onNodeWithTag("atlas-stories-grid").assertExists()
        evidence("last-exit", mode)
        compose.tap(hasTestTag("atlas-story-manual"))
        compose.tap(hasTestTag("atlas-story-close"))
        compose.awaitThat("explicit close") { playback.position == null }
    }

    @Test fun photoTimerWinsWhileFingerIsDown() {
        mount(false)
        compose.tap(hasTestTag("atlas-story-manual"))
        expect(0, true)
        val stage = compose.onNodeWithTag("atlas-story-tap-stage")
        // Split a pointer stream across a deterministic Compose timer expiry.
        compose.mainClock.autoAdvance = false
        try {
            stage.performTouchInput { down(Offset(width * 0.8f, height * 0.5f)) }
            compose.mainClock.advanceTimeBy(5_100L)
            compose.waitForIdle()
            stage.performTouchInput { up() }
            compose.mainClock.advanceTimeByFrame()
        } finally {
            compose.mainClock.autoAdvance = true
        }
        expect(1, true)
        await(hasTestTag("atlas-story-video-first-frame"))
        compose.runOnIdle { grant = null }
        compose.onNodeWithTag("atlas-stories-empty").assertExists()
        compose.runOnIdle { assertEquals(1, released) }
    }

    private fun assertStageGeometry() {
        fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val player = bounds("atlas-story-player")
        val top = bounds("atlas-story-top-bar")
        val bottom = bounds("atlas-story-bottom-bar")
        val stage = bounds("atlas-story-tap-stage")
        assertTrue("stage=$stage, top=$top, bottom=$bottom, player=$player",
            kotlin.math.abs(stage.top - top.bottom) <= 1f &&
                kotlin.math.abs(stage.bottom - bottom.top) <= 1f &&
                kotlin.math.abs(stage.left - player.left) <= 1f &&
                kotlin.math.abs(stage.right - player.right) <= 1f &&
                stage.height > 0)
        for (tag in listOf("atlas-story-pause", "atlas-story-close",
            "atlas-story-previous", "atlas-story-next", "atlas-story-open-gallery")) {
            compose.onNodeWithTag(tag).assertFullyVisible()
        }
    }

    @Test fun photoTapWinsBeforeTimerCompletion() {
        mount(false)
        compose.tap(hasTestTag("atlas-story-manual"))
        expect(0, true)
        val departing = compose.runOnIdle { requireNotNull(completion) }
        val stage = compose.onNodeWithTag("atlas-story-tap-stage")
        compose.mainClock.autoAdvance = false
        try {
            stage.performTouchInput { down(Offset(width * 0.8f, height * 0.5f)) }
            stage.performTouchInput { up() }
            compose.mainClock.advanceTimeByFrame()
            // Deliver the outgoing timer callback even if its coroutine was cancelled.
            compose.runOnIdle {
                assertEquals(1, playback.position?.index)
                departing()
                assertEquals(1, playback.position?.index)
            }
            compose.mainClock.advanceTimeBy(5_100L)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        expect(1, true)
        await(hasTestTag("atlas-story-video-first-frame"))
        compose.runOnIdle { assertEquals(0, released) }
    }

    @Test fun videoCompletionWinsWhileFingerIsDown() = videoRace(tapFirst = false)
    @Test fun videoTapWinsBeforeCompletion() = videoRace(tapFirst = true)

    private fun videoRace(tapFirst: Boolean) {
        mount(false)
        compose.tap(hasTestTag("atlas-story-manual"))
        stageTap(0.8f)
        expect(1, true)
        await(hasTestTag("atlas-story-video-first-frame"))
        await(hasTestTag("atlas-story-video-is-playing"))
        val departing = compose.runOnIdle { requireNotNull(completion) }
        val stage = compose.onNodeWithTag("atlas-story-tap-stage")
        // A left tap and automatic forward advance have distinguishable destinations.
        // Inject the exact completion callback supplied to Media3, not a second gate.
        val expected = if (tapFirst) 0 else 2
        compose.mainClock.autoAdvance = false
        try {
            stage.performTouchInput { down(Offset(width * 0.15f, height * 0.5f)) }
            if (!tapFirst) {
                compose.runOnIdle { departing() }
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
            stage.performTouchInput { up() }
            compose.mainClock.advanceTimeByFrame()
            compose.runOnIdle {
                assertEquals(expected, playback.position?.index)
                departing() // stale callback from the disposed video generation
                assertEquals(expected, playback.position?.index)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        expect(expected, true)
        compose.runOnIdle { assertEquals(1, released) }
    }

    private fun expect(index: Int, playing: Boolean) {
        compose.awaitThat("moment ${index + 1}, playing=$playing") {
            playback.position?.let { it.index == index && it.playing == playing } == true
        }
        compose.onNodeWithContentDescription("Moment ${index + 1} of 3").assertExists()
    }

    private fun stageTap(fraction: Float) = barTap("atlas-story-tap-stage", fraction, 0.5f)

    private fun barTap(tag: String, x: Float, y: Float) {
        await(hasTestTag(tag))
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val bounds = node.boundsInRoot
        val root = (node.root as ViewRootForTest).view
        val origin = IntArray(2)
        compose.runOnIdle { root.getLocationOnScreen(origin) }
        assertTrue("empty touch target $tag: $bounds", bounds.width > 0 && bounds.height > 0)
        val px = origin[0] + bounds.left + bounds.width * x
        val py = origin[1] + bounds.top + bounds.height * y
        val downAt = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, px, py, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                assertTrue("window touch refused: $tag action=$action at $px,$py",
                    InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
        compose.waitForIdle()
    }

    private fun evidence(state: String, mode: String) {
        // Avoid waiting for a still frame during actively decoded video.
        if (state != "video-playing") compose.awaitScreenStill("Story $state")
        saveUiEvidence("story-tap-1288-$state-$mode.png")
    }

    private fun mount(dark: Boolean) {
        val deck = StoryDeck(GRANT, REVISION, listOf(StoryCard(
            key = "manual:video21", title = "Autumn moments", caption = "Synthetic recap",
            kind = StoryKind.MANUAL,
            items = listOf(
                StoryMedia(first.toString(), 1L),
                StoryMedia(video.toString(), 2L, isVideo = true),
                StoryMedia(last.toString(), 3L)
            )
        )))
        compose.setContent {
            dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            AtlasEvidenceHarness(dark = dark) {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, fontScale),
                    LocalStoryCompletionObserver provides observeCompletion
                ) {
                AtlasStoriesScreen(
                    deck = deck, currentGrantEpoch = grant,
                    currentCatalogRevision = REVISION,
                    playback = playback,
                    onBack = { backs++ },
                    onOpenMedia = { opened = it },
                    onVideoPlayerReleased = { released++ }
                )
                }
            }
        }
    }

    private fun await(matcher: androidx.compose.ui.test.SemanticsMatcher, timeout: Long = 10_000L) {
        compose.awaitThat(matcher.description, timeout) { compose.exists(matcher) }
    }

    private fun publishPhoto(name: String, color: Int): Uri {
        val uri = requireNotNull(context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-Stories21/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
        created += uri
        val bitmap = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
        publish(uri)
        return uri
    }

    private fun publishVideo(file: File): Uri {
        val uri = requireNotNull(context.contentResolver.insert(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "stories-21-synthetic.mp4")
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/ATLAS-Stories21/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
        created += uri
        requireNotNull(context.contentResolver.openOutputStream(uri)).use { out ->
            file.inputStream().use { it.copyTo(out) }
        }
        publish(uri)
        return uri
    }

    private fun publish(uri: Uri) {
        check(context.contentResolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null) == 1)
    }

    /**
     * 12 s offline H.264 clip at 10 fps; first half cyan, second half magenta.
     * Uses the same YUV420Flexible emulator encoder contract as VS-V2 tests.
     */
    private fun encodeVideo(file: File) {
        val frames = 120
        val fps = 10
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, SIDE, SIDE)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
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
                while (input < 0) {
                    drain(false)
                    input = encoder.dequeueInputBuffer(100_000L)
                }
                requireNotNull(encoder.getInputImage(input)).use { fillYuv(it, frame < frames / 2) }
                encoder.queueInputBuffer(input, 0, SIDE * SIDE * 3 / 2,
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

    private fun fillYuv(image: Image, cyan: Boolean) {
        val value = if (cyan) byteArrayOf(170.toByte(), 128.toByte(), 40.toByte())
            else byteArrayOf(106.toByte(), 202.toByte(), 222.toByte())
        image.planes.forEachIndexed { index, plane ->
            val side = if (index == 0) SIDE else SIDE / 2
            for (row in 0 until side) for (col in 0 until side) {
                plane.buffer.put(row * plane.rowStride + col * plane.pixelStride, value[index])
            }
        }
    }

    companion object {
        private const val GRANT = "grant21"
        private const val REVISION = "revision21"
        private const val SIDE = 240
    }
}
