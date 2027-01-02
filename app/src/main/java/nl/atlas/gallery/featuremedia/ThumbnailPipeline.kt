package nl.atlas.gallery.featuremedia

import android.app.ActivityManager
import android.content.Context
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * #555 switches and sizes for the grid thumbnail pipeline (Samsung T-series in the
 * private parity research).
 *
 * [enabled] exists so the opt-in fling benchmark can measure the old path and
 * the new path in one emulator run; the app never turns it off.
 */
internal object ThumbnailPipeline {
    @Volatile var enabled: Boolean = true

    /**
     * Whether the app starts [MicroThumbnailWarmer] after each catalogue
     * publication. Off under instrumentation tests, where a background fill
     * would compete with timing-sensitive journeys on a two-core emulator;
     * the fling benchmark runs the warmer itself.
     */
    @Volatile var autoWarm: Boolean = true

    /** Shortest side of a micro thumbnail in pixels (Samsung's small tier, T1/T8). */
    const val MICRO_PIXELS = 128

    /** Micro-thumbnail counters (a few atomic adds per tile; read by the benchmark and the speed test). */
    val stats = MicroThumbnailStats()

    /** Benchmark-only per-tile visibility probe; null in the app. */
    @Volatile var probe: TileImageProbe? = null

    /** True while a grid is being scrolled; the background warmer yields then. */
    @Volatile var gridScrolling: Boolean = false

    /**
     * True while a grid flings faster than [FAST_ROWS_PER_SECOND]: tiles then
     * show their micro thumbnail only and ask for the sharp tile once the
     * fling slows (Samsung T8: the sharp pass runs when the small queues are
     * empty). Compose state, read by every visible tile.
     */
    val fastScroll = androidx.compose.runtime.mutableStateOf(false)

    /** Fast above this many rows per second; slow again below half of it. */
    const val FAST_ROWS_PER_SECOND = 12f
}

/** True when an instrumentation test runner is loaded in this process. */
internal fun runningUnderInstrumentation(): Boolean = try {
    Class.forName("androidx.test.platform.app.InstrumentationRegistry")
    true
} catch (e: ClassNotFoundException) {
    false
}

/** Hysteresis for [ThumbnailPipeline.fastScroll], so it does not flicker at the edge. */
internal fun nextFastScroll(currentlyFast: Boolean, rowsPerSecond: Float, scrolling: Boolean): Boolean {
    if (!scrolling || !rowsPerSecond.isFinite()) return false
    val speed = kotlin.math.abs(rowsPerSecond)
    return if (currentlyFast) speed >= ThumbnailPipeline.FAST_ROWS_PER_SECOND / 2
        else speed > ThumbnailPipeline.FAST_ROWS_PER_SECOND
}

internal class MicroThumbnailStats {
    val diskHits = AtomicLong()
    val generated = AtomicLong()
    val failures = AtomicLong()
    val cancels = AtomicLong()
    val diskHitNanos = AtomicLong()
    val generateNanos = AtomicLong()

    /** Of [generated] (and the warmer's): written to the store, so not made again (#2323). */
    val kept = AtomicLong()

    /** Tiles whose photo was in memory when they were first composed, and tiles that had to wait. */
    val tilesReady = AtomicLong()
    val tilesWaited = AtomicLong()

    fun reset() {
        diskHits.set(0); generated.set(0); failures.set(0); cancels.set(0)
        diskHitNanos.set(0); generateNanos.set(0)
        kept.set(0); tilesReady.set(0); tilesWaited.set(0)
    }

    /** The counters now, to tell later what one scroll did ([describeSince]). */
    fun snapshot(): LongArray = longArrayOf(tilesReady.get(), tilesWaited.get(), diskHits.get(),
        generated.get(), kept.get(), failures.get(), cancels.get(), generateNanos.get())

    /**
     * What the thumbnails of one scroll cost, for the speed test (#2323), e.g.
     * `small thumbnails: 480 tiles had one ready, 12 waited; 520 read, 31 made (31 kept, 48.0 ms each), 0 failed, 9 no longer needed`.
     */
    fun describeSince(before: LongArray): String {
        val now = snapshot()
        fun d(i: Int) = now[i] - before[i]
        val each = if (d(3) == 0L) "" else ", " + String.format(java.util.Locale.US, "%.1f", d(7) / 1e6 / d(3)) + " ms each"
        return "small thumbnails: ${d(0)} tiles had one ready, ${d(1)} waited; ${d(2)} read, " +
            "${d(3)} made (${d(4)} kept$each), ${d(5)} failed, ${d(6)} no longer needed"
    }

    fun json(): org.json.JSONObject = org.json.JSONObject()
        .put("disk_hits", diskHits.get()).put("generated", generated.get())
        .put("kept", kept.get()).put("tiles_ready", tilesReady.get()).put("tiles_waited", tilesWaited.get())
        .put("failures", failures.get()).put("cancels", cancels.get())
        .put("disk_hit_mean_ms", meanMs(diskHitNanos.get(), diskHits.get()))
        .put("generate_mean_ms", meanMs(generateNanos.get(), generated.get()))

