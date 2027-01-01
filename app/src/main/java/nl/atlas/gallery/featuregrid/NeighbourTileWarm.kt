package nl.atlas.gallery.featuregrid

import android.content.Context
import coil3.SingletonImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.gridReadProbe
import nl.atlas.gallery.featuremedia.gridTileRequest
import java.util.concurrent.atomic.AtomicInteger

/**
 * #1442 (FLOW-1, Samsung GRID:G7): while the grid is idle, the photos a pinch
 * to a neighbouring level would show are put in the memory cache, so the pinch
 * layer draws the entered level from cached tiles instead of empty cells that
 * the real grid then fills after the commit (a blink). Nothing is decoded
 * during a pinch: the caller cancels this as soon as a scroll or pinch starts.
 */
internal data class NeighbourWarmLevel(val columns: Int, val cellSidePx: Int, val pixels: Int)

/**
 * Media indices to warm around the shown range [first]..[last], [extra] past
 * each edge: from the middle of the screen outwards, as the photos nearest the
 * fingers are the ones every level keeps on screen. No more than [room], so the
 * last ones never push the first ones out of memory again (#1913).
 */
internal fun neighbourWarmOrder(first: Int, last: Int, extra: Int, count: Int, room: Int = Int.MAX_VALUE): List<Int> {
    if (count <= 0 || first > last || room <= 0) return emptyList()
    val lo = first.coerceIn(0, count - 1)
    val hi = last.coerceIn(lo, count - 1)
    val from = maxOf(0L, lo.toLong() - extra.coerceAtLeast(0)).toInt()
    val to = minOf(count - 1L, hi.toLong() + extra.coerceAtLeast(0)).toInt()
    val middle = lo + (hi - lo) / 2
    val out = ArrayList<Int>(minOf(room, to - from + 1))
    out.add(middle)
    for (step in 1..maxOf(middle - from, to - middle)) {
        if (out.size < room && middle + step <= to) out.add(middle + step)
        if (out.size < room && middle - step >= from) out.add(middle - step)
        if (out.size >= room) break
    }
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
 * (the same load the #555 prefetcher uses; the year's small cells take tiny
 * copies, #1913), else the level's own tile size. Media already cached at the
 * level's or the shown level's size are skipped; at most [MAX_WARM_IN_FLIGHT]
 * loads run at once. [onlyStored]: only copies already on disk, none made from
 * the photo itself. Cancellable.
 *
 * PERF-FLING-3 (#2158): on a worker thread. Several screens of photos each need
 * a cache key and lookups before the first load, and this starts the moment a
 * scroll stops, so on the main thread it delayed the next touch.
 */
internal suspend fun warmNeighbourLevels(
    context: Context, items: List<MediaRecord>, publicationEpoch: Long,
    firstShown: Int, lastShown: Int, viewportHeightPx: Int,
    shownPixels: Int, levels: List<NeighbourWarmLevel>, onlyStored: Boolean = false
) = withContext(Dispatchers.Default) {
    val warm = TileWarm(context, publicationEpoch, onlyStored)
    val shownCount = lastShown - firstShown + 1
    coroutineScope {
        for (level in levels) {
            val perScreen = cellsPerScreen(level.columns, level.cellSidePx, viewportHeightPx)
            val extra = neighbourWarmExtra(perScreen, shownCount, level.columns)
            for (index in neighbourWarmOrder(firstShown, lastShown, extra, items.size, warm.room(level.pixels))) {
                warm.start(this, items[index], level.pixels, intArrayOf(level.pixels, shownPixels))
            }
        }
    }
    warm.log("#1442 neighbour warm shown=$firstShown..$lastShown levels=${levels.map { it.columns }} only_stored=$onlyStored")
}

/**
 * #1913: one long pinch runs on to the year, from the squares and from the day rows. Its photos
 * too, where a small copy is stored already: ~1,700 short reads, nothing is made.
 */
internal suspend fun warmYearStop(
    context: Context, items: List<MediaRecord>, publicationEpoch: Long,
    firstShown: Int, lastShown: Int, viewportHeightPx: Int,
    shownPixels: Int, columns: Int, bounds: GridViewportGeometry
) {
    val side = bounds.cellSidePx(columns)
    warmNeighbourLevels(context, items, publicationEpoch, firstShown, lastShown, viewportHeightPx, shownPixels,
        listOf(NeighbourWarmLevel(columns, side, gridPreviewRequestPixels(side, side))), onlyStored = true)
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
    val warm = TileWarm(context, publicationEpoch)
    coroutineScope {
        for ((index, pixels) in targets) {
            val media = items.getOrNull(index) ?: continue
            warm.start(this, media, pixels, intArrayOf(pixels, *alsoCached))
        }
    }
    warm.log("$label warm targets=${targets.size}")
}

/** One warming run: what is not in memory yet, a few at a time, and what it cost. */
private class TileWarm(private val context: Context, private val epoch: Long, private val onlyStored: Boolean = false) {
    private val loader = SingletonImageLoader.get(context)
    private val micro = MicroThumbnails.active
    private val gate = Semaphore(MAX_WARM_IN_FLIGHT)
    private val started = System.nanoTime()
    private val loads = AtomicInteger()
    private val cached = AtomicInteger()
    private val missed = AtomicInteger()
    private val noRoom = AtomicInteger()

    /** Without the micro tier the image cache itself refuses when it is nearly full. */
    fun room(pixels: Int): Int =
        if (micro) MicroThumbnails.warmRoom(pixels) else if (onlyStored) 0 else Int.MAX_VALUE

    fun start(scope: CoroutineScope, media: MediaRecord, pixels: Int, candidates: IntArray) {
        scope.ensureActive()
        val have = cachedGridTileBitmap(context, media, epoch, candidates)
        if (if (micro) MicroThumbnails.fits(have, pixels) else have != null) {
            cached.incrementAndGet()
            return
        }
        scope.launch {
            gate.withPermit {
                if (micro) {
                    gridReadProbe?.invoke("neighbour_micro", media.id, null)
                    val copy = MicroThumbnails.loadFor(media, epoch, pixels, generate = !onlyStored)
                    (if (copy != null) loads else missed).incrementAndGet()
                } else {
                    val cache = loader.memoryCache
                    if (cache != null && warmCacheHasRoom(cache.size, cache.maxSize)) {
                        gridReadProbe?.invoke("neighbour_sharp", media.id, null)
                        loader.execute(gridTileRequest(context, media, pixels, epoch))
                        loads.incrementAndGet()
                    } else noRoom.incrementAndGet()
                }
            }
        }
    }

    fun log(what: String) {
        val cache = loader.memoryCache
        android.util.Log.i("ATLAS_PINCH", "$what micro=$micro loads=${loads.get()} cached=${cached.get()} " +
            "unreadable=${missed.get()} no_room=${noRoom.get()} ms=${(System.nanoTime() - started) / 1_000_000} " +
            "micro_bytes=${MicroThumbnails.memory.sizeBytes()} tiny_bytes=${MicroThumbnails.tiny.sizeBytes()} " +
            "cache_bytes=${cache?.size} cache_max=${cache?.maxSize}")
    }
}

private const val MAX_WARM_IN_FLIGHT = 6
