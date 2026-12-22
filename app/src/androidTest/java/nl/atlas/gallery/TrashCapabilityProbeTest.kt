package nl.atlas.gallery

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * #1260, phase A: observe the provider as Atlas, not as adopted shell.
 * Only newly inserted URIs on disposable emulators are ever mutated.
 * No permission changes, external fixture ownership claims or consent UI claims.
 */
@RunWith(AndroidJUnit4::class)
class TrashCapabilityProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val created = mutableListOf<Uri>()
    private val confirmedDeleted = mutableSetOf<Uri>()
    private val nonce = UUID.randomUUID().toString()

    @Test fun ownPhotoAndVideoTrashLifecycle() {
        assumeTrue("Synthetic Trash probe is emulator only",
            (Build.HARDWARE.contains("ranchu", true) || Build.HARDWARE.contains("goldfish", true)) &&
                (Build.FINGERPRINT.contains("generic", true) || Build.PRODUCT.contains("sdk", true)))
        record("api=${Build.VERSION.SDK_INT} fingerprint=${Build.FINGERPRINT} " +
            "package=${context.packageName} uid=${Process.myUid()} testPackage=${instrumentation.context.packageName}")
        listOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            .forEach { record("grant $it=${context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED}") }
        if (Build.VERSION.SDK_INT < 30) {
            record("Platform trash request API unavailable below 30; existing app behavior not tested")
            return
        }
        val clip = File(context.cacheDir, "trash-1260-$nonce.mp4")
        try {
            val sentinel = insert(false, "sentinel", null)
            val photo = insert(false, "photo", null)
            encodeVideoBounded(clip)
            val video = insert(true, "video", clip)
            for ((uri, isVideo) in listOf(photo to false, video to true)) {
                record("fixture uri=$uri video=$isVideo")
                observe(uri, isVideo, "active")
                requireFixture(uri)
                attempt("trash $uri") { setTrashed(uri, true) }
                observe(uri, isVideo, "trashed")
                assertSentinel(sentinel)
                // Constructing a request is NOT evidence that its dialog can be
                // approved or cancelled. Leave it unlaunched, record separately.
                attempt("construct restore request $uri") {
                    MediaStore.createTrashRequest(resolver, listOf(uri), false).cancel()
                    "constructed; pending intent discarded; native result UNVERIFIED"
                }
                attempt("direct owner restore $uri") { setTrashed(uri, false) }
                observe(uri, isVideo, "restored")
                assertSentinel(sentinel)
                attempt("re-trash $uri") { setTrashed(uri, true) }
                observe(uri, isVideo, "re-trashed")
                attempt("construct delete request $uri") {
                    MediaStore.createDeleteRequest(resolver, listOf(uri)).cancel()
                    "constructed; pending intent discarded; native result UNVERIFIED"
                }
                // Do not delete unless the provider positively identifies this
                // exact fixture as trashed. Never use a collection mutation.
                if (trashedRows(uri, isVideo) == 1) {
                    attempt("direct owner permanent delete $uri") {
                        requireFixture(uri)
                        resolver.delete(uri, null, null).also { rows ->
                            // A positive exact-URI delete is terminal. A second delete
                            // can be denied because the provider no longer has an owner row.
                            if (rows == 1) confirmedDeleted += uri
                        }
                    }
                    observe(uri, isVideo, "after-delete")
                } else record("delete not attempted: trashed fixture not positively observed")
                assertSentinel(sentinel)
            }
        } finally {
            try {
                // All entries are exact URIs returned by this invocation's inserts.
                val failures = created.mapNotNull { uri ->
                    if (uri in confirmedDeleted) {
                        record("cleanup $uri skipped: earlier exact-URI delete returned one row")
                        return@mapNotNull null
                    }
                    runCatching { record("cleanup $uri rows=${resolver.delete(uri, null, null)}") }
                        .exceptionOrNull()?.also { record("cleanup $uri ${Log.getStackTraceString(it)}") }
                }
                check(failures.isEmpty()) { "Synthetic cleanup failed: ${failures.joinToString { Log.getStackTraceString(it) }}" }
            } finally { clip.delete() }
        }
        record("other-app ownership, native consent/cancel, partial/denied access and expired row behavior UNVERIFIED")
    }

    private fun collection(video: Boolean): Uri = if (video)
        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private fun insert(video: Boolean, label: String, clip: File?): Uri {
        val uri = requireNotNull(resolver.insert(collection(video), ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "TRASH1260-$nonce-$label." + if (video) "mp4" else "png")
            put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/ATLAS-Trash1260/" else "Pictures/ATLAS-Trash1260/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        created += uri
        requireNotNull(resolver.openOutputStream(uri)).use { out ->
            if (video) requireNotNull(clip).inputStream().use { it.copyTo(out) }
            else {
                val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.rgb(38, 57, 201))
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                } finally { bitmap.recycle() }
            }
        }
        assertEquals(1, resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null))
        record("inserted $label $uri")
        return uri
    }

    private fun requireFixture(uri: Uri) {
        check(uri in created) { "Not a fixture URI: $uri" }
    }

    private fun setTrashed(uri: Uri, trashed: Boolean): Int {
        requireFixture(uri)
        return resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0)
        }, null, null)
    }

    private fun queryRows(uri: Uri, video: Boolean, match: Int?): Int {
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME, MediaStore.MediaColumns.IS_TRASHED,
            MediaStore.MediaColumns.DATE_EXPIRES, MediaStore.MediaColumns.MIME_TYPE)
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns._ID} = ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(ContentUris.parseId(uri).toString()))
            if (match != null) putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, match)
        }
        val target = collection(video)
        record("query $target id=${ContentUris.parseId(uri)} matchTrashed=$match projection=${projection.toList()}")
        return requireNotNull(resolver.query(target, projection, args, null)).use { cursor ->
            while (cursor.moveToNext()) {
                record("row " + projection.indices.joinToString(" ") { i ->
                    "${projection[i]}=${if (cursor.isNull(i)) "NULL" else cursor.getString(i)}"
                })
            }
            cursor.count.also { record("count=$it") }
        }
    }

    private fun trashedRows(uri: Uri, video: Boolean): Int? =
        attempt("trashed-only query $uri") { queryRows(uri, video, MediaStore.MATCH_ONLY) }

    private fun observe(uri: Uri, video: Boolean, state: String) {
        record("state=$state uri=$uri")
        attempt("default query $uri") { queryRows(uri, video, null) }
        trashedRows(uri, video)
        attempt("include trash $uri") { queryRows(uri, video, MediaStore.MATCH_INCLUDE) }
        attempt("read $uri") { requireNotNull(resolver.openInputStream(uri)).use { it.read() } }
        attempt("decode preview $uri") {
            if (video) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    retriever.getFrameAtTime(0)?.let { frame ->
                        "${frame.width}x${frame.height}".also { frame.recycle() }
                    } ?: "no frame"
                } finally { retriever.release() }
            } else {
                requireNotNull(resolver.openInputStream(uri)).use { input ->
                    BitmapFactory.decodeStream(input)?.let { frame ->
                        "${frame.width}x${frame.height}".also { frame.recycle() }
                    } ?: "no image"
                }
            }
        }
    }

    private fun assertSentinel(uri: Uri) {
        assertEquals("Active sentinel remains active", 1, queryRows(uri, false, null))
        assertEquals("Active sentinel never enters Trash", 0, queryRows(uri, false, MediaStore.MATCH_ONLY))
        assertTrue("Active sentinel readable", requireNotNull(resolver.openInputStream(uri)).use { it.read() >= 0 })
    }

    private fun <T> attempt(label: String, block: () -> T): T? = try {
        block().also { record("$label result=$it") }
    } catch (e: Exception) {
        record("$label error=${Log.getStackTraceString(e)}")
        null
    }

    private fun record(message: String) {
        Log.i("ATLAS_TRASH1260", message)
        println("ATLAS_TRASH1260 $message")
        instrumentation.sendStatus(2, Bundle().apply { putString("stream", "ATLAS_TRASH1260 $message\n") })
    }

    // #1971: a stalled software encoder must fail this test, not hang the shard.
    // The encode runs on a daemon thread so a wedged native call cannot block exit.
    private fun encodeVideoBounded(file: File) {
        var failure: Throwable? = null
        val worker = Thread({
            try { encodeVideo(file) } catch (t: Throwable) { failure = t }
        }, "trash1260-encode").apply { isDaemon = true }
        worker.start()
        worker.join(ENCODE_TIMEOUT_MS)
        if (worker.isAlive) {
            record("synthetic AVC encode exceeded ${ENCODE_TIMEOUT_MS}ms; failing before trash step")
            worker.interrupt()
            error("Synthetic AVC video encode timed out after ${ENCODE_TIMEOUT_MS}ms (#1971); trash step not reached")
        }
        failure?.let { throw it }
    }

    // Same synthetic H.264 encoding contract as StoriesVideoJourneyTest (#21).
    private fun encodeVideo(file: File) {
        val frames = 30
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
        private const val SIDE = 240
        private const val ENCODE_TIMEOUT_MS = 60_000L
    }
}
