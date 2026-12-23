package nl.atlas.gallery.featuregrid

import android.content.Context
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.MicroThumbnails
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
 *
 * PERF-FLING-3 (#2158): on a worker thread. Several screens of photos each need
 * a cache key and lookups before the first load, and this starts the moment a
 * scroll stops, so on the main thread it delayed the next touch.
 */
internal suspend fun warmNeighbourLevels(
    context: Context, items: List<MediaRecord>, publicationEpoch: Long,
    firstShown: Int, lastShown: Int, viewportHeightPx: Int,
    shownPixels: Int, levels: List<NeighbourWarmLevel>
) = withContext(Dispatchers.Default) {
    val loader = SingletonImageLoader.get(context)
    val micro = MicroThumbnails.active
    val gate = Semaphore(MAX_WARM_IN_FLIGHT)
    val cachedSkips = java.util.concurrent.atomic.AtomicInteger()
    val noRoomSkips = java.util.concurrent.atomic.AtomicInteger()
    val loads = java.util.concurrent.atomic.AtomicInteger()
    val jobs = ArrayList<kotlinx.coroutines.Job>()
    val shownCount = lastShown - firstShown + 1
    for (level in levels) {
        val perScreen = cellsPerScreen(level.columns, level.cellSidePx, viewportHeightPx)
        val extra = neighbourWarmExtra(perScreen, shownCount, level.columns)
        val candidates = intArrayOf(level.pixels, shownPixels)
        for (index in neighbourWarmOrder(firstShown, lastShown, extra, items.size)) {
            ensureActive()
            val media = items[index]
            if (cachedGridTileBitmap(context, media, publicationEpoch, candidates) != null) {
                cachedSkips.incrementAndGet(); continue
            }
            jobs += launch {
                gate.withPermit {
                    if (micro) { MicroThumbnails.load(media, publicationEpoch); loads.incrementAndGet() }
                    else {
                        val cache = loader.memoryCache
                        if (cache != null && warmCacheHasRoom(cache.size, cache.maxSize)) {
                            loader.execute(mediaPreviewRequest(context, media, level.pixels, publicationEpoch))
                            loads.incrementAndGet()
                        } else noRoomSkips.incrementAndGet()
                    }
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
) = withContext(Dispatchers.Default) {
    val loader = SingletonImageLoader.get(context)
    val micro = MicroThumbnails.active
    val gate = Semaphore(MAX_WARM_IN_FLIGHT)
    val cachedSkips = java.util.concurrent.atomic.AtomicInteger()
    val noRoomSkips = java.util.concurrent.atomic.AtomicInteger()
    val loads = java.util.concurrent.atomic.AtomicInteger()
    val jobs = ArrayList<kotlinx.coroutines.Job>()
    for ((index, pixels) in targets) {
        ensureActive()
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
