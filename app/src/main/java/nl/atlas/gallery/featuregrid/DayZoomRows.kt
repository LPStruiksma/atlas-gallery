package nl.atlas.gallery.featuregrid

import kotlin.math.roundToInt

/**
 * BRAND-L8 (#661): the three day stops of the approved Pictures ladder
 * (1 / ~3 / ~4 real-ratio, then 7 / 12 / 28 squares). Every photo keeps its
 * real shape: no crop, no letterbox. Geometry matches the pre-build sheet
 * (`tools/design/lapis_screens.py`: `original_layout`, `day_layout` and
 * `lapis_kit.justified_rows`), in physical pixels.
 */
fun GalleryZoomStop.isDayStop(): Boolean =
    this == GalleryZoomStop.ORIGINAL || this == GalleryZoomStop.LARGE ||
        this == GalleryZoomStop.MEDIUM

/** Row height target of a justified day stop, in dp; null for ORIGINAL and squares. */
fun GalleryZoomStop.dayRowTargetDp(): Float? = when (this) {
    GalleryZoomStop.LARGE -> DAY_LARGE_ROW_DP
    GalleryZoomStop.MEDIUM -> DAY_MEDIUM_ROW_DP
    else -> null
}

const val DAY_LARGE_ROW_DP = 118f
const val DAY_MEDIUM_ROW_DP = 86f

/** Tallest ORIGINAL photo; a taller portrait keeps its ratio and is centred narrower. */
const val DAY_ORIGINAL_MAX_DP = 520f

/** A row of a justified day stop that a panorama interrupts may grow this much past target. */
internal const val DAY_PARTIAL_ROW_GROWTH = 1.25

/** Hard cap on photos in one row, so every tile keeps at least one physical pixel. */
internal const val DAY_MAX_ITEMS_PER_ROW = 16

/** Same media identity as [RatioMedia], plus the local calendar day that groups it. */
data class DayMedia(
    val key: String,
    val displayAspectRatio: Float?,
    /** Epoch day in the device zone, or null when the active sort has no dates. */
    val day: Long?,
    val isVideo: Boolean = false,
    /** [DayHeroes] chose it to open its day. */
    val chosen: Boolean = false
)

/** EDITORIAL-1 (#2028): a day with this many photos opens with one of them large. Videos do not count. */
const val DAY_HERO_MIN_PHOTOS = 20
const val DAY_HERO_LARGE_DP = 228f
const val DAY_HERO_MEDIUM_DP = 180f

/** Wider than this (a phone on its side, a tablet) the hero would be a slit: the day keeps to its rows. */
const val DAY_HERO_MAX_WIDTH_DP = 500f

/** EDITORIAL.md: the page's side margin and a photo's corner in day zoom. */
const val DAY_INSET_DP = 16f
const val DAY_CORNER_DP = 4f

/** Below this a window has no room for margins beside its photos. */
private const val DAY_INSET_MIN_WIDTH_DP = 240f

/** Hero height of a day stop, in dp; null where every photo already is as wide as the page. */
fun GalleryZoomStop.dayHeroDp(): Float? = when (this) {
    GalleryZoomStop.LARGE -> DAY_HERO_LARGE_DP
    GalleryZoomStop.MEDIUM -> DAY_HERO_MEDIUM_DP
    else -> null
}

/**
 * The photo that opens a big day: the one [DayHeroes] chose, and until it has chosen the first one lying
 * on its side (a very wide panorama would lose most of itself in the hero's frame), else the day's first.
 */
internal fun dayHeroIndex(items: List<DayMedia>, start: Int, end: Int): Int {
    var first = -1
    var onItsSide = -1
    for (index in start until end) {
        val media = items[index]
        if (media.isVideo) continue
        if (media.chosen) return index
        if (first < 0) first = index
        if (onItsSide < 0 && liesOnItsSide(media.displayAspectRatio)) onItsSide = index
    }
    return if (onItsSide >= 0) onItsSide else first
}

