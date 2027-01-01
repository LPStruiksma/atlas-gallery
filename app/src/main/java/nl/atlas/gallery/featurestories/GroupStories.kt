package nl.atlas.gallery.featurestories

import java.time.LocalDate
import java.time.ZoneId

/*
 * STORY-5 (#2556): stories of the people the owner put together, under the owner's own word for
 * them. Atlas adds nobody and gives nobody a word. The words are on the owner's phone only: a
 * card's key does not have them, so nothing that names a story by its key can write them down.
 */

/** People who belong together: [word] is what the owner calls them, [key] the same one in any spelling. */
data class StoryGroup(val key: String, val word: String, val people: Set<String>)

internal object GroupStories {
    /** So many named people make a group, and so many of them make a day of the group. */
    const val SEVERAL = 3
    private const val MAX_ITEMS = 24
    private const val MAX_GROUPS = 4
    private const val MIN_DAYS = 4
    /** Without a photo of any of them for this long, who was there before and after need not have met. */
    private const val APART_MILLIS = 3 * 3_600_000L

    /** [people] may hold others too, and somebody of a group may be missing from it. */
    fun find(groups: List<StoryGroup>, people: List<StoryPerson>, today: LocalDate, zone: ZoneId,
             checkpoint: () -> Unit = {}): List<PeopleStory> {
        class Found(val group: StoryGroup, val days: List<StoryDay>, val on: Map<String, Set<String>>)
        val found = groups.mapNotNull { group ->
            checkpoint()
            val on = HashMap<String, MutableSet<String>>()
            val items = HashMap<String, StoryMedia>()
            for (person in people) if (person.key in group.people) for (item in person.items) {
                on.getOrPut(item.uri) { HashSet() } += person.key
                items[item.uri] = item
            }
            val days = storyDays(items.values.toList(), today, zone).mapNotNull { day ->
                day.items.untilApart().filter { it.flatMapTo(HashSet()) { item -> on.getValue(item.uri) }.size >= SEVERAL }
                    .flatten().takeIf { it.isNotEmpty() }
                    // A photo with more than one of them on it says more than a portrait.
                    ?.let { met -> StoryDay(day.date, met.filter { on.getValue(it.uri).size > 1 }.ifEmpty { met }) }
            }
            if (days.size < MIN_DAYS || days.first().date.year == days.last().date.year) null else Found(group, days, on)
        }
        val most = found.maxOfOrNull { it.days.size } ?: return emptyList()
        val shown = ArrayList<Set<String>>()
        return found.map { one ->
            val years = one.days.groupBy { it.date.year }
            val picked = pickAcross(years.values.toList(), MAX_ITEMS)
            PeopleStory(StoryCard("${PEOPLE_STORY_KEY}group:${one.group.key.hashCode().toUInt().toString(16)}", one.group.word,
                yearsLine(years.keys), StoryKind.GROUP, picked, rank = StoryRank(0.3f, 0.7f + 0.25f * one.days.size / most)),
                picked.flatMapTo(HashSet()) { one.on.getValue(it.uri) },
                picked.associate { it.uri to one.on.getValue(it.uri) }, group = one.group.key)
        }.sortedWith(compareByDescending<PeopleStory> { it.card.rank!!.matters + 0.2f * weeklyTurn(it.card.key, today) }.thenBy { it.card.key })
            .filter { story ->
                // The same people under two words are one story.
                val photos = story.card.items.mapTo(HashSet()) { it.uri }
                shown.none(photos::repeats).also { if (it) shown += photos }
            }.take(MAX_GROUPS)
    }

    private fun List<StoryMedia>.untilApart(): List<List<StoryMedia>> {
        val out = ArrayList<MutableList<StoryMedia>>()
        for (item in this) {
            val last = out.lastOrNull()
            if (last == null || item.takenAtMillis - last.last().takenAtMillis > APART_MILLIS) out += mutableListOf(item) else last += item
        }
        return out
    }
}
