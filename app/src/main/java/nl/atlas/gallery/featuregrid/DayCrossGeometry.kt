package nl.atlas.gallery.featuregrid

import androidx.compose.ui.geometry.Rect

/*
 * PINCH-FLOW-1 (#1912): the FLOW-1 two-layer pinch (PinchCrossGeometry.kt)
 * for Pictures' real-shape day stops (ORIGINAL, LARGE, MEDIUM: DayZoomRows).
 * Pure and JVM-tested (DayCrossGeometryTest); no Compose state.
 *
 * A day plan is a [RatioLayout] drawn by a LazyColumn with `spacedBy(gap)`:
 * row r starts at content y `rows[r].topPx` (heading band first, then the
 * cells), and its cells run left to right from `horizontalInsetPx +
 * leadingPx`, `gapPx` apart. These functions answer, for any scroll, where
 * every rectangle of that plan is on screen, so a level that is not mounted
 * can be drawn as a still picture (PinchCrossLayer) exactly where its list
 * would draw it. Any rect of the plan is addressable (brief rev 2: the
 * Editorial day lede and hero can join the same crossfade later).
 *
 * Cell addressing for PinchCrossLayer: a photo cell's slot is its media
 * index; a heading cell's slot is its row index (header = true).
 */

/** Content y at the top of the viewport for a LazyColumn scrolled to [target]. */
internal fun RatioLayout.scrollTopFor(target: RatioScrollTarget): Long =
    (rows.getOrNull(target.firstRowIndex)?.topPx ?: 0L) + target.firstRowScrollOffsetPx

/** Content y at the top of the viewport for a LazyColumn at (first visible item, its offset). */
internal fun RatioLayout.scrollTopFor(firstRowIndex: Int, firstRowOffsetPx: Int): Long =
    (rows.getOrNull(firstRowIndex)?.topPx ?: 0L) + firstRowOffsetPx

/** Index of the first row whose bottom (heading + cells) is below content y [y]. O(log rows). */
internal fun RatioLayout.firstRowReaching(y: Long): Int {
    if (rows.isEmpty()) return 0
    var lo = 0
    var hi = rows.lastIndex
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        val row = rows[mid]
        if (row.cellsTopPx + row.heightPx <= y) lo = mid + 1 else hi = mid
    }
    return lo
}

/** Left edge (screen x) of cell [inRow] of [row]. */
internal fun RatioLayout.cellLeft(row: RatioRow, inRow: Int): Int {
    var x = options.horizontalInsetPx + row.leadingPx
    for (j in 0 until inRow) x += row.cellWidthsPx[j] + options.gapPx
    return x
}

/**
 * The headings and photo cells a LazyColumn of this plan scrolled to
 * [scrollTopPx] draws in a viewport [viewportHeightPx] high, in screen
 * coordinates. Visits only the visible rows: O(log rows + visible).
 */
internal fun RatioLayout.dayCrossVisibleCells(scrollTopPx: Long, viewportHeightPx: Int): List<CrossCell> {
    if (rows.isEmpty() || viewportHeightPx <= 0) return emptyList()
    val out = ArrayList<CrossCell>()
    var r = firstRowReaching(scrollTopPx)
    while (r < rows.size) {
        val row = rows[r]
        val top = row.topPx - scrollTopPx
        if (top >= viewportHeightPx) break
        if (row.headerPx > 0) {
            out.add(CrossCell(r, true, 0, top.toInt(), options.viewportWidthPx, row.headerPx))
        }
        val cellsTop = (top + row.headerPx).toInt()
        var x = options.horizontalInsetPx + row.leadingPx
        for (j in 0 until row.mediaCount) {
            out.add(CrossCell(row.firstMediaIndex + j, false, x, cellsTop, row.cellWidthsPx[j], row.heightPx))
            x += row.cellWidthsPx[j] + options.gapPx
        }
        r++
    }
    return out
}

