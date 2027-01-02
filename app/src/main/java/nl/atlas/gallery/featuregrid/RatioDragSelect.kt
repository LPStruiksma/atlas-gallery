package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.lazy.LazyListState

/**
 * The place in reading order ([RatioLayout.mediaAtPlace]) of the photo under
 * ([x], [y]) in original-proportion rows, or null over empty space. Rows are found by y from their live list offsets
 * ([visibleRows] as row index to offset, [viewportStartOffset] as in Compose's
 * layout info); inside a row the cell under x wins, and the gap between two
 * cells goes to the nearer one, so a drag never stalls on a seam.
 */
internal fun ratioHitMedia(
    layout: RatioLayout,
    visibleRows: List<Pair<Int, Int>>,
    viewportStartOffset: Int,
    x: Float,
    y: Float
): Int? {
    val gap = layout.options.gapPx
    val inset = layout.options.horizontalInsetPx
    for ((rowIndex, offset) in visibleRows) {
        val row = layout.rows.getOrNull(rowIndex) ?: continue
        // A day heading above the cells is not a photo: drag keeps its last hit.
        val top = offset - viewportStartOffset + row.headerPx
        // A row owns the gap below it, so moving down between rows keeps it.
        if (y < top || y >= top + row.heightPx + gap) continue
        var left = inset + row.leadingPx
        // A centred row (capped portrait) leaves blank margins either side: they
        // are not a photo. Rows that start at the inset keep the old edge rule.
        if (row.leadingPx > 0 && x < left - gap / 2f) return null
        for (i in 0 until row.mediaCount) {
            val right = left + row.cellWidthsPx[i]
            val isLast = i == row.mediaCount - 1
            if (isLast && row.leadingPx > 0 && x >= right + gap / 2f) return null
            if (isLast || x < right + gap / 2f) return row.firstMediaIndex + i
            left = right + gap
        }
    }
    return null
}

internal fun LazyListState.ratioHitMedia(layout: RatioLayout, x: Float, y: Float): Int? {
    val info = layoutInfo
    return ratioHitMedia(layout, info.visibleItemsInfo.map { it.index to it.offset },
        info.viewportStartOffset, x, y)
}

/**
 * [items] in the order these rows show them: a drag from a day's hero to the photo under it takes
 * those two, not every photo between their times. The list itself where no day has a hero.
 * The first screens' rows, there before the whole library's, hold for their own photos too.
 */
internal fun <T> RatioLayout.inReadingOrder(items: List<T>): List<T> =
    if (!hasHeroes || mediaCount > items.size) items else ReadingOrder(items, this)

private class ReadingOrder<T>(val library: List<T>, private val rows: RatioLayout) : AbstractList<T>() {
    override val size: Int get() = library.size
    override fun get(index: Int): T = library[rows.mediaAtPlace(index)]
}

/** The very list that [inReadingOrder] was asked about, for what compares it with the list of the grid. */
internal fun <T> List<T>.inLibraryOrder(): List<T> = (this as? ReadingOrder<T>)?.library ?: this
