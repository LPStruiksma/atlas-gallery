package nl.atlas.gallery.featurestories

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor

/*
 * STORY-1 (#2531): the stories that dates and photo positions alone can tell. Every title and
 * caption says what is in the story and nothing more: no occasion, no place name, no feeling.
 */

internal val libraryStorySources: List<StorySource> =
    listOf(ThisWeekStories, SeasonStories, YearStories, BigDayStories, PlaceStories, TimeOfDayStories, VideoStories)

private const val MAX_ITEMS = 24

/** "2019 to 2025", "2019 and 2025", "2025". */
internal fun yearsLine(years: Collection<Int>): String {
    val sorted = years.distinct().sorted()
    return when (sorted.size) {
        1 -> "${sorted.first()}"
        2 -> "${sorted.first()} and ${sorted.last()}"
        else -> "${sorted.first()} to ${sorted.last()}"
    }
}

private val numbers = listOf("Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten")

/** The days around today in earlier years, on a day that has no "On this day". */
internal object ThisWeekStories : StorySource {
    override fun find(library: StoryLibrary, checkpoint: () -> Unit): List<StoryCard> {
        if (StoryKind.ON_THIS_DAY in library.present) return emptyList()
        val today = library.today
        val years = sortedMapOf<Int, MutableList<StoryDay>>()
        for (day in library.days) {
            // Around New Year the same week lies partly in the next calendar year.
            val ago = (today.year - day.date.year - 1..today.year - day.date.year + 1).firstOrNull {
                it >= 1 && abs(ChronoUnit.DAYS.between(today.minusYears(it.toLong()), day.date)) <= 3
            } ?: continue
            years.getOrPut(ago) { ArrayList() } += day
        }
        val items = pickAcross(years.values.toList(), 18)
        if (items.size < 4) return emptyList()
        val only = years.keys.singleOrNull()
        val title = when (only) {
            null -> "Years ago this week"
            1 -> "A year ago this week"
            else -> "${numbers.getOrNull(only - 2) ?: only} years ago this week"
        }
        return listOf(StoryCard("week", title, yearsLine(items.map { it.takenAtMillis.let(Instant::ofEpochMilli).atZone(library.zone).year }), StoryKind.THIS_WEEK, items,
            rank = StoryRank(0.95f, 0.6f)))
    }
}

/** This season in at least three earlier years. */
internal object SeasonStories : StorySource {
    private val names = listOf("winters", "springs", "summers", "autumns")

    /** December belongs to the winter of the next year. */
    private fun seasonOf(date: LocalDate) = (date.monthValue % 12) / 3 to if (date.month == Month.DECEMBER) date.year + 1 else date.year

    override fun find(library: StoryLibrary, checkpoint: () -> Unit): List<StoryCard> {
        val (season, now) = seasonOf(library.today)
        val years = library.days.groupBy { seasonOf(it.date) }
            .filterKeys { it.first == season && it.second < now }.toSortedMap(compareBy { it.second })
            .filterValues { it.size >= 3 }
        if (years.size < 3) return emptyList()
        val name = names[if ((library.home?.latitude ?: 0.0) < 0.0) (season + 2) % 4 else season]
        return listOf(StoryCard("season:$season", "Earlier $name",
            yearsLine(years.values.flatMap { listOf(it.first().date.year, it.last().date.year) }),
            StoryKind.SEASON, pickAcross(years.values.toList(), MAX_ITEMS, perDay = 1), rank = StoryRank(0.5f, 0.5f)))
    }
}

/** This year in December, last year in January, and one earlier year that changes by the week. */
internal object YearStories : StorySource {
    private const val MIN_MONTHS = 6

    override fun find(library: StoryLibrary, checkpoint: () -> Unit): List<StoryCard> {
        val today = library.today
        val years = library.days.groupBy { it.date.year }
            .mapValues { (_, days) -> days.groupBy { it.date.month }.toSortedMap() }
            .filterValues { it.size >= MIN_MONTHS }
        val timely = when (today.month) {
            Month.DECEMBER -> today.year
            Month.JANUARY -> today.year - 1
            else -> null
        }
        val earlier = years.keys.filter { it < today.year && it != timely }.maxByOrNull { weeklyTurn("year:$it", today) }
        return listOfNotNull(timely, earlier).mapNotNull { year ->
            val months = years[year] ?: return@mapNotNull null
            StoryCard("year:$year", "$year", "${englishMonth(months.firstKey())} to ${englishMonth(months.lastKey())}",
                StoryKind.YEAR, pickAcross(months.values.toList(), MAX_ITEMS, perDay = 1),
                rank = if (year == timely) StoryRank(1f, 0.8f) else StoryRank(0.2f, 0.5f))
        }
    }
}

/**
 * A day with far more moments than the usual day of that year, outside a trip. Moments and not
 * photos are counted, so that one long burst is not a big day.
 */
internal object BigDayStories : StorySource {
    private const val MIN_MOMENTS = 8
    private const val MIN_ITEMS = 20
    private const val TIMES_USUAL = 3
    private const val MIN_HOURS = 3
    private const val MAX_CARDS = 3

