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
    fun bottomPx(index: Int): Long = top[index] + header[index].code + height[index]
    fun startsDayGroup(index: Int): Boolean = flags[index].toInt() and DAY_START != 0

    private fun heroAt(row: Int): Int {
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

        fun add(row: RatioRow) {
            require(size == 0 || row.firstMediaIndex == first[0] + photos) {
                "Row $size starts at ${row.firstMediaIndex}, not at ${first[0] + photos}" }
            if (size == first.size) grow()
            if (photos + row.mediaCount > widths.size)
                widths = widths.copyOf(maxOf(photos + row.mediaCount, widths.size + widths.size / 2))
            first[size] = row.firstMediaIndex
            top[size] = row.topPx
            height[size] = row.heightPx
            header[size] = char(row.headerPx)
            leading[size] = char(row.leadingPx)
            flags[size] = ((if (row.spansFullWidth) FULL_WIDTH else 0) or
                (if (row.startsDayGroup) DAY_START else 0)).toByte()
            for (width in row.cellWidthsPx) widths[photos++] = char(width)
            row.day?.let { dayRows += size; days += it }
            if (row.isHero || row.heroIndex != (heroes.lastOrNull() ?: -1)) { heroFrom += size; heroes += row.heroIndex }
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

        fun build(): RatioRows = RatioRows(size, first.copyOf(size), top.copyOf(size), height.copyOf(size),
            header.copyOf(size), leading.copyOf(size), flags.copyOf(size), widths.copyOf(photos),
            dayRows.toIntArray(), days.toTypedArray(), heroFrom.toIntArray(), heroes.toIntArray())
    }

    companion object {
        private const val FULL_WIDTH = 1
        private const val DAY_START = 2

        /** [rows] as they are, packed unless they already were. */
        internal fun of(rows: List<RatioRow>): RatioRows = rows as? RatioRows
            ?: Builder(rows.size, rows.sumOf { it.mediaCount }).apply { rows.forEach(::add) }.build()
    }
}