data class DayLayoutOptions(
    val stop: GalleryZoomStop,
    val viewportWidthPx: Int,
    val viewportHeightPx: Int,
    val gapPx: Int,
    /** Justified stops: the row height the packer aims for. */
    val targetRowHeightPx: Int,
    /** ORIGINAL: the tallest photo before it is centred narrower. */
    val originalMaxHeightPx: Int,
    /** Height of a day heading band; 0 draws none. */
    val dayHeaderPx: Int,
    /** Blank page either side of the photos. */
    val insetPx: Int = 0,
    /** Height of a big day's first photo; 0 where no day has one. */
    val heroHeightPx: Int = 0
) {
    init {
        require(stop.isDayStop())
        require(canPlanRatioViewport(viewportWidthPx, viewportHeightPx, insetPx, gapPx))
        require(targetRowHeightPx > 0 && originalMaxHeightPx > 0 && dayHeaderPx >= 0 && heroHeightPx >= 0)
    }

    /**
     * The shared row/scroll model carries a plain options value; its
     * maxRowHeight bounds the tallest row this plan can produce.
     */
    fun asRatioOptions(): RatioLayoutOptions = RatioLayoutOptions(
        viewportWidthPx, viewportHeightPx, horizontalInsetPx = insetPx, gapPx = gapPx,
        targetRowHeightPx = targetRowHeightPx,
        maxRowHeightPx = maxOf(targetRowHeightPx, originalMaxHeightPx, heroHeightPx,
            (targetRowHeightPx * DAY_PARTIAL_ROW_GROWTH).roundToInt()),
        maxItemsPerRow = DAY_MAX_ITEMS_PER_ROW
    )
}

fun dayLayoutOptions(
    stop: GalleryZoomStop,
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    density: Float,
    dayHeaderPx: Int
): DayLayoutOptions {
    require(density.isFinite() && density > 0f)
    fun dp(value: Float) = (value * density).roundToInt().coerceAtLeast(1)
    val inset = if (viewportWidthPx >= dp(DAY_INSET_MIN_WIDTH_DP)) dp(DAY_INSET_DP) else 0
    val contentWidth = viewportWidthPx - 2 * inset
    return DayLayoutOptions(
        stop, viewportWidthPx, viewportHeightPx,
        gapPx = dp(RATIO_GAP_DP),
        targetRowHeightPx = dp(stop.dayRowTargetDp() ?: DAY_LARGE_ROW_DP),
        originalMaxHeightPx = dp(DAY_ORIGINAL_MAX_DP),
        dayHeaderPx = dayHeaderPx,
        insetPx = inset,
        heroHeightPx = stop.dayHeroDp()?.takeIf { dayHeaderPx > 0 && contentWidth <= dp(DAY_HERO_MAX_WIDTH_DP) }
            ?.let(::dp) ?: 0
    )
}

private fun safeRatio(value: Float?): Double {
    val candidate = value?.toDouble()
    return if (candidate == null || !candidate.isFinite() || candidate <= 0.0) 1.0
    else candidate.coerceIn(0.08, 16.0)
}

/**
 * Lays out [items] in source order. A new day starts a new row with a
 * heading above it. Within a day:
 *
 * - LARGE / MEDIUM, with [DAY_HERO_MIN_PHOTOS] photos or more: first one photo ([dayHeroIndex]) as wide
 *   as the page at [DayLayoutOptions.heroHeightPx], cropped to that frame; the others follow in order.
 * - ORIGINAL: one photo per row, full width; a photo taller than
 *   [DayLayoutOptions.originalMaxHeightPx] is that tall and centred narrower.
 * - LARGE / MEDIUM: rows fill the width exactly at a height at or below the
 *   target, each tile at its own ratio. A panorama wider than a row at target
 *   height gets a full-width row of its own (shorter than target). The last
 *   row of a day stays at target height and is left-aligned, never stretched.
 *
 * Tile widths are whole pixels whose sum is exact; a tile's ratio differs
 * from the photo's only by that rounding (under one pixel per side).
 */
fun planDayRows(
    items: List<DayMedia>,
    options: DayLayoutOptions,
    cancellationCheckpoint: (() -> Unit)? = null
): RatioLayout = planDayRowsInternal(items, options, null, cancellationCheckpoint)

/**
 * Exact prefix of the full plan: the first [STARTUP_SCREENS] screens, ending at a complete
 * row, so a flick before the full plan is there does not end at the first screen's bottom.
 * Supply a lazy indexed projection to avoid constructing the entire catalogue.
 * The result covers only its own mediaCount, not the full catalogue: callers
 * must not use it as the complete fast-scroll or whole-day selection index.
 */
internal fun planDayRowsFirstViewport(
    items: List<DayMedia>,
    options: DayLayoutOptions,
    cancellationCheckpoint: (() -> Unit)? = null
): RatioLayout = planDayRowsInternal(items, options,
    options.viewportHeightPx * STARTUP_SCREENS, cancellationCheckpoint)

/** Screens of rows planned before the whole library's rows are there. */
internal const val STARTUP_SCREENS = 4L

