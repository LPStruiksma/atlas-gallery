package nl.atlas.gallery.featuregrid

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.staticCompositionLocalOf
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.gridTileMicroMemoryKey
import nl.atlas.gallery.presentationCacheKeyPrefixOrNull

/**
 * FLOW-1 (#711): thumbnail request sizes of the other grid levels on this
 * screen, best first. A grid tile whose own size is not in the memory cache
 * yet shows one of these already decoded copies (cropped to its cell) until
 * its own decode lands, so a pinch commit never blinks tiles to grey (Samsung
 * GRID:G7: the new layout binds with the bitmaps already on screen).
 * Null (the default) keeps every other grid exactly as before.
 */
internal val LocalGridTileFallbackPixels = staticCompositionLocalOf<IntArray?> { null }

/** Request sizes of every square level in a viewport, ordered by closeness to [preferredPixels] (larger first on ties). */
internal fun gridLevelPreviewPixels(bounds: GridViewportGeometry, preferredPixels: Int): IntArray =
    GridDensity.entries.map { level ->
        val side = bounds.cellSidePx(level.columns)
        gridPreviewRequestPixels(side, side)
    }.distinct().sortedWith(compareBy<Int>({ kotlin.math.abs(it - preferredPixels) }, { -it }))
        .toIntArray()

/**
 * The best memory-cached bitmap of [media] among [candidatePixels], then its
 * micro thumbnail, then the tiny one (#1913). Memory lookups only: never decodes, never touches
 * disk, so it is safe on every frame of a gesture. The keys carry the grant generation
 * ([nl.atlas.gallery.DecodedImageFence]), so access that shrank never reuses a bitmap.
 */
internal fun cachedGridTileBitmap(
    context: Context, media: MediaRecord, publicationEpoch: Long, candidatePixels: IntArray
): Bitmap? = cachedGridTileBitmap(context, media.presentationCacheKeyPrefixOrNull(publicationEpoch), candidatePixels)

/** Reuse the already resolved presentation prefix. */
internal fun cachedGridTileBitmap(
    context: Context, cacheKeyPrefix: String?, candidatePixels: IntArray
): Bitmap? {
    cachedSharpTileBitmap(context, cacheKeyPrefix, candidatePixels)?.let { return it }
    if (!MicroThumbnails.active) return null
    return gridTileMicroMemoryKey(cacheKeyPrefix)?.let { MicroThumbnails.cached(it) }
        ?.takeIf { !it.isRecycled }
}

/** Only the copies other levels decoded: a tile keeps its own micro layer apart (it lets the sharp request wait). */
internal fun cachedSharpTileBitmap(
    context: Context, cacheKeyPrefix: String?, candidatePixels: IntArray
): Bitmap? {
    val cache = SingletonImageLoader.get(context).memoryCache
    if (cache != null && candidatePixels.isNotEmpty()) {
        // One item part for every candidate size (same keys as
        // presentationCacheKeyOrNull, without rebuilding it per size).
        val prefix = cacheKeyPrefix ?: return null
        for (pixels in candidatePixels) {
            if (pixels !in 1..8192) return null
            val bitmap = (cache[MemoryCache.Key(prefix + pixels)]?.image as? BitmapImage)?.bitmap
            if (bitmap != null && !bitmap.isRecycled) return bitmap
        }
    }
    return null
}
