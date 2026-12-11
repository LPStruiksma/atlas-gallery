package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/** VIDEO-E1: synthetic local media only; no personal photos or MediaStore mutation. */
// Constructor-passed (not an open val): the rule chain below is built in this
// class's initializer, before a subclass property override is set. Abstract with
// no default so each concrete JUnit class has exactly one public no-arg
// constructor (a Kotlin default parameter adds a second one: initializationError).
abstract class ViewerVideoErrorJourney(private val fontScale: Float) {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(KeyboardRule()).around(S24DisplayRule())
        .around(DisplayPrefsRule(dark = true, fontScale = fontScale)).around(compose)

    private fun evidence(name: String) {
        compose.awaitScreenStill("video error $name")
        saveUiEvidence("video-e1-$name-${if (fontScale == 2f) "200" else "100"}.png")
    }

    @Test fun truncatedVideoCanRetryAndLeaveViewer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val valid = File.createTempFile("video-e1-valid-", ".mp4", context.cacheDir)
        val broken = File.createTempFile("video-e1-truncated-", ".mp4", context.cacheDir)
        val photo = File.createTempFile("video-e1-photo-", ".png", context.cacheDir)
        try {
            encodeSolidColourVideo(valid)
            // Keep only the beginning of the MP4, before the complete movie metadata.
            broken.writeBytes(valid.readBytes().copyOf(32))
            Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).also { bitmap ->
                bitmap.eraseColor(Color.CYAN)
                photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            val items = listOf(
                MediaRecord(1200L, Uri.fromFile(broken).toString(), "Synthetic truncated clip",
                    "DCIM/ATLAS-SYNTHETIC/", broken.length(), 0L, true),
                MediaRecord(1201L, Uri.fromFile(photo).toString(), "Synthetic adjacent photo",
                    "DCIM/ATLAS-SYNTHETIC/", photo.length(), 1L, false)
            )
            val probe = ViewerVideoTimingProbe()
            val dark = mutableStateOf(true)
            val back = java.util.concurrent.atomic.AtomicBoolean(false)
            compose.setContent {
                AtlasGalleryTheme(dark = dark.value) {
                    CompositionLocalProvider(LocalViewerVideoTimingProbe provides probe) {
                        Box(Modifier.fillMaxSize()) {
                            GalleryViewer(items, items[0].uri, onBack = { back.set(true) })
                        }
                    }
                }
            }
            val error = hasText("Can't play this video")
            val retry = hasText("Try again") and hasClickAction()
            fun awaitError() = compose.awaitThat("current video failed and retry is available") {
                compose.exists(error) && compose.exists(retry)
            }
            awaitError()
            compose.onNode(error).assertIsDisplayed()
            compose.onNodeWithTag("atlas-video-controls").assertDoesNotExist()
            evidence("error-dark")
            compose.runOnIdle { dark.value = false }
            compose.awaitWindowSettled()
            evidence("error-light")
            compose.tap(retry)
            awaitError()
            evidence("repeat-error")
            assertEquals("Retry must reuse the existing player", 1, probe.playerCreateCount.get())
            assertEquals(0, probe.playerReleaseCount.get())
            // A stopped viewer releases the failed player. Foreground re-acquires
            // the still-broken media; its error must remain actionable.
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.awaitThat("background released the failed player") {
                probe.playerReleaseCount.get() == 1
            }
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.awaitWindowSettled()
            compose.awaitThat("foreground acquired one replacement player") {
                probe.playerCreateCount.get() == 2
            }
            awaitError()
            evidence("foreground-error")
            val surface = hasTestTag("atlas-video-surface") and hasClickAction()
            compose.onNode(surface).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.awaitThat("normal chrome hidden, retry remains") {
                !compose.exists(hasTestTag("atlas-filmstrip")) && compose.exists(retry)
            }
            evidence("hidden-chrome")
            compose.onNode(surface).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.awaitThat("filmstrip restored") { compose.exists(hasTestTag("atlas-filmstrip")) }
            // Replace only the synthetic file, then retry against the SAME media URI.
            valid.copyTo(broken, overwrite = true)
            compose.tap(retry)
            compose.awaitThat("actual recovered playback") {
                !compose.exists(error) &&
                    compose.exists(hasTestTag("atlas-video-play-pause") and hasContentDescription("Pause video"))
            }
            evidence("recovered")
            assertEquals("Recovery does not allocate a third player", 2, probe.playerCreateCount.get())
            assertEquals(1, probe.playerReleaseCount.get())
            compose.onNode(surface).performTouchInput { swipeLeft() }
            compose.awaitThat("adjacent photo has no video error") {
                !compose.exists(error) && !compose.exists(hasTestTag("atlas-viewer-video-player"))
            }
            evidence("adjacent")
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.awaitThat("Back leaves viewer") { back.get() }
            assertTrue(back.get())
        } finally {
            valid.delete()
            broken.delete()
            photo.delete()
        }
    }

    private fun encodeSolidColourVideo(file: File) {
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

@RunWith(AndroidJUnit4::class)
class ViewerVideoErrorTest : ViewerVideoErrorJourney(fontScale = 1f)

/** Run the same real viewer journey with system font scaling, not a mock label. */
@RunWith(AndroidJUnit4::class)
class ViewerVideoErrorLargeTextTest : ViewerVideoErrorJourney(fontScale = 2f)
