package nl.atlas.gallery.featuresearch

import java.util.Calendar
import java.util.TimeZone

/**
 * FIND-COMBO-2 (#1919): date words typed in any search bar ("summer 2023",
 * "zomer 2023", "2019 to 2021", "last May", "vorig jaar") become ONE offered
 * Date suggestion. Picking it stores an ABSOLUTE [SearchDateWindow] (fixed at
 * pick time, like the year chips of [localSearchDateOptions]) and leaves the
 * other typed words as [remainder].
 *
 * Shared by the global Search tab and every scoped bar, so the same words on
 * the same photos give the same answer everywhere. Nothing here is applied on
 * its own: unparseable or ambiguous words ("winter 2023", "5/6/2023", "may")
 * return null and stay plain text (file name, album and year/month matching).
 */
data class SearchDatePhrase(
    /** Absolute, human label of the window, e.g. "Summer 2023" or "2019 – 2021". */
    val label: String,
    val window: SearchDateWindow,
    /** The typed words that were not part of the date phrase, in the user's spelling. */
    val remainder: String
)

/** Longest phrase tried; "van 12 mei 2019 tot en met 3 juni 2020" is 9 words. */
private const val MAX_DATE_PHRASE_WORDS = 10
private const val MIN_CHIP_YEAR = 1970
private const val MAX_CHIP_YEAR = 2099

private val fullMonths: Map<String, Int> = buildMap {
    listOf("january", "february", "march", "april", "may", "june", "july",
        "august", "september", "october", "november", "december")
        .forEachIndexed { i, m -> put(m, i + 1) }
    listOf("januari", "februari", "maart", "april", "mei", "juni", "juli",
        "augustus", "september", "oktober", "november", "december")
        .forEachIndexed { i, m -> put(m, i + 1) }
}

/** Short forms count only next to a day or a year ("jan 2023"), never alone. */
private val shortMonths: Map<String, Int> = mapOf(
    "jan" to 1, "feb" to 2, "mar" to 3, "mrt" to 3, "apr" to 4, "jun" to 6,
    "jul" to 7, "aug" to 8, "sep" to 9, "sept" to 9, "oct" to 10, "okt" to 10,
    "nov" to 11, "dec" to 12
)

private enum class Season(val label: String, val startMonth: Int) {
    SPRING("Spring", 3), SUMMER("Summer", 6), AUTUMN("Autumn", 9), WINTER("Winter", 12)
}

private val seasons: Map<String, Season> = mapOf(
    "spring" to Season.SPRING, "lente" to Season.SPRING, "voorjaar" to Season.SPRING,
    "summer" to Season.SUMMER, "zomer" to Season.SUMMER,
    "autumn" to Season.AUTUMN, "fall" to Season.AUTUMN, "herfst" to Season.AUTUMN,
    "najaar" to Season.AUTUMN,
    "winter" to Season.WINTER
)

private val lastWords = setOf("last", "previous", "vorig", "vorige", "afgelopen")
private val thisWords = setOf("this", "dit", "deze")
private val rangeWords = setOf("to", "till", "until", "through", "thru", "-", "tot", "t/m", "tm")
private val fromWords = setOf("from", "van", "vanaf", "since")
private val betweenWords = setOf("between", "tussen")
private val andWords = setOf("and", "en")
private val monthNamesShort = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul",
    "Aug", "Sep", "Oct", "Nov", "Dec")
private val monthNamesLong = listOf("January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December")

/** One calendar period as local (year, month 1-based, day) start + end exclusive. */
private data class Period(val start: Ymd, val endExclusive: Ymd, val label: String, val kind: Kind) {
    enum class Kind { YEAR, MONTH, DAY, SEASON, OTHER, INVALID }
}

private data class Ymd(val y: Int, val m: Int, val d: Int) : Comparable<Ymd> {
    override fun compareTo(other: Ymd): Int =
        compareValuesBy(this, other, { it.y }, { it.m }, { it.d })

    fun plusMonths(n: Int): Ymd {
        val zero = (y * 12 + (m - 1)) + n
        return Ymd(zero / 12, zero % 12 + 1, 1)
    }

    fun plusDays(n: Int): Ymd {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear(); set(y, m - 1, d); add(Calendar.DAY_OF_MONTH, n)
        }
        return Ymd(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }
}

private fun daysIn(y: Int, m: Int): Int =
    Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(y, m - 1, 1) }
        .getActualMaximum(Calendar.DAY_OF_MONTH)

private fun yearPeriod(y: Int) = Period(Ymd(y, 1, 1), Ymd(y + 1, 1, 1), "$y", Period.Kind.YEAR)
private fun monthPeriod(y: Int, m: Int) =
    Period(Ymd(y, m, 1), Ymd(y, m, 1).plusMonths(1), "${monthNamesLong[m - 1]} $y", Period.Kind.MONTH)
