package nl.atlas.gallery.featuregrid

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.DateTimeException
import java.util.BitSet
import java.util.Locale
import kotlin.math.roundToInt

/** Chronology is a capability of the current sort, not a property of every album. */
enum class TimelineSort { NEWEST, OLDEST, LARGEST, SMALLEST, RANDOM }
enum class TimelineBucket { DAY, MONTH, YEAR }

data class TimelineMedia(val key: String, val takenAtMillis: Long)

sealed interface TimelineSlot {
    val stableKey: String
    data class Header(
        override val stableKey: String,
        val label: String,
        val firstMediaIndex: Int,
        val mediaCount: Int,
        /** Said after [label], less loudly. */
        val detail: String? = null
    ) : TimelineSlot
    /**
     * A 250k-item catalog must not eagerly allocate 250k "media:" strings. Keep
     * the source key until a slot is actually displayed / compared by key.
     *
     * The public constructor and data-class-style API are retained for callers
     * that construct, destructure, copy, or compare Media slots themselves.
     * Only the internal factory stores an unprefixed key. The volatile flag
     * publishes the cached value safely to readers on other threads.
     */
    class Media private constructor(
        private var storedKey: String,
        val mediaIndex: Int,
        @Volatile private var needsPrefix: Boolean,
        /**
         * PERF-6 (#127): when set, the slot holds no key at all and asks the
         * catalogue for it on demand. A 250k index then retains no per-row
         * URI strings (they were ~100 bytes per item, kept for every cached
         * density plan); the key is read only on a viewer return.
         */
        private val keyAt: ((Int) -> String)? = null
    ) : TimelineSlot {
        constructor(stableKey: String, mediaIndex: Int) : this(stableKey, mediaIndex, false)

        override val stableKey: String
            get() {
                keyAt?.let { return "media:" + it(mediaIndex) }
                if (!needsPrefix) return storedKey
                return synchronized(this) {
                    if (needsPrefix) {
                        storedKey = "media:" + storedKey
                        needsPrefix = false
                    }
                    storedKey
                }
            }

        operator fun component1(): String = stableKey
        operator fun component2(): Int = mediaIndex

        fun copy(
            stableKey: String = this.stableKey,
            mediaIndex: Int = this.mediaIndex
        ): Media = Media(stableKey, mediaIndex)

        override fun equals(other: Any?): Boolean =
            this === other || (other is Media &&
                mediaIndex == other.mediaIndex && stableKey == other.stableKey)

        override fun hashCode(): Int = 31 * stableKey.hashCode() + mediaIndex

        override fun toString(): String =
            "Media(stableKey=$stableKey, mediaIndex=$mediaIndex)"

        companion object {
            internal fun fromMediaKey(key: String, mediaIndex: Int): Media =
                Media(key, mediaIndex, true)

            internal fun fromKeySource(keyAt: (Int) -> String, mediaIndex: Int): Media =
                Media("", mediaIndex, false, keyAt)
        }
    }
}

data class TimelineHeaderPosition(val entryIndex: Int, val header: TimelineSlot.Header)

/**
 * The full-span headers and the media between them, for one catalog generation.
 *
 * PERF-MEM-1 (#2580): only the headers are kept. Which slot holds which photo follows from
 * where the headers stand, so a library of 272,000 photos has no object, reference or number
 * per photo here; a plan for every zoom stop used to hold one of each.
 */