/** The rectangle of photo [mediaIndex] in this plan scrolled to [scrollTopPx], in screen coordinates. */
internal fun RatioLayout.dayCrossAnchorRect(mediaIndex: Int, scrollTopPx: Long): Rect {
    val row = rows[rowIndexOf(mediaIndex)]
    val inRow = mediaIndex - row.firstMediaIndex
    val left = cellLeft(row, inRow).toFloat()
    val top = (row.cellsTopPx - scrollTopPx).toFloat()
    return Rect(left, top, left + row.cellWidthsPx[inRow], top + row.heightPx)
}

/**
 * One day stop drawn as a pinch layer: the scroll its list would open at with
 * photo [mediaIndex]'s point [fractionY] at screen y [focusY] (clamped at the
 * library ends), the cells it shows there and that photo's rectangle.
 */
internal class DayCrossGhost(
    val plan: RatioLayout,
    val target: RatioScrollTarget,
    val cells: List<CrossCell>,
    val anchor: Rect
)

/** [topPaddingPx]: the list's top content padding (the header drawn over it); [focusY] is a screen y. */
internal fun RatioLayout.dayCrossGhost(
    mediaIndex: Int, fractionY: Float, focusY: Float, topPaddingPx: Int = 0
): DayCrossGhost? {
    if (mediaIndex !in 0 until mediaCount || !focusY.isFinite() || !fractionY.isFinite()) return null
    val target = scrollTarget(mediaIndex, fractionY, focusY - topPaddingPx)
    val top = scrollTopFor(target) - topPaddingPx
    return DayCrossGhost(this, target, dayCrossVisibleCells(top, options.viewportHeightPx),
        dayCrossAnchorRect(mediaIndex, top))
}

/**
 * Pinch position on the day ladder, in stop ordinals (ORIGINAL 0, LARGE 1,
 * MEDIUM 2). Past either end the boundary stop is drawn alone, scaled about
 * the fingers by one [CROSS_STOP_ZOOM] per stop of overshoot (elastic edge,
 * and the zoom out toward the 7-column squares that the host hands over to).
 */
internal const val DAY_CROSS_FIRST = 0
internal const val DAY_CROSS_LAST = 2

internal fun dayCrossFrame(position: Float): CrossFrame {
    val v = if (position.isFinite()) position else 0f
    val clamped = v.coerceIn(DAY_CROSS_FIRST.toFloat(), DAY_CROSS_LAST.toFloat())
    val lower = kotlin.math.floor(clamped).toInt().coerceIn(DAY_CROSS_FIRST, DAY_CROSS_LAST)
    val upper = minOf(lower + 1, DAY_CROSS_LAST)
    val fraction = if (upper == lower) 0f else clamped - lower
    return CrossFrame(lower, upper, fraction, 0f)
}

/** Scale of the boundary stop past the day ladder's ends: >1 past ORIGINAL, <1 past MEDIUM. */
internal fun dayCrossOvershootScale(position: Float): Float {
    val v = if (position.isFinite()) position else 0f
    val beyond = when {
        v < DAY_CROSS_FIRST -> v - DAY_CROSS_FIRST
        v > DAY_CROSS_LAST -> v - DAY_CROSS_LAST
        else -> 0f
    }
    return Math.pow(CROSS_STOP_ZOOM.toDouble(), (-beyond).toDouble()).toFloat()
}

/**
 * #1912 (Codex on #1914): the tiles a pinch to this day stop would draw when
 * it starts on any of [anchors] (media index to its centre y on screen now),
 * as media index to the request size of its cell here. The idle warm puts
 * these in the memory cache, so the entering layer is never blank cells.
 */
internal fun RatioLayout.dayCrossWarmTargets(
    anchors: List<Pair<Int, Float>>, topPaddingPx: Int = 0
): Map<Int, Int> {
    val out = LinkedHashMap<Int, Int>()
    for ((mediaIndex, centreY) in anchors) {
        val ghost = dayCrossGhost(mediaIndex, 0.5f, centreY, topPaddingPx) ?: continue
        for (cell in ghost.cells) {
            if (cell.header || cell.slotIndex in out) continue
            out[cell.slotIndex] = gridPreviewRequestPixels(cell.width, cell.height)
        }
    }
    return out
}
