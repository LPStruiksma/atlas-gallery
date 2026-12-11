package nl.atlas.gallery

import android.app.Activity
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.geometry.Rect
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.File

/** Synthetic red-to-blue H.264 clip. Run only inside the API35 emulator guard.
 * Encoder adapted from ViewerVideoChromeJourneyTest; existing witness unchanged. */
internal class BenchmarkVideoFixture : TestRule {
    var publishedId: Long? = null
        private set
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val resolver = context.contentResolver
                val temp = File.createTempFile("bench-1241-", ".mp4", context.cacheDir)
                var inserted: Uri? = null
                var failure: Throwable? = null
                try {
                    encodeSolidColourVideo(temp)
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, PerformanceSuiteTest.VIDEO_NAME)
                        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ATLAS-Bench-1241-v1/")
                        put(MediaStore.Video.Media.DATE_TAKEN, 1_799_999_900_000L)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
                    inserted = uri
                    temp.inputStream().use { input ->
                        requireNotNull(resolver.openOutputStream(uri)).use { output -> input.copyTo(output) }
                    }
                    check(resolver.update(uri, ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }, null, null) == 1) { "Synthetic benchmark video not published: $uri" }
                    publishedId = ContentUris.parseId(uri)
                    base.evaluate()
                } catch (error: Throwable) {
                    failure = error
                    throw error
                } finally {
                    publishedId = null
                    var cleanupFailure: Throwable? = null
                    try {
                        inserted?.let { check(resolver.delete(it, null, null) == 1) {
                            "Synthetic benchmark video cleanup failed: $it"
                        } }
                    } catch (error: Throwable) {
                        cleanupFailure = error
                    }
                    try {
                        check(!temp.exists() || temp.delete()) { "Synthetic benchmark temp cleanup failed: $temp" }
                    } catch (error: Throwable) {
                        val original = cleanupFailure
                        if (original == null) cleanupFailure = error else original.addSuppressed(error)
                    }
                    cleanupFailure?.let { error ->
                        val original = failure
                        if (original == null) throw error else original.addSuppressed(error)
                    }
                }
            }
        }

    companion object {
        /** Actual display pixels; the red poster cannot satisfy the blue-frame assertion. */
        fun blueFrameVisible(activity: Activity, bounds: Rect): Boolean {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val origin = IntArray(2)
            instrumentation.runOnMainSync { activity.window.decorView.getLocationOnScreen(origin) }
            val image = instrumentation.uiAutomation.takeScreenshot() ?: return false
            try {
                val x = (origin[0] + bounds.center.x).toInt()
                val y = (origin[1] + bounds.center.y).toInt()
                if (x !in 0 until image.width || y !in 0 until image.height) return false
                val pixel = image.getPixel(x, y)
                return Color.blue(pixel) > 140 &&
                    Color.blue(pixel) > Color.red(pixel) + 60 &&
                    Color.blue(pixel) > Color.green(pixel) + 60
            } finally { image.recycle() }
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
