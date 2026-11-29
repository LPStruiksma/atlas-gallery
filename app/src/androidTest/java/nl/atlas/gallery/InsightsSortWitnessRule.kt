package nl.atlas.gallery

import android.content.ContentUris
import android.content.ContentValues
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

internal const val INSIGHTS_SORT_WITNESS_FOLDER = "Pictures/ATLAS-Insights-Sort-Witness/"

/** Only the Insights journey gains these witnesses; the original six-file folder stays intact. */
internal class InsightsSortWitnessRule : TestRule {
    var videoId: Long? = null
        private set

    private fun takenIn(year: Int): Long = LocalDate.of(year, 6, 15).atTime(12, 0)
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            if (description.methodName != "folderSortSheetFromInsights") {
                base.evaluate()
                return
            }
            val photos = SyntheticHeaderFixtures(
                sizes = listOf(80 to 60, 400 to 320, 180 to 140),
                folderOf = { "ATLAS-Insights-Sort-Witness" },
                nameOf = { step, _ ->
                    val year = if (step <= 2) 2019 else 2020
                    "IMG_${year}0615_120000_R2_$step.png"
                },
                takenOf = { step, _ -> takenIn(if (step <= 2) 2019 else 2020) }
            )
            photos.apply(object : Statement() {
                override fun evaluate() {
                    val context = InstrumentationRegistry.getInstrumentation().targetContext
                    val resolver = context.contentResolver
                    val file = File.createTempFile("atlas-insights-r2-", ".mp4", context.cacheDir)
                    var videoUri: android.net.Uri? = null
                    try {
                        InsightsWitnessClip.encode(file)
                        val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                            ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, "VID_20200615_120000_R2.mp4")
                                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/ATLAS-Insights-Sort-Witness/")
                                put(MediaStore.Video.Media.DATE_TAKEN, takenIn(2020))
                                put(MediaStore.MediaColumns.IS_PENDING, 1)
                            }))
                        videoUri = uri
                        requireNotNull(resolver.openOutputStream(uri)).use { output ->
                            file.inputStream().use { it.copyTo(output) }
                        }
                        check(resolver.update(uri, ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                            put(MediaStore.Video.Media.DATE_TAKEN, takenIn(2020))
                        }, null, null) == 1)
                        videoId = ContentUris.parseId(uri)
                        base.evaluate()
                    } finally {
                        videoId = null
                        videoUri?.let { resolver.delete(it, null, null) }
                        file.delete()
                    }
                }
            }, description).evaluate()
        }
    }
}

// Same generated YUV420Flexible clip recipe as ExternalNeighboursJourneyTest; no real media.
private object InsightsWitnessClip {
    private const val WIDTH = 128
    private const val HEIGHT = 96
    private const val FPS = 12
    private const val FRAMES = 48

    fun encode(file: File) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        format.setInteger(MediaFormat.KEY_BIT_RATE, 300_000)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var startedEncoder = false
        var startedMuxer = false
        var track = -1
        val info = MediaCodec.BufferInfo()
        fun drain(expectEnd: Boolean) {
            var waits = 0
            while (waits++ < 500) {
                when (val index = encoder.dequeueOutputBuffer(info, 20_000L)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> if (!expectEnd) return
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!startedMuxer)
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        startedMuxer = true
                    }
                    else -> if (index >= 0) {
                        val encoded = requireNotNull(encoder.getOutputBuffer(index))
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0) {
                            check(startedMuxer && track >= 0)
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
            error("Synthetic encoder did not reach EOS")
        }
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            startedEncoder = true
            for (frame in 0 until FRAMES) {
                var slot = encoder.dequeueInputBuffer(100_000L)
                while (slot < 0) {
                    drain(expectEnd = false)
                    slot = encoder.dequeueInputBuffer(100_000L)
                }
                requireNotNull(encoder.getInputImage(slot)).use { fill(it, blue = frame < FRAMES / 2) }
                encoder.queueInputBuffer(slot, 0, WIDTH * HEIGHT * 3 / 2, frame.toLong() * 1_000_000L / FPS, 0)
                drain(expectEnd = false)
            }
            var eos = encoder.dequeueInputBuffer(100_000L)
            while (eos < 0) {
                drain(expectEnd = false)
                eos = encoder.dequeueInputBuffer(100_000L)
            }
            encoder.queueInputBuffer(eos, 0, 0, FRAMES.toLong() * 1_000_000L / FPS,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(expectEnd = true)
        } finally {
            if (startedMuxer) muxer.stop()
            muxer.release()
            if (startedEncoder) encoder.stop()
            encoder.release()
        }
    }

    private fun fill(image: Image, blue: Boolean) {
        // BT.601 YUV for a mid blue and a warm amber.
        val values = if (blue) listOf(70, 190, 100) else listOf(170, 70, 175)
        image.planes.forEachIndexed { index, plane ->
            val planeWidth = if (index == 0) image.width else image.width / 2
            val planeHeight = if (index == 0) image.height else image.height / 2
            val bytes = plane.buffer
            for (row in 0 until planeHeight) {
                for (col in 0 until planeWidth) {
                    bytes.put(row * plane.rowStride + col * plane.pixelStride, values[index].toByte())
                }
            }
        }
    }
}
