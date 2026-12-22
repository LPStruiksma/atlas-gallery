package nl.atlas.gallery

import nl.atlas.gallery.featurevisual.nls.ScenePhaseTimings
import kotlin.math.ceil

// Choreographer timestamps have whole-nanosecond precision. At 120 Hz a single
// refresh can take either 8,333,333 or 8,333,334 ns. Count both as one refresh.
// #2158: a real panel's vsync timestamps also jitter by tens of microseconds, so
// an interval counts as a missed refresh only past 1.2 budgets (a missed vsync is
// at least 2 budgets).
internal fun gridFrameOverBudget(frameMs: Double, budgetMs: Double): Boolean =
    frameMs > maxOf(ceil(budgetMs * 1_000_000.0) / 1_000_000.0, budgetMs * GRID_FRAME_JITTER)

private const val GRID_FRAME_JITTER = 1.2

/**
 * Numeric-only performance samples. No IDs, paths, URIs, names, file access or
 * network reporting. Samples may be kept per app version through [PerformanceStore]
 * (plain numbers only, so comparisons across versions survive an app restart). A
 * fixed allowlist also prevents arbitrary caller-provided metric labels from
 * storing private data.
 */
class PerformanceAggregates(
    private val capacity: Int = 256,
    private val store: PerformanceStore? = null,
    private val saveExecutor: java.util.concurrent.Executor? = null,
    private val onDurabilityFailure: ((Exception) -> Unit)? = null
) {
    init { require(capacity in 1..4096) }

    /** Numeric-only persistence for one app version. Values are doubles; no labels. */
    interface PerformanceStore {
        fun load(): Map<String, List<Double>>
        fun save(metric: String, values: List<Double>)
        fun saveBatch(values: Map<String, List<Double>>) {
            values.forEach { (metric, samples) -> save(metric, samples) }
        }
        /** A successful synchronous commit, not a queued in-memory apply. */
        fun saveDurably(values: Map<String, List<Double>>): Boolean {
            saveBatch(values)
            return true
        }
    }

    data class Summary(
        val count: Int, val p50: Double?, val p90: Double?, val p95: Double?,
        val max: Double? = null
    )
    private val keys = setOf("cold_start_ms", "warm_resume_ms", "viewer_ms", "grid_frame_ms",
        "grid_frame_over_budget", "grid_frame_budget_ms",
        // PERF-FLING-2 (#2158): per scroll, blocking GC and named frame-path totals.
        "grid_scroll_gc_ms", "grid_scroll_tile_ms", "grid_scroll_header_ms",
        "face_photos_min", "visual_photos_min", "heap_fraction") +
        (1..22).map { "action_a${it}_ms" } + SWAP_KEYS + ScenePhaseTimings.KEYS
    private class Ring(capacity: Int) {
        private val values = DoubleArray(capacity)
        private var next = 0
        var size = 0
            private set
        var pending = 0
        fun add(value: Double) {
            values[next] = value
            next = (next + 1) % values.size
            if (size < values.size) size++
        }
        fun toList(): List<Double> =
            List(size) { values[(next - size + it + values.size) % values.size] }
        fun positiveFraction(): Double {
            var positive = 0
            for (i in 0 until size) if (values[i] > 0.0) positive++
            return positive.toDouble() / size
        }
    }

    private val samples = HashMap<String, Ring>()
    private val queued = HashSet<String>()
    // Failed durable writes remain retryable after any intervening periodic save.
    private val durabilityRetries = HashSet<String>()
    private val writeLock = Any()
    private var restored = false
    private var flushAfterRestore = false

    @Synchronized internal fun hasRestored(): Boolean = restored

    /** Optional housekeeping must never prevent loading existing history. Called off Main. */
    internal fun restoreFromStore(prune: () -> Unit, onPruneFailure: (Exception) -> Unit) {
        val target = store ?: return
        try {
            prune()
        } catch (failure: Exception) {
            onPruneFailure(failure)
        }
        restore(target.load())
    }

    /** Merge prior history ahead of new samples; called off Main. */
    fun restore(saved: Map<String, List<Double>>) {
        val flushRequested = synchronized(this) {
            saved.forEach { (metric, values) ->
                if (metric !in keys) return@forEach
                val current = samples[metric]
                val merged = Ring(capacity)
                values.forEach { if (it.isFinite() && it >= 0.0) merged.add(it) }
                current?.toList()?.forEach { merged.add(it) }
                merged.pending = current?.pending ?: 0
                if (merged.size > 0) samples[metric] = merged
            }
            restored = true
            flushAfterRestore.also { flushAfterRestore = false }
        }
        if (flushRequested) flush()
    }

    private fun appendLocked(metric: String, value: Double): Ring {
        val ring = samples.getOrPut(metric) { Ring(capacity) }
        ring.add(value)
        ring.pending++
        return ring
    }

    fun record(metric: String, value: Double): Boolean {
        if (metric !in keys || !value.isFinite() || value < 0.0) return false
        val schedule = synchronized(this) {
            val ring = appendLocked(metric, value)
            restored && store != null && metric !in FRAME_KEYS &&
                ring.pending >= SAVE_EVERY && queued.add(metric)
        }
        if (schedule) {
            val task = Runnable { persist(metric) }
            val executor = saveExecutor
            if (executor == null) task.run() else executor.execute(task)
        }
        return true
    }

    /** Hot path: fixed keys, primitive samples, no snapshots or store calls. */
    @Synchronized fun recordGridFrame(frameMs: Double, budgetMs: Double, person: Boolean = false): Boolean {
        if (!frameMs.isFinite() || frameMs <= 0.0 ||
            !budgetMs.isFinite() || budgetMs <= 0.0) return false
        appendLocked("grid_frame_ms", frameMs)
        appendLocked("grid_frame_over_budget", if (gridFrameOverBudget(frameMs, budgetMs)) 1.0 else 0.0)
        appendLocked("grid_frame_budget_ms", budgetMs)
        appendLocked("action_a2_ms", frameMs)
        if (person) appendLocked("action_a10_ms", frameMs)
        return true
    }

    /** Capture dirty rings under the sample lock, then persist outside it. */
    private fun persist(metric: String?, durable: Boolean = false) {
        val target = store ?: return
        synchronized(writeLock) {
            val batch = synchronized(this) {
                if (metric != null) queued.remove(metric)
                if (!restored) {
                    if (metric == null) flushAfterRestore = true
                    return
                }
                val result = HashMap<String, List<Double>>()
                samples.forEach { (key, ring) ->
                    if ((metric == null || metric == key) &&
                        (ring.pending > 0 || (durable && key in durabilityRetries))) {
                        result[key] = ring.toList()
                        ring.pending = 0
                    }
                }
                result
            }
            if (batch.isEmpty()) return
            if (durable) {
                val saved = try { target.saveDurably(batch) }
                catch (failure: Exception) {
                    // Retain original exception and stack in the worker log.
                    onDurabilityFailure?.invoke(failure)
                    false
                }
                synchronized(this) {
                    if (saved) durabilityRetries.removeAll(batch.keys)
                    else {
                        durabilityRetries.addAll(batch.keys)
                        batch.keys.forEach { key -> samples[key]?.let { it.pending = maxOf(1, it.pending) } }
                    }
                }
            } else {
                try { target.saveBatch(batch) }
                catch (failure: Exception) {
                    synchronized(this) {
                        batch.keys.forEach { key -> samples[key]?.let { it.pending = maxOf(1, it.pending) } }
                    }
                    throw failure
                }
            }
        }
    }

    /** Call on the persistence worker at scroll end or pause. */
    fun flush() = persist(null, durable = true)

    /** Scroll-end saves stay on their existing background worker path. */
    fun flushAtScrollEnd() = persist(null)

    companion object {
        /**
         * SWAP-L1 (#1531): Swap person steps, in flow order: the S1 list ready, tap to the
         * person's references, references to the face found, to the first version, and each
         * later version. Milliseconds only; no person, photo or face reaches a sample.
         */
        val SWAP_KEYS = listOf("swap_people_ms", "swap_refs_ms", "swap_target_ms",
            "swap_first_version_ms", "swap_version_ms")
        private val FRAME_KEYS = setOf("grid_frame_ms", "grid_frame_over_budget", "grid_frame_budget_ms",
            "action_a2_ms", "action_a10_ms")
        /** Non-frame metrics retain periodic saves; frame metrics flush at scroll end/pause. */
        const val SAVE_EVERY = 16
    }

    @Synchronized fun snapshot(metric: String): Summary {
        val sorted = samples[metric]?.toList()?.sorted().orEmpty()
        if (sorted.isEmpty()) return Summary(0, null, null, null)
        fun percentile(fraction: Double) =
            sorted[(ceil(sorted.size * fraction).toInt() - 1).coerceIn(sorted.indices)]
        return Summary(sorted.size, percentile(0.50), percentile(0.90), percentile(0.95), sorted.last())
    }

    /** Proportion of sampled frames exceeding the actual display frame budget. */
    @Synchronized fun positiveFraction(metric: String): Double? {
        if (metric != "grid_frame_over_budget") return null
        val ring = samples[metric] ?: return null
        if (ring.size == 0) return null
        return ring.positiveFraction()
    }

    @Synchronized fun metricNames(): List<String> = samples.keys.sorted()
}