/** True when [full] starts with exactly these rows, which are not all of its photos yet. */
internal fun RatioLayout.beginsLike(full: RatioLayout): Boolean =
    options == full.options && mediaCount < full.mediaCount && rows.size <= full.rows.size &&
        rows.indices.all { rows[it] == full.rows[it] }

private fun planDayRowsInternal(
    items: List<DayMedia>,
    options: DayLayoutOptions,
    minimumContentHeightPx: Long?,
    cancellationCheckpoint: (() -> Unit)?
): RatioLayout {
    val shared = options.asRatioOptions()
    if (items.isEmpty()) return RatioLayout(emptyList(), shared, 0, 0)
    val whole = minimumContentHeightPx == null
    val rows = RatioRows.Builder(if (!whole) minOf(items.size, 32)
        else if (options.stop == GalleryZoomStop.ORIGINAL) items.size else items.size / 2,
        if (whole) items.size else minOf(items.size, 128))
    val width = options.viewportWidthPx - 2 * options.insetPx
    val gap = options.gapPx
    val target = options.targetRowHeightPx.toDouble()
    val ratios = DoubleArray(DAY_MAX_ITEMS_PER_ROW)
    var top = 0L
    var offset = 0
    var previousDay: Long? = null
    var first = true
    // The hero of the day being laid out, or -1; its place in reading order is the day's first.
    var hero = -1
    var group: DayGroup? = null
    var groupMonth: java.time.YearMonth? = null

    // The photo at a place in reading order, at or after the day's first.
    fun at(place: Int): DayMedia = items[if (place <= hero) place - 1 else place]

    // Reads the whole day once: what its lede says and which photo opens it.
    fun openDay(start: Int, day: Long) {
        var end = start
        var videos = 0
        while (end < items.size) {
            val media = items[end]
            if (media.day != day) break
            if (media.isVideo) videos++
            end++
        }
        val photos = end - start - videos
        val month = java.time.YearMonth.from(java.time.LocalDate.ofEpochDay(day))
        group = DayGroup(photos, videos, newMonth = groupMonth.let { it != null && it != month })
        groupMonth = month
        if (options.heroHeightPx > 0 && photos >= DAY_HERO_MIN_PHOTOS) hero = dayHeroIndex(items, start, end)
    }

    fun emit(start: Int, count: Int, height: Int, widths: IntArray, leading: Int) {
        val day = items[start].day
        val startsDayGroup = first || day != previousDay
        val header = if (day != null && startsDayGroup) options.dayHeaderPx else 0
        val used = widths.sum() + gap * (count - 1)
        rows.add(RatioRow(start, count, top, height, widths.asList(),
            spansFullWidth = leading == 0 && used == width, headerPx = header, leadingPx = leading,
            startsDayGroup = startsDayGroup, day = if (header > 0) group else null, heroIndex = hero))
        top += header.toLong() + height + gap
        previousDay = day
        first = false
    }

    // Whole-pixel widths for [count] ratios at [height] that sum to [total].
    fun widthsFor(count: Int, sum: Double, total: Int): IntArray {
        val out = IntArray(count)
        var used = 0
        var cumulative = 0.0
        for (j in 0 until count) {
            cumulative += ratios[j]
            val wanted = if (j == count - 1) total else (total * cumulative / sum).roundToInt()
            val next = (wanted - used).coerceIn(1, total - used - (count - j - 1))
            out[j] = next
            used += next
        }
        return out
    }

    // A row that does not fill the width: each tile at height × ratio, left-aligned.
    fun emitPartial(start: Int, count: Int, sum: Double, maxHeight: Double) {
        val available = width - gap * (count - 1)
        val height = minOf(maxHeight, available / sum).roundToInt().coerceAtLeast(1)
        val total = (sum * height).roundToInt().coerceIn(count, available)
        emit(start, count, height, widthsFor(count, sum, total), 0)
    }

    while (offset < items.size) {
        // Stop only between complete rows, with full-list lookahead preserved.
        if (minimumContentHeightPx != null && top - gap >= minimumContentHeightPx) break
        if ((offset and 1023) == 0) cancellationCheckpoint?.invoke()
        val day = items[offset].day
        if (first || day != previousDay) {
            hero = -1
            group = null
            if (day != null && options.dayHeaderPx > 0) openDay(offset, day)
            if (hero >= 0) {
                emit(offset, 1, options.heroHeightPx, intArrayOf(width), 0)
                offset++
                continue
            }
        }
        if (options.stop == GalleryZoomStop.ORIGINAL) {
            val ratio = safeRatio(items[offset].displayAspectRatio)
            var height = (width / ratio).roundToInt().coerceAtLeast(1)
            var cell = width
            if (height > options.originalMaxHeightPx) {
                height = options.originalMaxHeightPx
                cell = (height * ratio).roundToInt().coerceIn(1, width)
            }
            emit(offset, 1, height, intArrayOf(cell), (width - cell) / 2)
            offset++
            continue
        }
        // One justified row: stop at the day boundary, a full row, or a panorama.
        var count = 0
        var sum = 0.0
        var closed = false
        while (offset + count < items.size && items[offset + count].day == day) {
            val ratio = safeRatio(at(offset + count).displayAspectRatio)
            if (ratio * target >= width) {
                // Panorama: flush what is pending, then give it the whole row.
                if (count == 0) {
                    ratios[0] = ratio
                    val height = (width / ratio).roundToInt().coerceAtLeast(1)
                    emit(offset, 1, height, intArrayOf(width), 0)
                    count = 1
                    closed = true
                }
                break
            }
            // Every tile needs a physical pixel: a narrow window ends the row early.
            if (count > 0 && width - gap * count < count + 1) {
                val available = width - gap * (count - 1)
                emit(offset, count, (available / sum).roundToInt().coerceAtLeast(1),
                    widthsFor(count, sum, available), 0)
                closed = true
                break
            }
            ratios[count] = ratio
            sum += ratio
            count++
            val available = width - gap * (count - 1)
            if (sum * target >= available || count == DAY_MAX_ITEMS_PER_ROW) {
                val height = (available / sum).roundToInt().coerceAtLeast(1)
                emit(offset, count, height, widthsFor(count, sum, available), 0)
                closed = true
                break
            }
        }
        if (!closed) {
            check(count > 0)
            val interrupted = offset + count < items.size && items[offset + count].day == day
            // Before a panorama the row may grow a little to fill; at a day's end it stays at target.
            emitPartial(offset, count, sum,
                if (interrupted) target * DAY_PARTIAL_ROW_GROWTH else target)
        }
        offset += count
    }
    cancellationCheckpoint?.invoke()
    return RatioLayout(rows.build(), shared, offset, top - gap)
}

