package nl.atlas.gallery.featuremedia

import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Intent
import android.os.BatteryManager
import android.content.Context
import android.content.IntentFilter
import android.os.Process
import android.os.CancellationSignal
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import nl.atlas.gallery.MediaRecord
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext

/**
 * Cancels blocking provider IPC as soon as the parent coroutine is cancelled,
 * not when its blocked worker thread finally completes. The child is suspended
 * without occupying a thread and resumes on [dispatcher], independently of the blocked one.
 */
internal fun CoroutineScope.watchMicroWarmCancellation(
    dispatcher: CoroutineDispatcher = Dispatchers.Default, onCancel: () -> Unit
): Job =
    launch(dispatcher, start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            onCancel()
        }
    }

/**
 * #555: fills the micro-thumbnail store in the background, newest photos
 * first, so scrolling and scrubbing later only read small files (Samsung
 * writes its thumbnail cache when idle, T9).
 *
 * - One background-priority thread; it waits while a grid scrolls, so it
 *   never takes CPU from a fling.
 * - Catalogue publications share verified copies and sizes across passes.
 * - At the disk budget, a missing newer photo takes the place of the
 *   stored copy of the oldest-taken one ([fillMicroStore]); a full store
 *   with nothing new costs no deletes.
 * - Stops as soon as full access ends ([MicroThumbnails.active]).
 * - Not started automatically under instrumentation tests
 *   ([ThumbnailPipeline.autoWarm]); the fling benchmark calls [warm] itself.
 */
internal object MicroThumbnailWarmer {
    /** Photos this process could not make a thumbnail of; only used on [dispatcher]. */
    private val unreadable = HashSet<String>()

    private val dispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            runnable.run()
        }, "atlas-micro-warm")
    }.asCoroutineDispatcher()

    data class Report(val checked: Int, val generated: Int, val failed: Int, val millis: Long) {
        fun json(): org.json.JSONObject = org.json.JSONObject().put("checked", checked)
            .put("generated", generated).put("failed", failed).put("ms", millis)
            .put("ms_per_generated", if (generated == 0) 0.0 else Math.round(millis * 10.0 / generated) / 10.0)
    }

    /**
     * Deferred charging fill. The provider is scanned into a *disk-backed*
     * global order; only one bounded page of MediaRecord is materialized here.
     * The UI's in-memory list path [warm] is deliberately unchanged.
     */
    suspend fun warmPaged(
        resolver: ContentResolver,
        source: MicroWarmMediaSource,
        signal: CancellationSignal,
        gate: () -> Boolean,
        yieldWhile: () -> Boolean = { ThumbnailPipeline.gridScrolling }
    ): Report = withContext(dispatcher) {
        val store = MicroThumbnails.store
        if (store == null || !MicroThumbnails.active || !gate())
            return@withContext Report(0, 0, 0, 0)
        source.openNewest().use { reader ->
            fillMicroStorePaged(
                store, reader, source.totalItems, oldest = { source.openOldest() },
                active = { MicroThumbnails.active }, yieldWhile = yieldWhile,
                gate = gate, sweepOrphans = {
                    source.sweepOrphans(store, gate)
                }
            ) { media, key ->
                var made: android.graphics.Bitmap? = null
                try {
                    made = makeAndStore(resolver, store, MicroThumbnailData(media, key), signal)
                    // A grant can disappear during a long ImageDecoder call.
                    // Do not leave a copy written after revoke/stop.
                    if (!gate()) {
                        store.remove(key)
                        false
                    } else made != null
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    store.remove(key)
                    throw cancelled
                } finally {
                    made?.recycle()
                }
            }
        }
    }

    suspend fun warm(
        resolver: ContentResolver,
        items: List<MediaRecord>,
        yieldWhile: () -> Boolean = { ThumbnailPipeline.gridScrolling },
        limit: Int = Int.MAX_VALUE,
        makeLimit: Int = Int.MAX_VALUE,
        library: List<MediaRecord> = items,
        complete: Boolean = true,
        gate: () -> Boolean = { true }
    ): Report = withContext(dispatcher) {
        val store = MicroThumbnails.store
        if (store == null || !MicroThumbnails.active) return@withContext Report(0, 0, 0, 0)
        fillMicroStore(store, items, { MicroThumbnails.active }, yieldWhile, limit = limit,
            makeLimit = makeLimit, library = library, complete = complete,
            unreadable = unreadable, gate = gate) { media, key ->
            val made = makeAndStore(resolver, store, MicroThumbnailData(media, key))
            made?.recycle()
            made != null
        }
    }
}

