package nl.atlas.gallery.featurestories

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * STORY-1 (#2531): what every story source reads, and how a story picks its moments. Pure Kotlin,
 * offline, nothing stored. The rules of the whole are in docs/product/STORIES.md.
 */

/** One local calendar day with at least one photo or video, oldest first. */
class StoryDay(val date: LocalDate, val items: List<StoryMedia>)

/**
 * The photos and videos a suggested story may use, by day. Hidden and trashed items, screenshots,
 * and files that do not say when they were taken are not in it: a folder that was copied in one
 * go would otherwise look like one very big day.
 */
class StoryLibrary private constructor(
    val today: LocalDate,
    val zone: ZoneId,
    val days: List<StoryDay>,
    /** The days Atlas already tells as a trip. */
    private val trips: List<ClosedRange<LocalDate>>,
    /** The kinds the date planner already found. */
    val present: Set<StoryKind>
) {
    /** Where most days were spent; null when too few photos know their place. */
    val home: TripCoordinate? by lazy {
        TripFinder.homeOf(days.mapNotNull { day ->
            val located = day.items.filter { it.tripCoordinate() != null }
            located.getOrNull(located.size / 2)?.tripCoordinate()
        })
    }

    fun inTrip(date: LocalDate): Boolean = trips.any { date in it }

    companion object {
        fun of(catalog: StoryCatalog, known: List<StoryCard>, nowMillis: Long, zone: ZoneId,
               policy: StorySuggestionPolicy = StorySuggestionPolicy(), checkpoint: () -> Unit = {}): StoryLibrary {
            fun dateOf(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
            val blocked = HashSet<String>()
            catalog.media.forEachIndexed { index, item ->
                if ((index and 1023) == 0) checkpoint()
                if (item.isHidden || item.isTrashed) blocked += item.uri
            }
            val seen = HashSet<String>()
            val items = ArrayList<StoryMedia>(if (policy.enabled) catalog.media.size else 0)
            if (policy.enabled) catalog.media.forEachIndexed { index, item ->
                if ((index and 1023) == 0) checkpoint()
                if (item.date != StoryDate.FILE && !item.isScreenshot && item.takenAtMillis in 1L..nowMillis &&
                    safeContentUri(item.uri) && item.uri !in blocked && item.uri !in policy.excludedUris &&
                    seen.add(item.uri)) items += item
            }
            checkpoint()
            items.sortWith(storyTime)
            val days = ArrayList<StoryDay>()
            var from = 0
            while (from < items.size) {
                checkpoint()
                val date = dateOf(items[from].takenAtMillis)
                val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                var to = from + 1
                while (to < items.size && items[to].takenAtMillis < end) to++
                if (date !in policy.excludedDates) days += StoryDay(date, items.subList(from, to))
                from = to
            }
            return StoryLibrary(dateOf(nowMillis), zone, days,
                known.filter { it.kind == StoryKind.TRIP }.map { trip ->
                    dateOf(trip.items.minOf { it.takenAtMillis })..dateOf(trip.items.maxOf { it.takenAtMillis })
                }, known.mapTo(HashSet()) { it.kind })
        }
    }
}

/**
 * One way to find stories. A source answers with cards that are ready to show, each with its
 * [StoryRank]; [arrangeStories] decides which of them stand where. People, themes and events add
 * their own source.
 */
fun interface StorySource {
    fun find(library: StoryLibrary, checkpoint: () -> Unit): List<StoryCard>
}

internal val storyTime = compareBy<StoryMedia>({ it.takenAtMillis }, { it.uri })

/** [items] by the day they were taken, up to [today]: what says so itself, and belongs in a suggestion. */
internal fun storyDays(items: List<StoryMedia>, today: LocalDate, zone: ZoneId): List<StoryDay> =
    items.filter { it.date != StoryDate.FILE && !it.isScreenshot && !it.isHidden && !it.isTrashed }
        .distinctBy { it.uri }.sortedWith(storyTime)
        .groupBy { Instant.ofEpochMilli(it.takenAtMillis).atZone(zone).toLocalDate() }
        .filterKeys { it <= today }.map { (date, own) -> StoryDay(date, own) }

/** Photos taken within ten minutes of the first one tell the same moment. */
private const val MOMENT_MILLIS = 10 * 60_000L

/** [items], in order of time, as moments. */
internal fun momentsOf(items: List<StoryMedia>): List<List<StoryMedia>> {
    val out = ArrayList<List<StoryMedia>>()
    var from = 0
    for (i in 1..items.size) {
        if (i == items.size || items[i].takenAtMillis - items[from].takenAtMillis > MOMENT_MILLIS) {
            out += items.subList(from, i)
            from = i
        }
    }
    return out
}

/** How many moments a day has, by the [times] in order that everything in the library was taken at. */
internal fun momentsPerDay(times: LongArray, zone: ZoneId): (LocalDate) -> Int = { date ->
    val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    var at = times.binarySearch(date.atStartOfDay(zone).toInstant().toEpochMilli()).let { if (it >= 0) it else -it - 1 }
    while (at > 0 && at < times.size && times[at - 1] == times[at]) at--
    var moments = 0
    var from = Long.MIN_VALUE
    while (at < times.size && times[at] < end) {
        if (moments == 0 || times[at] - from > MOMENT_MILLIS) { moments++; from = times[at] }
        at++
    }
    moments
}

/** A favourite, else the photo in the middle, else the video in the middle. */
private fun bestOf(moment: List<StoryMedia>): StoryMedia {
    moment.firstOrNull { it.isFavorite }?.let { return it }
    val photos = moment.filter { !it.isVideo }.ifEmpty { moment }
    return photos[photos.size / 2]
}

/** The moments you took most of come first; a favourite goes before them. */
private val byWeight = compareByDescending<List<StoryMedia>> { moment -> moment.any { it.isFavorite } }
    .thenByDescending { it.size }.thenBy { it.first().takenAtMillis }.thenBy { it.first().uri }

/** One item per moment, spread over the whole of [items]; in order of time. */
internal fun pickMoments(items: List<StoryMedia>, limit: Int): List<StoryMedia> {
    val moments = momentsOf(items)
    if (moments.size <= limit) return moments.map(::bestOf)
    return List(limit) { part ->
        bestOf(moments.subList(part * moments.size / limit, (part + 1) * moments.size / limit).minWith(byWeight))
    }
}

/**
 * One item per moment, taken in turn from every group (a year, a month, a visit), at most
 * [perDay] of one day; in order of time. A group gives a second moment of a day only after every
 * other day of it gave one.
 */
internal fun pickAcross(groups: List<List<StoryDay>>, limit: Int, perDay: Int = 3): List<StoryMedia> {
    val ranked = groups.map { days ->
        days.flatMap { day ->
            momentsOf(day.items).sortedWith(byWeight).take(perDay).mapIndexed { turn, moment -> turn to moment }
        }.sortedWith(compareBy<Pair<Int, List<StoryMedia>>> { it.first }.thenBy(byWeight) { it.second })
    }
    val out = ArrayList<StoryMedia>(limit)
    for (round in 0 until (ranked.maxOfOrNull { it.size } ?: 0)) for (group in ranked) {
        if (out.size == limit) return out.sortedWith(storyTime)
        group.getOrNull(round)?.let { out += bestOf(it.second) }
    }
    return out.sortedWith(storyTime)
}
