package nl.atlas.gallery.featurestories

import java.io.File
import java.time.LocalDate
import nl.atlas.gallery.featurevisual.tags.TagMatrixCodec
import nl.atlas.gallery.featurevisual.tags.TagVocabulary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Invented photos; which tags they carry is said here. */
class ThemeStoriesTest {
    private val f = StoryFixture()
    private fun find(vararg tagged: Pair<String, List<StoryMedia>>, today: LocalDate = f.today) =
        ThemeStories.find(tagged.toMap(), momentsPerDay(f.media.map { it.takenAtMillis }.sorted().toLongArray(), f.zone), today, f.zone)
    /** Three photos, twenty minutes apart, on the same day in each of these years. */
    private fun each(years: IntRange, month: Int, day: Int) = years.flatMap { f.day(LocalDate.of(it, month, day), 3) }

    @Test fun aDogOverTheYears() {
        val walks = each(2021..2025, 3, 7) + each(2022..2024, 10, 2)
        val story = find("dog" to walks).single()
        assertEquals("Dogs", story.title)
        assertEquals("2021 to 2025", story.caption)
        assertEquals(StoryKind.THEME, story.kind)
        assertEquals(24, story.items.size)
    }

    @Test fun onePhotoOrOneBurstOfADayIsNoDay() {
        val singles = (0..200L).flatMap { f.day(LocalDate.of(2018, 1, 1).plusDays(it * 11), 1) }
        val bursts = (0..200L).flatMap { f.day(LocalDate.of(2018, 1, 5).plusDays(it * 11), 5, apart = 1) }
        assertTrue(find("dog" to singles + bursts).isEmpty())
    }

    @Test fun aFewPhotosOfAVeryFullDayAreNoDay() {
        val seen = each(2021..2025, 3, 7)
        assertEquals(1, find("dog" to seen).size)
        (2021..2025).forEach { f.day(LocalDate.of(it, 3, 7), 20, hour = 13) }
        assertTrue(find("dog" to seen).isEmpty())
    }

    @Test fun momentsOfADay() {
        val day = LocalDate.of(2024, 3, 31) // the clock goes forward
        f.day(day.minusDays(1), 3, hour = 23, apart = 15)
        f.day(day, 4, apart = 5)
        f.day(day, 2, hour = 23, apart = 40)
        f.day(day.plusDays(1), 1, hour = 0)
        val moments = momentsPerDay(f.media.map { it.takenAtMillis }.sorted().toLongArray(), f.zone)
        assertEquals(listOf(3, 4, 1, 0), (-1L..2L).map { moments(day.plusDays(it)) })
    }

    @Test fun oneYearOrThreeDaysIsNoStory() {
        assertTrue(find("dog" to (1..9).flatMap { f.day(LocalDate.of(2024, it, 3), 3) }).isEmpty())
        assertTrue(find("dog" to each(2021..2023, 3, 7)).isEmpty())
    }

    @Test fun snowComesInTheWeeksItWasThereBefore() {
        val winters = each(2021..2025, 1, 20)
        assertEquals("Snow", find("snow" to winters, today = LocalDate.of(2026, 2, 3)).single().title)
        assertTrue("not in May", find("snow" to winters).isEmpty())
        val july = each(2021..2025, 7, 20)
        assertEquals("and in July where July is winter", 1, find("snow" to july, today = LocalDate.of(2026, 7, 25)).size)
    }

    @Test fun atMostThreeAndTheyTakeTurns() {
        val tags = listOf("dog", "cat", "horse", "sunset", "boat", "swimming", "train")
        val all = tags.map { it to each(2019..2025, 10, 2) }.toTypedArray()
        val weeks = (0L..7L).map { week -> find(*all, today = f.today.plusWeeks(week)).map { it.key } }
        assertTrue(weeks.all { it.size == 3 })
        assertTrue(weeks.toSet().size > 1)
        assertEquals(find(*all), find(*all.reversedArray()))
    }

    @Test fun fileDatesAndScreenshotsAreNoMemory() {
        val copied = each(2021..2025, 3, 7).map { it.copy(date = StoryDate.FILE) }
        val shots = each(2021..2025, 3, 7).map { it.copy(isScreenshot = true) }
        assertTrue(find("dog" to copied, "cat" to shots).isEmpty())
    }

    @Test fun everyThemeIsATagThatWasRightFourTimesInFive() {
        // Each tag is an object that starts with its id; `precision` is missing where there was too little to measure.
        val measured = repo("docs/visual-search/results/tags0_calibration.json").readText().split("\"id\": \"").drop(1).associate {
            it.substringBefore('"') to (Regex("\"precision\": ([0-9.]+)").find(it)?.groupValues?.get(1)?.toDouble() ?: 0.0)
        }
        assertEquals(159, measured.size)
        val assets = "app/src/main/assets/models/siglip2_tags"
        val shipped = TagMatrixCodec.decode(repo("$assets/tags.bin").readBytes()).tags.filter { it.defaultOn }.map { it.id }
        val named = TagVocabulary.parse(repo("$assets/tags.tsv").readText()).map { it.id }
        for (theme in ThemeStories.THEMES) {
            assertTrue("${theme.tag}: ${measured[theme.tag]}", (measured[theme.tag] ?: 0.0) >= 0.8)
            assertTrue(theme.tag, theme.tag in shipped && theme.tag in named)
        }
        assertEquals(ThemeStories.THEMES.size, ThemeStories.THEMES.map { it.tag }.toSet().size)
    }

    private fun repo(path: String): File = listOf(File(path), File("../$path")).first { it.exists() }
}