/**
 * The warmer's loop without Android: stores a micro thumbnail for every item,
 * newest-taken first, with [make] writing one (true when it did), until the
 * copies of the newest items fill the budget.
 *
 * In a full store a missing item first clears the files that belong to no
 * current photo (deleted photos, old revisions; [MicroThumbnailStore.retainOnly]),
 * at most once a day, and then takes the place of the copy of the oldest-taken
 * item; an item never replaces a newer one. Until #2323 the order was the other
 * way round, so stale files stayed while good copies went. One out for one in
 * leaves alone what browsing kept past the budget
 * ([MicroThumbnailStore.keepsBrowsed]); once that reserve is used, the folder goes
 * back to the budget. Eviction follows capture age, not file times: the files are
 * written newest-first, so the newest photos carry the oldest write times.
 *
 * [limit] counts the items looked at, [makeLimit] the thumbnails made or tried.
 * [library] is every photo Atlas knows: [items] and what the user hides in Atlas,
 * whose copies are not stale. It is not [complete] while Atlas may see only photos
 * or only videos: copies of the other kind then go last, when nothing else gives room.
 * [unreadable] remembers what could not be made, so the next fill looks further.
 */
internal suspend fun fillMicroStore(
    store: MicroThumbnailStore,
    items: List<MediaRecord>,
    active: () -> Boolean,
    yieldWhile: () -> Boolean,
    limit: Int = Int.MAX_VALUE,
    makeLimit: Int = Int.MAX_VALUE,
    library: List<MediaRecord> = items,
    complete: Boolean = true,
    unreadable: MutableSet<String> = HashSet(),
    gate: () -> Boolean = { true },
    make: (MediaRecord, String) -> Boolean
): MicroThumbnailWarmer.Report {
    val started = System.currentTimeMillis()
    val ordered = items.sortedByDescending { it.takenAtMillis }
    store.awaitBudget()
    if (!active() || !gate()) return MicroThumbnailWarmer.Report(0, 0, 0, 0)

    var checked = 0
    var generated = 0
    var failed = 0
    var newest = 0L // bytes of the copies met so far, all newer than what comes next
    var tail = ordered.size // no item at index >= tail has a copy
    var swept = false

    /** Waits while a grid scrolls; false when the fill has to stop. */
    suspend fun goOn(): Boolean {
        coroutineContext.ensureActive()
        while (yieldWhile()) {
            if (!active() || !gate()) return false
            delay(MICRO_WARM_YIELD_MS)
        }
        return active() && gate()
    }

    if (!store.prepareCatalog(items.size, ::goOn)) return MicroThumbnailWarmer.Report(0, 0, 0, 0)

    suspend fun sweep() {
        swept = true
        store.retainOnly(library.asSequence().mapNotNull(::microThumbnailDiskKey).asIterable(), ::goOn)
        if (goOn()) store.sweptNow()
        tail = ordered.size // older items may fit again in the space freed
    }

    /** The copy of the oldest item that has one, if that is older than [index]. */
    suspend fun oldestKept(index: Int): String? {
        while (tail > index + 1) {
            if (tail % MICRO_WARM_PAGE_SIZE == 0 && !goOn()) return null
            val media = ordered[tail - 1]
            if ((store.verifiedSize(media) ?: 0L) > 0L) return microThumbnailDiskKey(media)
            tail--
        }
        return null
    }

    /** Deletes what [oldestKept] found. */
    fun drop(key: String) {
        store.remove(key)
        tail--
    }

    suspend fun backToBudget(index: Int) {
        while (store.full()) drop(oldestKept(index) ?: return)
    }

    // Browsing used its reserve. Stale files first, or the good copies would go for them.
    if (!store.keepsBrowsed()) {
        if (complete) sweep()
        backToBudget(0)
    }
    for ((index, media) in ordered.withIndex()) {
        if (index >= tail || checked >= limit || generated + failed >= makeLimit) break
        if (!goOn()) break
        checked++
        val size = store.verifiedSize(media) ?: continue
        newest += size
        if (size > 0L) continue
        val key = microThumbnailDiskKey(media) ?: continue
        if (key in unreadable) continue
        if (newest >= store.room()) break
        if (complete && store.full() && !swept && store.sweepDue()) sweep()
        if (!store.keepsBrowsed()) backToBudget(index)
        var replaced = if (store.full()) oldestKept(index) else null
        if (replaced == null && store.full() && !swept) {
            sweep()
            replaced = if (store.full()) oldestKept(index) else null
        }
        if (replaced == null && store.full()) break
        if (!active() || !gate()) break
        if (make(media, key)) {
            generated++
            newest += store.verifiedSize(media) ?: 0L
            replaced?.let(::drop)
        } else {
            failed++
            if (unreadable.size < MICRO_WARM_UNREADABLE_MAX && active() && gate()) unreadable += key
        }
    }
    return MicroThumbnailWarmer.Report(checked, generated, failed, System.currentTimeMillis() - started)
}

private const val MICRO_WARM_UNREADABLE_MAX = 10_000

private const val MICRO_WARM_YIELD_MS = 120L

