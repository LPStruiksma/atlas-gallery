package nl.atlas.gallery.featuregrid

/**
 * The rows of one [RatioLayout], top to bottom, as plain numbers.
 *
 * PERF-MEM-1 (#2580): a row used to be an object with a list and an array of its own, about 100
 * bytes, and with one photo per row there are as many rows as photos. Here a row takes 21 bytes and
 * a photo two. A [RatioRow] is made when it is asked for; what looks through many rows asks for
 * the one number it needs.
 */
class RatioRows private constructor(
    override val size: Int,
    private val first: IntArray,
    private val top: LongArray,
    private val height: IntArray,
    private val header: CharArray,
    private val leading: CharArray,
    private val flags: ByteArray,
    /** One per photo, in reading order: a row's cells stand from its first place on. */
    private val widths: CharArray,
    /** The rows with a day lede, and what each says. */
    private val dayRows: IntArray,
    private val days: Array<DayGroup>,
    /** From which row on which hero holds, -1 for none. Empty without heroes. */
    private val heroFrom: IntArray,
    private val heroes: IntArray
) : AbstractList<RatioRow>(), RandomAccess {

    /** Rows that hold a hero, top to bottom. */
    internal val heroRows: IntArray = heroFrom.filterIndexed { at, row -> heroes[at] >= 0 && startsDayGroup(row) }.toIntArray()

    override fun get(index: Int): RatioRow {
        if (index !in 0 until size) throw IndexOutOfBoundsException("row $index of $size")
        val from = first[index] - first[0]
        return RatioRow(
            firstMediaIndex = first[index], mediaCount = end(index) - first[index],
            topPx = top[index], heightPx = height[index],
            cellWidthsPx = IntArray(end(index) - first[index]) { widths[from + it].code }.asList(),
            spansFullWidth = flags[index].toInt() and FULL_WIDTH != 0,
            headerPx = header[index].code, leadingPx = leading[index].code,
            startsDayGroup = startsDayGroup(index),
            day = dayRows.binarySearch(index).let { if (it < 0) null else days[it] },
            heroIndex = heroAt(index))
    }

    /** [RatioRow.firstMediaIndex] of row [index]. */
    fun first(index: Int): Int = first[index]
    /** The place after the last photo of row [index]. */
    fun end(index: Int): Int = if (index + 1 < size) first[index + 1] else first[0] + widths.size
    /** [RatioRow.topPx] of row [index]. */
    fun topPx(index: Int): Long = top[index]
    /** Where the photos of row [index] end, without the gap below them. */
    fun bottomPx(index: Int): Long = cellsTopPx(index) + height[index]
    internal fun cellsTopPx(index: Int): Long = top[index] + header[index].code
    internal fun heightPx(index: Int): Int = height[index]
    fun startsDayGroup(index: Int): Boolean = flags[index].toInt() and DAY_START != 0

    internal fun heroAt(row: Int): Int {
        if (heroFrom.isEmpty()) return -1
        val at = heroFrom.binarySearch(row)
        return if (at >= 0) heroes[at] else if (at == -1) -1 else heroes[-at - 2]
    }

    /** Takes rows top to bottom, each starting at the place where the one above it ends. */
    internal class Builder(expectedRows: Int, expectedPhotos: Int) {
        private var first = IntArray(expectedRows.coerceAtLeast(1))
        private var top = LongArray(first.size)
        private var height = IntArray(first.size)
        private var header = CharArray(first.size)
        private var leading = CharArray(first.size)
        private var flags = ByteArray(first.size)
        private var widths = CharArray(expectedPhotos.coerceAtLeast(1))
        private val dayRows = ArrayList<Int>()
        private val days = ArrayList<DayGroup>()
        private val heroFrom = ArrayList<Int>()
        private val heroes = ArrayList<Int>()
        private var size = 0
        private var photos = 0

        fun add(start: Int, y: Long, heightPx: Int, cells: IntArray, full: Boolean,
                headerPx: Int = 0, leadingPx: Int = 0, startsDay: Boolean = false,
                day: DayGroup? = null, hero: Int = -1) {
            require(size == 0 || start == first[0] + photos) {
                "Row $size starts at $start, not at ${first[0] + photos}" }
            require(heightPx > 0 && cells.isNotEmpty())
            if (size == first.size) grow()
            if (photos + cells.size > widths.size)
                widths = widths.copyOf(maxOf(photos + cells.size, widths.size + widths.size / 2))
            first[size] = start
            top[size] = y
            height[size] = heightPx
            header[size] = char(headerPx)
            leading[size] = char(leadingPx)
            flags[size] = ((if (full) FULL_WIDTH else 0) or (if (startsDay) DAY_START else 0)).toByte()
            for (width in cells) {
                require(width > 0)
                widths[photos++] = char(width)
            }
            if (day != null) { dayRows += size; days += day }
            if ((startsDay && hero >= 0) || hero != (heroes.lastOrNull() ?: -1)) {
                heroFrom += size
                heroes += hero
            }
            size++
        }

        private fun grow() {
            val room = size + size / 2 + 16
            first = first.copyOf(room)
            top = top.copyOf(room)
            height = height.copyOf(room)
            header = header.copyOf(room)
            leading = leading.copyOf(room)
            flags = flags.copyOf(room)
        }

        private fun char(px: Int): Char {
            require(px in 0..Char.MAX_VALUE.code) { "$px px on a page" }
            return px.toChar()
        }

        fun build(): RatioRows = RatioRows(size,
            if (size == first.size) first else first.copyOf(size),
            if (size == top.size) top else top.copyOf(size),
            if (size == height.size) height else height.copyOf(size),
            if (size == header.size) header else header.copyOf(size),
            if (size == leading.size) leading else leading.copyOf(size),
            if (size == flags.size) flags else flags.copyOf(size),
            if (photos == widths.size) widths else widths.copyOf(photos),
            dayRows.toIntArray(), days.toTypedArray(), heroFrom.toIntArray(), heroes.toIntArray())
    }

    companion object {
        private const val FULL_WIDTH = 1
        private const val DAY_START = 2

        /** [rows] as they are, packed unless they already were. */
        internal fun of(rows: List<RatioRow>): RatioRows = rows as? RatioRows
            ?: Builder(rows.size, rows.sumOf { it.mediaCount }).apply {
                for (row in rows) add(row.firstMediaIndex, row.topPx, row.heightPx,
                    row.cellWidthsPx.toIntArray(), row.spansFullWidth, row.headerPx, row.leadingPx,
                    row.startsDayGroup, row.day, row.heroIndex)
            }.build()
    }
}
