package nl.atlas.gallery.featurestories

import java.time.LocalDate
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.storyGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Invented people, groups and days. */
class GroupStoriesTest {
    private val f = StoryFixture()
    private fun person(name: String, vararg items: List<StoryMedia>) = StoryPerson(name, name, null, items.toList().flatten())
    private fun group(word: String, vararg people: String) = StoryGroup(word.lowercase(), word, people.toSet())
    private fun find(groups: List<StoryGroup>, vararg people: StoryPerson) = GroupStories.find(groups, people.toList(), f.today, f.zone)
    private fun yearly(vararg years: Int, count: Int = 2, month: Int = 6) = years.flatMap { f.day(LocalDate.of(it, month, 1), count) }

    @Test fun theDaysThreeOfThemWereTogetherUnderTheOwnersWord() {
        val all = yearly(2019, 2021, 2023, 2025)
        val alone = f.day(LocalDate.of(2020, 3, 1), 6)
        val two = f.day(LocalDate.of(2022, 3, 1), 6)
        val outsider = f.day(LocalDate.of(2024, 3, 1), 6)
        val story = find(listOf(group("Rowing", "a", "b", "c", "d")), person("a", all, alone, two), person("b", all, two),
            person("c", all), person("e", all, outsider)).single()
        assertEquals("Rowing", story.card.title)
        assertEquals("2019 to 2025", story.card.caption)
        assertEquals(StoryKind.GROUP, story.card.kind)
        assertEquals(all, story.card.items)
        assertEquals("only who is on its photos and in the group", setOf("a", "b", "c"), story.people)
        assertEquals("rowing", story.group)
        assertFalse("the word is not in the key", "rowing" in story.card.key.lowercase())
    }

    @Test fun theyNeedNotBeOnOnePhotoButOnOneOccasion() {
        fun occasions(hours: Long) = listOf(2022, 2023, 2024, 2025).map { f.day(LocalDate.of(it, 6, 1), 3, apart = hours * 60) }
        fun story(days: List<List<StoryMedia>>) = find(listOf(group("Rowing", "a", "b", "c")),
            person("a", days.map { it[0] }), person("b", days.map { it[1] }), person("c", days.map { it[2] }))
        assertEquals(12, story(occasions(2)).single().card.items.size)
        assertTrue("breakfast with one and dinner with another is no meeting", story(occasions(5)).isEmpty())
    }

    @Test fun aPhotoWithMoreOfThemGoesBeforeAPortrait() {
        val days = listOf(2022, 2023, 2024, 2025).map { f.day(LocalDate.of(it, 6, 1), 4) }
        val together = days.map { it[3] }
        val story = find(listOf(group("Rowing", "a", "b", "c")), person("a", days.flatten()), person("b", together), person("c", together)).single()
        assertEquals(together, story.card.items)
    }

    @Test fun onePartyOrOneYearIsNoStoryOfAGroup() {
        val rowing = listOf(group("Rowing", "a", "b", "c"))
        fun of(items: List<StoryMedia>) = find(rowing, person("a", items), person("b", items), person("c", items))
        assertTrue("one party", of(f.day(LocalDate.of(2024, 6, 1), 30)).isEmpty())
        assertTrue("one year", of((1..9).flatMap { f.day(LocalDate.of(2024, it, 1)) }).isEmpty())
        assertTrue("three days", of(yearly(2022, 2023, 2024)).isEmpty())
        assertEquals("four days", 1, of(yearly(2021, 2022, 2023, 2024)).size)
    }

    @Test fun theSamePeopleUnderTwoWordsAreOneStoryAndAtMostFourGroupsHaveOne() {
        val all = yearly(2019, 2021, 2023, 2025)
        val people = listOf("a", "b", "c").map { person(it, all) }.toTypedArray()
        assertEquals(1, find(listOf(group("Rowing", "a", "b", "c"), group("Cambridge", "a", "b", "c")), *people).size)
        val six = (1..6).map { n -> yearly(2019, 2021, 2023, 2025, month = n) }
        val many = six.flatMapIndexed { n, items -> listOf("a", "b", "c").map { person("$it$n", items) } }.toTypedArray()
        assertEquals(4, find(six.indices.map { group("Group $it", "a$it", "b$it", "c$it") }, *many).size)
    }

    @Test fun aGroupHasThreeNamedPeopleInAnySpellingAndTheFamilyIsItsRolesToo() {
        fun state(vararg people: Pair<String, PersonGroups>) = PersonGroupState(mapOf(*people))
        val rowing = state("a" to PersonGroups(null, setOf("rowing")), "b" to PersonGroups("Friend", setOf("Rowing")),
            "c" to PersonGroups(null, setOf("Rowing", "Work")), "d" to PersonGroups("Friend"))
        assertEquals(listOf(StoryGroup("rowing", "Rowing", setOf("a", "b", "c"))), storyGroups(rowing, setOf("a", "b", "c", "d")))
        assertEquals("somebody without a name does not count", emptyList<StoryGroup>(), storyGroups(rowing, setOf("a", "b", "d")))
        val roles = state("a" to PersonGroups("Mother"), "b" to PersonGroups("Son"), "c" to PersonGroups("sister"), "d" to PersonGroups("Partner"))
        assertEquals("a partner is only family when the owner says so", listOf(StoryGroup("family", "Family", setOf("a", "b", "c"))),
            storyGroups(roles, setOf("a", "b", "c", "d")))
        val both = state("a" to PersonGroups("Mother"), "b" to PersonGroups("Son"), "d" to PersonGroups("Partner", setOf("family")))
        assertEquals(listOf(StoryGroup("family", "family", setOf("a", "b", "d"))), storyGroups(both, setOf("a", "b", "d")))
    }

    @Test fun togetherGivesWayToTheSamePeopleUnderTheirOwnWord() {
        val all = yearly(2019, 2021, 2023, 2025)
        val people = listOf("a", "b", "c", "d").map { person(it, all) }
        val together = PeopleStories.find(people, f.today, f.zone, null).map { it.card }
        assertTrue(together.any { it.kind == StoryKind.TOGETHER })
        val rowing = find(listOf(group("Rowing", "a", "b", "c", "d")), *people.toTypedArray()).map { it.card }
        assertEquals(listOf(StoryKind.GROUP), arrangeStories(together + rowing, f.today, f.zone).map { it.kind })
        assertNotEquals("and stays without it", emptyList<StoryCard>(), arrangeStories(together, f.today, f.zone))
    }
}
