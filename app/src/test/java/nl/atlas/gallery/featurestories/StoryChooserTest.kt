package nl.atlas.gallery.featurestories

import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryChooserTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val today = LocalDate.of(2026, 5, 14) // a Thursday
    private var next = 0
    private fun items(count: Int) = List(count) { StoryMedia("content://atlas/${next++}", 1_600_000_000_000L + next * 86_400_000L) }
    private fun card(kind: StoryKind, key: String = "$kind-${next++}", items: List<StoryMedia> = items(5), rank: StoryRank? = null) =
        StoryCard(key, key, "", kind, items, rank = rank)
    private fun arrange(cards: List<StoryCard>, on: LocalDate = today) = arrangeStories(cards, on, zone)

    @Test fun whatFitsTodayStandsFirstAndOwnStoriesLast() {
        val own = listOf(card(StoryKind.MANUAL), card(StoryKind.MANUAL))
        val day = card(StoryKind.ON_THIS_DAY)
        val page = arrange(own + List(4) { card(StoryKind.TRIP) } + card(StoryKind.LAST_MONTH) + day)
        assertEquals(day, page.first())
        assertEquals(own, page.takeLast(2))
        assertEquals(8, page.size)
    }

    @Test fun kindsAlternateWhileThereIsAnother() {
        val page = arrange(List(6) { card(StoryKind.TRIP) } + List(6) { card(StoryKind.PERSON_YEARS) } +
            List(3) { card(StoryKind.BIG_DAY, rank = StoryRank(0.2f, 0.6f)) }).map { it.kind }
        assertEquals(15, page.size)
        assertTrue("$page", page.zipWithNext().take(11).none { (a, b) -> a == b })
        assertEquals(3, page.take(4).toSet().size)
    }

    @Test fun aNewStoryThatRepeatsAnotherIsLeftOutAndTheOldOneStays() {
        val trip = card(StoryKind.TRIP, items = items(10))
        val month = card(StoryKind.LAST_MONTH, items = trip.items.take(9))
        val same = card(StoryKind.YEAR, items = trip.items.take(6) + items(3), rank = StoryRank(1f, 1f))
        val other = card(StoryKind.YEAR, items = trip.items.take(3) + items(6), rank = StoryRank(0f, 0f))
        assertEquals(setOf(trip.key, month.key, other.key), arrange(listOf(trip, month, same, other)).map { it.key }.toSet())
    }

    @Test fun aStoryAboutTwoPeopleStaysBesideTheYearsOfOneOfThem() {
        val years = card(StoryKind.PERSON_YEARS, items = items(10))
        val pair = card(StoryKind.PAIR, items = years.items.take(6), rank = StoryRank(0f, 0f))
        assertEquals(2, arrange(listOf(years, pair)).size)
        val group = card(StoryKind.TOGETHER, items = pair.items.take(4), rank = StoryRank(0f, 0f))
        assertEquals("a group stands first in line for its photos", setOf(years.key, group.key),
            arrange(listOf(years, pair.copy(items = pair.items.take(5)), group)).map { it.key }.toSet())
        assertEquals("also when a pair has all of them and more", 3,
            arrange(listOf(years, pair.copy(items = pair.items.take(4) + items(9)), group)).size)
    }

    @Test fun noTwoStoriesShowTheSameCoverWhileOneHasAnother() {
        val shared = items(1)
        val day = card(StoryKind.ON_THIS_DAY, items = shared + items(3))
        val month = card(StoryKind.LAST_MONTH, items = shared + items(4))
        val page = arrange(listOf(day, month))
        assertEquals(shared.single(), page.first().cover)
        assertEquals(month.items[3], page.last().cover)
        val alone = card(StoryKind.MANUAL, items = shared)
        assertEquals("nothing else to show", shared.single(), arrange(listOf(day, alone)).last().cover)
        assertEquals("a page arranged again stays the same", page, arrange(page))
    }

    @Test fun theOrderHoldsForAWeekAndThenTurns() {
        val cards = List(8) { card(StoryKind.PERSON_YEARS, "years:$it") }
        val monday = LocalDate.of(2026, 5, 11)
        val week = (0L..6L).map { arrange(cards, monday.plusDays(it)) }
        assertEquals(1, week.toSet().size)
        assertEquals("the input order does not matter", week.first(), arrange(cards.reversed(), monday))
        assertTrue((1L..6L).map { arrange(cards, monday.plusWeeks(it)).first() }.toSet().size > 1)
    }

    @Test fun aTurnIsSpreadOverZeroToOne() {
        val turns = (0 until 2_000).map { weeklyTurn("key:$it", today) }
        assertTrue(turns.all { it in 0f..1f })
        assertEquals(0.5, turns.average(), 0.03)
    }

    @Test fun anAnniversaryIsNearFromEitherSideOfNewYear() {
        assertEquals(1, daysFromAnniversary(LocalDate.of(2024, 5, 15), today))
        assertEquals(2, daysFromAnniversary(LocalDate.of(2024, 12, 31), LocalDate.of(2026, 1, 2)))
        assertEquals(2, daysFromAnniversary(LocalDate.of(2024, 1, 2), LocalDate.of(2025, 12, 31)))
        assertEquals("taken yesterday", 364, daysFromAnniversary(today.minusDays(1), today))
    }

    @Test fun aLibraryOfYearsGivesAVariedPage() {
        val f = StoryFixture(LocalDate.of(2026, 12, 31))
        for (year in 2021..2026) {
            repeat(110) { n ->
                val day = LocalDate.of(year, 1, 1).plusDays(n * 3L + year % 3)
                f.day(day, 1 + n % 3, hour = if (n % 11 == 0) 5 else 11, place = f.home, video = n % 9 == 0)
            }
            f.day(LocalDate.of(year, 6, 13), 32, place = f.home)
            repeat(4) { f.day(LocalDate.of(year, 8, 2 + it), 6, place = 43.0 + it * 0.1 to 6.0) }
        }
        val page = f.page()
        val kinds = page.map { it.kind }
        println("STORY-1 page: " + page.joinToString { "${it.title} (${it.caption})" })
        assertTrue("$kinds", kinds.toSet().size >= 8)
        assertEquals(6, kinds.take(6).toSet().size)
        assertEquals(page, f.page())
        assertTrue(page.all { it.items.isNotEmpty() && it.items.size == it.items.toSet().size })
    }

    @Test fun aHundredAndFiftyThousandItemsTakeAtMostTwiceTheOldPlanner() {
        val f = StoryFixture(LocalDate.of(2026, 12, 31))
        val start = LocalDate.of(2012, 1, 1).atTime(5, 0)
        repeat(150_000) { n ->
            f.add(start.plusMinutes(n * 52L), place = if (n % 3 == 0) f.home.first + (n % 700) * 0.01 to f.home.second else null, video = n % 20 == 0)
        }
        val catalog = f.catalog()
        // The planner as it was before the new kinds.
        val before = StorySuggestionPolicy(onePerMoment = false)
        fun whole() {
            val plan = planStoriesWithPool(catalog, "g", f.now, f.zone)
            val library = StoryLibrary.of(plan.pool, plan.deck.cards, f.now, f.zone)
            arrangeStories(plan.deck.cards + libraryStorySources.flatMap { it.find(library) {} }, f.today, f.zone)
        }
        fun millis(run: () -> Unit): Double { val t = System.nanoTime(); run(); return (System.nanoTime() - t) / 1e6 }
        // In turns, and the fastest of each: another program on the machine makes a run slower, never
        // faster. So a slow machine gets more runs, and a planner that is too slow fails them all.
        var planner = Double.MAX_VALUE
        var all = Double.MAX_VALUE
        for (run in 1..60) {
            val old = millis { planStories(catalog, "g", f.now, f.zone, suggestionPolicy = before) }
            val new = millis(::whole)
            if (run <= 8) continue
            planner = minOf(planner, old)
            all = minOf(all, new)
            if (run >= 20 && all <= planner * 2) break
        }
        println("STORY-1 rows=150000 before=%.0f ms whole=%.0f ms".format(planner, all))
        assertTrue("before=$planner whole=$all", all <= planner * 2)
    }

    @Test fun aGatheringLeadsAroundItsOwnDateAndKeepsItsCover() {
        val dinner = card(StoryKind.TABLE_YEARS, "table:05-20").copy(table =
            TableYears(MonthDay.of(5, 20), emptyList(), emptyList()))
        val others = listOf(card(StoryKind.LAST_MONTH, items = dinner.items.takeLast(1) + items(4)), card(StoryKind.FAVORITES),
            card(StoryKind.PERSON_YEARS, "years:1"))
        val near = arrange(others + dinner)
        assertEquals(dinner.key, near.first().key)
        assertEquals("the latest year", dinner.items.last(), near.first().cover)
        val far = arrange(others + dinner, LocalDate.of(2026, 9, 3))
        assertTrue("$far", dinner.key in far.map { it.key })
        assertEquals("the latest year", dinner.items.last(), far.first { it.key == dinner.key }.cover)
        val leap = dinner.copy(table = dinner.table!!.copy(date = MonthDay.of(2, 29)))
        assertEquals(leap.key, arrange(others + leap, LocalDate.of(2027, 2, 27)).first().key)
    }
}
