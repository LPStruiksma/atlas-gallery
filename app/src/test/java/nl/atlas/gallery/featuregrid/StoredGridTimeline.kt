package nl.atlas.gallery.featuregrid

/**
 * The grid timeline as it was before PERF-MEM-1 (#2580): a slot, a position and a row kept for
 * everything. The references in these tests build it, so the calculated one is held against it.
 */
internal class StoredGridTimeline(
    val slots: List<TimelineSlot>,
    val mediaEntryPositions: IntArray,
    val headers: List<TimelineHeaderPosition>,
    val grouped: Boolean
) {
    val mediaCount: Int get() = mediaEntryPositions.size

    fun entryForMedia(index: Int): Int = mediaEntryPositions[index]

    fun bubbleForEntry(entryIndex: Int): String? {
        if (!grouped || entryIndex !in slots.indices || headers.isEmpty()) return null
        var lo = 0
        var hi = headers.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (headers[mid].entryIndex <= entryIndex) lo = mid else hi = mid - 1
        }
        return headers[lo].header.label
    }

    fun mediaIndexAtOrBeforeSlot(slotIndex: Int): Int? {
        if (mediaCount == 0) return null
        val at = mediaEntryPositions.binarySearch(slotIndex.coerceIn(0, slots.lastIndex))
        return if (at >= 0) at else (-at - 1).coerceIn(0, mediaEntryPositions.lastIndex)
    }

    class Rows(val rows: List<TimelineVisualRow>, val slotToRow: IntArray, val heightPx: Long)

    fun rows(columns: Int, viewport: GridViewportGeometry, headerHeightPx: Int): Rows {
        val rows = ArrayList<TimelineVisualRow>()
        val slotToRow = IntArray(slots.size)
        val photoHeightPx = viewport.cellSidePx(columns)
        var position = 0
        var top = 0L
        while (position < slots.size) {
            val header = slots[position] is TimelineSlot.Header
            var span = 1
            if (!header) while (span < columns && position + span < slots.size &&
                slots[position + span] is TimelineSlot.Media) span++
            val height = if (header) headerHeightPx else photoHeightPx
            for (i in position until position + span) slotToRow[i] = rows.size
            rows.add(TimelineVisualRow(position, span, top, height, header))
            top += height.toLong() + viewport.gapPx
            position += span
        }
        return Rows(rows, slotToRow, if (rows.isEmpty()) 0L else top - viewport.gapPx)
    }

    companion object {
        /** Photos in groups of these sizes, each under a header but the [headless] first ones. */
        fun of(headless: Int, groups: List<Int>): StoredGridTimeline {
            val slots = ArrayList<TimelineSlot>()
            val positions = ArrayList<Int>()
            val headers = ArrayList<TimelineHeaderPosition>()
            fun photos(count: Int) = repeat(count) {
                val media = positions.size
                positions.add(slots.size)
                slots.add(TimelineSlot.Media("media:$media", media))
            }
            photos(headless)
            for (size in groups) {
                val header = TimelineSlot.Header("header:${headers.size}", "Group ${headers.size}", positions.size, size)
                headers.add(TimelineHeaderPosition(slots.size, header))
                slots.add(header)
                photos(size)
            }
            return StoredGridTimeline(slots, positions.toIntArray(), headers, grouped = groups.isNotEmpty())
        }
    }
}

/** [GridTimelineIndex.entryForMedia] of every photo. */
internal fun GridTimelineIndex.entries(): IntArray = IntArray(mediaCount) { entryForMedia(it) }