/** Conservative charging check: an unknown battery state is treated as battery power. */
internal fun microWarmCharging(context: Context): Boolean =
    microWarmCharging(context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))

private fun microWarmCharging(battery: Intent?): Boolean =
    when (battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
        BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> true
        else -> false
    }

/** The same answer each time it changes, for work that goes on while Atlas is open. */
internal fun microWarmChargingChanges(context: Context): Flow<Boolean> = callbackFlow {
    val app = context.applicationContext
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, battery: Intent) { trySend(microWarmCharging(battery)) }
    }
    trySend(microWarmCharging(app.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))))
    awaitClose { app.unregisterReceiver(receiver) }
}.distinctUntilChanged()

/**
 * Plan and execute the same path used by the UI, without blocking its dispatcher
 * with hash/file-existence checks for a mostly-cached 150k+ item catalogue.
 * A post-scan grant check and coroutine cancellation protect superseded epochs.
 */
internal suspend fun <T> microWarmForCatalog(
    items: List<T>,
    isMissing: (T) -> Boolean,
    authorized: () -> Boolean,
    warm: suspend (MicroWarmPlan) -> Unit,
    deferRemainder: () -> Unit,
    cancelDeferred: () -> Unit,
    prepare: suspend () -> Boolean = { true }
) {
    val plan = withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (!prepare()) return@withContext null
        var missing = 0
        for (item in items) {
            coroutineContext.ensureActive()
            while (ThumbnailPipeline.gridScrolling) {
                if (!authorized()) return@withContext null
                delay(MICRO_WARM_YIELD_MS)
            }
            if (isMissing(item) && ++missing > MICRO_WARM_LARGE_MISSING) break
        }
        microWarmPlan(missing)
    }
    coroutineContext.ensureActive()
    if (plan == null || !authorized()) return
    // Asked for first: Atlas may be closed long before [warm] is through (#2649).
    if (plan.deferRemainder) deferRemainder()
    warm(plan)
    coroutineContext.ensureActive()
    if (!plan.deferRemainder && authorized()) cancelDeferred()
}

/**
 * What one publication warms at once: the newest [immediateLimit] catalogue entries, of which
 * at most [makeLimit] are made. The rest waits for charging when [deferRemainder].
 */
internal data class MicroWarmPlan(
    val immediateLimit: Int, val deferRemainder: Boolean, val makeLimit: Int = Int.MAX_VALUE
)

/**
 * A small top-up visits the whole catalogue. With much missing, the photos a fling from the
 * top can reach are filled first (#2323). The limit used to be the newest 512 entries looked
 * at, so once those were stored no later start filled anything: in a library larger than the
 * store "much is missing" never ends, and flings kept making thumbnails.
 *
 * On the charger the remainder starts at once. Atlas used to make all of it itself there, so a
 * fill of an hour ended when Atlas was closed, and nothing went on with it at night (#2649).
 */
internal fun microWarmPlan(missing: Int): MicroWarmPlan =
    if (missing > MICRO_WARM_LARGE_MISSING) {
        MicroWarmPlan(MICRO_WARM_OPEN_REACH, true, MICRO_WARM_OPEN_MAKES)
    } else {
        MicroWarmPlan(Int.MAX_VALUE, false)
    }

internal const val MICRO_WARM_LARGE_MISSING = 3_000

/** Newest entries kept filled while Atlas is open: some dozens of full-speed flings from the top. */
internal const val MICRO_WARM_OPEN_REACH = 20_000

/** Made per publication: a few minutes on one background thread, then nothing is missing. */
internal const val MICRO_WARM_OPEN_MAKES = 2_000


/** A bounded producer over one global, stable newest-first or oldest-first order. */
internal interface MicroWarmPageReader : java.io.Closeable {
    /** Returns at most [MICRO_WARM_PAGE_SIZE] rows, or empty when exhausted. */
    fun nextPage(): List<MediaRecord>
}

/** What there is to warm, read from both ends. */
internal interface MicroWarmRows {
    val totalItems: Int
    fun openNewest(): MicroWarmPageReader
    fun openOldest(): MicroWarmPageReader
}

internal const val MICRO_WARM_PAGE_SIZE = 128

/**
 * Streaming equivalent of [fillMicroStore]. The second reader starts at the
 * global oldest row, not at the end of a single page. A full cache first clears
 * files of no current photo (a complete-catalogue sweep, when supplied, ONCE),
 * then gives up only older captured entries, one for each new one.
 *
 * Neither reader, the eviction queue, nor this loop holds the complete library
 * in heap. In particular, a page must NEVER be passed to retainOnly().
 *
 * [keyOf] names the copy of one item, null when it needs none, and [fillTo] says how
 * many bytes may be used: the sharp copies are filled the same way (#2630).
 */
