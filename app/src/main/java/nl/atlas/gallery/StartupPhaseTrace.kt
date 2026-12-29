package nl.atlas.gallery

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File

internal inline fun perfA1Enabled(debuggable: Boolean, emulator: () -> Boolean, marker: () -> Boolean) =
    debuggable && emulator() && marker()

internal fun Context.perfA1Enabled(): Boolean = perfA1Enabled(
    (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
    { Build.HARDWARE in setOf("ranchu", "goldfish") || Build.FINGERPRINT.contains("emulator") },
    { File(noBackupFilesDir, "atlas-perf-a1-enabled").isFile }
)

internal enum class StartupPhase {
    APP, THUMBNAILS, GRANT, GRANTED, INSTALLED, EXIT, ACTIVITY, CONTENT, REGISTERED,
    COMPOSE, VM, ENQUEUE, IO, READ, CHECK, CHECKED, PUBLISHED, COMMIT, DRAW, COMPLETE, REFRESH,
    SCAN, SCANNED, FRESH, OBSERVED, VISIBLE, PICTURES, WITNESS, APPLIED, DECODED
}

// Installed once before Application.onCreate's super call. Never reset for a warm return.
internal var startupTrace: StartupPhaseTrace? = null
    private set

internal fun startStartupTrace(context: Context) {
    if (!context.perfA1Enabled()) return
    val entry = SystemClock.elapsedRealtimeNanos()
    startupTrace = StartupPhaseTrace(Process.myPid(), Process.getStartElapsedRealtime(),
        SystemClock::elapsedRealtimeNanos) { Log.i("ATLAS_PERF_A1", it) }
    startupTrace?.mark(StartupPhase.APP, nowNs = entry)
}

internal class StartupPhaseTrace(
    private val pid: Int,
    private val originMs: Long,
    private val clock: () -> Long,
    private val emit: (String) -> Unit
) {
    private val seen = mutableSetOf<StartupPhase>()
    private val milestones = mutableSetOf<Pair<StartupPhase, Long>>()

    fun inventory(phase: StartupPhase, publication: GalleryPublishedInventory, vsyncNs: Long = 0) {
        if (publication.observedGrant != null) {
            milestone(phase, publication.epoch, publication.catalogueEpoch, vsyncNs)
        }
    }

    // One first observation per ticket. Keep later eligible frames in case the
    // renderer callback for the first one is lost. No media or grant values.
    @Synchronized
    fun milestone(phase: StartupPhase, ticket: Long, catalogue: Long = -1, vsyncNs: Long = 0) {
        if (StartupPhase.COMPLETE in seen && StartupPhase.REFRESH in seen) return
        val key = if (phase == StartupPhase.DRAW) vsyncNs else ticket
        if (!milestones.add(phase to key)) return
        if (phase == StartupPhase.REFRESH) seen.add(phase)
        emit(record(phase, vsyncNs, clock()) + " ticket=$ticket catalogue=$catalogue")
    }

    // Main and cache IO may overlap. Emit immediately so a failed launch retains its prefix.
    @Synchronized
    fun mark(phase: StartupPhase, vsyncNs: Long = 0, nowNs: Long = clock()) {
        if (!seen.add(phase)) return
        emit(record(phase, vsyncNs, nowNs))
    }

    private fun record(phase: StartupPhase, vsyncNs: Long, nowNs: Long): String {
        // Process start has millisecond resolution. Vsync is an identity only.
        val elapsedNs = nowNs - originMs * 1_000_000L
        return "event=startup phase=${phase.name.lowercase()} pid=$pid origin_ms=$originMs " +
            "elapsed_ns=$elapsedNs vsync_ns=$vsyncNs"
    }
}