private fun dayPeriod(y: Int, m: Int, d: Int) =
    Period(Ymd(y, m, d), Ymd(y, m, d).plusDays(1), "$d ${monthNamesShort[m - 1]} $y", Period.Kind.DAY)
private fun seasonPeriod(season: Season, y: Int): Period {
    val start = Ymd(y, season.startMonth, 1)
    val label = if (season == Season.WINTER) "Winter $y/" + String.format(java.util.Locale.ROOT, "%02d", (y + 1) % 100)
        else "${season.label} $y"
    return Period(start, start.plusMonths(3), label, Period.Kind.SEASON)
}

private fun yearOf(word: String): Int? =
    if (word.length == 4 && word.all { it in '0'..'9' })
        word.toInt().takeIf { it in MIN_CHIP_YEAR..MAX_CHIP_YEAR } else null

private fun dayOf(word: String): Int? {
    val w = word.removeSuffix("st").removeSuffix("nd").removeSuffix("rd").removeSuffix("th")
        .removeSuffix("e")
    if (w.isEmpty() || w.length > 2 || !w.all { it in '0'..'9' }) return null
    // 0 is kept as a day shape so "0 may 2023" is a typo (no chip), not "May 2023".
    return w.toInt().takeIf { it in 0..31 }
}

private fun anyMonth(word: String): Int? = fullMonths[word] ?: shortMonths[word]

private val isoDay = Regex("(\\d{4})-(\\d{2})-(\\d{2})")
private val shortTwoYear = Regex("(\\d{4})/(\\d{2}|\\d{4})")

/** Exactly [w] (already folded) as one period, or null. [today] is local. */
private fun parsePeriod(w: List<String>, today: Ymd): Period? {
    fun validDay(y: Int, m: Int, d: Int): Period? =
        if (y in MIN_CHIP_YEAR..MAX_CHIP_YEAR && d >= 1 && d <= daysIn(y, m)) dayPeriod(y, m, d) else null
    when (w.size) {
        1 -> {
            yearOf(w[0])?.let { return yearPeriod(it) }
            isoDay.matchEntire(w[0])?.let { m ->
                val (y, mo, d) = m.destructured
                val month = mo.toInt()
                if (month !in 1..12) return null
                return validDay(y.toInt(), month, d.toInt())
            }
            return when (w[0]) {
                "today", "vandaag" -> dayPeriod(today.y, today.m, today.d)
                "yesterday", "gisteren" -> today.plusDays(-1).let { dayPeriod(it.y, it.m, it.d) }
                else -> null
            }
        }
        2 -> {
            val (a, b) = w
            // "may 2023", "mei 2023", "jan 2023"
            anyMonth(a)?.let { m -> yearOf(b)?.let { return monthPeriod(it, m) } }
            // "summer 2023", "zomer 2023"; winter needs both years (see below)
            seasons[a]?.let { s ->
                if (s == Season.WINTER) {
                    shortTwoYear.matchEntire(b)?.let { match ->
                        val y = yearOf(match.groupValues[1]) ?: return null
                        val second = match.groupValues[2]
                        val y2 = if (second.length == 2) (y / 100) * 100 + second.toInt()
                            else second.toInt()
                        return if (y2 == y + 1) seasonPeriod(s, y) else null
                    }
                    return null // "winter 2023" could mean Jan-Feb 2023 or Dec 2023: stays text
                }
                return yearOf(b)?.let { seasonPeriod(s, it) }
            }
            if (a in lastWords) {
                // "afgelopen jaar" can mean the past 12 months, so only the
                // unambiguous words name the previous calendar year/month.
                if (a != "afgelopen") when (b) {
                    "year", "jaar" -> return yearPeriod(today.y - 1)
                    "month", "maand" -> today.plusMonths(-1).let { return monthPeriod(it.y, it.m) }
                }
                fullMonths[b]?.let { m ->
                    // The most recent May that is fully over or under way before this month.
                    val y = if (m < today.m) today.y else today.y - 1
                    return monthPeriod(y, m)
                }
                seasons[b]?.let { s ->
                    // The most recent season of that name that has ended.
                    var y = today.y
                    while (true) {
                        val p = seasonPeriod(s, y)
                        if (p.endExclusive <= today) return p
                        y--
                    }
                }
            }
            if (a in thisWords) {
                when (b) {
                    "year", "jaar" -> return yearPeriod(today.y)
                    "month", "maand" -> return monthPeriod(today.y, today.m)
                }
            }
            return null
        }
        3 -> {
            val (a, b, c) = w
            // "12 may 2023", "12 mei 2023", "12th may 2023"; "29 feb 2023" or
            // "31 june 2023" is a typo, so no "February 2023" chip either.
            val invalid = Period(Ymd(0, 1, 1), Ymd(0, 1, 1), "", Period.Kind.INVALID)
            dayOf(a)?.let { d -> anyMonth(b)?.let { m -> yearOf(c)?.let { y -> return validDay(y, m, d) ?: invalid } } }
            // "may 12 2023" (a comma after 12 is stripped by the tokenizer)
            anyMonth(a)?.let { m -> dayOf(b)?.let { d -> yearOf(c)?.let { y -> return validDay(y, m, d) ?: invalid } } }
            // "winter 2023 2024" written with a space is not supported; stays text.
            return null
        }
        else -> return null
    }
}

