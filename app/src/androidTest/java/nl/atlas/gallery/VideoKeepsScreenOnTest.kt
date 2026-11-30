package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.onMainThread
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.awaitWindowSettled
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/** #1193: check actual Android View flags, not play-button semantics alone. */
@RunWith(AndroidJUnit4::class)
class VideoKeepsScreenOnTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)
    private lateinit var root: View
    private lateinit var video: File
    private lateinit var photo: File
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun createMedia() {
        video = File.createTempFile("awake-video-", ".mp4", context.cacheDir)
        photo = File.createTempFile("awake-photo-", ".png", context.cacheDir)
        encodeSolidColourVideo(video)
        Bitmap.createBitmap(96, 72, Bitmap.Config.ARGB_8888).also { bitmap ->
            try {
                bitmap.eraseColor(Color.CYAN)
                photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { bitmap.recycle() }
        }
    }

    @After fun deleteMedia() {
        if (::video.isInitialized) video.delete()
        if (::photo.isInitialized) photo.delete()
    }

    @Test fun viewerAwakeOnlyWhilePlaying() {
        val visible = mutableStateOf(true)
        compose.setContent {
            val host = LocalView.current
            SideEffect { root = host }
            AtlasGalleryTheme(dark = true) {
                if (visible.value) VideoPage(uri = Uri.fromFile(video).toString())
            }
        }
        compose.awaitThat("viewer paused") { compose.exists(hasContentDescription("Play video")) }
        awaitAwake(false)
        compose.tap(hasTestTag("atlas-video-play-pause"))
        awaitAwake(true)
        compose.tap(hasTestTag("atlas-video-play-pause"))
        awaitAwake(false)
        compose.tap(hasTestTag("atlas-video-play-pause"))
        awaitAwake(true)
        backgroundAndReturn()
        awaitAwake(false)
        compose.tap(hasTestTag("atlas-video-play-pause"))
        awaitAwake(true)
        // The real Media3 EOS must clear the flag without another tap.
        compose.awaitThat("viewer reaches EOS", timeoutMs = 20_000L) {
            compose.exists(hasContentDescription("Play video")) && !awake()
        }
        // Exit is a separate condition from replaying an ended Media3 player.
        // Mount a fresh viewer so this wake-flag regression does not depend on
        // the existing end-of-stream play-button behavior.
        compose.runOnIdle { visible.value = false }
        compose.awaitThat("ended viewer removed") {
            !compose.exists(hasTestTag("atlas-video-play-pause"))
        }
        awaitAwake(false)
        compose.runOnIdle { visible.value = true }
        compose.awaitThat("fresh viewer paused") {
            compose.exists(hasContentDescription("Play video"))
        }
        awaitAwake(false)
        compose.tap(hasTestTag("atlas-video-play-pause"))
        awaitAwake(true)
        compose.runOnIdle { visible.value = false }
        compose.awaitThat("playing viewer removed") {
            !compose.exists(hasTestTag("atlas-video-play-pause"))
        }
        awaitAwake(false)
    }

    @Test fun storyPhotoAndVideoAwakeOnlyWhilePlaying() {
        val deck = StoryDeck("grant-awake", "revision-awake", listOf(StoryCard(
            key = "manual:awake", title = "Synthetic moments", caption = "Synthetic",
            kind = StoryKind.MANUAL,
            items = listOf(
                StoryMedia(Uri.fromFile(photo).toString(), 1L),
                StoryMedia(Uri.fromFile(video).toString(), 2L, isVideo = true)
            )
        )))
        compose.setContent {
            val host = LocalView.current
            SideEffect { root = host }
            AtlasGalleryTheme(dark = true) {
                AtlasStoriesScreen(deck, "grant-awake", "revision-awake", {}, {})
            }
        }
        compose.awaitThat("story grid") { compose.exists(hasTestTag("atlas-story-manual")) }
        awaitAwake(false)
        compose.tap(hasTestTag("atlas-story-manual"))
        awaitAwake(true)
        compose.tap(hasTestTag("atlas-story-pause"))
        awaitAwake(false)
        compose.tap(hasTestTag("atlas-story-pause"))
        awaitAwake(true)
        backgroundAndReturn()
        // The photo slideshow may resume on return (existing Story behavior).
        compose.awaitThat("story remains open") { compose.exists(hasTestTag("atlas-story-player")) }
        // Select the video, then observe actual Media3 playback.
        compose.tap(hasTestTag("atlas-story-next"))
        compose.awaitThat("video moment") { compose.exists(hasTestTag("atlas-story-video-surface")) }
        if (compose.exists(hasContentDescription("Resume video"))) {
            compose.tap(hasTestTag("atlas-story-pause"))
        }
        compose.awaitThat("story video is playing") {
            compose.exists(hasTestTag("atlas-story-video-is-playing")) && awake()
        }
        compose.tap(hasTestTag("atlas-story-pause"))
        awaitAwake(false)
        compose.tap(hasTestTag("atlas-story-pause"))
        awaitAwake(true)
        backgroundAndReturn()
        awaitAwake(false)
        compose.tap(hasTestTag("atlas-story-pause"))
        awaitAwake(true)
        compose.awaitThat("last story video reaches EOS", timeoutMs = 20_000L) {
            compose.exists(hasContentDescription("Resume video")) && !awake()
        }
        compose.tap(hasTestTag("atlas-story-pause"))
        awaitAwake(true)
        compose.tap(hasTestTag("atlas-story-close"))
        compose.awaitThat("story closed") { compose.exists(hasTestTag("atlas-stories-grid")) }
        awaitAwake(false)
    }

    private fun backgroundAndReturn() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        assertFalse("paused Activity must not keep the display awake", awake())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.awaitWindowSettled()
    }

    private fun awake(): Boolean = onMainThread { ::root.isInitialized && hasAwakeFlag(root) }

    private fun hasAwakeFlag(view: View): Boolean =
        view.keepScreenOn || (view is ViewGroup &&
            (0 until view.childCount).any { hasAwakeFlag(view.getChildAt(it)) })

    private fun awaitAwake(expected: Boolean) {
        compose.awaitThat("keepScreenOn = $expected") { awake() == expected }
    }

    private fun encodeSolidColourVideo(file: File) {
        val width = 128
        val height = 96
        val fps = 12
        val frameCount = 96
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
