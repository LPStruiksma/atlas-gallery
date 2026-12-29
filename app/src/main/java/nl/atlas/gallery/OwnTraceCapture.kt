package nl.atlas.gallery

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.os.ProfilingResult
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.core.os.BufferFillPolicy
import androidx.core.os.SystemTraceRequestBuilder
import androidx.core.os.requestProfiling
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import nl.atlas.gallery.usageupload.UsageUploadPrivacy
import nl.atlas.gallery.usageupload.UsageUploadStore

internal sealed interface OwnTraceState {
    /** ProfilingManager came with Android 15 (API 35). */
    data object Unsupported : OwnTraceState
    data object Idle : OwnTraceState
    data class Recording(val startedAtMs: Long) : OwnTraceState
    /** Android is writing the file. */
    data object Finishing : OwnTraceState
    /** [note] says why the daily upload will not send it, when it will not. */
    data class Ready(val file: File, val note: String? = null) : OwnTraceState
    data class Failed(val reason: String) : OwnTraceState
}

/**
 * USAGE-2 (#2160): one trace of up to 30 s of Atlas's own process, recorded by Android's
 * ProfilingManager. Lives in the process, not in Settings, so the owner can record a fling or a
 * pinch elsewhere in the app and come back for the result.
 */
internal object OwnTraceCapture {
    const val MAX_MS = 30_000
    private const val BUFFER_KB = 32 * 1024
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "atlas-own-trace") }
    private val mutable = MutableStateFlow<OwnTraceState>(
        if (Build.VERSION.SDK_INT >= 35) OwnTraceState.Idle else OwnTraceState.Unsupported)
    val state: StateFlow<OwnTraceState> = mutable.asStateFlow()
    private var stop: CancellationSignal? = null

    @Synchronized fun start(context: Context) {
        if (Build.VERSION.SDK_INT < 35) return
        if (state.value is OwnTraceState.Recording || state.value == OwnTraceState.Finishing) return
        val app = context.applicationContext
        val signal = CancellationSignal()
        stop = signal
        mutable.value = OwnTraceState.Recording(SystemClock.elapsedRealtime())
        try {
            requestProfiling(app, SystemTraceRequestBuilder()
                .setDurationMs(MAX_MS)
                .setBufferSizeKb(BUFFER_KB)
                .setBufferFillPolicy(BufferFillPolicy.RING_BUFFER)
                .setTag("atlas")
                .setCancellationSignal(signal)
                .build(), worker) { finished(app, it) }
        } catch (e: RuntimeException) {
            fail("${e.javaClass.simpleName}: ${e.message}", e)
        }
    }

    /** Ends the recording early; Android still delivers what it has. */
    @Synchronized fun stop() {
        if (state.value !is OwnTraceState.Recording) return
        mutable.value = OwnTraceState.Finishing
        stop?.cancel()
    }

    private fun fail(reason: String, cause: Throwable? = null) {
        Log.w("ATLAS_PERF", "own trace failed: $reason", cause)
        mutable.value = OwnTraceState.Failed(reason)
    }

    @RequiresApi(35)
    private fun finished(app: Context, result: ProfilingResult) {
        val path = result.resultFilePath
        if (result.errorCode != ProfilingResult.ERROR_NONE || path == null) {
            return fail("Android profiling error ${result.errorCode} (${errorName(result.errorCode)})" +
                (result.errorMessage?.let { ": $it" } ?: ""))
        }
        try {
            mutable.value = OwnTraceState.Finishing
            val raw = File(path)
            val trace = raw.readBytes()
            raw.delete()
            mutable.value = keep(app, trace, LocalDateTime.now())
        } catch (e: IOException) {
            fail("${e.javaClass.simpleName}: ${e.message}", e)
        } catch (e: RuntimeException) {
            fail("${e.javaClass.simpleName}: ${e.message}", e)
        }
    }

    /** Compresses [trace] for sharing and, while the daily upload is on, queues a copy for it. */
    internal fun keep(app: Context, trace: ByteArray, now: LocalDateTime): OwnTraceState.Ready {
        val gzip = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(trace) } }
            .toByteArray()
        val folder = File(app.cacheDir, "usage/traces")
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create ${folder.path}")
        folder.listFiles()?.forEach { it.delete() }
        val stamp = now.format(DateTimeFormatter.ofPattern("HHmmss", Locale.ROOT))
        val file = File(folder, "trace-$stamp.perfetto-trace.gz")
        file.writeBytes(gzip)
        val upload = UsageUploadStore.get(app)
        if (!upload.state.value.on) return OwnTraceState.Ready(file)
        val finding = UsageUploadPrivacy.traceFinding(trace)
        if (finding == null) {
            upload.queueTrace(file.name, gzip)
            return OwnTraceState.Ready(file)
        }
        val note = "Not uploaded: it holds $finding"
        upload.failed("Trace not uploaded: it holds $finding", "${file.name}, ${trace.size} bytes",
            System.currentTimeMillis())
        return OwnTraceState.Ready(file, note)
    }

    @RequiresApi(35)
    private fun errorName(code: Int): String = when (code) {
        ProfilingResult.ERROR_FAILED_RATE_LIMIT_SYSTEM -> "rate limit, whole phone"
        ProfilingResult.ERROR_FAILED_RATE_LIMIT_PROCESS -> "rate limit, this app"
        ProfilingResult.ERROR_FAILED_PROFILING_IN_PROGRESS -> "another recording is running"
        ProfilingResult.ERROR_FAILED_EXECUTING -> "recording failed"
        ProfilingResult.ERROR_FAILED_POST_PROCESSING -> "processing failed"
        ProfilingResult.ERROR_FAILED_NO_DISK_SPACE -> "no disk space"
        ProfilingResult.ERROR_FAILED_INVALID_REQUEST -> "invalid request"
        ProfilingResult.ERROR_UNKNOWN -> "unknown to Android"
        else -> "no result file"
    }

    /** Opens Android's share sheet like Export usage; returns why it could not, or null. */
    fun share(context: Context, file: File): String? = try {
        if (!file.isFile) throw IOException("The trace file is gone. Record it again.")
        val uri = FileProvider.getUriForFile(context, context.packageName + ".diagnostics", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/gzip"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share trace")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        null
    } catch (e: Exception) {
        Log.w("ATLAS_PERF", "own trace share failed", e)
        "${e.javaClass.simpleName}: ${e.message}"
    }
}