/** Ranges: "[from|van] P to|-|tot|t/m P", "between P and P". */
private fun parseRange(w: List<String>, today: Ymd): Period? {
    var body = w
    var joiners = rangeWords
    if (body.isNotEmpty() && body[0] in betweenWords) { body = body.drop(1); joiners = andWords }
    else if (body.isNotEmpty() && body[0] in fromWords) body = body.drop(1)
    // "t/m" may arrive as "tot en met"
    for (i in 1 until body.size - 1) {
        var joinLen = 0
        if (body[i] in joiners) joinLen = 1
        if (joiners === rangeWords && i + 2 < body.size && body[i] == "tot" &&
            body[i + 1] == "en" && body[i + 2] == "met") joinLen = 3
        if (joinLen == 0) continue
        val left = body.subList(0, i)
        val right = body.subList(i + joinLen, body.size)
        if (right.isEmpty()) continue
        val first = parsePeriod(left, today) ?: completeLeft(left, right, today) ?: continue
        val second = parsePeriod(right, today) ?: continue
        if (first.kind == Period.Kind.INVALID || second.kind == Period.Kind.INVALID) return second.takeIf {
            it.kind == Period.Kind.INVALID } ?: first
        // "2021 to 2019": ambiguous, so the whole query stays text (no "2021" chip either).
        if (second.endExclusive <= first.start) return Period(first.start, first.start, "", Period.Kind.INVALID)
        return Period(first.start, second.endExclusive, "${first.label} – ${second.label}",
            Period.Kind.OTHER)
    }
    return null
}

/** "may to june 2023" / "12 to 18 may 2023": the left side borrows the right side's year/month. */
private fun completeLeft(left: List<String>, right: List<String>, today: Ymd): Period? {
    val r = parsePeriod(right, today) ?: return null
    return when {
        left.size == 1 && fullMonths[left[0]] != null && r.kind == Period.Kind.MONTH ->
            monthPeriod(r.start.y, fullMonths.getValue(left[0]))
        left.size == 1 && seasons[left[0]] != null && seasons[left[0]] != Season.WINTER &&
            r.kind == Period.Kind.SEASON -> seasonPeriod(seasons.getValue(left[0]), r.start.y)
        left.size == 1 && dayOf(left[0]) != null && r.kind == Period.Kind.DAY -> {
            val d = dayOf(left[0])!!
            if (d >= 1 && d <= daysIn(r.start.y, r.start.m)) dayPeriod(r.start.y, r.start.m, d) else null
        }
        left.size == 2 && dayOf(left[0]) != null && anyMonth(left[1]) != null &&
            r.kind == Period.Kind.DAY -> {
            val d = dayOf(left[0])!!
            val m = anyMonth(left[1])!!
            if (d >= 1 && d <= daysIn(r.start.y, m)) dayPeriod(r.start.y, m, d) else null
        }
        else -> null
    }
}

private fun localMidnight(ymd: Ymd, timeZone: TimeZone): Long =
    Calendar.getInstance(timeZone).apply {
        clear()
        set(ymd.y, ymd.m - 1, ymd.d, 0, 0, 0)
    }.timeInMillis

/** Split "2019-2021" / "2019–2021" into a range and drop a trailing comma. */
private fun tokenize(typed: String): List<Pair<String, Int>> {
    val raw = typed.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    val out = ArrayList<Pair<String, Int>>()
    val yearDash = Regex("(\\d{4})[\\-–—](\\d{4})")
    raw.forEachIndexed { index, word ->
        val folded = plainSearchText(word).trimEnd(',', '.').replace('–', '-').replace('—', '-')
        val range = yearDash.matchEntire(folded)
        if (range != null) {
            out += range.groupValues[1] to index
            out += "-" to index
            out += range.groupValues[2] to index
        } else out += folded to index
    }
    return out
}

