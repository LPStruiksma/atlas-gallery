package nl.atlas.gallery

import android.os.Process
import android.os.SystemClock
import java.util.Base64
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Independent of the completed-frame ledger; no publication is inferred from draw. */
internal class ColdLaunchWitness(
    private val emit: (stage: String, outcome: String, error: Throwable?) -> Unit
) {
    private val readClaimed = AtomicBoolean(false)
    private val drew = AtomicBoolean(false)

    private fun record(stage: String, outcome: String, error: Throwable? = null) {
        try {
            emit(stage, outcome, error)
        } catch (_: Throwable) {
            // Diagnostics may fail (especially during OOM); never change the app path.
        }
    }

    fun claimCacheRead(): CacheReadDiagnostic? =
        if (readClaimed.compareAndSet(false, true)) CacheReadDiagnostic(::record) else null

    fun cachePublication(outcome: String) = record("cache_publication", outcome)
    fun freshPublication() = record("fresh_publication", "published")
    fun repositoryFailure(outcome: String, error: Throwable) = record("repository", outcome, error)
    fun firstDraw(cached: Boolean) {
        if (drew.compareAndSet(false, true)) record("first_draw", if (cached) "cache" else "fresh")
    }
}

internal fun coldWitnessTraceChunks(error: Throwable): List<String> =
    Base64.getEncoder().encodeToString(error.stackTraceToString().toByteArray(Charsets.UTF_8)).chunked(2000)

/** Enabled solely by MainActivity's existing synthetic debug-emulator marker. */
internal object PerfA1ColdWitness {
    @Volatile
    var current: ColdLaunchWitness? = null
        private set
    private val errorIds = AtomicLong()

    fun enable() {
        if (current == null) current = ColdLaunchWitness(::log)
    }

    private fun log(stage: String, outcome: String, error: Throwable?) {
        val pid = Process.myPid()
        val elapsed = SystemClock.elapsedRealtimeNanos() - Process.getStartElapsedRealtime() * 1_000_000L
        val identity = "pid=$pid elapsed_ns=$elapsed stage=$stage outcome=$outcome"
        if (error == null) {
            Log.i("ATLAS_PERF_A1", "event=cold_witness $identity")
            return
        }
        val errorId = errorIds.incrementAndGet()
        Log.i("ATLAS_PERF_A1", "event=cold_witness $identity error_id=$errorId error_type=${error.javaClass.name}")
        // Logcat has a per-message byte limit. Reversible, numbered chunks retain
        // the complete Java trace, including messages, causes and suppressed
        // exceptions. This opt-in runs only with the hosted synthetic fixture;
        // it does not log MediaRecord fields or run in an ordinary app session.
        val chunks = try {
            coldWitnessTraceChunks(error)
        } catch (_: Throwable) {
            // The original outcome/error type was already emitted. Record
            // transport failure if allocation permits, without masking it.
            Log.i("ATLAS_PERF_A1", "event=cold_witness_trace_unavailable $identity error_id=$errorId")
            return
        }
        chunks.forEachIndexed { index, chunk ->
            Log.i("ATLAS_PERF_A1", "event=cold_witness_error $identity error_id=$errorId part=${index + 1} parts=${chunks.size} trace_b64=$chunk")
        }
    }
}
