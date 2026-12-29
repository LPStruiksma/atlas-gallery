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

    private val nextNode = java.util.concurrent.atomic.AtomicLong()

    fun path(stage: PathStage, ticket: Long, catalogue: Long, total: Int,
             parent: Long = 0, count: Int = 0, attempt: Long = 0): StartupPath? {
        if (decoded) return null
        val elapsed = clock() - originMs * 1_000_000L
        val id = nextNode.incrementAndGet()
        val plan = when (stage) {
            PathStage.PREFIX, PathStage.COMPLETE, PathStage.REUSED, PathStage.RETAINED -> id
            else -> attempt
        }
        emit("event=path stage=${stage.name.lowercase()} pid=$pid origin_ms=$originMs elapsed_ns=$elapsed " +
            "ticket=$ticket catalogue=$catalogue node=$id parent=$parent count=$count total=$total plan=$plan")
        return StartupPath(this, id, ticket, catalogue, total, plan)
    }

    private var nextTile = 0L
    @Volatile private var decoded = false

    @Synchronized
    fun tile(ticket: Long, catalogue: Long, media: Long = 0): StartupTile? =
        if (decoded) null else StartupTile(this, ++nextTile, ticket, catalogue, media)

    fun observe(tile: StartupTile, stage: TileStage, layer: Int, generation: Int) {
        if (decoded) return
        val elapsed = clock() - originMs * 1_000_000L
        emit("event=tile stage=${stage.name.lowercase()} pid=$pid origin_ms=$originMs elapsed_ns=$elapsed " +
            "ticket=${tile.ticket} catalogue=${tile.catalogue} tile=${tile.id} layer=$layer generation=$generation" +
            if (stage == TileStage.COMPOSE) " media=${tile.media}" else "")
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
    val catalogue: Long,
    val media: Long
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

internal enum class PathStage {
    DAY, SQUARE, PLAIN, CONSTRAINTS, INPUTS, EFFECT, PREFIX, COMPLETE, REUSED,
    DISPATCH, WORKER, FINISHED, RETURNED, PUBLISHED, CANCELLED, RETAINED, USABLE, ROW, CELL, MEDIA
}

// Each branch keeps its own predecessor, even if a newer effect or ticket is now live.
internal class StartupPath(
    private val trace: StartupPhaseTrace,
    val id: Long,
    val ticket: Long,
    val catalogue: Long,
    private val total: Int,
    val plan: Long
) {
    fun step(stage: PathStage, count: Int = 0, parent: Long = id, attempt: Long = plan) =
        trace.path(stage, ticket, catalogue, total, parent, count, attempt)
}

// Do not retain the layout or use structural equality to identify its publisher.
internal class StartupPlanSlot {
    private var layout: java.lang.ref.WeakReference<Any>? = null
    private var publication: StartupPath? = null

    fun publish(value: Any, count: Int, attempt: StartupPath?) {
        layout = java.lang.ref.WeakReference(value)
        publication = attempt?.step(PathStage.PUBLISHED, count)
    }

    fun observe(value: Any, count: Int, surface: StartupPath): StartupPath? {
        val owner = publication?.takeIf { layout?.get() === value }
            ?: surface.step(PathStage.RETAINED, count)
        return owner?.let { surface.step(PathStage.USABLE, count, it.id, it.plan) }
    }
}

// One instance per dispatch. Only the worker touches it until withContext returns.
internal class StartupWork(attempt: StartupPath) {
    private var last = attempt.step(PathStage.DISPATCH)

    fun mark(stage: PathStage): StartupPath? {
        last = last?.step(stage)
        return last
    }
}