class GridTimelineIndex internal constructor(
    val mediaCount: Int,
    val headers: List<TimelineHeaderPosition>,
    val grouped: Boolean,
    private val mediaSlot: (Int) -> TimelineSlot.Media
) {
    /** The slots that hold a header, ascending. */
    private val headerEntries = IntArray(headers.size) { headers[it].entryIndex }
    /** The same slots for [isHeader], which a far jump asks for every slot on the way. */
    private val headerBits = BitSet()

    val slotCount: Int get() = mediaCount + headerEntries.size

    init {
        for (k in headerEntries.indices) {
            require(headerEntries[k] in k..mediaCount + k && (k == 0 || headerEntries[k] > headerEntries[k - 1])) {
                "Header $k at slot ${headerEntries[k]}" }
            headerBits.set(headerEntries[k])
        }
    }

    /** Headers and media as the grid shows them; an entry is made when it is asked for. */
    val slots: List<TimelineSlot> = object : AbstractList<TimelineSlot>(), RandomAccess {
        override val size: Int get() = slotCount
        override fun get(index: Int): TimelineSlot {
            if (index !in 0 until slotCount) throw IndexOutOfBoundsException("slot $index of $slotCount")
            val above = headersBefore(index)
            return if (isHeader(index)) headers[above].header else mediaSlot(index - above)
        }
    }

    fun isHeader(entryIndex: Int): Boolean = entryIndex >= 0 && headerBits.get(entryIndex)

    /** How many headers stand above slot [entryIndex]. O(log number of headers). */
    internal fun headersBefore(entryIndex: Int): Int {
        val at = headerEntries.binarySearch(entryIndex)
        return if (at >= 0) at else -at - 1
    }

    /** O(log number of headers). */
    fun entryForMedia(index: Int): Int {
        if (index !in 0 until mediaCount) throw IndexOutOfBoundsException("media $index of $mediaCount")
        var low = 0
        var high = headerEntries.size
        while (low < high) {
            val mid = (low + high) ushr 1
            // Header [mid] has this many media above it.
            if (headerEntries[mid] - mid <= index) low = mid + 1 else high = mid
        }
        return index + low
    }

    /** Scrubbing targets *media count*, not raw grid slots containing headers. */
    fun entryAtFraction(fraction: Float): Int? {
        if (mediaCount == 0 || !fraction.isFinite()) return null
        return entryForMedia(((mediaCount - 1).toDouble() * fraction.coerceIn(0f, 1f)).roundToInt())
    }

    /** Date bubble for a visible media entry. O(log number of headers). */
    fun bubbleForEntry(entryIndex: Int): String? {
        if (!grouped || entryIndex !in 0 until slotCount || headers.isEmpty()) return null
        val at = if (isHeader(entryIndex)) headersBefore(entryIndex) else headersBefore(entryIndex) - 1
        return headers[at.coerceAtLeast(0)].header.label
    }
}

/** No dependence on Samsung database types, Android, or unavailable proprietary date tables. */
fun buildGridTimelineIndex(
    items: List<TimelineMedia>,
    sort: TimelineSort,
    density: GridDensity,
    zone: ZoneId,
    locale: Locale = Locale.getDefault(),
    /**
     * #642 (spec GRID:T1-T2 "sparse single days merge"): when > 0, consecutive
     * days in the same month that each hold fewer photos than this (a part
     * row) share one header, "3–9 Nov" (current year), so their photos fill whole rows.
     * 0 keeps one header per day. Day headers only; months never merge.
     */
    mergeSparseDaysBelow: Int = 0,
    /** Sample once per index, in the viewing device's time zone. Injectable for tests. */
    clock: Clock = Clock.system(zone),
    cancellationCheckpoint: (() -> Unit)? = null
): GridTimelineIndex = buildGridTimelineIndexCore(items.size, { items[it].takenAtMillis },
    { index -> TimelineSlot.Media.fromMediaKey(items[index].key, index) },
    sort, density, zone, locale, mergeSparseDaysBelow, clock, cancellationCheckpoint)

/**
 * PERF-6 (#127): the same index straight from a catalogue, with no
 * TimelineMedia projection and no per-row key strings. [takenAtMillis] and
 * [keyAt] read item i of the caller's own immutable list, which the caller
 * already retains; media slots resolve their key through [keyAt] on demand.
 * Slots, headers, positions and keys equal those of the list overload.
 */
fun buildGridTimelineIndex(
    count: Int,
    takenAtMillis: (Int) -> Long,
    keyAt: (Int) -> String,
    sort: TimelineSort,
    density: GridDensity,
    zone: ZoneId,
    locale: Locale = Locale.getDefault(),
    mergeSparseDaysBelow: Int = 0,
    clock: Clock = Clock.system(zone),
    cancellationCheckpoint: (() -> Unit)? = null
): GridTimelineIndex {
    require(count >= 0)
    return buildGridTimelineIndexCore(count, takenAtMillis,
        { index -> TimelineSlot.Media.fromKeySource(keyAt, index) },
        sort, density, zone, locale, mergeSparseDaysBelow, clock, cancellationCheckpoint)
}

/** One heading and the [count] photos under it, from [first] on. */
class TimelineSection(val key: String, val label: String, val detail: String?, val first: Int, val count: Int)

