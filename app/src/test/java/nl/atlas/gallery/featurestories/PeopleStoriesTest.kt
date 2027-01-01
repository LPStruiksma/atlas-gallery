package nl.atlas.gallery.featurestories

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Invented people on invented days. */
class PeopleStoriesTest {
    private val f = StoryFixture()
    private val start = LocalDate.of(2015, 1, 1)
    private fun person(name: String, vararg items: List<StoryMedia>, born: LocalDate? = null) =
        StoryPerson(name.lowercase(), name, born, items.toList().flatten())
    private fun find(vararg people: StoryPerson, start: LocalDate? = this.start) =
        PeopleStories.find(people.toList(), f.today, f.zone, start)
    private fun List<PeopleStory>.of(kind: StoryKind) = filter { it.card.kind == kind }

    @Test fun twoPeopleFromTheirFirstPhotoToTheLatest() {
        val shared = (2019..2025).flatMap { year -> (1..6).flatMap { f.day(LocalDate.of(year, it, 3), 2) } }
        val alone = f.day(LocalDate.of(2018, 1, 3), 5)
        val story = find(person("Daan", shared), person("Mila", shared, alone)).of(StoryKind.PAIR).single()
        assertEquals("Mila and Daan", story.card.title)
        assertEquals("2019 to 2025", story.card.caption)
        assertEquals(setOf("daan", "mila"), story.people)
        assertEquals(24, story.card.items.size)
        assertEquals(shared.first(), story.card.items.first())
        assertEquals(shared.last(), story.card.items.last())
        assertTrue("only photos with both", story.card.items.none { it in alone })
    }

    @Test fun oneYearOrThreeDaysTogetherIsNoStory() {
        val oneYear = (1..9).flatMap { f.day(LocalDate.of(2024, it, 3)) }
        val threeDays = listOf(2020, 2021, 2022).flatMap { f.day(LocalDate.of(it, 5, 1), 4) }
        assertTrue(find(person("A", oneYear), person("B", oneYear)).isEmpty())
        assertTrue(find(person("A", threeDays), person("B", threeDays)).isEmpty())
    }

    @Test fun oneBusyPersonDoesNotFillThePage() {
        val shared = ('B'..'G').associateWith { name -> (2019..2025).flatMap { f.day(LocalDate.of(it, 5, 1 + (name - 'A')), 2) } }
        val a = person("A", *shared.values.toTypedArray())
        val others = shared.map { (name, items) -> person("$name", items) }
        val pairs = find(a, *others.toTypedArray()).of(StoryKind.PAIR)
        assertEquals("one person is in two of them at most", 2, pairs.size)
    }

    @Test fun threeWhoAreAlwaysTogetherAreOnePair() {
        val all = (2019..2025).flatMap { f.day(LocalDate.of(it, 5, 1), 2) }
        assertEquals(1, find(person("A", all), person("B", all), person("C", all)).size)
        val four = find(person("A", all), person("B", all), person("C", all), person("D", all))
        assertEquals("and four are Together", listOf(StoryKind.TOGETHER), four.map { it.card.kind })
    }

    @Test fun togetherIsFourOrMorePeopleOnOnePhoto() {
        val four = (2019..2023).flatMap { f.day(LocalDate.of(it, 12, 25)) }
        val three = f.day(LocalDate.of(2024, 12, 25), 5)
        val people = listOf("A", "B", "C").map { person(it, four, three) } + person("D", four) + person("E", f.day(LocalDate.of(2020, 1, 1)))
        val story = find(*people.toTypedArray()).of(StoryKind.TOGETHER).single()
        assertEquals("Four or more people, 2019 to 2023", story.card.caption)
        assertEquals(four, story.card.items)
        assertEquals("who is not on it does not count", setOf("a", "b", "c", "d"), story.people)
        assertTrue(find(*people.take(3).toTypedArray()).of(StoryKind.TOGETHER).isEmpty())
    }

