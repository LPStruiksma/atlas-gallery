package nl.atlas.gallery.featurestories

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * TRIP-ROUTE (#1786): a trip drawn as the route you travelled, one stop per
 * day. Pure Kotlin, no Android types, so every rule here is JVM-tested.
 *
 * A stop is a real photo location (the medoid of that day's valid GPS
 * points), never an average or a guess, and the line between stops is only
 * an indicative connection between observed places. Nothing is geocoded and
 * nothing leaves the phone. Design: docs/design/trip-route-1786/.
 */

/** A usable photo position: finite, in range, not 0,0 (Android's redacted value). */
data class TripCoordinate internal constructor(val latitude: Double, val longitude: Double) {
    companion object {
        fun of(latitude: Double?, longitude: Double?): TripCoordinate? {
            if (latitude == null || longitude == null) return null
            if (!latitude.isFinite() || !longitude.isFinite()) return null
            if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
            if (latitude == 0.0 && longitude == 0.0) return null
            return TripCoordinate(latitude, longitude)
        }
    }
}

internal fun StoryMedia.tripCoordinate(): TripCoordinate? = TripCoordinate.of(latitude, longitude)

/** Great-circle distance in metres. */
fun tripDistanceMeters(a: TripCoordinate, b: TripCoordinate): Double {
    val lat1 = Math.toRadians(a.latitude)
    val lat2 = Math.toRadians(b.latitude)
    val dLat = lat2 - lat1
    val dLon = Math.toRadians(b.longitude - a.longitude)
    val h = sin(dLat / 2).let { it * it } + cos(lat1) * cos(lat2) * sin(dLon / 2).let { it * it }
    return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
}

private const val EARTH_RADIUS_M = 6_371_008.8

/** One calendar day of a trip. [stop] is null when none of its photos has a usable position. */
data class TripDay(
    /** 1-based position in the trip. */
    val number: Int,
    val date: LocalDate,
    /** Every accessible item of the day, oldest first (stable URI tie-break). */
    val media: List<StoryMedia>,
    val stop: TripCoordinate?,
    /** The day's cover: a favourite, else the photo nearest the middle of the day. */
    val cover: StoryMedia
) {
    val photoCount: Int get() = media.count { !it.isVideo }
    val videoCount: Int get() = media.count { it.isVideo }
}

/** A trip with its days in order. A route page is shown only when [hasRoute]. */
data class TripRoute(val days: List<TripDay>) {
    val stops: List<TripDay> get() = days.filter { it.stop != null }
    val photoCount: Int get() = days.sumOf { it.photoCount }
    val videoCount: Int get() = days.sumOf { it.videoCount }
    val firstDate: LocalDate get() = days.first().date
    val lastDate: LocalDate get() = days.last().date

    /**
     * Stops that are not the same place as the stop before them (within
     * [SAME_PLACE_METERS]). A weekend in one cottage has two GPS days but one
     * distinct place, and keeps the normal story.
     */
    val distinctStopCount: Int get() {
        var count = 0
        var last: TripCoordinate? = null
        for (day in days) {
            val stop = day.stop ?: continue
            if (last == null || tripDistanceMeters(last, stop) > SAME_PLACE_METERS) count++
            last = stop
        }
        return count
    }

    val hasRoute: Boolean get() = distinctStopCount >= 2

    /** The day [uri] belongs to, or null. */
    fun dayOf(uri: String): TripDay? = days.firstOrNull { day -> day.media.any { it.uri == uri } }

    companion object {
        const val SAME_PLACE_METERS = 1_000.0
    }
}

private val byTime = compareBy<StoryMedia>({ it.takenAtMillis }, { it.uri })

/**
 * Group [media] into local calendar days of [zone], oldest first. Duplicate
 * URIs keep their first row. Items with an unknown time are dropped.
 */
fun buildTripRoute(media: List<StoryMedia>, zone: ZoneId): TripRoute? {
    val seen = HashSet<String>()
    val byDate = sortedMapOf<LocalDate, MutableList<StoryMedia>>()
    for (item in media) {
        if (item.takenAtMillis <= 0L || !seen.add(item.uri)) continue
        val date = Instant.ofEpochMilli(item.takenAtMillis).atZone(zone).toLocalDate()
        byDate.getOrPut(date) { ArrayList() } += item
    }
    if (byDate.isEmpty()) return null
    val days = byDate.entries.mapIndexed { index, (date, items) ->
        val sorted = items.sortedWith(byTime)
        TripDay(index + 1, date, sorted, medoidOf(sorted.mapNotNull { it.tripCoordinate() }), coverOf(sorted))
    }
    return TripRoute(days)
}

/** The point with the smallest summed distance to the others: always a real photo position. */
internal fun medoidOf(points: List<TripCoordinate>): TripCoordinate? {
    if (points.isEmpty()) return null
    if (points.size <= 2) return points.first()
    // Bounded: a day with thousands of geotagged photos is sampled evenly.
    val sample = if (points.size <= MEDOID_SAMPLE) points
        else List(MEDOID_SAMPLE) { points[it * points.size / MEDOID_SAMPLE] }
    var best = sample.first()
    var bestSum = Double.MAX_VALUE
    for (candidate in sample) {
        var sum = 0.0
        for (other in sample) {
            sum += tripDistanceMeters(candidate, other)
            if (sum >= bestSum) break
        }
        if (sum < bestSum) { bestSum = sum; best = candidate }
    }
    return best
}

private const val MEDOID_SAMPLE = 200

private fun coverOf(sorted: List<StoryMedia>): StoryMedia {
    sorted.firstOrNull { it.isFavorite && !it.isVideo }?.let { return it }
    val photos = sorted.filter { !it.isVideo }.ifEmpty { sorted }
    return photos[photos.size / 2]
}

/**
 * What "Play the trip" shows: up to [perDay] items per day, favourites first,
 * then spread over the day; in time order overall.
 */
fun tripPlayItems(route: TripRoute, perDay: Int = TRIP_PLAY_PER_DAY): List<StoryMedia> =
    route.days.flatMap { day -> pickForDay(day, perDay) }

internal fun pickForDay(day: TripDay, perDay: Int): List<StoryMedia> {
    // One photo of each moment; the cover stands for its own.
    val items = momentsOf(day.media).map { moment -> day.cover.takeIf { it in moment } ?: bestOf(moment) }
    if (items.size <= perDay) return items
    val picked = LinkedHashSet<StoryMedia>()
    picked += day.cover
    for (item in items) if (item.isFavorite && picked.size < perDay) picked += item
    // Then evenly spread over the day: the first item, 1/n of the way, 2/n …
    var k = 0
    while (picked.size < perDay && k < perDay) {
        picked += items[(k.toLong() * items.size / perDay).toInt()]
        k++
    }
    for (item in items) if (picked.size < perDay) picked += item
    return picked.sortedWith(byTime)
}

const val TRIP_PLAY_PER_DAY = 4

/**
 * "7 – 12 March", "28 February – 3 March", "30 December – 2 January" (the
 * years are on the month line). Day and month are joined by a no-break space,
 * so a long title wraps at the dash (N3).
 */
fun tripDateTitle(
    first: LocalDate, last: LocalDate, locale: Locale = Locale.getDefault(),
    /** "28 Sep – 3 Oct", for a headline where the full names would split a word. */
    shortMonths: Boolean = false
): String {
    fun month(d: LocalDate) = d.month.getDisplayName(
        if (shortMonths) TextStyle.SHORT_STANDALONE else TextStyle.FULL_STANDALONE, locale)
        .replaceFirstChar { it.titlecase(locale) }
    return when {
        first == last -> "${first.dayOfMonth}\u00A0${month(first)}"
        first.month == last.month && first.year == last.year -> "${first.dayOfMonth} – ${last.dayOfMonth}\u00A0${month(last)}"
        else -> "${first.dayOfMonth}\u00A0${month(first)} – ${last.dayOfMonth}\u00A0${month(last)}"
    }
}

/** "March 2026" or "December 2025 – January 2026": the headline's baseline companion. */
fun tripMonthLine(first: LocalDate, last: LocalDate, locale: Locale = Locale.getDefault()): String {
    fun my(d: LocalDate) = d.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
        .replaceFirstChar { it.titlecase(locale) } + "\u00A0" + d.year
    return if (first.year == last.year && first.month == last.month) my(first) else "${my(first)} – ${my(last)}"
}

/** "6 days · 5 stops · 191 photos" (and videos when there are any). */
fun tripMetaLine(route: TripRoute): String {
    val days = route.days.size
    val stops = route.distinctStopCount
    val parts = mutableListOf(plural(days, "day"), plural(stops, "stop"))
    if (route.photoCount > 0) parts += plural(route.photoCount, "photo")
    if (route.videoCount > 0) parts += plural(route.videoCount, "video")
    return parts.joinToString(" · ")
}

internal fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"

/** "9 March · 38 photos" for a day card. */
fun tripDayCountLine(day: TripDay, locale: Locale = Locale.getDefault()): String {
    val month = day.date.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
        .replaceFirstChar { it.titlecase(locale) }
    val counts = buildList {
        if (day.photoCount > 0) add(plural(day.photoCount, "photo"))
        if (day.videoCount > 0) add(plural(day.videoCount, "video"))
    }.joinToString(" and ")
    return "${day.date.dayOfMonth} $month · $counts"
}

/** "Day 3 · Monday 9 March", the player's line under the title. */
fun tripDayLine(day: TripDay, locale: Locale = Locale.getDefault()): String {
    val month = day.date.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
        .replaceFirstChar { it.titlecase(locale) }
    return "Day ${day.number} · ${tripWeekday(day, locale)} ${day.date.dayOfMonth} $month"
}

fun tripWeekday(day: TripDay, locale: Locale = Locale.getDefault()): String =
    day.date.dayOfWeek.getDisplayName(TextStyle.FULL, locale).replaceFirstChar { it.titlecase(locale) }

// ------------------------------------------------------------------ trip finder

/**
 * Interim trip source until EVENTS-0 (#670) ships its segmenter: a trip is a
 * run of at least two calendar days whose photos were taken more than
 * [AWAY_METERS] from home. Home is the ~25 km cell holding the most
 * geotagged days. Deterministic, offline, and conservative: without enough
 * geotagged days there is no home and so no trip.
 */
object TripFinder {
    const val AWAY_METERS = 50_000.0
    /** At most one day with no away photo between two away days. */
    const val MAX_GAP_DAYS = 2L
    const val MAX_TRIP_DAYS = 45L
    const val MIN_HOME_DAYS = 5
    const val MIN_ITEMS = 4
    const val MAX_TRIPS = 8
    private const val CELL_DEGREES = 0.25

    /**
     * Trips in [media] (already filtered to what may be suggested), newest
     * first, each as its own media list. [checkpoint] is called regularly so
     * planning stays cancellable on 150k items.
     */
    fun find(media: List<StoryMedia>, zone: ZoneId, checkpoint: () -> Unit = {}): List<List<StoryMedia>> {
        val days = sortedMapOf<LocalDate, MutableList<StoryMedia>>()
        val seen = HashSet<String>()
        media.forEachIndexed { index, item ->
            if ((index and 1023) == 0) checkpoint()
            if (item.takenAtMillis <= 0L || !seen.add(item.uri)) return@forEachIndexed
            val date = Instant.ofEpochMilli(item.takenAtMillis).atZone(zone).toLocalDate()
            days.getOrPut(date) { ArrayList() } += item
        }
        val dayPoint = HashMap<LocalDate, TripCoordinate>()
        for ((date, items) in days) {
            medoidOf(items.mapNotNull { it.tripCoordinate() })?.let { dayPoint[date] = it }
        }
        checkpoint()
        val home = homeOf(dayPoint.values) ?: return emptyList()

        val trips = ArrayList<List<LocalDate>>()
        var run = ArrayList<LocalDate>()       // confirmed away days and the days between them
        var pending = ArrayList<LocalDate>()   // unlocated days after the last away day
        fun close() {
            if (run.size >= 2) {
                val span = ChronoUnit.DAYS.between(run.first(), run.last()) + 1
                if (span in 2..MAX_TRIP_DAYS) trips += run
            }
            run = ArrayList(); pending = ArrayList()
        }
        for (date in days.keys) {
            val point = dayPoint[date]
            if (point == null) {
                if (run.isNotEmpty()) pending += date
                continue
            }
            val away = tripDistanceMeters(home, point) > AWAY_METERS
            if (!away) { close(); continue }
            if (run.isNotEmpty() && ChronoUnit.DAYS.between(run.last(), date) > MAX_GAP_DAYS + pending.size) close()
            run.addAll(pending); pending = ArrayList()
            run += date
        }
        close()
        return trips.asReversed().asSequence()
            .map { dates -> dates.flatMap { days.getValue(it) } }
            .filter { it.size >= MIN_ITEMS }
            .take(MAX_TRIPS)
            .toList()
    }

    /** The medoid of the day points in the cell that holds the most days. */
    internal fun homeOf(points: Collection<TripCoordinate>): TripCoordinate? {
        if (points.size < MIN_HOME_DAYS) return null
        val cells = HashMap<Long, MutableList<TripCoordinate>>()
        for (p in points) {
            val key = Math.floor(p.latitude / CELL_DEGREES).toLong() * 100_000L +
                Math.floor(p.longitude / CELL_DEGREES).toLong()
            cells.getOrPut(key) { ArrayList() } += p
        }
        // Most days wins; a tie goes to the cell with the smaller key, so the answer is stable.
        val best = cells.entries.maxWithOrNull(compareBy<Map.Entry<Long, MutableList<TripCoordinate>>> { it.value.size }
            .thenByDescending { it.key })?.value ?: return null
        if (best.size < MIN_HOME_DAYS) return null
        return medoidOf(best)
    }
}
