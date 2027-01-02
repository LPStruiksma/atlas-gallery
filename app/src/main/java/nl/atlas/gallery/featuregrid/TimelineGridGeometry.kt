package nl.atlas.gallery.featuregrid

import kotlin.math.abs
import kotlin.math.roundToLong

/** A full-width header or a single row of 1..columns photos. */
data class TimelineVisualRow(
    val firstSlotIndex: Int,
    val slotCount: Int,
    val topPx: Long,
    val heightPx: Int,
    val header: Boolean
)

data class TimelineScrollTarget(
    val firstSlotIndex: Int,
    val firstSlotScrollOffsetPx: Int,
    val clampedByBounds: Boolean
)

/**
 * One frozen catalogue, grouping and grid width; does not decode or retain image bytes.
 *
 * PERF-MEM-1 (#2580): only where each group starts is kept. Inside a group every row is as high
 * as the next and full but the last, so a row follows from its number; no object or number per row.
 */
class TimelineGridGeometry internal constructor(
    val timeline: GridTimelineIndex,
    val viewport: GridViewportGeometry,
    val columns: Int,
    private val headerHeightPx: Int
) {
    private val photoHeightPx = viewport.cellSidePx(columns)
    // Group 0 is what stands above the first header, mostly nothing; group k is header k - 1 and its photos.
    private val groupSlot = IntArray(timeline.headers.size + 1)
    private val groupRow = IntArray(timeline.headers.size + 1)
    private val groupTop = LongArray(timeline.headers.size + 1)
    private val rowCount: Int
    val heightPx: Long

    init {
        var row = 0
        var top = 0L
        for (group in groupSlot.indices) {
            groupSlot[group] = if (group == 0) 0 else timeline.headers[group - 1].entryIndex
            groupRow[group] = row
            groupTop[group] = top
            val header = if (group == 0) 0 else 1
            val photos = groupEnd(group) - groupSlot[group] - header
            val photoRows = (photos + columns - 1) / columns
            row += header + photoRows
            top += header * (headerHeightPx.toLong() + viewport.gapPx) +
                photoRows * (photoHeightPx.toLong() + viewport.gapPx)
        }
        rowCount = row
        heightPx = if (row == 0) 0L else top - viewport.gapPx
    }

    private fun groupEnd(group: Int): Int =
        if (group < timeline.headers.size) timeline.headers[group].entryIndex else timeline.slotCount

    /** The last group that starts at or before [wanted]: an empty group 0 starts where group 1 does. */
    private fun IntArray.groupAt(wanted: Int): Int {
        var low = 0
        var high = lastIndex
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (this[mid] <= wanted) low = mid else high = mid - 1
        }
        return low
    }

    private fun photoRow(group: Int, number: Int): TimelineVisualRow {
        val header = if (group == 0) 0 else 1
        val first = groupSlot[group] + header + number * columns
        return TimelineVisualRow(first, minOf(columns, groupEnd(group) - first),
            groupTop[group] + header * (headerHeightPx.toLong() + viewport.gapPx) +
                number * (photoHeightPx.toLong() + viewport.gapPx),
            photoHeightPx, header = false)
    }

    private fun headerRow(group: Int): TimelineVisualRow =
        TimelineVisualRow(groupSlot[group], 1, groupTop[group], headerHeightPx, header = true)

    /** Top to bottom; an entry is made when it is asked for. */
    val rows: List<TimelineVisualRow> = object : AbstractList<TimelineVisualRow>(), RandomAccess {
        override val size: Int get() = rowCount
        override fun get(index: Int): TimelineVisualRow {
            if (index !in 0 until rowCount) throw IndexOutOfBoundsException("row $index of $rowCount")
            val group = groupRow.groupAt(index)
            val inGroup = index - groupRow[group]
            return when {
                group == 0 -> photoRow(group, inGroup)
                inGroup == 0 -> headerRow(group)
                else -> photoRow(group, inGroup - 1)
            }
        }
    }

    /** Column (0-based) of [mediaIndex]'s tile inside its photo row. */
    fun columnOfMedia(mediaIndex: Int): Int {
        val slotIndex = timeline.entryForMedia(mediaIndex)
        return slotIndex - rowForSlot(slotIndex).firstSlotIndex
    }

    /** The visual row holding [slotIndex] (a header row or a photo row). */
    fun rowForSlot(slotIndex: Int): TimelineVisualRow {
        if (slotIndex !in 0 until timeline.slotCount)
            throw IndexOutOfBoundsException("slot $slotIndex of ${timeline.slotCount}")
        val group = groupSlot.groupAt(slotIndex)
        val inGroup = slotIndex - groupSlot[group]
        return when {
            group == 0 -> photoRow(group, inGroup / columns)
            inGroup == 0 -> headerRow(group)
            else -> photoRow(group, (inGroup - 1) / columns)
        }
    }

    /** The photo row holding [mediaIndex]'s tile. */
    fun rowOfMedia(mediaIndex: Int): TimelineVisualRow = rowForSlot(timeline.entryForMedia(mediaIndex))

    /**
     * Target the actual media slot's row, even if preceding headers change row counts. [paddingPx]: the grid's own,
     * above and below. [viewportHeightPx]: what the page is high now, when that is not what it was planned at.
     */
    fun targetMedia(mediaIndex: Int, fractionInsidePhotoY: Float, focusYPx: Float, paddingPx: Int = 0,
        viewportHeightPx: Int = viewport.heightPx): TimelineScrollTarget {
        require(fractionInsidePhotoY.isFinite() && focusYPx.isFinite())
        val focusedRow = rowOfMedia(mediaIndex)
        check(!focusedRow.header)
        val wanted = focusedRow.topPx.toDouble() +
            focusedRow.heightPx * fractionInsidePhotoY.coerceIn(0f, 1f).toDouble() - focusYPx.toDouble()
        val maxScroll = (heightPx + paddingPx - viewportHeightPx).coerceAtLeast(0L)
        val bounded = wanted.coerceIn(0.0, maxScroll.toDouble()).roundToLong()
        return scrolledTo(bounded, clampedByBounds = abs(wanted - bounded) > .501)
    }

    /**
     * VIEW-R2 (#2241): the scroll that puts [mediaIndex]'s row top at [topPx], the
     * height the user left it at. Not clamped at the end of the list: only the lazy
     * grid knows its padding (header, bottom bar), and it corrects an overscroll itself.
     */
    fun placeMedia(mediaIndex: Int, topPx: Int): TimelineScrollTarget {
        val wanted = rowOfMedia(mediaIndex).topPx - topPx
        return scrolledTo(wanted.coerceAtLeast(0L), clampedByBounds = wanted < 0L)
    }

    private fun scrolledTo(scrollPx: Long, clampedByBounds: Boolean): TimelineScrollTarget {
        var lo = 0
        var hi = rows.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (rows[mid].topPx <= scrollPx) lo = mid else hi = mid - 1
        }
        return TimelineScrollTarget(
            firstSlotIndex = rows[lo].firstSlotIndex,
            firstSlotScrollOffsetPx = (scrollPx - rows[lo].topPx).toInt(),
            clampedByBounds = clampedByBounds
        )
    }
}

/**
 * Compose contract: LazyVerticalGrid(Fixed(columns)) with header span=maxLineSpan,
 * one header height [headerHeightPx], vertical gap [viewport.gapPx], horizontal
 * padding [viewport.horizontalInsetPx], and zero vertical content padding.
 *
 * This exact row model is REQUIRED before headers and pinch can be combined: a
 * naïve index/columns scroll calculation drifts by every inserted header row.
 */
fun planTimelineVisualRows(
    timeline: GridTimelineIndex,
    columns: Int,
    viewport: GridViewportGeometry,
    headerHeightPx: Int,
    cancellationCheckpoint: (() -> Unit)? = null
): TimelineGridGeometry {
    require(columns > 0 && headerHeightPx > 0)
    require(timeline.mediaCount == viewport.itemCount)
    cancellationCheckpoint?.invoke()
    return TimelineGridGeometry(timeline, viewport, columns, headerHeightPx)
}
