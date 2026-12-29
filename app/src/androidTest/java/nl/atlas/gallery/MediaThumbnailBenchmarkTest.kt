package nl.atlas.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.decode.DataSource
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.testkit.closeTestClip
import nl.atlas.gallery.testkit.stopAndRelease
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Random

/**
 * Manual, emulator-only, synthetic measurement of what a sharp 384 px grid
 * tile costs after a decoded-memory miss (#1229 / PERF-TILE-2). NEVER run on an
 * owner phone or existing media. Not wired into unit CI or the production
 * image path; nothing here is a production cache.
 *
 * Per fixture type (12 MP JPEG, 50 MP JPEG, HEIC, 1080p video, 4K video) and
 * arm, on its own independent but byte-equivalent MediaStore fixture:
 * - `original_384`: the app's singleton Coil loader, `data(uri).size(384, 384)`,
 *   memory and disk caches DISABLED (what a sharp tile does after a miss);
 *   a memory-cache data source fails the sample.
 * - `stored_384`: a prebuilt app-private 384 px JPEG (made from that arm's own
 *   fixture through the same Coil request; creation timed separately), then
 *   file read + `BitmapFactory.decodeFile` per operation.
 * - `provider_384` (videos only): `ContentResolver.loadThumbnail`.
 * 1 first acquisition + 30 further successful operations per arm; failed
 * attempts are counted with diagnostics (cap 60 attempts). Arm order is
 * counterbalanced across types. Rows go to logcat tag ATLAS_M_BENCH as JSON.
 */
