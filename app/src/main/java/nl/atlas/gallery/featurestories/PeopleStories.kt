package nl.atlas.gallery.featurestories

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * STORY-2 (#2532): stories about more than one person, about somebody new, and birthdays. Only
 * people the owner named, and only faces that are confirmed or that Atlas accepted; a face that is
 * still a question never gets here. What two people are to each other is not guessed, and nobody
 * is named as missing.
 */

/** One named person and the photos on screen they are in. */
class StoryPerson(val key: String, val name: String, val born: LocalDate?, val items: List<StoryMedia>)

/** A card and everybody it is about, so that it goes at once when one of them is hidden or ignored. */
class PeopleStory(
    val card: StoryCard,
    val people: Set<String>,
    /** Who the story has each photo for. */
    private val on: Map<String, Set<String>> = card.items.associate { it.uri to people }
) {
    /** The story with the photos that are still theirs in [photos], by person; null when none is left. */
    fun with(photos: Map<String, Set<String>>): PeopleStory? {
        val items = card.items.filter { item -> on.getValue(item.uri).all { item.uri in photos[it].orEmpty() } }
        return if (items.size == card.items.size) this
        else if (items.isEmpty()) null else PeopleStory(card.copy(items = items), people, on)
    }
}

/** Every key of a story of this file starts with this: it can only come back once People has answered. */
internal const val PEOPLE_STORY_KEY = "people:"

internal object PeopleStories {
    private const val MAX_ITEMS = 24
    private const val MAX_PAIRS = 4
    private const val MAX_PAIRS_OF_ONE = 2
    private const val MIN_PAIR_DAYS = 4
    private const val TOGETHER = 4
    private const val NEW_DAYS = 180L
    private const val NEW_MIN_DAYS = 3
    private const val FIRST_WEEKS = 6L
    private const val KNOWN_DAYS = 365L
    private const val BEFORE_BIRTHDAY = 2L
    private const val AFTER_BIRTHDAY = 4L

    /** Whether the photos of somebody outside the largest few are worth reading: their first one is recent. */
    fun mayBeNew(firstAppearanceMs: Long?, today: LocalDate, zone: ZoneId): Boolean = firstAppearanceMs != null &&
        Instant.ofEpochMilli(firstAppearanceMs).atZone(zone).toLocalDate() >= today.minusDays(NEW_DAYS)

    /** [people] in any order; [libraryStart] is the day of the oldest photo on screen that has a date. */
    fun find(people: List<StoryPerson>, today: LocalDate, zone: ZoneId, libraryStart: LocalDate?,
             checkpoint: () -> Unit = {}): List<PeopleStory> {
        fun daysOf(items: List<StoryMedia>) = items.filter { it.date != StoryDate.FILE && !it.isScreenshot && !it.isHidden && !it.isTrashed }
            .distinctBy { it.uri }.sortedWith(storyTime)
            .groupBy { Instant.ofEpochMilli(it.takenAtMillis).atZone(zone).toLocalDate() }
            .filterKeys { it <= today }.map { (date, own) -> StoryDay(date, own) }
        val known = people.sortedBy { it.key }.map { person -> checkpoint(); person to daysOf(person.items) }
        val together = together(known.map { it.first }, ::daysOf, checkpoint)
        return listOfNotNull(together) + pairs(known, today, together, checkpoint) +
            known.mapNotNull { (person, days) -> somebodyNew(person, days, today, libraryStart) } +
            known.mapNotNull { (person, days) -> birthday(person, days, today) }
    }

    /** Two people on the same photo in at least two years: from their first one to their latest one. */
    private fun pairs(known: List<Pair<StoryPerson, List<StoryDay>>>, today: LocalDate, together: PeopleStory?,
                      checkpoint: () -> Unit): List<PeopleStory> {
        class Shared(val a: StoryPerson, val b: StoryPerson, val days: List<StoryDay>)
        val uris = known.map { (person, _) -> person.items.mapTo(HashSet()) { it.uri } }
        val shared = known.indices.flatMap { i -> (i + 1 until known.size).mapNotNull { j ->
            checkpoint()
            val days = known[i].second.mapNotNull { day ->
                day.items.filter { it.uri in uris[j] }.takeIf { it.isNotEmpty() }?.let { StoryDay(day.date, it) }
            }
            if (days.size < MIN_PAIR_DAYS || days.first().date.year == days.last().date.year) null
            else Shared(known[i].first, known[j].first, days)
        } }
        val most = shared.maxOfOrNull { it.days.size } ?: return emptyList()
        val seen = HashMap<String, Int>()
        val shown = listOfNotNull(together?.photos()).toMutableList()
        return shared.map { pair ->
            // Who has the most photos comes first, as in People; the title is the same every time.
            val names = listOf(pair.a, pair.b).sortedWith(compareByDescending<StoryPerson> { it.items.size }.thenBy { it.key })
            val years = pair.days.groupBy { it.date.year }
            val picked = pickAcross(years.values.toList(), MAX_ITEMS)
            val ends = listOf(pair.days.first().items.first(), pair.days.last().items.last())
            val items = (picked.filter { it !in ends }.let { it.take(minOf(it.size, MAX_ITEMS - 2)) } + ends).distinct().sortedWith(storyTime)
            PeopleStory(StoryCard("${PEOPLE_STORY_KEY}pair:${pair.a.key}:${pair.b.key}", "${names[0].name} and ${names[1].name}",
                yearsLine(years.keys), StoryKind.PAIR, items,
                rank = StoryRank(0.3f, 0.6f + 0.3f * pair.days.size / most)), setOf(pair.a.key, pair.b.key))
        }.sortedWith(compareByDescending<PeopleStory> { it.card.rank!!.matters + 0.2f * weeklyTurn(it.card.key, today) }.thenBy { it.card.key })
            .filter { story ->
                // Three who are always together make one story, not three with the same photos.
                val photos = story.photos()
                (story.people.all { (seen[it] ?: 0) < MAX_PAIRS_OF_ONE } && shown.none(photos::repeats)).also { fits ->
                    if (fits) { story.people.forEach { seen.merge(it, 1, Int::plus) }; shown += photos }
                }
            }.take(MAX_PAIRS)
    }

    private fun PeopleStory.photos(): Set<String> = card.items.mapTo(HashSet()) { it.uri }

    /** The photos with four or more named people on them. */
    private fun together(people: List<StoryPerson>, daysOf: (List<StoryMedia>) -> List<StoryDay>, checkpoint: () -> Unit): PeopleStory? {
        val on = HashMap<String, MutableSet<String>>()
        val items = HashMap<String, StoryMedia>()
        for (person in people) {
            checkpoint()
            for (item in person.items) { on.getOrPut(item.uri) { HashSet() } += person.key; items[item.uri] = item }
        }
        val days = daysOf(on.filterValues { it.size >= TOGETHER }.keys.map(items::getValue))
        if (days.size < MIN_PAIR_DAYS) return null
        val years = days.groupBy { it.date.year }
        val picked = pickAcross(years.values.toList(), MAX_ITEMS)
        return PeopleStory(StoryCard("${PEOPLE_STORY_KEY}together", "Together", "Four or more people, ${yearsLine(years.keys)}",
            StoryKind.TOGETHER, picked, rank = StoryRank(0.3f, 0.9f)), picked.flatMapTo(HashSet()) { on.getValue(it.uri) },
            picked.associate { it.uri to on.getValue(it.uri) })
    }

    /** The first weeks of somebody whose photos all began in the last half year, in a library that is older than that. */
    private fun somebodyNew(person: StoryPerson, all: List<StoryDay>, today: LocalDate, libraryStart: LocalDate?): PeopleStory? {
        val first = all.firstOrNull()?.date ?: return null
        val days = all.filter { it.date < first.plusWeeks(FIRST_WEEKS) }
        if (days.size < NEW_MIN_DAYS || first < today.minusDays(NEW_DAYS) || libraryStart == null ||
            libraryStart > first.minusDays(KNOWN_DAYS)) return null
        val months = listOf(first, days.last().date).map { englishMonth(it.month) }.distinct()
        return PeopleStory(StoryCard("${PEOPLE_STORY_KEY}new:${person.key}", "${person.name}’s first photos",
            "${months.joinToString(" to ")} ${days.last().date.year}", StoryKind.SOMEBODY_NEW,
            pickAcross(days.chunked(maxOf(1, days.size / 6)), MAX_ITEMS), rank = StoryRank(0.6f, 0.9f)), setOf(person.key))
    }

    /** Earlier birthdays, in the days around this one. No age and no wish: Atlas does not know how this person is. */
    private fun birthday(person: StoryPerson, days: List<StoryDay>, today: LocalDate): PeopleStory? {
        val born = person.born ?: return null
        // 29 February is on 1 March in other years, as in YearsStoryPlanner.ageOn.
        fun birthdayIn(year: Int): LocalDate = runCatching { born.withYear(year) }.getOrElse { LocalDate.of(year, 3, 1) }
        val now = (today.year - 1..today.year + 1).map(::birthdayIn)
            .firstOrNull { today in it.minusDays(BEFORE_BIRTHDAY)..it.plusDays(AFTER_BIRTHDAY) } ?: return null
        val years = days.mapNotNull { day ->
            (day.date.year - 1..day.date.year + 1).firstOrNull { year ->
                year in born.year until now.year && abs(ChronoUnit.DAYS.between(birthdayIn(year), day.date)) <= 1
            }?.let { it to day }
        }.groupBy({ it.first }, { it.second }).toSortedMap()
        if (years.size < 2) return null
        return PeopleStory(StoryCard("${PEOPLE_STORY_KEY}birthday:${person.key}", "${person.name}’s birthdays", yearsLine(years.keys),
            StoryKind.BIRTHDAY, pickAcross(years.values.toList(), MAX_ITEMS), rank = StoryRank(1f, 0.9f)), setOf(person.key))
    }
}
