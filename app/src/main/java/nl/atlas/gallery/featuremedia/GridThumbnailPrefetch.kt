package nl.atlas.gallery.featuremedia

import android.content.Context
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.mediaPreviewRequest
import nl.atlas.gallery.featureperf.GridFramePath
import nl.atlas.gallery.presentationCacheKeyOrNull

/** PERF-10 instrumentation only. Counts actual warm work and completed sharp tiles. */
@Volatile internal var gridReadProbe: ((String, Long?, coil3.decode.DataSource?) -> Unit)? = null

/**
 * #555: warms tiles about to scroll on screen, so they draw a photo on their
 * first frame instead of a grey cell.
 *
 * - Window from [ThumbnailPrefetchPlan]: ahead of the scroll, longer when
 *   flinging, nearest first (Samsung T4).
 * - Every slot in the window gets its micro thumbnail (a small file read);
 *   only the nearest rows, and only when not scrubbing, also get the sharp
 *   tile (T8 small first, sharp later). With [copyOnly] none do.
 * - At most [MAX_IN_FLIGHT] requests ahead at a time; a slot that leaves the
 *   window is cancelled at once (T7), except when it comes on screen: its tile
 *   then waits for the same thumbnail.
 * - Requests are the same ones the tile makes ([MicroThumbnails.load],
 *   [mediaPreviewRequest]), so a warmed entry is a real memory-cache hit.
 * - The main thread only looks at where the grid is (#2323). Choosing, starting
 *   and ending the loads is worker work: twelve loads in flight used to come back
 *   to the main thread two or three times each, between the frames of a fling.
 * - Publishes [ThumbnailPipeline.gridScrolling] so the background warmer
 *   steps aside while the user scrolls.
 *
 * The grid passes [mediaAtSlot] to map a lazy slot to its photo (null for a
 * header). It is called on a worker thread. No layout is read or changed here.
 */
@Composable
internal fun GridThumbnailPrefetch(
    gridState: LazyGridState,
    columns: Int,
    pixels: Int,
    layoutKey: Any?,
    scrubbing: Boolean = false,
    copyOnly: Boolean = false,
    mediaAtSlot: (Int) -> MediaRecord?
) {
    DisposableEffect(gridState) {
        onDispose {
            ThumbnailPipeline.gridScrolling = false
            ThumbnailPipeline.fastScroll.value = false
        }
    }
    if (!ThumbnailPipeline.enabled) return
    val context = LocalContext.current
    val epoch = LocalGalleryPublicationEpoch.current
    val mediaAt by rememberUpdatedState(mediaAtSlot)
    val scrubbingNow by rememberUpdatedState(scrubbing)
    LaunchedEffect(gridState, columns, pixels, layoutKey, epoch, copyOnly) {
        if (columns <= 0 || epoch < 0L) return@LaunchedEffect
        val loader = SingletonImageLoader.get(context)
        val tracker = ScrollVelocityTracker()
        val ahead = Channel<Ahead>(Channel.CONFLATED)
        coroutineScope {
            launch(prefetchDispatcher) { warmAhead(context.applicationContext, loader, ahead, pixels, epoch) }
            var lastSignature: Signature? = null
            snapshotFlow {
                val info = gridState.layoutInfo
                val visible = info.visibleItemsInfo
                if (visible.isEmpty()) null else {
                    val firstCell = visible.first()
                    val rowPx = (firstCell.size.height + info.mainAxisItemSpacing).coerceAtLeast(1)
                    val position = gridState.firstVisibleItemIndex +
                        columns * gridState.firstVisibleItemScrollOffset.toFloat() / rowPx
                    Window(firstCell.index, visible.last().index, info.totalItemsCount,
                        position, gridState.isScrollInProgress)
                }
            }.collect { window ->
                if (window == null) return@collect
                ThumbnailPipeline.gridScrolling = window.scrolling
                tracker.sample(window.position, System.nanoTime())
                val direction = if (window.scrolling) tracker.direction else 0
                val rowsPerSecond = if (window.scrolling) tracker.slotsPerSecond / columns else 0f
                val fast = nextFastScroll(ThumbnailPipeline.fastScroll.value, rowsPerSecond, window.scrolling)
                if (fast != ThumbnailPipeline.fastScroll.value) ThumbnailPipeline.fastScroll.value = fast
                val scrub = scrubbingNow || fast
                val signature = Signature(window.first, window.last, window.count, direction,
                    ThumbnailPrefetchPlan.rowsAhead(rowsPerSecond), scrub)
                if (signature == lastSignature) return@collect
                lastSignature = signature
                GridFramePath.measure(GridFramePath.PREFETCH) {
                    // A fast-scroll handle drag jumps far each frame, so the rows
                    // next to the current screen are never shown: warming them
                    // would only take the read threads from the visible tiles.
                    val slots = if (scrubbingNow) IntArray(0) else ThumbnailPrefetchPlan.slots(
                        window.first, window.last, window.count, columns, direction, rowsPerSecond)
                    val sharpLimit = if (scrub || copyOnly) 0 else ThumbnailPrefetchPlan.IDLE_ROWS_AHEAD * columns
                    ahead.trySend(Ahead(slots, sharpLimit, MicroThumbnails.active,
                        window.first..window.last, mediaAt))
                }
            }
        }
    }
}

