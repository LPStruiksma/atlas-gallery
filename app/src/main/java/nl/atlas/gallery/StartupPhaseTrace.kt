package nl.atlas.gallery

import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.RememberObserver
import java.io.File

/**
 * Off on every phone. #603: also in a build that is not debuggable, because only such a build runs the code
 * that Android compiled ahead; the marker is a file in Atlas's own private folder, which only the CI fixture makes.
 */
internal inline fun perfA1Enabled(emulator: () -> Boolean, marker: () -> Boolean) = emulator() && marker()

internal fun Context.perfA1Enabled(): Boolean = perfA1Enabled(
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

/** #603: [step], timed as [name] while a start is traced; otherwise just [step]. */
internal inline fun <T> startupStage(name: String, rows: (T) -> Int, step: () -> T): T {
    val trace = startupTrace ?: return step()
    return trace.stage(name, rows, step)
}

internal fun startStartupTrace(context: Context) {
    if (!context.perfA1Enabled()) return
    val entry = SystemClock.elapsedRealtimeNanos()
    startupTrace = StartupPhaseTrace(Process.myPid(), Process.getStartElapsedRealtime(),
        SystemClock::elapsedRealtimeNanos, Debug::threadCpuTimeNanos) { Log.i("ATLAS_PERF_A1", it) }
    startupTrace?.mark(StartupPhase.APP, nowNs = entry)
}

internal class StartupPhaseTrace(
    private val pid: Int,
    private val originMs: Long,
    private val clock: () -> Long,
    private val threadCpu: () -> Long = { 0L },
    private val emit: (String) -> Unit
) {
    /**
     * #603: one step over the whole library (read the saved list, sort it, plan its rows). One line per run of
     * a step that finished, never per photo. [cpu_ms] is the time its thread really worked, so a step that
     * waited for a processor shows as such; a step that changes threads halfway has no usable one.
     */
    inline fun <T> stage(name: String, rows: (T) -> Int, step: () -> T): T {
        val began = nowNs()
        val worked = cpuNs()
        val result = step()
        finished(name, rows(result), began, nowNs() - began, cpuNs() - worked)
        return result
    }

    @PublishedApi internal fun nowNs() = clock()
    @PublishedApi internal fun cpuNs() = threadCpu()
    @PublishedApi internal fun finished(name: String, rows: Int, beganNs: Long, tookNs: Long, workedNs: Long) {
        fun ms(ns: Long) = "%.3f".format(java.util.Locale.ROOT, ns / 1e6)
        emit("event=stage stage=$name pid=$pid rows=$rows elapsed_ms=${ms(tookNs)} cpu_ms=${ms(workedNs)} " +
            "began_ms=${ms(beganNs - originMs * 1_000_000L)}")
    }

    private val seen = mutableSetOf<StartupPhase>()
    private val milestones = mutableSetOf<Pair<StartupPhase, Long>>()

    private val nextNode = java.util.concurrent.atomic.AtomicLong()

    fun path(stage: PathStage, ticket: Long, catalogue: Long, total: Int,
             parent: Long = 0, count: Int = 0, attempt: Long = 0, vsyncNs: Long = 0): StartupPath? {
        if (decoded) return null
        val elapsed = clock() - originMs * 1_000_000L
        val id = nextNode.incrementAndGet()
        val plan = when (stage) {
            PathStage.PREFIX, PathStage.COMPLETE, PathStage.REUSED, PathStage.RETAINED -> id
            else -> attempt
        }
        emit("event=path stage=${stage.name.lowercase()} pid=$pid origin_ms=$originMs elapsed_ns=$elapsed " +
            "ticket=$ticket catalogue=$catalogue node=$id parent=$parent count=$count total=$total plan=$plan" +
            if (vsyncNs != 0L) " vsync_ns=$vsyncNs" else "")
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
    DISPATCH, WORKER, FINISHED, RETURNED, PUBLISHED, CANCELLED, RETAINED, USABLE, ROW, CELL, MEDIA,
    // Children of the INPUTS node that the planning effect captured. See StartupEffectProbe.
    DECLARED, SUBCOMPOSED, LAUNCHING, SETTLED, ABANDONED, FORGOTTEN, RELEARN, FRAME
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
    fun step(stage: PathStage, count: Int = 0, parent: Long = id, attempt: Long = plan, vsyncNs: Long = 0) =
        trace.path(stage, ticket, catalogue, total, parent, count, attempt, vsyncNs)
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

// Remembered with the planning effect's own keys, so it keeps the INPUTS node the effect captured
// across recompositions that leave the keys unchanged. Two instances bracket the effect:
//  - [Edge.BEFORE] sits just above the effect: DECLARED when composition executes that line, LAUNCHING
//    when the apply pass reaches it, i.e. immediately before the effect's own onRemembered launches.
//  - [Edge.AFTER] sits at the end of the same subcomposition body: SUBCOMPOSED when composition
//    executes that line, SETTLED when the apply pass reaches it, after every earlier remember
//    observer of that pass (including the effect's launch call) was dispatched.
// A composition that is abandoned never applies: ABANDONED (count 1 before, 2 after) replaces the
// apply record. A probe forgotten after it applied records FORGOTTEN (before only), which marks
// replacement or disposal. Nothing here observes coroutine dispatch or entry: those are the existing
// EFFECT record and the RELEARN record. Frames only show that a Choreographer frame began, never what
// ran in it. Elapsed time between records never proves CPU time, blocking or causality.
internal class StartupEffectProbe(
    private val inputs: StartupPath,
    private val edge: Edge,
    private val postFrame: ((Long) -> Unit) -> Unit = {}
) : RememberObserver {
    enum class Edge { BEFORE, AFTER }

    private var state = 0 // 0 composing, 1 applied, 2 abandoned or forgotten
    @Volatile private var entered = false
    private var frames = 0

    init {
        inputs.step(if (edge == Edge.BEFORE) PathStage.DECLARED else PathStage.SUBCOMPOSED)
        if (edge == Edge.BEFORE) watchFrame()
    }

    // Looking at the next frames is bounded and stops when the effect entered.
    private fun watchFrame() {
        if (entered || frames >= MAX_FRAMES) return
        postFrame { frameTimeNs ->
            if (!entered) {
                inputs.step(PathStage.FRAME, ++frames, vsyncNs = frameTimeNs)
                watchFrame()
            }
        }
    }

    fun entered() { entered = true }

    override fun onRemembered() {
        if (state != 0) return
        state = 1
        inputs.step(if (edge == Edge.BEFORE) PathStage.LAUNCHING else PathStage.SETTLED)
    }

    override fun onAbandoned() {
        if (state != 0) return
        state = 2
        inputs.step(PathStage.ABANDONED, if (edge == Edge.BEFORE) 1 else 2)
    }

    override fun onForgotten() {
        if (state != 1) return
        state = 2
        if (edge == Edge.BEFORE) inputs.step(PathStage.FORGOTTEN)
    }

    companion object { const val MAX_FRAMES = 4 }
}