/** #2530: the same index for headings that are no dates. [sections] follow each other and hold all [count] photos. */
fun buildSectionTimelineIndex(
    count: Int, keyAt: (Int) -> String, sections: List<TimelineSection>, cancellationCheckpoint: (() -> Unit)? = null
): GridTimelineIndex {
    val positions = IntArray(count)
    val slots = ArrayList<TimelineSlot>(count + sections.size)
    val headers = ArrayList<TimelineHeaderPosition>(sections.size)
    var next = 0
    for (section in sections) {
        require(section.first == next && section.count > 0) { "sections leave out or repeat photos at $next" }
        val header = TimelineSlot.Header("header:" + section.key, section.label, next, section.count, section.detail)
        headers.add(TimelineHeaderPosition(slots.size, header))
        slots.add(header)
        repeat(section.count) {
            if ((next and 1023) == 0) cancellationCheckpoint?.invoke()
            positions[next] = slots.size
            slots.add(TimelineSlot.Media.fromKeySource(keyAt, next))
            next++
        }
    }
    require(next == count) { "sections hold $next of $count photos" }
    return GridTimelineIndex(slots, positions, headers, grouped = true)
}

private fun buildGridTimelineIndexCore(
    count: Int,
    takenAt: (Int) -> Long,
    mediaSlot: (Int) -> TimelineSlot.Media,
    sort: TimelineSort,
    density: GridDensity,
    zone: ZoneId,
    locale: Locale,
    mergeSparseDaysBelow: Int,
    clock: Clock,
    cancellationCheckpoint: (() -> Unit)?
): GridTimelineIndex {
    val chronological = sort == TimelineSort.NEWEST || sort == TimelineSort.OLDEST
    // Fail closed on stale/asynchronously wrong sort: headers are incorrect unless
    // timestamps really are monotone in the *same* catalog publication.
    var ordered = chronological
    if (chronological) for (i in 1 until count) {
        if ((i and 1023) == 0) cancellationCheckpoint?.invoke()
        val prev = takenAt(i - 1)
        val next = takenAt(i)
        if ((sort == TimelineSort.NEWEST && next > prev) ||
            (sort == TimelineSort.OLDEST && next < prev)) { ordered = false; break }
    }
    val headers = ArrayList<TimelineHeaderPosition>()
    // Historical timezone offsets can move local midnight BACKWARD even while
    // UTC timestamps remain correctly sorted (e.g. St John's, 25 Oct 1987).
    // A calendar bucket may therefore occur in multiple disjoint runs. Compose
    // requires a distinct stable key for each *header occurrence*.
    val usedHeaderKeys = HashSet<String>()
    if (!ordered) {
        cancellationCheckpoint?.invoke()
        return GridTimelineIndex(count, headers, grouped = false, mediaSlot)
    }
    val bucket = when (density) {
        GridDensity.LARGE, GridDensity.MEDIUM -> TimelineBucket.DAY
        GridDensity.SMALL, GridDensity.MONTH -> TimelineBucket.MONTH
        GridDensity.YEAR -> TimelineBucket.YEAR
    }
    val today = LocalDate.now(clock.withZone(zone))
    val currentYear = today.year
    val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
    val shortDayFormat = DateTimeFormatter.ofPattern("d MMM", locale)
    val monthFormat = DateTimeFormatter.ofPattern("LLLL yyyy", locale)
    val shortMonthFormat = DateTimeFormatter.ofPattern("LLLL", locale)
    fun groupFor(timestamp: Long): Pair<String, String> {
        if (timestamp == 0L) return "unknown" to "Unknown date"
        val local = try { Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate() }
        catch (_: DateTimeException) { return "unknown" to "Unknown date" }
        return when (bucket) {
            TimelineBucket.DAY -> local.toString() to when (local) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> local.format(if (local.year == currentYear) shortDayFormat else dayFormat)
            }
            TimelineBucket.MONTH -> {
                // Extended ISO years can exceed four digits; do not substring(0, 7).
                local.withDayOfMonth(1).toString().dropLast(3) to
                    local.format(if (local.year == currentYear) shortMonthFormat else monthFormat)
            }
            TimelineBucket.YEAR -> local.year.toString() to local.year.toString()
        }
    }
    // Only headers need localized strings. A 150k-photo day may have a single
    // header: formatting every photo generated 150k short-lived Strings/Pairs.
    // The primitive bucket ordinal also avoids textual equality and makes
    // month/day comparisons allocation-free after the LocalDate calculation.
    val unknownBucket = Long.MIN_VALUE // outside LocalDate/YearMonth valid ranges
    fun bucketOrdinal(timestamp: Long): Long {
        if (timestamp == 0L) return unknownBucket
        val date = try { Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate() }
        catch (_: DateTimeException) { return unknownBucket }
        return when (bucket) {
            TimelineBucket.DAY -> date.toEpochDay()
            TimelineBucket.MONTH -> date.year.toLong() * 12L + date.monthValue.toLong()
            TimelineBucket.YEAR -> date.year.toLong()
        }
    }
    // Carry the first ordinal of the next run instead of converting the same
    // boundary timestamp again when the outer loop advances. The sparse-day
    // lookahead carries it forward as well. No O(n) ordinal cache is allocated.
    var cursor = 0
    var nextRunOrdinal = unknownBucket
    while (cursor < count) {
        if ((cursor and 1023) == 0) cancellationCheckpoint?.invoke()
        val timestamp = takenAt(cursor)
        // Run the cancellation callback before the first date conversion, as before.
        val ordinal = if (cursor == 0) bucketOrdinal(timestamp) else nextRunOrdinal
        val (groupKey, label) = groupFor(timestamp)
        var end = cursor + 1
        var afterRunOrdinal = unknownBucket
        while (end < count) {
            val candidateOrdinal = bucketOrdinal(takenAt(end))
            if (candidateOrdinal != ordinal) {
                afterRunOrdinal = candidateOrdinal
                break
            }
            if ((end and 1023) == 0) cancellationCheckpoint?.invoke()
            end++
        }
        var headerGroupKey = groupKey
        var headerLabel = label
        if (mergeSparseDaysBelow > 0 && bucket == TimelineBucket.DAY &&
            ordinal != unknownBucket && end - cursor < mergeSparseDaysBelow) {
            val firstDay = LocalDate.ofEpochDay(ordinal)
            var lastOrdinal = ordinal
            while (end < count) {
                val nextOrdinal = afterRunOrdinal
                if (nextOrdinal == unknownBucket) break
                val nextDay = LocalDate.ofEpochDay(nextOrdinal)
                if (nextDay.year != firstDay.year || nextDay.month != firstDay.month) break
                var nextEnd = end + 1
                var nextAfterOrdinal = unknownBucket
                while (nextEnd < count) {
                    val candidateOrdinal = bucketOrdinal(takenAt(nextEnd))
                    if (candidateOrdinal != nextOrdinal) {
                        nextAfterOrdinal = candidateOrdinal
                        break
                    }
                    // The old sparse lookahead had no in-run checkpoint.
                    if ((nextEnd and 1023) == 0) cancellationCheckpoint?.invoke()
                    nextEnd++
                }
                if (nextEnd - end >= mergeSparseDaysBelow) break
                end = nextEnd
                afterRunOrdinal = nextAfterOrdinal
                lastOrdinal = nextOrdinal
            }
            if (lastOrdinal != ordinal) {
                val a = LocalDate.ofEpochDay(minOf(ordinal, lastOrdinal))
                val b = LocalDate.ofEpochDay(maxOf(ordinal, lastOrdinal))
                headerGroupKey = a.toString() + ".." + b.toString()
                headerLabel = a.dayOfMonth.toString() + "–" +
                    b.format(if (b.year == currentYear) shortDayFormat else dayFormat)
            }
        }
        val baseHeaderKey = "header:" + bucket.name + ":" + headerGroupKey
        // Keep the established key on the first appearance, preserving normal
        // scroll identity; disambiguate only a repeated, noncontiguous bucket.
        val stableHeaderKey = if (usedHeaderKeys.add(baseHeaderKey)) baseHeaderKey
            else (baseHeaderKey + "@" + cursor).also { check(usedHeaderKeys.add(it)) }
        val header = TimelineSlot.Header(stableHeaderKey, headerLabel, cursor, end - cursor)
        // Above it: the media before [cursor] and the headers so far.
        headers.add(TimelineHeaderPosition(cursor + headers.size, header))
        cursor = end
        nextRunOrdinal = afterRunOrdinal
    }
    cancellationCheckpoint?.invoke()
    return GridTimelineIndex(count, headers, grouped = true, mediaSlot)
}