/** Local calendar day of a capture time, or null for a missing or impossible time. */
fun epochDayOrNull(millis: Long, zone: java.time.ZoneId): Long? {
    if (millis <= 0L) return null
    return try {
        java.time.Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toEpochDay()
    } catch (_: java.time.DateTimeException) {
        null
    }
}

/**
 * Day heading of the sheet ("Saturday 14 November"); the year is added only
 * outside the current year, as on the month headings.
 */
fun dayHeadingLabel(
    epochDay: Long,
    today: java.time.LocalDate,
    locale: java.util.Locale
): String {
    val date = java.time.LocalDate.ofEpochDay(epochDay)
    if (date == today) return "Today"
    if (date == today.minusDays(1)) return "Yesterday"
    val pattern = if (date.year == today.year) "EEEE d MMMM" else "EEEE d MMMM yyyy"
    return java.time.format.DateTimeFormatter.ofPattern(pattern, locale).format(date)
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
}

/** Fast-scroll fraction of the first visible row: 0 at the top, 1 at the end. */
fun dayRowsThumbFraction(firstVisibleRow: Int, rowCount: Int, atEnd: Boolean): Float = when {
    rowCount <= 1 -> 0f
    atEnd -> 1f
    else -> (firstVisibleRow.toFloat() / (rowCount - 1)).coerceIn(0f, 1f)
}

/** Row a fast-scroll fraction points at. */
fun dayRowsRowAt(fraction: Float, rowCount: Int): Int {
    if (rowCount <= 0) return 0
    val f = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    return (f * (rowCount - 1)).roundToInt().coerceIn(0, rowCount - 1)
}

/** All media in the headed row's day group, even when the next group has no heading. */
fun RatioLayout.dayMediaRange(headedRow: Int): IntRange {
    var last = headedRow
    while (last + 1 < rows.size && !rows.startsDayGroup(last + 1)) last++
    return rows.first(headedRow) until rows.end(last)
}

/** Toggle only the media of the selected day, preserving every unrelated selection. */
internal fun <T> toggleDaySelection(selected: Set<T>, day: List<T>): Set<T> =
    if (day.all { it in selected }) selected - day.toSet() else selected + day

/** Month of the active sort timestamp in the device calendar, not UTC. */
internal fun dayRowsMonthLabel(
    millis: Long, zone: java.time.ZoneId, locale: java.util.Locale
): String = java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", locale)
    .format(java.time.Instant.ofEpochMilli(millis).atZone(zone))