    override fun find(library: StoryLibrary, checkpoint: () -> Unit): List<StoryCard> {
        class BigDay(val day: StoryDay, val moments: Int)
        val big = library.days.groupBy { it.date.year }.values.flatMap { days ->
            checkpoint()
            val usual = days.map { it.items.size }.sorted()[days.size / 2]
            days.filter { day ->
                day.items.size >= maxOf(MIN_ITEMS, TIMES_USUAL * usual) && !library.inTrip(day.date) &&
                    day.items.last().takenAtMillis - day.items.first().takenAtMillis >= MIN_HOURS * 3_600_000L
            }.map { BigDay(it, momentsOf(it.items).size) }.filter { it.moments >= MIN_MOMENTS }
        }
        val most = big.maxOfOrNull { it.moments } ?: return emptyList()
        return big.map { found ->
            val date = found.day.date
            val near = daysFromAnniversary(date, library.today)
            val rank = StoryRank(if (near <= 3) 0.9f else 0.2f, 0.4f + 0.4f * found.moments / most)
            Triple(found.day, rank, rank.today + rank.matters + weeklyTurn("day:$date", library.today))
        }.sortedWith(compareByDescending<Triple<StoryDay, StoryRank, Float>> { it.third }.thenBy { it.first.date })
            .take(MAX_CARDS).map { (day, rank, _) ->
                StoryCard("day:${day.date}",
                    "${englishDay(day.date.dayOfWeek)} ${day.date.dayOfMonth}\u00A0${englishMonth(day.date.month)}",
                    "${day.date.year}, ${countLine(day.items)}", StoryKind.BIG_DAY,
                    pickMoments(day.items, MAX_ITEMS), rank = rank)
            }
    }
}

/**
 * One place, at least three separate visits in at least two years. A place you are at all the time
 * is not a story, so home, its surroundings and places with many days a year are left out.
 */
internal object PlaceStories : StorySource {
    private const val CELL_DEGREES = 0.003
    private const val MIN_VISITS = 3
    private const val NEW_VISIT_DAYS = 21
    private const val MAX_DAYS_A_YEAR = 12
    private const val FROM_HOME_METERS = 2_000.0
    /** A little more than [FROM_HOME_METERS], as latitude. */
    private const val NEAR_DEGREES = 0.02
    /** One holiday region is one story, however many places in it you go back to. */
    private const val APART_METERS = 25_000.0
    private const val MIN_ITEMS = 5
    private const val MAX_CARDS = 2

    private class Place(val at: TripCoordinate, val visits: List<List<StoryDay>>, val years: Set<Int>)

    private fun key(row: Long, column: Long) = row * 1_000_000L + column

    override fun find(library: StoryLibrary, checkpoint: () -> Unit): List<StoryCard> {
        val home = library.home ?: return emptyList()
        // About 330 m a side; what lies in the eight cells around the busiest one is the same place.
        class There(val date: LocalDate, val items: ArrayList<StoryMedia> = ArrayList(2))
        val cells = HashMap<Long, ArrayList<There>>()
        for (day in library.days) {
            checkpoint()
            for (item in day.items) {
                val at = item.tripCoordinate() ?: continue
                // Most photos are far enough north or south of home to need no more than that.
                if (abs(at.latitude - home.latitude) < NEAR_DEGREES && tripDistanceMeters(home, at) <= FROM_HOME_METERS) continue
                val row = floor(at.latitude / CELL_DEGREES).toLong()
                val column = floor(at.longitude * cos(Math.toRadians(row * CELL_DEGREES)) / CELL_DEGREES).toLong()
                val days = cells.getOrPut(key(row, column)) { ArrayList(2) }
                val same = days.lastOrNull()?.takeIf { it.date == day.date } ?: There(day.date).also { days += it }
                same.items += item
            }
        }
        val taken = HashSet<Long>()
        val places = cells.entries.sortedWith(compareByDescending<Map.Entry<Long, List<There>>> { it.value.size }.thenBy { it.key })
            .mapNotNull { (cell, own) ->
                if (cell in taken) return@mapNotNull null
                val around = (-1..1).flatMap { r -> (-1..1).map { c -> cell + key(r.toLong(), c.toLong()) } }
                    .filter { it in cells && taken.add(it) }
                // Mostly there is nothing in the cells around it, and the days of one cell are in order already.
                val days = if (around.size == 1) own.map { StoryDay(it.date, it.items) }
                    else around.flatMap { cells.getValue(it) }.groupBy({ it.date }, { it.items }).toSortedMap()
                        .map { (date, items) -> StoryDay(date, items.singleOrNull() ?: items.flatten().sortedWith(storyTime)) }
                val years = days.mapTo(HashSet()) { it.date.year }
                if (years.size < 2 || days.size > MAX_DAYS_A_YEAR * years.size) return@mapNotNull null
                val visits = ArrayList<MutableList<StoryDay>>()
                for (day in days) {
                    val before = visits.lastOrNull()?.last()?.date
                    if (before == null || ChronoUnit.DAYS.between(before, day.date) > NEW_VISIT_DAYS) visits += ArrayList<StoryDay>()
                    visits.last() += day
                }
                if (visits.size < MIN_VISITS) null
                else Place(checkNotNull(own.first().items.first().tripCoordinate()), visits, years)
            }
        val kept = ArrayList<Place>()
        for (place in places.sortedWith(compareByDescending<Place> { it.years.size }.thenByDescending { it.visits.size }
            .thenBy { it.visits.first().first().date }))
            if (kept.none { tripDistanceMeters(it.at, place.at) < APART_METERS }) kept += place
        return kept.mapNotNull { place ->
            val items = pickAcross(place.visits, MAX_ITEMS)
            if (items.size < MIN_ITEMS) return@mapNotNull null
            val first = place.visits.first().first()
            StoryCard("place:${first.date}:${first.items.first().uri.hashCode()}", "The same place again",
                "${place.visits.size} visits, ${yearsLine(place.years)}", StoryKind.PLACE, items,
                rank = StoryRank(0.2f, minOf(0.7f, 0.3f + 0.1f * place.years.size)))
        }.sortedByDescending { it.rank!!.matters + weeklyTurn(it.key, library.today) }.take(MAX_CARDS)
    }
}