    /** Somebody was taken off a photo, and People has not been read again yet. */
    @Test fun aPhotoSomebodyWasTakenOffLeavesEveryStoryAboutThem() {
        val all = (2019..2025).flatMap { f.day(LocalDate.of(it, 5, 1)) }
        fun uris(items: List<StoryMedia>) = items.mapTo(HashSet()) { it.uri }
        val pair = find(person("A", all), person("B", all)).single()
        val photos = mapOf("a" to uris(all), "b" to uris(all))
        assertSame("nothing changed", pair, pair.with(photos))
        assertEquals(all.drop(1), pair.with(photos + ("b" to uris(all.drop(1))))!!.card.items)
        assertNull("nothing is left", pair.with(photos + ("a" to emptySet())))
        // Of a photo of five, only who was on it counts.
        val four = find(*("ABCD".map { person("$it", all) } + person("E", all.take(2))).toTypedArray()).of(StoryKind.TOGETHER).single()
        val five = ("abcd".associate { "$it" to uris(all) }) + ("e" to uris(all.take(1)))
        assertEquals(all - all[1], four.with(five)!!.card.items)
    }

    @Test fun somebodyNewIsNewToTheLibraryAndNotTheLibraryItself() {
        val recent = (0..5).flatMap { f.day(LocalDate.of(2026, 2, 20).plusDays(it * 12L), 2) }
        val story = find(person("Noor", recent)).single()
        assertEquals("Noor’s first photos", story.card.title)
        assertEquals("February to March 2026", story.card.caption)
        assertEquals("only the first weeks, whatever came later", recent.take(8), story.card.items)
        assertTrue("twice in the first weeks is too little", find(person("Noor", recent.take(4) + recent.takeLast(4))).isEmpty())
        assertTrue("the photos began then too", find(person("Noor", recent), start = LocalDate.of(2025, 12, 1)).isEmpty())
        assertTrue(find(person("Noor", recent), start = null).isEmpty())
        assertTrue("already there last year", find(person("Noor", f.day(LocalDate.of(2025, 3, 1)), recent)).isEmpty())
    }

    @Test fun birthdaysComeUpAroundTheDayOnly() {
        val photos = (2019..2025).flatMap { f.day(LocalDate.of(it, 5, 15), 2) + f.day(LocalDate.of(it, 6, 20), 2) }
        fun on(born: LocalDate?) = find(person("Mila", photos, born = born)).of(StoryKind.BIRTHDAY).singleOrNull()?.card
        val card = checkNotNull(on(LocalDate.of(2020, 5, 16)))
        assertEquals("Mila’s birthdays", card.title)
        assertEquals("from the day of birth, and not this year's", "2020 to 2025", card.caption)
        assertTrue(card.items.all { f.dayOf(it).monthValue == 5 })
        assertNull(on(LocalDate.of(2020, 5, 17)))
        assertNull(on(LocalDate.of(2020, 5, 9)))
        assertNull(on(null))
    }

    @Test fun aBirthdayOnTheLeapDayAndOneAcrossNewYear() {
        val leap = StoryFixture(LocalDate.of(2026, 3, 1))
        val march = listOf(2023, 2025).flatMap { leap.day(LocalDate.of(it, 3, 1), 2) } + leap.day(LocalDate.of(2024, 2, 29), 2)
        val card = PeopleStories.find(listOf(StoryPerson("m", "Mila", LocalDate.of(2020, 2, 29), march)), leap.today, leap.zone, start).single().card
        assertEquals(6, card.items.size)
        val eve = StoryFixture(LocalDate.of(2026, 12, 31))
        val january = listOf(2023, 2024, 2025, 2026).flatMap { eve.day(LocalDate.of(it, 1, 1), 1) }
        val next = PeopleStories.find(listOf(StoryPerson("m", "Mila", LocalDate.of(2000, 1, 1), january)), eve.today, eve.zone, start)
            .single { it.card.kind == StoryKind.BIRTHDAY }.card
        assertEquals("2023 to 2026", next.caption)
    }

    @Test fun whatIsHiddenOrHasNoDateIsInNone() {
        val shared = (2019..2025).flatMap { f.day(LocalDate.of(it, 5, 1), 1) }
        fun changed(change: (StoryMedia) -> StoryMedia) = shared.map(change).let { find(person("A", it), person("B", it)) }
        assertEquals(1, changed { it }.size)
        for (change in listOf<(StoryMedia) -> StoryMedia>({ it.copy(isHidden = true) }, { it.copy(isTrashed = true) },
            { it.copy(date = StoryDate.FILE) }, { it.copy(isScreenshot = true) })) assertTrue(changed(change).isEmpty())
    }
}
