package nl.atlas.gallery

import android.content.ContentResolver
import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * ORG-P1 (#1566): hosted-emulator probe of MediaStore row identity and byte views
 * across external (shell-owned) rename, move, overwrite, trash/restore, delete+recreate,
 * and plain content-URI read of a GPS-tagged JPEG without ACCESS_MEDIA_LOCATION.
 *
 * Synthetic only. Asserts nothing about which OS answer is right; records raw
 * observations (or exact refusals) to stdout, Logcat (`ORG_P1_PROBE`), and
 * `/data/local/tmp/atlas-ui-evidence/org-p1-probe.json`.
 */
@RunWith(AndroidJUnit4::class)
class OrgMediaStoreIdentityProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val tag = "orgp1_${UUID.randomUUID().toString().take(8)}"

    private val folderARelImage = "Pictures/OrgP1ProbeA"
    private val folderBRelImage = "Pictures/OrgP1ProbeB"
    private val folderARelVideo = "Movies/OrgP1ProbeA"
    private val folderBRelVideo = "Movies/OrgP1ProbeB"

    private val plainName0 = "${tag}_plain.jpg"
    private val plainName1 = "${tag}_plain_renamed.jpg"
    private val gpsName = "${tag}_gps.jpg"
    private val videoName0 = "${tag}_clip.mp4"
    private val videoName1 = "${tag}_clip_renamed.mp4"

    @After
    fun cleanUp() {
        runCatching {
            shell(
                "content delete --uri content://media/external/images/media " +
                    "--where \"_display_name LIKE '${tag}_%'\""
            )
            shell(
                "content delete --uri content://media/external/video/media " +
                    "--where \"_display_name LIKE '${tag}_%'\""
            )
            shell(
                "rm -f /sdcard/$folderARelImage/${tag}_* /sdcard/$folderBRelImage/${tag}_* " +
                    "/sdcard/$folderARelVideo/${tag}_* /sdcard/$folderBRelVideo/${tag}_*"
            )
            shell(
                "rmdir /sdcard/$folderARelImage /sdcard/$folderBRelImage " +
                    "/sdcard/$folderARelVideo /sdcard/$folderBRelVideo 2>/dev/null || true"
            )
        }
    }

    @Test
    fun probeMediaStoreIdentityAndBytes() {
        val report = JSONObject().apply {
            put("probe", "ORG-P1")
            put("sdkInt", Build.VERSION.SDK_INT)
            put("fingerprint", Build.FINGERPRINT)
            put("tag", tag)
            put(
                "accessMediaLocationGranted",
                target.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            )
            put("initialVersionPrimary", currentVersion(MediaStore.VOLUME_EXTERNAL_PRIMARY))
            put("initialVersionExternal", currentVersion(MediaStore.VOLUME_EXTERNAL))
        }

        val plainJpegA = syntheticJpeg(width = 64, height = 48, color = Color.rgb(30, 80, 150), withGps = false)
        val plainJpegB = syntheticJpeg(width = 80, height = 60, color = Color.rgb(160, 50, 40), withGps = false)
        val plainJpegC = syntheticJpeg(width = 48, height = 48, color = Color.rgb(40, 140, 70), withGps = false)
        val gpsJpeg = syntheticJpeg(width = 64, height = 48, color = Color.rgb(40, 90, 160), withGps = true)
        val mp4A = syntheticMp4(frames = 6, colorY = 80)
        val mp4B = syntheticMp4(frames = 10, colorY = 140)
        val mp4C = syntheticMp4(frames = 4, colorY = 200)

        // Step 6: GPS photo byte comparison (Atlas plain URI vs real file bytes)
        report.put("step6_gpsBytes", probeGpsBytes(gpsJpeg))

        // Steps 1-5 on JPEG
        report.put(
            "imageProbe",
            runMediaLifecycleProbe(
                kind = "image",
                collectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                contentUriString = "content://media/external/images/media",
                mimeType = "image/jpeg",
                folderARel = folderARelImage,
                folderBRel = folderBRelImage,
                name0 = plainName0,
                name1 = plainName1,
                bytesA = plainJpegA,
                bytesB = plainJpegB,
                bytesC = plainJpegC
            )
        )

        // Steps 1-5 on MP4
        report.put(
            "videoProbe",
            runMediaLifecycleProbe(
                kind = "video",
                collectionUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                contentUriString = "content://media/external/video/media",
                mimeType = "video/mp4",
                folderARel = folderARelVideo,
                folderBRel = folderBRelVideo,
                name0 = videoName0,
                name1 = videoName1,
                bytesA = mp4A,
                bytesB = mp4B,
                bytesC = mp4C
            )
        )

        val jsonText = report.toString(2)
        emitReport(jsonText)
    }

    private fun probeGpsBytes(gpsJpeg: ByteArray): JSONObject {
        val obj = JSONObject()
        val uri = runCatching {
            publishAsShell(
                collectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                contentUriString = "content://media/external/images/media",
                displayName = gpsName,
                mimeType = "image/jpeg",
                relativePath = folderARelImage,
                bytes = gpsJpeg
            )
        }.onFailure {
            obj.put("publishError", it.stackTraceToString())
        }.getOrNull() ?: return obj

        obj.put("uri", uri.toString())
        obj.put("row", queryRowById(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentUris.parseId(uri)))
        obj.put("realByteLength", gpsJpeg.size)
        obj.put("realSha256", sha256Hex(gpsJpeg))

        val shellFilePath = "/sdcard/$folderARelImage/$gpsName"
        obj.put("shellSha256Output", shell("sha256sum '$shellFilePath'"))

        val atlasRead = runCatching {
            target.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("openInputStream returned null")
        }
        atlasRead.onSuccess { atlasBytes ->
            obj.put("atlasByteLength", atlasBytes.size)
            obj.put("atlasSha256", sha256Hex(atlasBytes))
            val sameLength = atlasBytes.size == gpsJpeg.size
            val equalBytes = sameLength && atlasBytes.contentEquals(gpsJpeg)
            obj.put("sameLength", sameLength)
            obj.put("equalBytes", equalBytes)
            obj.put(
                "classification",
                when {
                    equalBytes -> "equal"
                    sameLength -> "same_length_with_blanked_ranges"
                    else -> "different_length"
                }
            )
            if (sameLength && !equalBytes) {
                var diffCount = 0
                var rangeCount = 0
                var inDiff = false
                var firstDiff = -1
                var lastDiff = -1
                for (i in gpsJpeg.indices) {
                    if (atlasBytes[i] != gpsJpeg[i]) {
                        diffCount++
                        if (firstDiff < 0) firstDiff = i
                        lastDiff = i
                        if (!inDiff) {
                            rangeCount++
                            inDiff = true
                        }
                    } else {
                        inDiff = false
                    }
                }
                obj.put("diffByteCount", diffCount)
                obj.put("diffRangeCount", rangeCount)
                obj.put("firstDiffOffset", firstDiff)
                obj.put("lastDiffOffset", lastDiff)
            }
        }.onFailure {
            obj.put("atlasReadError", "${it.javaClass.name}: ${it.message}")
        }

        val requireOriginalResult = runCatching {
            val origUri = MediaStore.setRequireOriginal(uri)
            target.contentResolver.openInputStream(origUri)?.use { it.readBytes().size }
                ?: error("openInputStream(setRequireOriginal) returned null")
        }
        requireOriginalResult.onSuccess { size ->
            obj.put("setRequireOriginalBytes", size)
        }.onFailure {
            obj.put("setRequireOriginalRefusal", "${it.javaClass.name}: ${it.message}")
        }
        return obj
    }

    private fun runMediaLifecycleProbe(
        kind: String,
        collectionUri: Uri,
        contentUriString: String,
        mimeType: String,
        folderARel: String,
        folderBRel: String,
        name0: String,
        name1: String,
        bytesA: ByteArray,
        bytesB: ByteArray,
        bytesC: ByteArray
    ): JSONObject {
        val out = JSONObject().put("kind", kind)

        val baselineUri = runCatching {
            publishAsShell(collectionUri, contentUriString, name0, mimeType, folderARel, bytesA)
        }.onFailure {
            out.put("baselineError", it.stackTraceToString())
        }.getOrNull() ?: return out

        val id0 = ContentUris.parseId(baselineUri)
        out.put("baseline", snapshotForName(collectionUri, name0, id0))

        val pathA0 = "/sdcard/$folderARel/$name0"
        val pathA1 = "/sdcard/$folderARel/$name1"
        val pathB1 = "/sdcard/$folderBRel/$name1"

        // Step 1: rename in place by shell mv
        val step1 = JSONObject()
        val mv1Out = shell("mv '$pathA0' '$pathA1'")
        step1.put("shellOutput", mv1Out)
        step1.put("immediateByOldId", queryRowById(collectionUri, id0))
        step1.put("immediateByNewName", queryRowsByName(collectionUri, name1))
        step1.put("scanResult", scanPaths(pathA0, pathA1))
        step1.put("afterScanByOldId", queryRowById(collectionUri, id0))
        step1.put("afterScanByNewName", queryRowsByName(collectionUri, name1))
        step1.put("versionAfter", snapshotVersions())
        out.put("step1_renameInPlace", step1)

        val currentIdAfterStep1 = findIdByName(collectionUri, name1) ?: id0

        // Step 2: move to another folder on the same volume by path
        val step2 = JSONObject()
        shell("mkdir -p '/sdcard/$folderBRel'")
        val mv2Out = shell("mv '$pathA1' '$pathB1'")
        step2.put("shellOutput", mv2Out)
        step2.put("immediateByPrevId", queryRowById(collectionUri, currentIdAfterStep1))
        step2.put("immediateByName", queryRowsByName(collectionUri, name1))
        step2.put("scanResult", scanPaths(pathA1, pathB1))
        step2.put("afterScanByPrevId", queryRowById(collectionUri, currentIdAfterStep1))
        step2.put("afterScanByName", queryRowsByName(collectionUri, name1))
        step2.put("versionAfter", snapshotVersions())
        out.put("step2_moveFolder", step2)

        val currentIdAfterStep2 = findIdByName(collectionUri, name1) ?: currentIdAfterStep1

        // Step 3: overwrite file's bytes at the same path
        val step3 = JSONObject()
        val overwriteResult = runCatching {
            writeBytesViaShell(pathB1, bytesB)
        }
        overwriteResult.onFailure { step3.put("overwriteError", "${it.javaClass.name}: ${it.message}") }
        step3.put("expectedNewByteLength", bytesB.size)
        step3.put("immediateByPrevId", queryRowById(collectionUri, currentIdAfterStep2))
        step3.put("scanResult", scanPaths(pathB1))
        step3.put("afterScanByPrevId", queryRowById(collectionUri, currentIdAfterStep2))
        step3.put("afterScanByName", queryRowsByName(collectionUri, name1))
        step3.put("versionAfter", snapshotVersions())
        out.put("step3_overwriteBytes", step3)

        val currentIdAfterStep3 = findIdByName(collectionUri, name1) ?: currentIdAfterStep2

        // Step 4: trash equivalent from shell, query default vs MATCH_INCLUDE, then restore
        val step4 = JSONObject()
        val itemUriStr = "$contentUriString/$currentIdAfterStep3"
        val trashCmdOut = shell("content update --uri '$itemUriStr' --bind is_trashed:i:1 2>&1 || true")
        step4.put("trashCommandOutput", trashCmdOut)
        step4.put("defaultQueryWhileTrashedByName", queryRowsByName(collectionUri, name1))
        step4.put("defaultQueryWhileTrashedById", queryRowById(collectionUri, currentIdAfterStep3))
        step4.put("includeTrashedQueryById", queryRowByIdIncludeTrashed(collectionUri, currentIdAfterStep3))
        step4.put("versionWhileTrashed", snapshotVersions())

        val restoreCmdOut = shell("content update --uri '$itemUriStr' --bind is_trashed:i:0 2>&1 || true")
        step4.put("restoreCommandOutput", restoreCmdOut)
        val restoreWithArgOut = if (queryRowById(collectionUri, currentIdAfterStep3).optBoolean("found").not()) {
            shell("content update --uri '${itemUriStr}?matchTrashed=1' --bind is_trashed:i:0 2>&1 || true")
        } else {
            "not_needed"
        }
        step4.put("restoreWithMatchTrashedArgOutput", restoreWithArgOut)
        step4.put("afterRestoreByPrevId", queryRowById(collectionUri, currentIdAfterStep3))
        step4.put("afterRestoreByName", queryRowsByName(collectionUri, name1))
        step4.put("versionAfterRestore", snapshotVersions())
        out.put("step4_trashAndRestore", step4)

        val currentIdAfterStep4 = findIdByName(collectionUri, name1) ?: currentIdAfterStep3

        // Step 5: delete and recreate the same path with other bytes
        val step5 = JSONObject()
        val rmOut = shell("rm -f '$pathB1'")
        step5.put("rmOutput", rmOut)
        step5.put("scanAfterRm", scanPaths(pathB1))
        step5.put("afterRmByPrevId", queryRowById(collectionUri, currentIdAfterStep4))
        step5.put("afterRmByName", queryRowsByName(collectionUri, name1))

        val recreateWrite = runCatching {
            writeBytesViaShell(pathB1, bytesC)
        }
        recreateWrite.onFailure { step5.put("recreateWriteError", "${it.javaClass.name}: ${it.message}") }
        step5.put("scanAfterRecreate", scanPaths(pathB1))
        step5.put("afterRecreateByPrevId", queryRowById(collectionUri, currentIdAfterStep4))
        step5.put("afterRecreateByName", queryRowsByName(collectionUri, name1))
        step5.put("expectedRecreatedByteLength", bytesC.size)
        step5.put("versionAfterRecreate", snapshotVersions())
        out.put("step5_deleteAndRecreate", step5)

        return out
    }

    private fun publishAsShell(
        collectionUri: Uri,
        contentUriString: String,
        displayName: String,
        mimeType: String,
        relativePath: String,
        bytes: ByteArray
    ): Uri {
        val insertOut = shell(
            "content insert --uri $contentUriString " +
                "--bind _display_name:s:$displayName --bind mime_type:s:$mimeType " +
                "--bind relative_path:s:$relativePath --bind is_pending:i:0"
        )
        val id = findIdByName(collectionUri, displayName)
            ?: error("shell insert did not create $displayName; output=$insertOut")
        val uri = ContentUris.withAppendedId(collectionUri, id)
        val fds = instrumentation.uiAutomation.executeShellCommandRw("content write --uri $uri")
        val writeResult = runCatching {
            ParcelFileDescriptor.AutoCloseOutputStream(fds[1]).use { it.write(bytes) }
        }
        val readOut = runCatching {
            ParcelFileDescriptor.AutoCloseInputStream(fds[0]).bufferedReader().use { it.readText() }
        }
        writeResult.exceptionOrNull()?.let { err ->
            readOut.exceptionOrNull()?.let { err.addSuppressed(it) }
            throw err
        }
        readOut.getOrThrow()
        return uri
    }

    private fun writeBytesViaShell(targetPath: String, bytes: ByteArray) {
        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val out = shell("printf '%s' '$b64' | base64 -d > '$targetPath'")
        if (out.isNotBlank()) {
            Log.i("ORG_P1_PROBE", "writeBytesViaShell($targetPath): $out")
        }
    }

    private fun scanPaths(vararg paths: String): JSONObject {
        val latch = CountDownLatch(paths.size)
        val results = JSONObject()
        MediaScannerConnection.scanFile(target, paths, null) { path, uri ->
            synchronized(results) {
                results.put(path, uri?.toString() ?: "null")
            }
            latch.countDown()
        }
        val completed = latch.await(15, TimeUnit.SECONDS)
        return JSONObject().put("completed", completed).put("uris", results)
    }

    private fun snapshotForName(collectionUri: Uri, displayName: String, id: Long): JSONObject =
        JSONObject()
            .put("byId", queryRowById(collectionUri, id))
            .put("byName", queryRowsByName(collectionUri, displayName))
            .put("versions", snapshotVersions())

    private fun snapshotVersions(): JSONObject = JSONObject()
        .put("primary", currentVersion(MediaStore.VOLUME_EXTERNAL_PRIMARY))
        .put("external", currentVersion(MediaStore.VOLUME_EXTERNAL))

    private fun currentVersion(volumeName: String): String = runCatching {
        MediaStore.getVersion(target, volumeName)
    }.getOrElse { "${it.javaClass.name}: ${it.message}" }

    private fun projection(): Array<String> {
        val cols = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE
        )
        if (Build.VERSION.SDK_INT >= 29) {
            cols += MediaStore.MediaColumns.VOLUME_NAME
            cols += MediaStore.MediaColumns.RELATIVE_PATH
        }
        if (Build.VERSION.SDK_INT >= 30) {
            cols += MediaStore.MediaColumns.GENERATION_MODIFIED
            cols += MediaStore.MediaColumns.IS_TRASHED
        }
        return cols.toTypedArray()
    }

    private fun findIdByName(collectionUri: Uri, displayName: String): Long? =
        target.contentResolver.query(
            collectionUri,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(displayName),
            null
        )?.use { if (it.moveToFirst()) it.getLong(0) else null }

    private fun queryRowById(collectionUri: Uri, id: Long): JSONObject =
        runCatching {
            val rows = target.contentResolver.query(
                collectionUri,
                projection(),
                "${MediaStore.MediaColumns._ID}=?",
                arrayOf(id.toString()),
                null
            )?.use { cursorToArray(it) } ?: JSONArray()
            JSONObject()
                .put("found", rows.length() > 0)
                .put("rows", rows)
        }.getOrElse {
            JSONObject().put("error", "${it.javaClass.name}: ${it.message}")
        }

    private fun queryRowsByName(collectionUri: Uri, displayName: String): JSONObject =
        runCatching {
            val rows = target.contentResolver.query(
                collectionUri,
                projection(),
                "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                arrayOf(displayName),
                null
            )?.use { cursorToArray(it) } ?: JSONArray()
            JSONObject()
                .put("count", rows.length())
                .put("rows", rows)
        }.getOrElse {
            JSONObject().put("error", "${it.javaClass.name}: ${it.message}")
        }

    private fun queryRowByIdIncludeTrashed(collectionUri: Uri, id: Long): JSONObject =
        runCatching {
            if (Build.VERSION.SDK_INT < 30) {
                return JSONObject().put("unsupported", "SDK_INT=${Build.VERSION.SDK_INT} < 30")
            }
            val args = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns._ID}=?")
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(id.toString()))
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            }
            val rows = target.contentResolver.query(collectionUri, projection(), args, null)
                ?.use { cursorToArray(it) } ?: JSONArray()
            JSONObject()
                .put("found", rows.length() > 0)
                .put("rows", rows)
        }.getOrElse {
            JSONObject().put("error", "${it.javaClass.name}: ${it.message}")
        }

    private fun cursorToArray(cursor: android.database.Cursor): JSONArray {
        val arr = JSONArray()
        while (cursor.moveToNext()) {
            val row = JSONObject()
            for (i in 0 until cursor.columnCount) {
                val col = cursor.getColumnName(i)
                val value: Any = when (cursor.getType(i)) {
                    android.database.Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                    android.database.Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                    android.database.Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                    android.database.Cursor.FIELD_TYPE_STRING -> cursor.getString(i)
                    else -> "<blob>"
                }
                row.put(col, value)
            }
            arr.put(row)
        }
        return arr
    }

    private fun syntheticJpeg(width: Int, height: Int, color: Int, withGps: Boolean): ByteArray {
        val file = File(target.cacheDir, "orgp1-${UUID.randomUUID()}.jpg")
        try {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            if (withGps) {
                ExifInterface(file.absolutePath).apply {
                    setAttribute(ExifInterface.TAG_MAKE, "AtlasOrgP1")
                    setAttribute(ExifInterface.TAG_GPS_LATITUDE, "52/1,5/1,2652/100")
                    setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
                    setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "5/1,7/1,1692/100")
                    setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
                    saveAttributes()
                }
            }
            return file.readBytes()
        } finally {
            file.delete()
        }
    }

    private fun syntheticMp4(frames: Int, colorY: Int): ByteArray {
        val side = 64
        val fps = 10
        val file = File(target.cacheDir, "orgp1-${UUID.randomUUID()}.mp4")
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, side, side).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 200_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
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
            error("Synthetic MP4 encoder did not reach EOS")
        }

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            encoderStarted = true
            val yuvSize = side * side * 3 / 2
            val frameBytes = ByteArray(yuvSize).apply {
                for (i in 0 until side * side) this[i] = colorY.toByte()
                for (i in side * side until yuvSize) this[i] = 128.toByte()
            }
            for (frame in 0 until frames) {
                var input = encoder.dequeueInputBuffer(100_000L)
                while (input < 0) {
                    drain(false)
                    input = encoder.dequeueInputBuffer(100_000L)
                }
                val buf = requireNotNull(encoder.getInputBuffer(input))
                buf.clear()
                buf.put(frameBytes)
                encoder.queueInputBuffer(input, 0, yuvSize, frame.toLong() * 1_000_000L / fps, 0)
                drain(false)
            }
            var input = encoder.dequeueInputBuffer(100_000L)
            while (input < 0) {
                drain(false)
                input = encoder.dequeueInputBuffer(100_000L)
            }
            encoder.queueInputBuffer(input, 0, 0, frames.toLong() * 1_000_000L / fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
            return file.readBytes()
        } finally {
            if (encoderStarted) runCatching { encoder.stop() }
            runCatching { encoder.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
            file.delete()
        }
    }

    private fun emitReport(jsonText: String) {
        println("ORG_P1_PROBE_REPORT_START")
        println(jsonText)
        println("ORG_P1_PROBE_REPORT_END")
        val chunks = jsonText.chunked(700)
        chunks.forEachIndexed { index, chunk ->
            Log.i("ORG_P1_PROBE", "report [${index + 1}/${chunks.size}] $chunk")
        }
        runCatching {
            shell("mkdir -p /data/local/tmp/atlas-ui-evidence")
            writeBytesViaShell("/data/local/tmp/atlas-ui-evidence/org-p1-probe.json", jsonText.toByteArray())
        }.onFailure {
            Log.w("ORG_P1_PROBE", "Could not write report file: ${it.javaClass.name}: ${it.message}")
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun shell(command: String): String {
        val fds = instrumentation.uiAutomation.executeShellCommandRw("sh")
        val writeResult = runCatching {
            ParcelFileDescriptor.AutoCloseOutputStream(fds[1]).bufferedWriter().use { w ->
                w.write(command)
                w.newLine()
                w.write("exit")
                w.newLine()
            }
        }
        val readOut = runCatching {
            ParcelFileDescriptor.AutoCloseInputStream(fds[0]).bufferedReader().use { it.readText() }
        }
        writeResult.exceptionOrNull()?.let { err ->
            readOut.exceptionOrNull()?.let { err.addSuppressed(it) }
            throw err
        }
        return readOut.getOrThrow().trim()
    }
}