    private fun meanMs(nanos: Long, count: Long): Double =
        if (count == 0L) 0.0 else Math.round(nanos / 1e5 / count) / 10.0
}

/** Last known "tile shows pixels" state per media URI and layer (benchmark only). */
internal class TileImageProbe {
    private val micro = ConcurrentHashMap<String, Boolean>()
    private val fallback = ConcurrentHashMap<String, Boolean>()
    private val sharp = ConcurrentHashMap<String, Boolean>()
    private val sharpOutcome = ConcurrentHashMap<String, SharpOutcome>()
    fun record(uri: String, isMicroLayer: Boolean, hasImage: Boolean) {
        (if (isMicroLayer) micro else sharp)[uri] = hasImage
    }
    /** Records whether an alternate-size cached sharp fallback bitmap is shown for [uri]. */
    fun recordFallback(uri: String, hasImage: Boolean) { fallback[uri] = hasImage }
    fun showsImage(uri: String): Boolean = sharp[uri] == true || fallback[uri] == true || micro[uri] == true

    /**
     * The sharp request's own result: [SharpOutcome.SUCCESS] only after Coil
     * reports Success for the tile's current request. A loading or idle
     * request resets it, so a tile that scrolled away and came back cannot
     * keep an earlier success (stale probe state).
     */
    fun recordSharpOutcome(uri: String, outcome: SharpOutcome) { sharpOutcome[uri] = outcome }

    /** What a tile shows now, most specific first; see [TileLayer]. */
    fun layer(uri: String): TileLayer = when {
        sharpOutcome[uri] == SharpOutcome.SUCCESS -> TileLayer.SHARP
        sharpOutcome[uri] == SharpOutcome.FAILED -> TileLayer.FAILED
        fallback[uri] == true -> TileLayer.FALLBACK
        micro[uri] == true -> TileLayer.MICRO_ONLY
        sharp[uri] == true -> TileLayer.OTHER_PAINTER
        else -> TileLayer.NONE
    }

    fun clear() { micro.clear(); fallback.clear(); sharp.clear(); sharpOutcome.clear() }
}

internal enum class SharpOutcome { PENDING, SUCCESS, FAILED }

/**
 * Benchmark classification of one visible tile.
 * - [SHARP]: Coil reported [SharpOutcome.SUCCESS] for the current sharp request.
 * - [FALLBACK]: an alternate-size cached sharp fallback bitmap is displayed
 *   while the requested sharp size is pending.
 * - [MICRO_ONLY]: only the 128 px micro thumbnail is displayed.
 * - [OTHER_PAINTER]: a painter without a Success for the current request
 *   (Coil's loading painter or a previous result).
 * - [FAILED]: the current sharp request reported [SharpOutcome.FAILED].
 * - [NONE]: no visible image layer is recorded.
 */
internal enum class TileLayer { SHARP, FALLBACK, MICRO_ONLY, OTHER_PAINTER, FAILED, NONE }

/**
 * Whether ATLAS may keep and show its own small copies of photos. Only with
 * full image or video access: under Android 14's "selected photos" scope the
 * user can narrow access at any time without a change callback, and a kept
 * copy would outlive that choice. No access at all, or a selection scope,
 * also means the existing copies are deleted ([MicroThumbnails.applyGrant]).
 */
internal fun microThumbnailsAllowed(images: Boolean, videos: Boolean, selected: Boolean): Boolean {
    val any = images || videos || selected
    val selectionScoped = selected && !(images && videos)
    return any && !selectionScoped
}

private const val MB = 1024L * 1024L

/**
 * Memory budget for decoded thumbnails, by device class (Samsung T1 keeps
 * ~1,000 tiny plus a few hundred medium tiles in memory). Coil's own default
 * is 20% of the app heap class, which on a phone with a 256 MB heap holds
 * only about two screens of 400 px tiles. Grid tiles are GPU-backed hardware
 * bitmaps, so a high-RAM phone can afford RAM/48 (12 GB → 256 MB). Low-RAM
 * devices keep Coil's default. A small app heap caps the cache at half its
 * capacity even on high-RAM devices.
 */
internal fun thumbnailMemoryCacheBytes(totalRamBytes: Long, heapClassMb: Int, lowRam: Boolean): Long {
    val coilDefault = (heapClassMb.coerceAtLeast(16) * MB * 0.20).toLong()
    if (lowRam || totalRamBytes <= 0L) return coilDefault
    // A large physical-RAM device may still have a small app heap.
    // Coil's decoded software bitmaps count against this heap; do not let
    // the cache alone exhaust it during fast multi-row grid changes.
    val byRam = (totalRamBytes / 48).coerceAtMost(256 * MB)
    val byHeap = (heapClassMb.coerceAtLeast(16) * MB) / 2
    return maxOf(coilDefault, minOf(byRam, byHeap))
}

internal fun thumbnailMemoryCacheBytes(context: Context): Long {
    val am = context.getSystemService(ActivityManager::class.java)
        ?: return thumbnailMemoryCacheBytes(0L, 64, true)
    val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    return thumbnailMemoryCacheBytes(info.totalMem, am.memoryClass, am.isLowRamDevice)
}

