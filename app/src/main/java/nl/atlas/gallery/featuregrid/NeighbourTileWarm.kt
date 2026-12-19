package nl.atlas.gallery.featuregrid

import android.content.Context
import coil3.SingletonImageLoader
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.mediaPreviewRequest

/**
 * #1442 (FLOW-1, Samsung GRID:G7): while the grid is idle, the photos a pinch
 * to a neighbouring level would show are put in the memory cache, so the pinch
 * layer draws the entered level from cached tiles instead of empty cells that
 * the real grid then fills after the commit (a blink). Nothing is decoded
 * during a pinch: the caller cancels this as soon as a scroll or pinch starts.
 */
internal data class NeighbourWarmLevel(val columns: Int, val cellSidePx: Int, val pixels: Int)

/**
 * Media indices to warm, nearest the shown range [first]..[last] first:
 * [extra] past each edge, alternating below and above, then the shown range.
 */
internal fun neighbourWarmOrder(first: Int, last: Int, extra: Int, count: Int): List<Int> {
    if (count <= 0 || first > last) return emptyList()
    val lo = first.coerceIn(0, count - 1)
    val hi = last.coerceIn(lo, count - 1)
    val out = ArrayList<Int>()
    for (step in 1..extra.coerceAtLeast(0)) {
        if (hi + step < count) out.add(hi + step)
        if (lo - step >= 0) out.add(lo - step)
    }
    for (i in lo..hi) out.add(i)
    return out
}

/**
 * The micro tier is shared by every square density. Visit the union of
 * neighbour windows once, in near-first order, rather than scheduling an
 * identical micro load for each level (12/28 alone overlap by hundreds of
 * media on a tall viewport). The caller must still check its publication
 * epoch and grant before loading.
 */
internal fun neighbourMicroWarmIndices(
    first: Int, last: Int, viewportHeightPx: Int,
    levels: List<NeighbourWarmLevel>, count: Int
): List<Int> {
    if (count <= 0 || first > last || levels.isEmpty()) return emptyList()
    val shownCount = last - first + 1
    val extra = levels.maxOf { level ->
        neighbourWarmExtra(
            cellsPerScreen(level.columns, level.cellSidePx, viewportHeightPx),
            shownCount, level.columns
        )
    }
    return neighbourWarmOrder(first, last, extra, count)
}

/**
 * Load the shown media first, then the union of neighbouring micro windows.
 * The far larger 28-column window must not exhaust the six IO slots before
 * the photos under the fingers are ready. Each index still appears once.
 */
internal fun neighbourMicroWarmPriority(
    first: Int, last: Int, viewportHeightPx: Int,
    levels: List<NeighbourWarmLevel>, count: Int
): List<Int> {
    val ordered = neighbourMicroWarmIndices(first, last, viewportHeightPx, levels, count)
    if (ordered.isEmpty()) return ordered
    val lo = first.coerceIn(0, count - 1)
    val hi = last.coerceIn(lo, count - 1)
    val shown = ArrayList<Int>(hi - lo + 1)
    val neighbours = ArrayList<Int>()
    for (index in ordered) {
        if (index in lo..hi) shown.add(index) else neighbours.add(index)
    }
    return shown + neighbours
}

/** Cells of one screen of a level [columns] wide with square [cellSidePx] cells, plus one partial row each side. */
internal fun cellsPerScreen(columns: Int, cellSidePx: Int, viewportHeightPx: Int): Int =
    columns * (viewportHeightPx / cellSidePx.coerceAtLeast(1) + 2)

/**
 * How far past each edge of the [shownCount] shown photos a level's screen can
 * reach: a screen of that level that keeps a shown photo under the fingers
 * holds at most [perScreen] photos, so it ends within perScreen - shownCount
 * of the shown range. A level with fewer columns needs only one row.
 */
internal fun neighbourWarmExtra(perScreen: Int, shownCount: Int, columns: Int): Int =
    maxOf(columns, perScreen - shownCount)

/**
 * #1442 run 47478559767: warming must never push the shown level's own tiles
 * out of the memory cache (the layer then lost photos that were on screen).
 * Warm only while the cache is under three quarters full.
 */
internal fun warmCacheHasRoom(sizeBytes: Long, maxSizeBytes: Long): Boolean =
    maxSizeBytes > 0L && sizeBytes < maxSizeBytes / 4 * 3

/**
 * Warm [levels] around the shown media range. The micro tier when it is on
 * (the same load the #555 prefetcher uses), else the level's own tile size.
 * Media already cached at the level's or the shown level's size are skipped;
 * at most [MAX_WARM_IN_FLIGHT] loads run at once. Cancellable.
 */
