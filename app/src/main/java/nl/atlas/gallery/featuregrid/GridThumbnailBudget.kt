package nl.atlas.gallery.featuregrid

import kotlin.math.ceil

/**
 * Preview decode budget in physical pixels: how long the shortest side of a tile's picture is decoded.
 * Keep decoded bitmaps near their actual tile footprint, with a small oversampling margin for visual
 * sharpness, rather than decoding a 900 px square for every 100 px cell in a 150k-photo gallery.
 * A tile is filled, and Coil then makes the picture's *shortest* side this long, so the shortest side of
 * the cell counts. The cells of a day row have the shape of their photo (a square until it is known);
 * with the longest side a 4:3 photo got 1.7 times the pixels it needs and a 16:9 one three times.
 * Rounding to 32 px buckets preserves request/cache reuse between nearby rows.
 * This does not authorize images: MediaPreview still owns the permission scope.
 */
internal fun gridPreviewRequestPixels(cellWidthPx: Int, cellHeightPx: Int): Int {
    if (cellWidthPx <= 0 || cellHeightPx <= 0) return 400 // unmeasured; conservative
    val shortest = minOf(cellWidthPx, cellHeightPx).toDouble()
    val desired = ceil(shortest * 1.5)
    if (desired >= 900.0) return 900
    return (ceil(desired / 32.0).toInt() * 32).coerceIn(96, 900)
}
