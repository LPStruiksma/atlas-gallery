package nl.atlas.gallery.featuregrid

/**
 * LAND-1: keep the portrait size of a square tile when the safe content window
 * gets wider. Inputs are measured content pixels, not device/display pixels.
 *
 * The shorter dimension is the portrait-width reference only in a genuinely
 * wide window. Split-screen and portrait retain the chosen user density.
 * The layout and its focal/scroll planner must both use this returned count.
 */
internal fun landscapeGridColumns(
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    portraitColumns: Int,
    gapPx: Int
): Int {
    require(portraitColumns > 0 && gapPx >= 0)
    if (viewportWidthPx <= viewportHeightPx || viewportHeightPx <= 0) return portraitColumns
    val portraitContent = (viewportHeightPx - 2 * gapPx).coerceAtLeast(portraitColumns)
    val portraitSide = ((portraitContent - (portraitColumns - 1L) * gapPx)
        / portraitColumns).toInt().coerceAtLeast(1)
    val usable = (viewportWidthPx.toLong() - 2L * gapPx + gapPx).coerceAtLeast(0L)
    return (usable / (portraitSide + gapPx).coerceAtLeast(1).toLong())
        .coerceIn(portraitColumns.toLong(), 256L).toInt()
}