internal suspend fun warmNeighbourLevels(
    context: Context, items: List<MediaRecord>, publicationEpoch: Long,
    firstShown: Int, lastShown: Int, viewportHeightPx: Int,
    shownPixels: Int, levels: List<NeighbourWarmLevel>
) = coroutineScope {
    val loader = SingletonImageLoader.get(context)
    val micro = MicroThumbnails.active
    val gate = Semaphore(MAX_WARM_IN_FLIGHT)
    val cachedSkips = java.util.concurrent.atomic.AtomicInteger()
    val noRoomSkips = java.util.concurrent.atomic.AtomicInteger()
    val loads = java.util.concurrent.atomic.AtomicInteger()
    val jobs = ArrayList<kotlinx.coroutines.Job>()
    val shownCount = lastShown - firstShown + 1
    // One shared micro key per photo. Plan from current headroom and process
    // small batches in priority order, so thousands of far cells cannot queue
    // ahead of, or evict, shown/near tiles. Admission rechecks actual bytes.
    if (micro) {
        val candidates = intArrayOf(shownPixels, *levels.map { it.pixels }.distinct().toIntArray())
        val side = ThumbnailPipeline.MICRO_PIXELS
        val memory = MicroThumbnails.memory
        val maxLoads = memory.warmSlots(side * side * 4)
        var scheduled = 0
        for (index in neighbourMicroWarmPriority(
            firstShown, lastShown, viewportHeightPx, levels, items.size
        )) {
            if (scheduled >= maxLoads || !memory.hasWarmRoom()) {
                noRoomSkips.incrementAndGet()
                break
            }
            val media = items[index]
            if (cachedGridTileBitmap(context, media, publicationEpoch, candidates) != null) {
                cachedSkips.incrementAndGet()
                continue
            }
            scheduled++
            jobs += launch {
                // A visible tile or its sharp Coil request owns its original.
                // Idle warming may bring its existing disk micro into RAM.
                if (MicroThumbnails.load(media, publicationEpoch,
                        generate = index !in firstShown..lastShown,
                        preserveWarmHeadroom = true) != null) {
                    loads.incrementAndGet()
                }
            }
            if (jobs.size == MAX_WARM_IN_FLIGHT) {
                jobs.joinAll()
                jobs.clear()
            }
        }
    }
    for (level in if (micro) emptyList() else levels) {
        val perScreen = cellsPerScreen(level.columns, level.cellSidePx, viewportHeightPx)
        val extra = neighbourWarmExtra(perScreen, shownCount, level.columns)
        val candidates = intArrayOf(level.pixels, shownPixels)
        for (index in neighbourWarmOrder(firstShown, lastShown, extra, items.size)) {
            val media = items[index]
            if (cachedGridTileBitmap(context, media, publicationEpoch, candidates) != null) {
                cachedSkips.incrementAndGet(); continue
            }
            jobs += launch {
                gate.withPermit {
                    val cache = loader.memoryCache
                    if (cache != null && warmCacheHasRoom(cache.size, cache.maxSize)) {
                        loader.execute(mediaPreviewRequest(context, media, level.pixels, publicationEpoch))
                        loads.incrementAndGet()
                    } else noRoomSkips.incrementAndGet()
                }
            }
        }
    }
    jobs.joinAll()
    val cache = loader.memoryCache
    android.util.Log.i("ATLAS_PINCH", "#1442 neighbour warm shown=$firstShown..$lastShown " +
        "levels=${levels.map { it.columns }} micro=$micro loads=${loads.get()} " +
        "cached=${cachedSkips.get()} no_room=${noRoomSkips.get()} " +
        "cache_bytes=${cache?.size} cache_max=${cache?.maxSize}")
}

/**
 * #1912: warm exact [targets] (media index to request pixels), in order, with
 * the same cache-room rule and in-flight cap as [warmNeighbourLevels]. A
 * media already cached at its own size or one of [alsoCached] is skipped.
 * Cancellable; the caller cancels it when a scroll or pinch starts.
 */
internal suspend fun warmMediaTiles(
    context: Context, items: List<MediaRecord>, publicationEpoch: Long,
    targets: Map<Int, Int>, alsoCached: IntArray, label: String
) = coroutineScope {
    val loader = SingletonImageLoader.get(context)
    val micro = MicroThumbnails.active
    val gate = Semaphore(MAX_WARM_IN_FLIGHT)
    val cachedSkips = java.util.concurrent.atomic.AtomicInteger()
    val noRoomSkips = java.util.concurrent.atomic.AtomicInteger()
    val loads = java.util.concurrent.atomic.AtomicInteger()
    val jobs = ArrayList<kotlinx.coroutines.Job>()
    for ((index, pixels) in targets) {
        val media = items.getOrNull(index) ?: continue
        if (cachedGridTileBitmap(context, media, publicationEpoch, intArrayOf(pixels, *alsoCached)) != null) {
            cachedSkips.incrementAndGet(); continue
        }
        jobs += launch {
            gate.withPermit {
                if (micro) { MicroThumbnails.load(media, publicationEpoch); loads.incrementAndGet() }
                else {
                    val cache = loader.memoryCache
                    if (cache != null && warmCacheHasRoom(cache.size, cache.maxSize)) {
                        loader.execute(mediaPreviewRequest(context, media, pixels, publicationEpoch))
                        loads.incrementAndGet()
                    } else noRoomSkips.incrementAndGet()
                }
            }
        }
    }
    jobs.joinAll()
    val cache = loader.memoryCache
    android.util.Log.i("ATLAS_PINCH", "$label warm targets=${targets.size} micro=$micro " +
        "loads=${loads.get()} cached=${cachedSkips.get()} no_room=${noRoomSkips.get()} " +
        "cache_bytes=${cache?.size} cache_max=${cache?.maxSize}")
}

private const val MAX_WARM_IN_FLIGHT = 6