/**
 * Disk budget for micro thumbnails: 3% of the data partition, between 64 MB
 * and 3 GB. At ~5.4 KB each 3 GB holds 590,000 photos, so the library decides how
 * much is used: 272,000 photos take 1.5 GB. Until #2649 the most was 768 MB, which
 * the newest 150,000 photos filled; a scroll through older ones showed grey tiles.
 * Past those 768 MB the phone's free space counts too ([MicroThumbnailStore.room]).
 */
internal fun microThumbnailDiskBudgetBytes(totalStorageBytes: Long): Long {
    if (totalStorageBytes <= 0L) return 64 * MB
    return (totalStorageBytes / 33).coerceIn(64 * MB, 3_072 * MB)
}

/**
 * Which startup jobs (library refresh, thumbnail-store sizing) ran, and for how long,
 * so a speed-test capture can say what overlapped it (#2323). Aggregates only: counts
 * and durations, never names or paths. Jobs are bracketed by [start] and [finish];
 * [stepped] adds time that was really spent walking, as opposed to waiting for a scroll.
 */
internal class WorkOverlap(private val nanos: () -> Long = System::nanoTime) {
    private class Kind {
        var started = 0; var finished = 0; var open = 0
        var openSince = 0L; var closedNs = 0L
        var stepping = 0; var stepSince = 0L; var stepNs = 0L
    }
    /** One kind at one moment: a job open, jobs begun/finished so far, wall and walking time so far. */
    data class Mark(val open: Boolean, val started: Int, val finished: Int, val wallNs: Long, val stepNs: Long)
    class Snapshot(val atNs: Long, val kinds: Map<String, Mark>)

    private val kinds = LinkedHashMap<String, Kind>()

    fun start(kind: String) {
        synchronized(kinds) {
            val k = kinds.getOrPut(kind) { Kind() }
            if (k.open == 0) k.openSince = nanos()
            k.open++
            k.started++
        }
    }

    fun finish(kind: String) {
        synchronized(kinds) {
            val k = kinds[kind] ?: return
            if (k.open == 0) return
            k.finished++
            k.open--
            if (k.open == 0) k.closedNs += nanos() - k.openSince
        }
    }

    // Count the union of active intervals, clipping unfinished steps at each snapshot.
    inline fun <T> stepped(kind: String, block: () -> T): T {
        beginStep(kind)
        try { return block() } finally { endStep(kind) }
    }

    fun beginStep(kind: String) {
        synchronized(kinds) {
            val k = kinds.getOrPut(kind) { Kind() }
            if (k.stepping++ == 0) k.stepSince = nanos()
        }
    }

    fun endStep(kind: String) {
        synchronized(kinds) {
            val k = kinds.getValue(kind)
            if (--k.stepping == 0) k.stepNs += nanos() - k.stepSince
        }
    }

    fun snapshot(): Snapshot = synchronized(kinds) {
        val now = nanos()
        Snapshot(now, kinds.mapValues { (_, k) ->
            Mark(k.open > 0, k.started, k.finished, k.closedNs + if (k.open > 0) now - k.openSince else 0L,
                k.stepNs + if (k.stepping > 0) now - k.stepSince else 0L)
        })
    }

    fun overlaps(before: Snapshot, after: Snapshot): Boolean = after.kinds.any { (name, end) ->
        val start = before.kinds[name]
        start?.open == true || end.started > (start?.started ?: 0)
    }

    /** True when no job of any kind is open. */
    fun idle(): Boolean = synchronized(kinds) { kinds.values.none { it.open > 0 } }

    /**
     * What ran between [before] and now, e.g. "library refresh: running at start, finished in capture,
     * 1840 ms of 3200 ms; thumbnail store sizing: …". "no startup work overlapped" when nothing did.
     */
    fun describe(before: Snapshot, after: Snapshot = snapshot()): String {
        val windowMs = (after.atNs - before.atNs) / 1_000_000L
        val parts = after.kinds.mapNotNull { (name, now) ->
            val was = before.kinds[name] ?: Mark(false, 0, 0, 0L, 0L)
            val began = now.started - was.started
            val ended = now.finished - was.finished
            val wallMs = (now.wallNs - was.wallNs) / 1_000_000L
            if (!was.open && began == 0 && !now.open) return@mapNotNull null
            val states = listOfNotNull(
                if (was.open) "running at start" else null,
                if (began > 0) "$began began in capture" else null,
                if (ended > 0) "$ended finished in capture" else null,
                if (now.open) "still running at end" else null
            ).joinToString(", ")
            val walked = (now.stepNs - was.stepNs) / 1_000_000L
            val action = if (name == SIZING) "walking" else "refresh read"
            "$name: $states, open $wallMs ms of $windowMs ms, $action $walked ms"
        }
        return if (parts.isEmpty()) "no startup work overlapped" else parts.joinToString("; ")
    }

    companion object {
        const val REFRESH = "library refresh"
        const val SIZING = "thumbnail store sizing"
        val shared = WorkOverlap()
    }
}