/**
 * Early mornings and late nights. Atlas knows an instant, not the clock where the photo was taken,
 * so only photos with a position near the home time zone count: noon in Japan is no night.
 */
internal object TimeOfDayStories : StorySource {
    private const val MIN_DAYS = 8
    private const val SAME_CLOCK_DEGREES = 7.5
    private const val LATE_ENDS = 4 * 3_600L
    private const val EARLY_ENDS = 7 * 3_600L

    override fun find(library: StoryLibrary, checkpoint: () -> Unit): List<StoryCard> {
        val home = library.home ?: return emptyList()
        val rules = library.zone.rules
        fun offsetAt(item: StoryMedia) = rules.getOffset(Instant.ofEpochMilli(item.takenAtMillis)).totalSeconds
        val early = ArrayList<StoryDay>()
        val late = ArrayList<StoryDay>()
        for (day in library.days) {
            checkpoint()
            val before = ArrayList<StoryMedia>()
            val after = ArrayList<StoryMedia>()
            // Only on the day the clock changes does every photo have to be asked for its own offset.
            val offset = offsetAt(day.items.first()).takeIf { it == offsetAt(day.items.last()) }
            for (item in day.items) {
                val second = Math.floorMod(item.takenAtMillis / 1000 + (offset ?: offsetAt(item)), 86_400L)
                // A day is in order of time: the rest of it is later still.
                if (second >= EARLY_ENDS) break
                // Exactly midnight is what a date without a time looks like.
                if (item.date == StoryDate.TIME && second != 0L &&
                    item.tripCoordinate()?.let { abs(it.longitude - home.longitude) <= SAME_CLOCK_DEGREES } == true)
                    (if (second < LATE_ENDS) after else before) += item
            }
            if (before.isNotEmpty()) early += StoryDay(day.date, before)
            if (after.isNotEmpty()) late += StoryDay(day.date, after)
        }
        fun story(key: String, title: String, line: String, days: List<StoryDay>): StoryCard? {
            if (days.size < MIN_DAYS) return null
            val years = days.groupBy { it.date.year }
            return StoryCard(key, title, "$line, ${yearsLine(years.keys)}", StoryKind.TIME_OF_DAY,
                pickAcross(years.values.toList(), MAX_ITEMS, perDay = 1), rank = StoryRank(0.2f, 0.4f))
        }
        return listOfNotNull(story("early", "Early mornings", "Before seven", early),
            story("late", "Late nights", "After midnight", late))
    }
}

/** The videos of one year, another year each week. */
internal object VideoStories : StorySource {
    private const val MIN_DAYS = 5
    private const val MAX_VIDEOS = 12

    override fun find(library: StoryLibrary, checkpoint: () -> Unit): List<StoryCard> {
        val years = library.days.mapNotNull { day ->
            day.items.filter { it.isVideo }.takeIf { it.isNotEmpty() }?.let { StoryDay(day.date, it) }
        }.groupBy { it.date.year }.filterValues { it.size >= MIN_DAYS }
        val (year, days) = years.entries.maxByOrNull { weeklyTurn("videos:${it.key}", library.today) } ?: return emptyList()
        return listOf(StoryCard("videos:$year", "Videos from $year", countLine(days.flatMap { it.items }), StoryKind.VIDEOS,
            pickAcross(days.groupBy { it.date.month }.values.toList(), MAX_VIDEOS, perDay = 1), rank = StoryRank(0.2f, 0.5f)))
    }
}

/** "86 photos and 4 videos". */
internal fun countLine(items: List<StoryMedia>): String {
    val videos = items.count { it.isVideo }
    return listOfNotNull(plural(items.size - videos, "photo").takeIf { videos < items.size },
        plural(videos, "video").takeIf { videos > 0 }).joinToString(" and ")
}

internal fun englishMonth(month: Month): String = month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
internal fun englishDay(day: DayOfWeek): String = day.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
