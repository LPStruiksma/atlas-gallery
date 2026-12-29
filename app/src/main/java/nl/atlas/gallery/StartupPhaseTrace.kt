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

    private var nextTile = 0L
    @Volatile private var decoded = false

    @Synchronized
    fun tile(ticket: Long, catalogue: Long): StartupTile? =
        if (decoded) null else StartupTile(this, ++nextTile, ticket, catalogue)

    fun observe(tile: StartupTile, stage: TileStage, layer: Int, generation: Int) {
        if (decoded) return
        val elapsed = clock() - originMs * 1_000_000L
        emit("event=tile stage=${stage.name.lowercase()} pid=$pid origin_ms=$originMs elapsed_ns=$elapsed " +
            "ticket=${tile.ticket} catalogue=${tile.catalogue} tile=${tile.id} layer=$layer generation=$generation")
    }

    fun inventory(phase: StartupPhase, publication: GalleryPublishedInventory, vsyncNs: Long = 0, photo: PhotoDraw? = null) {
        if (publication.observedGrant != null) {
            milestone(phase, publication.epoch, publication.catalogueEpoch, vsyncNs, photo)
        }
    }

    // One first observation per ticket. Keep later eligible frames in case the
    // renderer callback for the first one is lost. No media or grant values.
    @Synchronized
    fun milestone(phase: StartupPhase, ticket: Long, catalogue: Long = -1, vsyncNs: Long = 0, photo: PhotoDraw? = null) {
        if (StartupPhase.COMPLETE in seen && StartupPhase.REFRESH in seen) return
        val key = if (phase == StartupPhase.DRAW) vsyncNs else ticket
        if (!milestones.add(phase to key)) return
        if (phase == StartupPhase.REFRESH) seen.add(phase)
        val now = clock()
        if (phase == StartupPhase.DECODED) decoded = true
        val detail = if (photo == null) "" else
            " tile=${photo.tile?.id ?: 0} layer=${photo.layer} generation=${photo.generation}"
        emit(record(phase, vsyncNs, now) + " ticket=$ticket catalogue=$catalogue" + detail)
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

internal enum class TileStage { COMPOSE, APPLY, DISPOSE, AVAILABLE, MISS, REQUEST, LOADING, SUCCESS }

internal class MicroSource {
    var tileId = 0L
    var generation = 0
}

internal class PhotoDraw(val scope: Long, val tile: StartupTile?, val layer: Int, val generation: Int)

// One remembered grid request. Loading is a painter state or entry to loadFor,
// never evidence of a decoder starting. A later loading supersedes the earlier one.
internal class StartupTile(
    private val trace: StartupPhaseTrace,
    val id: Long,
    val ticket: Long,
    val catalogue: Long
) {
    companion object {
        const val FALLBACK = 1
        const val MICRO = 2
        const val SHARP = 3
    }

    private val generations = IntArray(4)
    private val available = BooleanArray(4)
    var sharpSuccess = 0
        private set

    init { event(TileStage.COMPOSE) }

    fun event(stage: TileStage, layer: Int = 0, generation: Int = 0) =
        trace.observe(this, stage, layer, generation)

    private var firstComposition = true
    private var requested = false

    fun composed(fallback: Boolean, sharpCached: Boolean, showSharp: Boolean) {
        if (fallback) available(FALLBACK) else if (firstComposition) event(TileStage.MISS, FALLBACK)
        if (sharpCached) available(SHARP) else if (firstComposition) event(TileStage.MISS, SHARP)
        if (showSharp && !requested) event(TileStage.REQUEST, SHARP)
        requested = showSharp
        firstComposition = false
    }

    fun available(layer: Int) {
        if (!available[layer]) {
            available[layer] = true
            event(TileStage.AVAILABLE, layer)
        }
    }

    fun loading(layer: Int): Int {
        val generation = ++generations[layer]
        event(TileStage.LOADING, layer, generation)
        return generation
    }

    fun sharpSucceeded() {
        sharpSuccess = generations[SHARP]
        event(TileStage.SUCCESS, SHARP, sharpSuccess)
    }
}