/**
 * The one date phrase in [typed], or null. Picks the LONGEST parseable run of
 * words (leftmost on a tie), so "Holiday summer 2023" offers Summer 2023 and
 * leaves "Holiday". [nowMillis] resolves "last May" / "vorig jaar" once, at
 * suggestion time; the returned window is absolute.
 */
fun parseSearchDatePhrase(
    typed: String,
    nowMillis: Long,
    timeZone: TimeZone = TimeZone.getDefault()
): SearchDatePhrase? {
    if (typed.isBlank() || admittedSearchQueryWordsOrNull(typed) == null) return null
    val tokens = tokenize(typed)
    if (tokens.isEmpty()) return null
    val nowCal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
    val today = Ymd(nowCal.get(Calendar.YEAR), nowCal.get(Calendar.MONTH) + 1,
        nowCal.get(Calendar.DAY_OF_MONTH))
    if (today.y !in MIN_CHIP_YEAR..MAX_CHIP_YEAR) return null
    val words = tokens.map { it.first }
    for (len in minOf(MAX_DATE_PHRASE_WORDS, words.size) downTo 1) {
        for (start in 0..words.size - len) {
            val slice = words.subList(start, start + len)
            val period = parseRange(slice, today) ?: parsePeriod(slice, today) ?: continue
            if (period.kind == Period.Kind.INVALID) return null
            // A token split from "2019-2021" must be consumed whole.
            val firstRaw = tokens[start].second
            val lastRaw = tokens[start + len - 1].second
            if (start > 0 && tokens[start - 1].second == firstRaw) continue
            if (start + len < tokens.size && tokens[start + len].second == lastRaw) continue
            if (period.start.y < MIN_CHIP_YEAR || period.endExclusive.y > MAX_CHIP_YEAR + 1) continue
            val startMillis = localMidnight(period.start, timeZone)
            val endMillis = localMidnight(period.endExclusive, timeZone)
            if (startMillis <= 0L || endMillis <= startMillis) continue
            val rawWords = typed.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            val remainder = rawWords.filterIndexed { i, _ -> i !in firstRaw..lastRaw }
                .joinToString(" ")
            val window = SearchDateWindow(startMillis, endMillis)
            return SearchDatePhrase(describeSearchDateWindow(window, timeZone), window, remainder)
        }
    }
    return null
}

/**
 * A readable label for any stored window, so a chip can show what it holds
 * without keeping the typed words: "2023", "May 2023", "12 May 2023",
 * "Summer 2023", or "12 May 2019 – 3 Jun 2020" for anything else.
 */
fun describeSearchDateWindow(window: SearchDateWindow, timeZone: TimeZone = TimeZone.getDefault()): String {
    fun ymd(millis: Long): Pair<Ymd, Boolean> {
        val c = Calendar.getInstance(timeZone).apply { timeInMillis = millis }
        val atMidnight = c.get(Calendar.HOUR_OF_DAY) == 0 && c.get(Calendar.MINUTE) == 0 &&
            c.get(Calendar.SECOND) == 0 && c.get(Calendar.MILLISECOND) == 0
        return Ymd(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH)) to atMidnight
    }
    val (s, sMid) = ymd(window.startInclusiveMillis)
    val (e, eMid) = ymd(window.endExclusiveMillis)
    if (window.startInclusiveMillis == 1L) {
        return "Before ${dayPeriod(e.y, e.m, e.d).label}".let {
            if (e.m == 1 && e.d == 1) "Before ${e.y}" else it
        }
    }
    if (!sMid || !eMid) return "Custom dates"
    if (s.m == 1 && s.d == 1 && e == Ymd(s.y + 1, 1, 1)) return "${s.y}"
    if (s.d == 1 && e == s.plusMonths(1)) return monthPeriod(s.y, s.m).label
    if (e == s.plusDays(1)) return dayPeriod(s.y, s.m, s.d).label
    Season.entries.firstOrNull { it.startMonth == s.m && s.d == 1 && e == s.plusMonths(3) }
        ?.let { return seasonPeriod(it, s.y).label }
    val lastDay = e.plusDays(-1)
    fun part(start: Boolean, p: Ymd): String = when {
        start && p.m == 1 && p.d == 1 && e.m == 1 && e.d == 1 -> "${p.y}"
        !start && p.m == 12 && p.d == 31 && s.m == 1 && s.d == 1 -> "${p.y}"
        start && p.d == 1 && e.d == 1 -> "${monthNamesShort[p.m - 1]} ${p.y}"
        !start && p.d == daysIn(p.y, p.m) && s.d == 1 -> "${monthNamesShort[p.m - 1]} ${p.y}"
        else -> "${p.d} ${monthNamesShort[p.m - 1]} ${p.y}"
    }
    return "${part(true, s)} – ${part(false, lastDay)}"
}