@RunWith(AndroidJUnit4::class)
class MediaThumbnailBenchmarkTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val tier = Size(384, 384)

    private class Unsupported(message: String, cause: Throwable? = null) : Exception(message, cause)

    private class Fixture(val kind: String, val video: Boolean, val bytes: () -> ByteArray, val mime: String, val ext: String)

    private class Op(val width: Int, val height: Int, val source: String)

    @Test fun compareOriginalDecodeVsStoredMidSizeVsProvider() {
        // Default Android emulator acceptance MUST NOT create fixtures or
        // spend extra runner time. This optional experiment requires an
        // explicit instrument argument in addition to an emulator fingerprint.
        assumeTrue("Explicit atlas_media_benchmark_opt_in=true required",
            InstrumentationRegistry.getArguments()
                .getString("atlas_media_benchmark_opt_in") == "true")
        // An explicit physical-device hard gate; avoid even inventory queries
        // when an instrumented test APK is mistakenly started on a real phone.
        assumeTrue("Synthetic thumbnail benchmarking is emulator-only",
            (Build.HARDWARE.contains("ranchu", ignoreCase = true) ||
                Build.HARDWARE.contains("goldfish", ignoreCase = true)) &&
                (Build.FINGERPRINT.contains("generic", ignoreCase = true) ||
                    Build.PRODUCT.contains("sdk", ignoreCase = true)))

        // Fresh per-run directory: a process crash must not make a later run
        // reuse a derivative belonging to a different synthetic URI.
        val testDir = File(context.cacheDir, "atlas-m-bench-" + System.nanoTime())
            .apply { mkdirs() }
        val disposable = ArrayList<Uri>()
        val loader = SingletonImageLoader.get(context)
        Log.i(TAG, JSONObject().put("bench", "media_thumbnail_setup")
            .put("api", Build.VERSION.SDK_INT).put("fingerprint", Build.FINGERPRINT)
            .put("hardware", Build.HARDWARE).put("cpus", Runtime.getRuntime().availableProcessors())
            .put("tier_px", tier.width).put("samples_per_arm", WARM + 1).toString())
        val fixtures = listOf(
            Fixture("jpeg_12mp", false, { jpegBytes(4000, 3000) }, "image/jpeg", "jpg"),
            Fixture("jpeg_50mp", false, { jpegBytes(8160, 6120) }, "image/jpeg", "jpg"),
            Fixture("heic_12mp", false, { heicBytes(4000, 3000, testDir) }, "image/heic", "heic"),
            Fixture("video_1080p", true, { videoBytes(1920, 1080, testDir) }, "video/mp4", "mp4"),
            Fixture("video_4k", true, { videoBytes(3840, 2160, testDir) }, "video/mp4", "mp4")
        )
        // type -> arm -> p50/p95 in ns, only for fully measured arms
        val measured = LinkedHashMap<String, Map<String, Pair<Long, Long>>>()
        val unmeasured = ArrayList<String>()
        try {
            for ((index, fixture) in fixtures.withIndex()) {
                val bytes = try { fixture.bytes() } catch (t: Throwable) {
                    logRow(JSONObject().put("type", fixture.kind).put("status", "unsupported")
                        .put("diagnostic", diagnostic(t)))
                    unmeasured += fixture.kind
                    continue
                }
                val arms = if (fixture.video) listOf("original_384", "stored_384", "provider_384")
                    else listOf("original_384", "stored_384")
                // Counterbalance arm order across types.
                val sequence = if (index % 2 == 0) arms else arms.reversed()
                val results = LinkedHashMap<String, Pair<Long, Long>>()
                for (arm in sequence) {
                    val uri = try { insert(fixture, bytes).also(disposable::add) } catch (t: Throwable) {
                        logRow(JSONObject().put("type", fixture.kind).put("arm", arm)
                            .put("status", "unsupported").put("diagnostic", "insert: " + diagnostic(t)))
                        continue
                    }
                    val sourceBytes = bytes.size.toLong()
                    val request = ImageRequest.Builder(context).data(uri).size(tier.width, tier.height)
                        .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED)
                        .crossfade(false).build()
                    var storedBytes = 0L
                    var deriveMs = 0.0
                    val op: () -> Op = when (arm) {
                        "original_384" -> { { coilDecode(loader, request, uri, fixture) } }
                        "provider_384" -> { {
                            val bitmap = resolver.loadThumbnail(uri, tier, null)
                            Op(bitmap.width, bitmap.height, "provider").also { bitmap.recycle() }
                        } }
                        else -> {
                            // Derivative creation, timed apart from the reads.
                            val file = File(testDir, fixture.kind + "_384.jpg")
                            val started = System.nanoTime()
                            val result = runBlocking { loader.execute(request) }
                            check(result is SuccessResult) { "derive decode failed: " + (result as? ErrorResult)?.throwable }
                            val bitmap = (result.image as? BitmapImage)?.bitmap ?: error("derive: not a bitmap image")
                            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, DERIVATIVE_QUALITY, it)) }
                            deriveMs = (System.nanoTime() - started) / 1e6
                            storedBytes = file.length()
                            val dw = bitmap.width
                            val dh = bitmap.height
                            val read: () -> Op = {
                                val decoded = BitmapFactory.decodeFile(file.absolutePath)
                                    ?: error("stored derivative failed to decode")
                                check(decoded.width == dw && decoded.height == dh) {
                                    "stored dims " + decoded.width + "x" + decoded.height + " != " + dw + "x" + dh
                                }
                                Op(decoded.width, decoded.height, "stored_file").also { decoded.recycle() }
                            }
                            read
                        }
                    }
                    val row = JSONObject().put("type", fixture.kind).put("arm", arm)
                        .put("source_bytes", sourceBytes)
                    if (arm == "stored_384") {
                        row.put("derive_ms", round2(deriveMs)).put("stored_bytes", storedBytes)
                            .put("derive_jpeg_quality", DERIVATIVE_QUALITY)
                            .put("original_to_stored_bytes", round2(sourceBytes.toDouble() / storedBytes.coerceAtLeast(1)))
                    }
                    val samples = ArrayList<Long>()
                    var failures = 0
                    val diag = ArrayList<String>()
                    var last: Op? = null
                    var attempts = 0
                    while (samples.size < WARM + 1 && attempts < MAX_ATTEMPTS) {
                        attempts++
                        val before = System.nanoTime()
                        try {
                            val done = op()
                            val elapsed = System.nanoTime() - before
                            if (elapsed > 0L) { samples += elapsed; last = done }
                        } catch (t: Throwable) {
                            failures++
                            val detail = diagnostic(t)
                            if (detail !in diag) diag += detail
                        }
                    }
                    row.put("attempts", attempts).put("failed", failures)
                        .put("diagnostics", org.json.JSONArray(diag))
                    last?.let { row.put("out_dims", it.width.toString() + "x" + it.height).put("source", it.source) }
                    sourceDims(uri, fixture)?.let { row.put("source_dims", it) }
                    if (samples.size == WARM + 1) {
                        val stats = summarizeThumbnailBenchmark(samples)
                        row.put("status", "measured").put("first_ms", nsMs(stats.firstNs))
                            .put("warm_count", stats.warmCount).put("p50_ms", nsMs(stats.warmP50Ns))
                            .put("p95_ms", nsMs(stats.warmP95Ns))
                        results[arm] = stats.warmP50Ns to stats.warmP95Ns
                    } else {
                        row.put("status", "insufficient").put("successes", samples.size)
                    }
                    logRow(row)
                }
                val original = results["original_384"]
                val stored = results["stored_384"]
                if (original == null || stored == null) { unmeasured += fixture.kind; continue }
                measured[fixture.kind] = results
                val r50 = original.first.toDouble() / stored.first
                val r95 = original.second.toDouble() / stored.second
                val row = JSONObject().put("type", fixture.kind).put("comparison", "original_vs_stored")
                    .put("ratio_p50", round2(r50)).put("ratio_p95", round2(r95))
                    .put("exceeds_2x", r50 > 2.0 || r95 > 2.0)
                results["provider_384"]?.let {
                    row.put("original_over_provider_p50", round2(original.first.toDouble() / it.first))
                        .put("original_over_provider_p95", round2(original.second.toDouble() / it.second))
                }
                logRow(row)
            }
            val exceeding = measured.filter { (_, arms) ->
                val o = arms.getValue("original_384"); val s = arms.getValue("stored_384")
                o.first > 2.0 * s.first || o.second > 2.0 * s.second
            }.keys
            val decision = when {
                exceeding.isNotEmpty() -> "exceeds_2x"
                unmeasured.isNotEmpty() -> "incomplete"
                else -> "measured_no_gain"
            }
            Log.i(TAG, JSONObject().put("bench", "media_thumbnail_decision").put("decision", decision)
                .put("exceeding_types", org.json.JSONArray(exceeding.toList()))
                .put("unmeasured_types", org.json.JSONArray(unmeasured))
                .put("measured_types", org.json.JSONArray(measured.keys.toList())).toString())
            // Missing measurements cannot establish no gain, but an all-skipped
            // run must not pass as evidence either.
            assertTrue("no fixture type produced a valid original-vs-stored measurement",
                measured.isNotEmpty())
        } finally {
            disposable.forEach { uri -> runCatching { resolver.delete(uri, null, null) } }
            testDir.listFiles()?.forEach { it.delete() }
            testDir.delete()
        }
    }

    private fun coilDecode(loader: coil3.ImageLoader, request: ImageRequest, uri: Uri, fixture: Fixture): Op {
        val result = runBlocking { loader.execute(request) }
        // Coil returns ErrorResult as a value. Do NOT misreport a fast failed
        // decode as a PASS, nor a memory-cache hit as an original decode.
        if (result !is SuccessResult) throw IllegalStateException(
            "Coil " + fixture.kind + " did not decode: " + (result as? ErrorResult)?.throwable)
        check(result.dataSource != DataSource.MEMORY_CACHE && result.dataSource != DataSource.MEMORY) {
            "memory cache hit masquerading as original decode"
        }
        return Op(result.image.width, result.image.height, "original:" + result.dataSource.name)
    }

    private fun sourceDims(uri: Uri, fixture: Fixture): String? = runCatching {
        if (fixture.video) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) + "x" +
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            } finally { retriever.release() }
        } else {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            if (options.outWidth > 0) options.outWidth.toString() + "x" + options.outHeight else null
        }
    }.getOrNull()

    private fun logRow(row: JSONObject) { Log.i(TAG, row.put("bench", "media_thumbnail").toString()) }

    private fun diagnostic(t: Throwable): String =
        generateSequence(t) { it.cause }
            .joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message ?: "(no message)"}" }

    private fun nsMs(nanos: Long): Double = round2(nanos / 1_000_000.0)

    private fun round2(value: Double): Double = Math.round(value * 100.0) / 100.0

    /** Seeded noise fill, so every fixture of a type has identical pixels. */
    private fun noisyBitmap(width: Int, height: Int, config: Bitmap.Config): Bitmap {
        val tile = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val random = Random(1229)
        tile.setPixels(IntArray(256 * 256) {
            Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
        }, 0, 256, 0, 0, 256, 256)
        val bitmap = Bitmap.createBitmap(width, height, config)
        val paint = Paint().apply { shader = BitmapShader(tile, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR) }
        val canvas = Canvas(bitmap)
        canvas.drawPaint(paint)
        val circles = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(40) {
            circles.color = Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
            canvas.drawCircle(random.nextFloat() * width, random.nextFloat() * height,
                width * (0.02f + random.nextFloat() * 0.1f), circles)
        }
        tile.recycle()
        return bitmap
    }

    private fun jpegBytes(width: Int, height: Int): ByteArray {
        // 50 MP in ARGB_8888 is 200 MB; RGB_565 halves it and JPEG output is the same file type.
        val config = if (width.toLong() * height > 20_000_000L) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        val bitmap = try { noisyBitmap(width, height, config) } catch (t: Throwable) {
            throw Unsupported("cannot allocate " + width + "x" + height + " fixture bitmap", t)
        }
        try {
            return java.io.ByteArrayOutputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) { "JPEG encode failed" }
                it.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    /**
     * Synthetic HEIC through Android's built-in HEVC encoder (512x512 intra grid
     * tiles) and [MediaMuxer.OutputFormat.MUXER_OUTPUT_HEIF] (API 28+, no extra
     * dependency). Unsupported devices or codec rejections are reported, not faked.
     */
    private fun heicBytes(width: Int, height: Int, dir: File): ByteArray {
        val file = File(dir, "still_" + width + "x" + height + ".heic")
        val tile = 512
        val gridCols = (width + tile - 1) / tile
        val gridRows = (height + tile - 1) / tile
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var surface: android.view.Surface? = null
        var encoderStarted = false
        var muxerStarted = false
        val bitmap = try { noisyBitmap(width, height, Bitmap.Config.ARGB_8888) } catch (t: Throwable) {
            throw Unsupported("cannot allocate " + width + "x" + height + " HEIC fixture bitmap", t)
        }
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, tile, tile).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 1)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0)
            }
            val encoder = try { MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC) } catch (t: Throwable) {
                throw Unsupported("no HEVC encoder for HEIC fixture", t)
            }
            codec = encoder
            try { encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) } catch (t: Throwable) {
                throw Unsupported("HEVC encoder rejected ${tile}x${tile} tile for ${width}x${height} HEIC", t)
            }
            val inputSurface = encoder.createInputSurface()
            surface = inputSurface
            encoder.start()
            encoderStarted = true
            val out = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_HEIF)
            muxer = out
            var track = -1
            val info = MediaCodec.BufferInfo()
            fun drain(untilEnd: Boolean) {
                val deadline = System.nanoTime() + 60_000_000_000L
                while (true) {
                    check(System.nanoTime() < deadline) { "HEIC encoder drain timed out" }
                    val index = encoder.dequeueOutputBuffer(info, 10_000)
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER) { if (untilEnd) continue else return }
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val outFormat = encoder.outputFormat
                        outFormat.setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_IMAGE_ANDROID_HEIC)
                        outFormat.setInteger(MediaFormat.KEY_WIDTH, width)
                        outFormat.setInteger(MediaFormat.KEY_HEIGHT, height)
                        outFormat.setInteger(MediaFormat.KEY_TILE_WIDTH, tile)
                        outFormat.setInteger(MediaFormat.KEY_TILE_HEIGHT, tile)
                        outFormat.setInteger(MediaFormat.KEY_GRID_ROWS, gridRows)
                        outFormat.setInteger(MediaFormat.KEY_GRID_COLUMNS, gridCols)
                        outFormat.setInteger(MediaFormat.KEY_IS_DEFAULT, 1)
                        track = out.addTrack(outFormat)
                        out.start()
                        muxerStarted = true
                        continue
                    }
                    if (index < 0) continue
                    val buffer = checkNotNull(encoder.getOutputBuffer(index))
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && muxerStarted) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        out.writeSampleData(track, buffer, info)
                    }
                    encoder.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
            for (row in 0 until gridRows) {
                for (col in 0 until gridCols) {
                    val left = col * tile
                    val top = row * tile
                    val right = (left + tile).coerceAtMost(width)
                    val bottom = (top + tile).coerceAtMost(height)
                    val src = Rect(left, top, right, bottom)
                    val dst = Rect(0, 0, right - left, bottom - top)
                    val canvas = inputSurface.lockCanvas(null)
                    try {
                        canvas.drawColor(Color.BLACK)
                        canvas.drawBitmap(bitmap, src, dst, null)
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }
                    drain(false)
                }
            }
            encoder.signalEndOfInputStream()
            drain(true)
            inputSurface.release()
            surface = null
            check(muxerStarted) { "HEIC encoder produced no output format" }
            closeTestClip(out, muxerStarted, encoder, encoderStarted)
            muxer = null; codec = null; muxerStarted = false; encoderStarted = false
            val bytes = file.readBytes()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            check(bounds.outWidth == width && bounds.outHeight == height) {
                "HEIC bounds ${bounds.outWidth}x${bounds.outHeight} != ${width}x${height}"
            }
            val sample = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 8 }
            ) ?: throw Unsupported("generated HEIC failed BitmapFactory decode (${bytes.size} bytes)")
            sample.recycle()
            return bytes
        } catch (u: Unsupported) {
            throw u
        } catch (t: Throwable) {
            throw Unsupported("HEIC fixture " + width + "x" + height + " could not be made", t)
        } finally {
            bitmap.recycle()
            runCatching { surface?.release() }
            val m = muxer
            val c = codec
            if (m != null && c != null) {
                closeTestClip(m, muxerStarted, c, encoderStarted)
            } else {
                runCatching { if (muxerStarted) m?.stop() }
                runCatching { m?.release() }
                c?.stopAndRelease(encoderStarted)
            }
            file.delete()
        }
    }

    /** ~1 s synthetic H.264 clip through a surface encoder; unsupported sizes are reported, not faked. */
    private fun videoBytes(width: Int, height: Int, dir: File): ByteArray {
        val file = File(dir, "clip_" + width + ".mp4")
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var surface: android.view.Surface? = null
        var encoderStarted = false
        var muxerStarted = false
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, if (width >= 3840) 20_000_000 else 8_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val encoder = try { MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC) } catch (t: Throwable) {
                throw Unsupported("no AVC encoder", t)
            }
            codec = encoder
            try { encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) } catch (t: Throwable) {
                throw Unsupported("encoder rejected " + width + "x" + height, t)
            }
            val inputSurface = encoder.createInputSurface()
            surface = inputSurface
            encoder.start()
            encoderStarted = true
            val out = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = out
            var track = -1
            val info = MediaCodec.BufferInfo()
            fun drain(untilEnd: Boolean) {
                val deadline = System.nanoTime() + 60_000_000_000L
                while (true) {
                    check(System.nanoTime() < deadline) { "video encoder drain timed out" }
                    val index = encoder.dequeueOutputBuffer(info, 10_000)
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER) { if (untilEnd) continue else return }
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = out.addTrack(encoder.outputFormat); out.start(); muxerStarted = true; continue
                    }
                    if (index < 0) continue
                    val buffer = checkNotNull(encoder.getOutputBuffer(index))
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && muxerStarted) {
                        buffer.position(info.offset); buffer.limit(info.offset + info.size)
                        out.writeSampleData(track, buffer, info)
                    }
                    encoder.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
            val random = Random(1229)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            for (frame in 0 until 30) {
                val canvas = inputSurface.lockHardwareCanvas()
                try {
                    canvas.drawColor(Color.HSVToColor(floatArrayOf(frame * 12f, 0.5f, 0.8f)))
                    repeat(30) {
                        paint.color = Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
                        canvas.drawCircle(random.nextFloat() * width, random.nextFloat() * height,
                            height * (0.03f + random.nextFloat() * 0.15f), paint)
                    }
                } finally { inputSurface.unlockCanvasAndPost(canvas) }
                drain(false)
            }
            encoder.signalEndOfInputStream()
            drain(true)
            inputSurface.release()
            surface = null
            check(muxerStarted) { "encoder produced no output format" }
            closeTestClip(out, muxerStarted, encoder, encoderStarted)
            muxer = null; codec = null; muxerStarted = false; encoderStarted = false
            return file.readBytes()
        } catch (u: Unsupported) {
            throw u
        } catch (t: Throwable) {
            throw Unsupported("video fixture " + width + "x" + height + " could not be made", t)
        } finally {
            runCatching { surface?.release() }
            val m = muxer
            val c = codec
            if (m != null && c != null) {
                closeTestClip(m, muxerStarted, c, encoderStarted)
            } else {
                runCatching { if (muxerStarted) m?.stop() }
                runCatching { m?.release() }
                c?.stopAndRelease(encoderStarted)
            }
            file.delete()
        }
    }

    private fun insert(fixture: Fixture, bytes: ByteArray): Uri {
        val collection = if (fixture.video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "ATLAS_M_FICTION_" + System.nanoTime() + "." + fixture.ext)
            put(MediaStore.MediaColumns.MIME_TYPE, fixture.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH,
                (if (fixture.video) "Movies/" else "Pictures/") + "ATLAS_M_DISPOSABLE/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("Cannot insert synthetic fixture")
        try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Cannot write fictional fixture")
            resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null)
            return uri
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    private companion object {
        const val TAG = "ATLAS_M_BENCH"
        const val WARM = 30
        const val MAX_ATTEMPTS = 60
        const val DERIVATIVE_QUALITY = 90
    }
}
