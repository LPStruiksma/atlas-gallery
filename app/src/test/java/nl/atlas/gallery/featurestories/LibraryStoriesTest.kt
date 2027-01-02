package nl.atlas.gallery.featurestories

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LibraryStoriesTest {
    private fun StoryFixture.find(source: StorySource) = source.find(library()) {}

    @Test fun thisWeekTakesTheDaysAroundTodayInEarlierYears() {
        val f = StoryFixture()
        listOf(2021, 2023, 2024).forEach { year ->
            f.day(LocalDate.of(year, 5, 11), 2); f.day(LocalDate.of(year, 5, 17)); f.day(LocalDate.of(year, 5, 18))
        }
        f.day(f.today.minusDays(1), 3)
        val card = f.find(ThisWeekStories).single()
        assertEquals("Years ago this week", card.title)
        assertEquals("2021 to 2024", card.caption)
        assertEquals(9, card.items.size)
        assertTrue(card.items.none { f.dayOf(it).year == 2026 || f.dayOf(it).dayOfMonth == 18 })
    }

    @Test fun oneEarlierYearIsNamedByHowLongAgoItWas() {
        fun title(year: Int) = StoryFixture().run { day(LocalDate.of(year, 5, 13), 2); day(LocalDate.of(year, 5, 12), 2); find(ThisWeekStories).single() }.title
        assertEquals("A year ago this week", title(2025))
        assertEquals("Five years ago this week", title(2021))
        assertEquals("16 years ago this week", title(2010))
    }

    @Test fun theWeekOfNewYearCrossesTheYear() {
        val f = StoryFixture(LocalDate.of(2026, 12, 31))
        repeat(2) { f.day(LocalDate.of(2025, 1, 1 + it), 2) }     // two years ago this week
        assertEquals("Two years ago this week", f.find(ThisWeekStories).single().title)
        val g = StoryFixture(LocalDate.of(2027, 1, 1))
        repeat(2) { g.day(LocalDate.of(2025, 12, 29 + it), 2) } // a year ago this week
        assertEquals("A year ago this week", g.find(ThisWeekStories).single().title)
    }

    @Test fun aWeekIsNotToldBesideOnThisDay() {
        val f = StoryFixture()
        listOf(2022, 2023, 2024).forEach { f.day(LocalDate.of(it, 5, 14), 2) }
        assertTrue(f.planned().any { it.kind == StoryKind.ON_THIS_DAY })
        assertTrue(f.find(ThisWeekStories).isEmpty())
    }

    @Test fun aSeasonNeedsThreeEarlierYearsAndWinterCrossesNewYear() {
        val f = StoryFixture(LocalDate.of(2026, 12, 31))
        listOf(2022, 2023).forEach { y -> repeat(4) { f.day(LocalDate.of(y, 12, 10 + it)); f.day(LocalDate.of(y + 1, 1, 10 + it)) } }
        assertTrue(f.find(SeasonStories).isEmpty())
        repeat(4) { f.day(LocalDate.of(2025, 2, 1 + it)); f.day(LocalDate.of(2026, 12, 10 + it)) }
        val card = f.find(SeasonStories).single()
        assertEquals("Earlier winters", card.title)
        assertEquals("2022 to 2025", card.caption)
        assertTrue("this winter is not another year", card.items.none { f.dayOf(it) >= LocalDate.of(2026, 12, 1) })
    }

    @Test fun belowTheEquatorDecemberIsSummer() {
        val f = StoryFixture(LocalDate.of(2026, 12, 31))
        val sydney = -33.8 to 151.2
        listOf(2021, 2022, 2023, 2024).forEach { y -> repeat(3) { f.day(LocalDate.of(y, 12, 10 + it), place = sydney) } }
        assertEquals("Earlier summers", f.find(SeasonStories).single().title)
    }

    @Test fun decemberTellsThisYearAndJanuaryTheYearThatEnded() {
        fun years(today: LocalDate) = StoryFixture(today).run {
            for (year in 2024..2026) for (month in 1..12) day(LocalDate.of(year, month, 5), 3)
            find(YearStories)
        }
        val december = years(LocalDate.of(2026, 12, 31))
        assertEquals("2026", december.first().title)
        assertEquals("January to December", december.first().caption)
        assertEquals("one moment of every month before a second", 12, december.first().items.size)
        assertEquals(2, december.size)
        assertEquals("2025", years(LocalDate.of(2026, 1, 9)).first().title)
        assertEquals("in spring only an earlier year", 1, years(LocalDate.of(2026, 5, 14)).size)
        assertTrue(years(LocalDate.of(2026, 5, 14)).single().title in setOf("2024", "2025"))
    }

    @Test fun aBigDayIsManyMomentsAndNotOneBurst() {
        val f = StoryFixture()
        repeat(20) { f.day(LocalDate.of(2024, 2, 1).plusDays(it.toLong()), 4) }
        f.day(LocalDate.of(2024, 6, 15), 30)
        val burst = LocalDate.of(2024, 8, 3)
        repeat(200) { f.add(burst.atTime(12, 0).plusSeconds(it.toLong())) }
        f.day(burst, hour = 18)
        val card = f.find(BigDayStories).single()
        assertEquals("Saturday 15\u00A0June", card.title)
        assertEquals("2024, 30 photos", card.caption)
        assertEquals(24, card.items.size)
    }

    @Test fun aFolderCopiedInOneGoIsNoBigDay() {
        val f = StoryFixture()
        repeat(20) { f.day(LocalDate.of(2024, 2, 1).plusDays(it.toLong()), 2) }
        repeat(60) { f.add(LocalDate.of(2024, 6, 15).atTime(9, 0).plusMinutes(it * 15L), date = StoryDate.FILE) }
        repeat(60) { f.add(LocalDate.of(2024, 7, 15).atTime(9, 0).plusMinutes(it * 14L), screenshot = true) }
        assertTrue(f.find(BigDayStories).isEmpty())
        assertTrue(f.library().days.all { it.items.size == 2 })
    }

    @Test fun aDayOfATripIsLeftToTheTrip() {
        val f = StoryFixture().apply { atHome() }
        val away = 41.0 to 12.0
        repeat(5) { f.day(LocalDate.of(2025, 7, 1).plusDays(it.toLong()), 30, place = away) }
        assertTrue(f.planned().any { it.kind == StoryKind.TRIP })
        assertTrue(f.find(BigDayStories).isEmpty())
    }

    @Test fun aPlaceYouComeBackToIsAStoryAndEverydayPlacesAreNot() {
        val f = StoryFixture().apply { atHome() }
        val cabin = 52.3 to 5.6
        val work = 52.1 to 5.2
        listOf(2020, 2022, 2025).forEach { y -> repeat(2) { f.day(LocalDate.of(y, 6, 20 + it), 2, place = cabin.first + it * 0.0005 to cabin.second) } }
        for (y in 2023..2025) repeat(40) { f.day(LocalDate.of(y, 1, 1).plusDays(it * 8L), place = work) }
        f.day(LocalDate.of(2024, 3, 3), 4, place = 52.6 to 5.9) // once
        val card = f.find(PlaceStories).single()
        assertEquals("The same place again", card.title)
        assertEquals("3 visits, 2020 to 2025", card.caption)
        assertEquals(12, card.items.size)
        assertFalse("no position in what is kept", card.key.contains("52."))
    }

    @Test fun withoutAKnownHomeNoPlaceAndNoHourIsClaimed() {
        val f = StoryFixture()
        listOf(2020, 2022, 2025).forEach { f.day(LocalDate.of(it, 6, 20), 3, place = 52.3 to 5.6) }
        repeat(12) { f.day(LocalDate.of(2025, 2, 1).plusDays(it.toLong()), hour = 5) }
        assertTrue(f.find(PlaceStories).isEmpty())
        assertTrue(f.find(TimeOfDayStories).isEmpty())
    }

    @Test fun onlyPhotosNearTheHomeClockAreEarlyOrLate() {
        val f = StoryFixture().apply { atHome() }
        repeat(9) { f.day(LocalDate.of(2025, 3, 1).plusDays(it.toLong()), hour = 5, place = f.home) }
        // Noon in Tokyo is four in the morning here; a date without a time is midnight.
        repeat(9) { f.day(LocalDate.of(2025, 4, 1).plusDays(it.toLong()), hour = 3, place = 35.7 to 139.7) }
        repeat(9) { f.day(LocalDate.of(2025, 5, 1).plusDays(it.toLong()), hour = 0, place = f.home) }
        val card = f.find(TimeOfDayStories).single()
        assertEquals("Early mornings", card.title)
        assertEquals("Before seven, 2025", card.caption)
        assertEquals(9, card.items.size)
    }

    @Test fun onTheDayTheClockChangesEveryPhotoHasItsOwnHour() {
        val f = StoryFixture()
        f.atHome()
        // The clock goes from two to three in the night: a photo before it, and one after it.
        for (date in listOf(LocalDate.of(2023, 3, 26), LocalDate.of(2024, 3, 31), LocalDate.of(2025, 3, 30))) {
            f.add(date.atTime(0, 30), place = f.home)
            f.add(date.atTime(7, 20), place = f.home)
        }
        // And back from three to two.
        for (date in listOf(LocalDate.of(2023, 10, 29), LocalDate.of(2024, 10, 27), LocalDate.of(2025, 10, 26))) {
            f.add(date.atTime(0, 40), place = f.home)
            f.add(date.atTime(6, 40), place = f.home)
        }
        repeat(6) { f.add(LocalDate.of(2024, 6, 1).plusDays(it * 3L).atTime(6, 10), place = f.home) }
        val early = f.find(TimeOfDayStories).single { it.key == "early" }
        assertEquals("the three of October and the six of June", 9, early.items.size)
        assertTrue(early.items.all { java.time.Instant.ofEpochMilli(it.takenAtMillis).atZone(f.zone).hour == 6 })
    }

    @Test fun videosOfOneYearNeedSeveralDays() {
        val f = StoryFixture()
        f.day(LocalDate.of(2023, 4, 1), 9, video = true)
        assertTrue(f.find(VideoStories).isEmpty())
        repeat(6) { f.day(LocalDate.of(2024, 1 + it, 3), video = true) }
        val card = f.find(VideoStories).single()
        assertEquals("Videos from 2024", card.title)
        assertEquals("6 videos", card.caption)
        assertTrue(card.items.all { it.isVideo })
    }

    @Test fun oneItemPerMomentAndFavouritesFirst() {
        val f = StoryFixture()
        val day = LocalDate.of(2024, 1, 5)
        repeat(8) { f.add(day.atTime(10, it)) }
        val chosen = f.add(day.atTime(10, 9), favorite = true)
        repeat(3) { f.add(day.atTime(15, it)) }
        val picked = pickMoments(f.media, 10)
        assertEquals(2, picked.size)
        assertEquals(chosen, picked.first())
    }

    @Test fun hiddenRemovedAndExcludedItemsAreInNoStory() {
        val f = StoryFixture()
        listOf(2021, 2023, 2024).forEach { f.day(LocalDate.of(it, 5, 13), 3) }
        val hidden = f.media[0]; val removed = f.media[3]
        f.media[0] = hidden.copy(isHidden = true); f.media += hidden       // a second row that looks visible
        f.media[3] = removed.copy(isTrashed = true)
        val policy = StorySuggestionPolicy(excludedDates = setOf(LocalDate.of(2024, 5, 13)))
        val uris = f.library(policy).days.flatMap { it.items }.map { it.uri }
        assertEquals(4, uris.size)
        assertFalse(hidden.uri in uris || removed.uri in uris)
        assertTrue(f.library(StorySuggestionPolicy(enabled = false)).days.isEmpty())
    }

    @Test fun aClockThatIsSetForwardAddsNoDay() {
        val f = StoryFixture()
        val change = LocalDate.of(2025, 3, 30)
        f.add(change.minusDays(1).atTime(23, 59)); f.add(change.atTime(0, 1)); f.add(change.atTime(23, 59)); f.add(change.plusDays(1).atTime(0, 1))
        assertEquals(listOf(1, 2, 1), f.library().days.map { it.items.size })
    }

    @Test fun planningStopsWhenItIsCancelled() {
        val f = StoryFixture().apply { atHome(); repeat(3_000) { add(LocalDate.of(2024, 1, 1).atStartOfDay().plusHours(it * 5L), place = 52.3 to 5.6) } }
        var calls = 0
        val library = f.library()
        libraryStorySources.filter { it in setOf(BigDayStories, PlaceStories, TimeOfDayStories) }.forEach { source ->
            calls = 0
            try {
                source.find(library) { if (++calls == 2) throw InterruptedException("closed") }
                fail("$source did not stop")
            } catch (stopped: InterruptedException) { assertEquals("closed", stopped.message) }
        }
    }
}