/**
 * The request of a grid tile for a picture that is decoded before its tile is there. A tile fills its
 * square with the photo, and its AsyncImage therefore asks for the smallest picture that covers the
 * size. Coil's own choice, without a tile, is the largest one that fits inside it: under the same key,
 * but too small for the tile, which then decodes the original once more.
 */
internal fun gridTileRequest(context: Context, media: MediaRecord, pixels: Int, epoch: Long): ImageRequest =
    mediaPreviewRequest(context, media, pixels, epoch).newBuilder()
        .scale(Scale.FILL).precision(Precision.INEXACT).build()

/** One window to warm, beside the slots [onScreen]: nearest slot first; the first [sharpLimit] also at tile size. */
private class Ahead(
    val slots: IntArray, val sharpLimit: Int, val micro: Boolean, val onScreen: IntRange,
    val mediaAt: (Int) -> MediaRecord?
)

/** One at a time, so the state in [warmAhead] needs no lock; the loads themselves run elsewhere. */
private val prefetchDispatcher = Dispatchers.IO.limitedParallelism(1)

/**
 * Keeps the newest window of [ahead] warm until cancelled. Runs on [prefetchDispatcher] and
 * starts its loads there too, so its state is only touched by one of them at a time.
 */
private suspend fun warmAhead(
    context: Context, loader: ImageLoader, ahead: Channel<Ahead>, pixels: Int, epoch: Long
) = coroutineScope {
    val jobs = HashMap<Long, Job>()
    // Those of [jobs] whose slot is on screen by now; they no longer count as ahead.
    val arrived = HashSet<Long>()
    var wanted: List<Long> = emptyList()
    var mediaAt: (Int) -> MediaRecord? = { null }
    // PERF-FLING-3 (#2158): every wanted entry is looked at once per window.
    // [next] is the first one not looked at yet, and [settled] holds those that
    // are in memory or were tried. Finishing one load used to look at the whole
    // window again (up to 12 rows, a cache key each), and an unreadable photo
    // was tried again for as long as it stayed in the window.
    var next = 0
    val settled = HashSet<Long>()

    /** The work to warm one slot, or null if it is already in memory. */
    fun workFor(slot: Int, sharp: Boolean): (suspend () -> Unit)? {
        val media = mediaAt(slot) ?: return null
        return if (sharp) {
            val key = media.presentationCacheKeyOrNull(pixels, epoch) ?: return null
            if (loader.memoryCache?.get(MemoryCache.Key(key)) != null) return null
            // The app's loader runs its chain on the main thread, for the painters that
            // follow a request (#530). Nothing follows this one: only the cache fills.
            val request = gridTileRequest(context, media, pixels, epoch).newBuilder()
                .interceptorCoroutineContext(Dispatchers.Default).build();
            { loader.execute(request) }
        } else {
            // Micro thumbnails load into their own cache.
            MicroThumbnails.prefetchWork(media, epoch, pixels)
        }
    }

    fun pump() {
        while (next < wanted.size && jobs.size - arrived.size < MAX_IN_FLIGHT) {
            val packed = wanted[next++]
            if (packed in settled || jobs.containsKey(packed)) continue
            settled += packed
            val work = workFor(slotOf(packed), sharpOf(packed)) ?: continue
            gridReadProbe?.invoke(if (sharpOf(packed)) "prefetch_sharp" else "prefetch_micro", mediaAt(slotOf(packed))?.id, null)
            jobs[packed] = launch {
                try { work() } finally {
                    // A cancelled load must not drop the newer one for the same slot.
                    if (jobs[packed] === coroutineContext[Job]) {
                        jobs.remove(packed)
                        arrived.remove(packed)
                    }
                    pump()
                }
            }
        }
    }

    for (window in ahead) {
        val micro = window.micro
        val slots = window.slots
        val list = ArrayList<Long>(slots.size + window.sharpLimit)
        // Micro first for the whole window (cheap), then sharp for the nearest rows.
        if (micro) slots.forEach { list.add(pack(it, sharp = false)) }
        for (rank in 0 until minOf(window.sharpLimit, slots.size)) list.add(pack(slots[rank], sharp = true))
        wanted = list
        mediaAt = window.mediaAt
        next = 0
        val keep = list.toHashSet()
        arrived.clear()
        jobs.keys.filter { it !in keep }.forEach {
            if (!sharpOf(it) && slotOf(it) in window.onScreen) arrived += it
            else jobs.remove(it)?.cancel()
        }
        // A slot that comes back is looked at again: its copy may be gone by then.
        settled.retainAll(keep)
        pump()
    }
}

private data class Window(
    val first: Int, val last: Int, val count: Int,
    val position: Float, val scrolling: Boolean
)

private data class Signature(
    val first: Int, val last: Int, val count: Int, val direction: Int,
    val rowsAhead: Int, val scrubbing: Boolean
)

private const val MAX_IN_FLIGHT = 12

private fun pack(slot: Int, sharp: Boolean): Long = (slot.toLong() shl 1) or (if (sharp) 1L else 0L)
private fun slotOf(packed: Long): Int = (packed ushr 1).toInt()
private fun sharpOf(packed: Long): Boolean = (packed and 1L) == 1L