internal suspend fun fillMicroStorePaged(
    store: MicroThumbnailStore,
    newest: MicroWarmPageReader,
    totalItems: Int,
    oldest: () -> MicroWarmPageReader,
    active: () -> Boolean,
    yieldWhile: () -> Boolean,
    limit: Int = Int.MAX_VALUE,
    gate: () -> Boolean = { true },
    sweepOrphans: (suspend () -> Boolean)? = null,
    keyOf: (MediaRecord) -> String? = ::microThumbnailDiskKey,
    fillTo: () -> Long = { store.room() },
    make: (MediaRecord, String) -> Boolean
): MicroThumbnailWarmer.Report {
    require(totalItems >= 0)
    val started = System.currentTimeMillis()
    store.awaitBudget()
    if (!active() || !gate()) return MicroThumbnailWarmer.Report(0, 0, 0, 0)
    // Sizing a full store lists every folder: wait for the scroll between folders (#2323).
    suspend fun goOn(): Boolean {
        coroutineContext.ensureActive()
        while (yieldWhile()) {
            if (!active() || !gate()) return false
            delay(MICRO_WARM_YIELD_MS)
        }
        return active() && gate()
    }
    if (store.bytesUsed < 0L && !store.scan(::goOn)) {
        return MicroThumbnailWarmer.Report(0, 0, 0, System.currentTimeMillis() - started)
    }
    var checked = 0
    var generated = 0
    var failed = 0
    var index = 0
    var newestBytes = 0L
    var tail = totalItems
    var swept = false
    var tailReader: MicroWarmPageReader? = null
    var tailPage: List<MediaRecord> = emptyList()
    var tailOffset = 0

    fun full() = store.bytesUsed >= fillTo()

    fun report() = MicroThumbnailWarmer.Report(checked, generated, failed,
        System.currentTimeMillis() - started)

    /** Also restarts the *global* tail: fresh space may let older entries survive. */
    suspend fun sweep(): Boolean {
        swept = true
        if (sweepOrphans?.invoke() != true) return goOn()
        // The sweep may unlink files directly. Reconcile before choosing an eviction.
        if (!store.scan(::goOn)) return false
        store.sweptNow()
        tailReader?.close()
        tailReader = null
        tailPage = emptyList()
        tailOffset = 0
        tail = totalItems
        return true
    }

    /** The copy of the globally oldest row that has one, if that is older than [index]. */
    suspend fun oldestKept(): String? {
        while (tail > index + 1) {
            coroutineContext.ensureActive()
            if (!active() || !gate()) return null
            if (tailReader == null) tailReader = oldest()
            if (tailOffset >= tailPage.size) {
                tailPage = tailReader!!.nextPage()
                require(tailPage.isNotEmpty() && tailPage.size <= MICRO_WARM_PAGE_SIZE) {
                    "Incomplete or unbounded micro warm tail"
                }
                tailOffset = 0
            }
            val key = keyOf(tailPage[tailOffset])
            if (key != null && store.contains(key)) return key
            tailOffset++
            tail--
        }
        return null
    }

    /** Deletes what [oldestKept] found. */
    fun drop(key: String) {
        store.remove(key)
        tailOffset++
        tail--
    }

    try {
        while (index < tail && checked < limit) {
            coroutineContext.ensureActive()
            if (!active() || !gate()) return report()
            val page = newest.nextPage()
            require(page.size <= MICRO_WARM_PAGE_SIZE) { "Unbounded micro warm page" }
            if (page.isEmpty()) break
            for (media in page) {
                coroutineContext.ensureActive()
                if (index >= tail || checked >= limit || !active() || !gate())
                    return report()
                while (yieldWhile()) {
                    coroutineContext.ensureActive()
                    if (!active() || !gate()) return report()
                    delay(MICRO_WARM_YIELD_MS)
                }
                if (!active() || !gate()) return report()
                checked++
                val key = keyOf(media)
                val size = key?.let(store::sizeOf) ?: 0L
                newestBytes += size
                if (key != null && size == 0L) {
                    if (newestBytes >= fillTo()) return report()
                    if (full() && !swept && store.sweepDue() && !sweep()) return report()
                    if (!store.keepsBrowsed()) {
                        while (full()) drop(oldestKept() ?: break)
                    }
                    var replaced = if (full()) oldestKept() else null
                    if (!active() || !gate()) return report()
                    if (replaced == null && full() && !swept) {
                        if (!sweep()) return report()
                        replaced = if (full()) oldestKept() else null
                    }
                    if (replaced == null && full()) return report()
                    if (!active() || !gate()) return report()
                    if (make(media, key)) {
                        generated++
                        newestBytes += store.sizeOf(key)
                        replaced?.let(::drop)
                    } else failed++
                    // Whoever waits for this thread goes first.
                    yield()
                }
                index++
            }
        }
    } finally {
        tailReader?.close()
    }
    return report()
}