/**
 * Cold-start origin that does not depend on when [PerformanceSession] is first
 * touched. The default origin is the OS-recorded process start
 * (Process.getStartElapsedRealtime, API 24+), read at measurement time, so a
 * lazily initialised collector cannot move it. Clocks are injectable for JVM tests.
 */
class ColdStartClock(
    private val processStartElapsedMs: () -> Long,
    private val nowElapsedMs: () -> Long
) {
    /** Milliseconds since process start, or null when the clocks disagree. */
    fun elapsedMs(): Double? {
        val start = processStartElapsedMs()
        val now = nowElapsedMs()
        if (start <= 0L || now < start) return null
        return (now - start).toDouble()
    }
}

/** One-process capture only; UI reads a snapshot on demand. */
internal object PerformanceSession {
    var aggregate = PerformanceAggregates()
        private set

    private var store: PerformancePrefsStore? = null
    private val persistenceWorker = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(task, "atlas-perf-persist")
    }
    private val persistence = java.util.concurrent.Executor { task ->
        persistenceWorker.execute {
            try { task.run() }
            catch (failure: Exception) { android.util.Log.e("AtlasPerf", "Metric persistence failed", failure) }
        }
    }

    /**
     * Keeps samples for the installed app version across restarts (#PERF-KEEP). Creates the
     * store only; no SharedPreferences read happens here, so it is safe on the main thread.
     */
    fun install(context: android.content.Context) {
        @Suppress("DEPRECATION")
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        }.getOrNull() ?: return
        val installed = PerformancePrefsStore(context, version)
        store = installed
        aggregate = PerformanceAggregates(store = installed, saveExecutor = persistence,
            onDurabilityFailure = { failure -> android.util.Log.e("AtlasPerf", "Durable pause commit failed", failure) })
    }

    /**
     * Reads the saved samples and prunes old versions (keeps the newest ten). Call from a
     * background thread: reading SharedPreferences on the main thread trips the disk-read policy in debug builds.
     */
    fun restoreSaved() {
        val installed = store ?: return
        aggregate.restoreFromStore(
            prune = { installed.pruneOldVersions(keepVersions = 10) },
            onPruneFailure = { failure ->
                android.util.Log.e("AtlasPerf", "Optional version prune failed", failure)
            }
        )
    }

    /** On pause, enqueue a disk commit before Android can finish the lifecycle callback. */
    fun flushOnPause() {
        val current = aggregate
        val completed = java.util.concurrent.CountDownLatch(1)
        persistence.execute {
            try { current.flush() }
            finally { completed.countDown() }
        }
        try { completed.await() }
        catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            android.util.Log.e("AtlasPerf", "Durable pause wait interrupted", failure)
        }
    }

    fun flush() {
        val current = aggregate
        persistence.execute { current.flush() }
    }

    fun scrollEnded() {
        val current = aggregate
        persistence.execute { current.flushAtScrollEnd() }
        persistence.execute { UsageRecorder.log()?.flush() }
    }
    private val viewer = ViewerTimingProbe()
    private var lastForwardedViewer: ViewerTimingProbe.Sample? = null
    private var peakHeapFraction = 0.0
    private var firstGridReported = false
    // Only the first preview after opening a viewer counts as A3; later
    // filmstrip selections are A4. No selected index or URI is retained here.
    private var pendingViewerOpenPreview = false

    /**
     * [usage] false for per-frame callers, which feed [UsageRecorder.scrollFrame]
     * themselves so one scroll counts once (USAGE-0, #173).
     */
    fun recordActionMs(action: Int, elapsedMs: Double, usage: Boolean = true): Boolean {
        if (action !in 1..11) return false
        val accepted = aggregate.record("action_a${action}_ms", elapsedMs)
        if (accepted && usage) UsageRecorder.measured(action, elapsedMs)
        return accepted
    }

    /** SWAP-L1 (#1531): one Swap person step ([PerformanceAggregates.SWAP_KEYS]). */
    fun recordSwapMs(metric: String, elapsedMs: Double): Boolean =
        metric in PerformanceAggregates.SWAP_KEYS && aggregate.record(metric, elapsedMs)

    /** PERF-SEARCH-1 (#2155): one scene search phase ([ScenePhaseTimings.KEYS]). */
    fun recordSceneMs(metric: String, elapsedMs: Double): Boolean =
        metric in ScenePhaseTimings.KEYS && aggregate.record(metric, elapsedMs)

    fun recordActionElapsedNs(action: Int, beganNs: Long): Boolean {
        if (action !in 1..11 || beganNs <= 0L) return false
        val elapsed = android.os.SystemClock.elapsedRealtimeNanos() - beganNs
        if (elapsed <= 0L) return false
        return recordActionMs(action, elapsed / 1_000_000.0)
    }

    /**
     * PERF-FLING-2 (#2158): one finished grid scroll's blocking GC time and the
     * time its tiles and date headers took to compose. Milliseconds only.
     */
    fun recordGridScrollCost(cost: nl.atlas.gallery.featureperf.GridScrollCost) {
        cost.blockingGcMs?.let { aggregate.record("grid_scroll_gc_ms", it.toDouble()) }
        if (cost.path.tiles > 0) aggregate.record("grid_scroll_tile_ms", cost.path.tileMs)
        if (cost.path.headers > 0) aggregate.record("grid_scroll_header_ms", cost.path.headerMs)
    }

    /** Only while a grid is actively scrolling; consecutive Compose/Choreographer frames. */
    fun recordGridFrame(frameMs: Double, budgetMs: Double, usageA2: Boolean = true, person: Boolean = false) {
        if (aggregate.recordGridFrame(frameMs, budgetMs, person) && usageA2) {
            UsageRecorder.scrollFrame(2, frameMs, gridFrameOverBudget(frameMs, budgetMs))
        }
    }

    @Synchronized fun viewerOpened() {
        updateViewer()
        pendingViewerOpenPreview = true
    }

    // The face and visual stages share a worker. Count even a stage that found no work.
    private val visualStages = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var scanThread: java.lang.ref.WeakReference<Thread>? = null

    /** runPeopleScanBatch calls the synchronous visual stage on the face completion thread.
     * Only the presence of the stage is sampled. Never retain or export a thread stack. */
    fun visualWork(): String {
        val active = scanThread?.get()?.stackTrace?.any {
            it.className == nl.atlas.gallery.featurevisual.VisualScanStage::class.java.name
        } == true
        return "visual " + (if (active) "batch active" else "no batch observed") +
            " (stages completed ${visualStages.get()})"
    }

    /** Records only successful, positive work as aggregate throughput. */
    fun recordThroughput(metric: String, completed: Int, elapsedMs: Long): Boolean {
        if (metric != "face_photos_min" && metric != "visual_photos_min") return false
        if (metric == "face_photos_min") scanThread = java.lang.ref.WeakReference(Thread.currentThread())
        else {
            scanThread = null
            visualStages.incrementAndGet()
        }
        if (completed <= 0 || elapsedMs <= 0) return false
        val accepted = aggregate.record(metric, completed * 60_000.0 / elapsedMs)
        if (accepted) {
            recordActionMs(5, elapsedMs.toDouble())
            UsageRecorder.scanner(completed, elapsedMs)
        }
        return accepted
    }

    fun viewerProbe(): ViewerTimingProbe = viewer

    /** Renderer-completed cached Photos frame, once per process (A1). */
    @Synchronized fun firstGridFrame(elapsedMs: Double): Boolean {
        if (firstGridReported || elapsedMs <= 0.0) return false
        if (!aggregate.record("cold_start_ms", elapsedMs)) return false
        recordActionMs(1, elapsedMs)
        firstGridReported = true
        return true
    }

    /** Separate sample: a same-Activity stopped -> started Photos return. */
    fun warmGridFrame(elapsedMs: Double): Boolean =
        elapsedMs > 0.0 && aggregate.record("warm_resume_ms", elapsedMs)

    @Synchronized fun updateViewer() {
        val samples = viewer.snapshot()
        val last = lastForwardedViewer
        val start = if (last == null) 0 else {
            val index = samples.indexOfLast { it === last }
            if (index < 0) 0 else index + 1
        }
        samples.drop(start).forEach {
            if (aggregate.record("viewer_ms", it.firstPreviewMs)) {
                recordActionMs(if (pendingViewerOpenPreview) 3 else 4, it.firstPreviewMs)
                pendingViewerOpenPreview = false
            }
        }
        lastForwardedViewer = samples.lastOrNull()
    }

    @Synchronized fun sampleHeap(recordAction: Boolean = true): Long {
        val startNs = android.os.SystemClock.elapsedRealtimeNanos()
        val runtime = Runtime.getRuntime()
        val maximum = runtime.maxMemory()
        val allocated = runtime.totalMemory() - runtime.freeMemory()
        if (maximum > 0) {
            peakHeapFraction = maxOf(peakHeapFraction, allocated.toDouble() / maximum)
            aggregate.record("heap_fraction", peakHeapFraction)
            // A8 is the non-identifying cost of sampling memory; the heap
            // fraction itself remains a separate dimensionless metric.
            if (recordAction) recordActionElapsedNs(8, startNs)
        }
        return allocated
    }
}

internal data class HeapSample(
    val allocated: Long, val inventory: Int, val thumbnailBytes: Long?,
    val cachedPeople: Int?, val visualStoreBytes: Long?
) {
    fun higher(other: HeapSample) = if (other.allocated > allocated) other else this

    fun describe() = "$allocated bytes, inventory $inventory rows, thumbnail memory " +
        (thumbnailBytes?.let { "$it bytes" } ?: "no samples (cache unavailable)") +
        ", People cache " + (cachedPeople?.let { "$it people" } ?: "no samples (home not cached)") +
        ", visual store " + (visualStoreBytes?.let { "$it bytes on disk" } ?: "no samples (store absent)")
}
