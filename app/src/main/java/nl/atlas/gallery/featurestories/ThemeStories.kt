package nl.atlas.gallery.featurestories

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * STORY-3 (#2533): what comes back in the photos over the years, such as snow or a dog, from the
 * tags the phone already made (TAGS-1). A single tag is a suggestion and is sometimes wrong, so a
 * day counts only when two of its moments carry the tag, and at least a quarter of them: one wrong
 * photo or burst is no day, and neither are two in a day of a hundred photos.
 */

/** [seasonal]: only in the weeks of the year it was photographed in before. */
internal class StoryTheme(val tag: String, val title: String, val seasonal: Boolean = false, val pet: Boolean = false)

/** Every key of a story of this file starts with this. */
internal const val THEME_STORY_KEY = "theme:"

internal object ThemeStories {
    private const val MAX_ITEMS = 24
    private const val MAX_THEMES = 3
    private const val MIN_DAYS = 4
    private const val MIN_YEARS = 2
    private const val MOMENTS_A_DAY = 2
    private const val PART_OF_DAY = 4
    private const val NEAR_DAYS = 30

    /** Only tags that were right at least four times in five in `tags0_calibration.json`; a test checks it. */
    val THEMES = listOf(
        StoryTheme("snow", "Snow", seasonal = true),
        StoryTheme("christmas", "Christmas", seasonal = true),
        StoryTheme("fireworks", "Fireworks", seasonal = true),
        StoryTheme("dog", "Dogs", pet = true),
        StoryTheme("cat", "Cats", pet = true),
        StoryTheme("horse", "Horses"),
        StoryTheme("rabbit", "Rabbits", pet = true),
        StoryTheme("sheep", "Sheep"),
        StoryTheme("cow", "Cows"),
        StoryTheme("sunset", "Sunsets"),
        StoryTheme("waterfall", "Waterfalls"),
        StoryTheme("boat", "Boats"),
        StoryTheme("lighthouse", "Lighthouses"),
        StoryTheme("windmill", "Windmills"),
        StoryTheme("aquarium", "Aquariums"),
        StoryTheme("swimming", "Swimming"),
        StoryTheme("football", "Football"),
        StoryTheme("tennis", "Tennis"),
        StoryTheme("basketball", "Basketball"),
        StoryTheme("bicycle", "Bicycles"),
        StoryTheme("train", "Trains"),
        StoryTheme("wedding", "Weddings"),
        StoryTheme("dance", "Dancing")
    )

    /**
     * [tagged]: per tag the items on screen that carry it, in any order. [momentsOn]: how many
     * moments a day has in the whole library ([momentsPerDay]).
     */
    fun find(tagged: Map<String, List<StoryMedia>>, momentsOn: (LocalDate) -> Int, today: LocalDate, zone: ZoneId,
             checkpoint: () -> Unit = {}): List<StoryCard> =
        THEMES.mapNotNull { theme ->
            checkpoint()
            tagged[theme.tag]?.let { story(theme, storyDays(it, today, zone), momentsOn, today) }
        }.sortedWith(compareByDescending<StoryCard> { it.rank!!.today + it.rank.matters + weeklyTurn(it.key, today) }.thenBy { it.key })
            .take(MAX_THEMES)

    private fun story(theme: StoryTheme, all: List<StoryDay>, momentsOn: (LocalDate) -> Int, today: LocalDate): StoryCard? {
        val days = all.filter { day ->
            val own = momentsOf(day.items).size
            own >= MOMENTS_A_DAY && own * PART_OF_DAY >= momentsOn(day.date)
        }
        val years = days.groupBy { it.date.year }
        if (days.size < MIN_DAYS || years.size < MIN_YEARS) return null
        // The season is the one of these photos, so it is right on both halves of the world.
        val near = days.filter { it.date < today && daysFromAnniversary(it.date, today) <= NEAR_DAYS }
        if (theme.seasonal && near.map { it.date.year }.toSet().size < MIN_YEARS) return null
        val fits = if (theme.seasonal) 0.8f else 0.2f + 0.4f * near.size / days.size
        return StoryCard("$THEME_STORY_KEY${theme.tag}", theme.title, yearsLine(years.keys), StoryKind.THEME,
            pickAcross(years.values.toList(), MAX_ITEMS), rank = StoryRank(fits, if (theme.pet) 0.7f else 0.5f))
    }
}
