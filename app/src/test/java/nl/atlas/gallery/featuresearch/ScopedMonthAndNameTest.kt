package nl.atlas.gallery.featuresearch

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** #2364 (FIND-3B2): the months, years and file names a page offers for typed words. Invented photos. */
class ScopedMonthAndNameTest {
    private val none = LocalSearchFacets()
    private var nextId = 1L

    private fun photo(year: Int, month: Int, day: Int = 9, folder: String = COAST, name: String? = null,
                      video: Boolean = false, zone: ZoneId = ZoneId.systemDefault(), hour: Int = 12): MediaRecord {
        val id = nextId++
        return MediaRecord(id, "content://media/external/${if (video) "video" else "images"}/media/$id",
            name ?: "p$id.jpg", folder, 42, ZonedDateTime.of(year, month, day, hour, 0, 0, 0, zone)
                .toInstant().toEpochMilli(), video)
    }

    private fun offered(page: List<MediaRecord>, typed: String, chosen: LocalSearchFacets = none,
                        people: List<PersonEntry> = emptyList()) = runBlocking {
        ScopedSuggester(page, people, chosen, ScopedNamedPeople.None).monthsAndNames(typed)
    }
    private fun List<SearchSuggestion>.titles() = map { it.source.title }
    private fun SearchSuggestion.count() = suggestionCount(inside!!, Locale.ENGLISH)
    private fun shown(page: List<MediaRecord>, chips: LocalSearchFacets, people: List<PersonEntry> = emptyList()) =
        scopedMediaMatches(page, page, people, "", facets = chips)

    @Test fun aMonthIsOfferedWithWhatItsChipWillShow() {
        val page = listOf(photo(2021, 6), photo(2019, 6, video = true), photo(2019, 6), photo(2019, 6), photo(2019, 1))
        val rows = offered(page, "jun")
        assertEquals("the newest first, other months are not June", listOf("June 2021", "June 2019"), rows.titles())
        assertEquals(listOf("1 photo", "2 photos and 1 video"), rows.map { it.count() })
        val chips = none.withSuggestion(rows[1].source)
        assertEquals(page.subList(1, 4), shown(page, chips))
        assertEquals("the chip says the same", "June 2019", scopedFacetChips(chips, emptyList()).single().label)
        assertEquals("a year in full or in part narrows it", listOf("June 2019"), offered(page, "june 201").titles())
    }

    @Test fun onlyThisPagesOwnPhotosCount() {
        val elsewhere = listOf(photo(2018, 6, folder = "Pictures/Hills/", name = "HILL_20180609_1.jpg"))
        val page = listOf(photo(2019, 3, name = "IMG_20190304_120301.jpg"))
        assertEquals(emptyList<String>(), offered(page, "jun").titles())
        assertEquals(emptyList<String>(), offered(page, "hill").titles())
        assertEquals("and there it is", listOf("June 2018"), offered(elsewhere, "jun").titles())
        assertEquals(emptyList<String>(), offered(emptyList(), "jun").titles())
        assertEquals("a photo without a date is in no month", emptyList<String>(),
            offered(listOf(page.single().copy(takenAtMillis = 0L)), "19").titles())
    }

    @Test fun theChosenChipsNarrowMonthsAndNames() {
        val coast = photo(2019, 6, name = "IMG_20190609_1.jpg")
        val hill = photo(2019, 6, folder = "Pictures/Hills/", name = "IMG_20190610_1.jpg")
        val late = photo(2021, 6, folder = "Pictures/Hills/", name = "IMG_20210609_1.jpg")
        val page = listOf(late, hill, coast)
        val mila = PersonEntry(7L, "Mila", setOf(coast.absolutePath))
        val daan = PersonEntry(8L, "Daan", setOf(late.absolutePath))
        val people = listOf(mila, daan)
        assertEquals("without a chip", listOf("1 photo", "2 photos"), offered(page, "jun").map { it.count() })

        val onCoast = LocalSearchFacets(albumLocations = setOf(SearchAlbumLocation("external", COAST)))
        val chips = listOf(onCoast, LocalSearchFacets(confirmedPersonIds = setOf(7L)))
        for (chosen in chips) {
            val rows = offered(page, "jun", chosen, people)
            assertEquals(listOf("June 2019"), rows.titles())
            assertEquals("1 photo", rows.single().count())
            assertEquals(1, shown(page, chosen.withSuggestion(rows.single().source), people).size)
            assertEquals(listOf("IMG_20190609"), offered(page, "img", chosen, people).titles())
        }
        // Either of two people: the photos of both, not the whole page.
        val either = LocalSearchFacets(confirmedPersonIds = setOf(7L, 8L), peopleMode = SearchPeopleMode.EITHER)
        val rows = offered(page, "jun", either, people)
        assertEquals(listOf("June 2021" to "1 photo", "June 2019" to "1 photo"),
            rows.map { it.source.title to it.count() })
        rows.forEach { assertEquals(1, shown(page, either.withSuggestion(it.source), people).size) }
    }

    @Test fun aYearComesBeforeItsMonthsAndTwoIsTheMost() {
        val page = (1..12).flatMap { month -> listOf(photo(2018, month), photo(2020, month)) }
        assertEquals("a number names years", listOf("2020", "2018"), offered(page, "20").titles())
        assertEquals(listOf("12 photos", "12 photos"), offered(page, "20").map { it.count() })
        val year = offered(page, "201").first()
        assertEquals("2018", year.source.title)
        assertEquals(12, shown(page, none.withSuggestion(year.source)).size)
        assertEquals("a letter names months", listOf("July 2020", "June 2020"), offered(page, "j").titles())
        assertEquals(2, offered(page, "ju").size)
    }

    @Test fun thePeriodOfTheDateRowIsNotOfferedTwice() {
        val page = listOf(photo(2019, 6), photo(2019, 5))
        assertEquals("2019", parseSearchDatePhrase("2019", NOW)!!.label)
        assertEquals("the Date row has the year; its months are new", listOf("June 2019", "May 2019"),
            offered(page, "2019").titles())
        assertEquals("June 2019", parseSearchDatePhrase("june 2019", NOW)!!.label)
        assertEquals(emptyList<String>(), offered(page, "june 2019").titles())
        val dated = none.withDatePhrase(parseSearchDatePhrase("2019", NOW)!!)
        assertEquals("a page has one date", emptyList<String>(), offered(page, "jun", dated).titles())
    }

    @Test fun aFileNameFollowsTheMonthsAndIsNotOfferedForItself() {
        val page = listOf(photo(2019, 3, name = "IMG_20190304_120301.jpg"), photo(2019, 3, name = "IMG_20190304_120302.jpg"),
            photo(2019, 3, name = "March_0001.jpg"), photo(2019, 3, name = "MarchWalk_0001.jpg"))
        val rows = offered(page, "IMG")
        assertEquals(listOf("IMG_20190304"), rows.titles())
        assertEquals(SearchSuggestionKind.FILE_NAME, rows.single().source.kind)
        assertEquals("a name is text, not a chip", none, none.withSuggestion(rows.single().source))
        assertEquals(2, scopedMediaMatches(page, page, emptyList(), rows.single().source.title).size)
        for (same in listOf("IMG_20190304", "img_20190304 "))
            assertEquals("$same: the same text", emptyList<String>(), offered(page, same).titles())
        assertEquals("the part after a line works too", listOf("IMG_20190304"), offered(page, "2019030").titles())
        assertEquals("under three letters no name", emptyList<String>(), offered(page, "im").titles())
        assertEquals("one name, after the month", listOf("March 2019", "March"), offered(page, "mar").titles())
        assertEquals("another name that starts with the text", listOf("March 2019", "MarchWalk"),
            offered(page, "march").titles())
        val dated = none.withSuggestion(offered(page, "mar").first().source)
        assertEquals("names stay beside a date chip", listOf("March"), offered(page, "mar", dated).titles())
    }

    @Test fun aNameThatIsNoSearchIsNotOffered() {
        val long = (1..13).joinToString(" ") { "word" }
        assertNull(admittedSearchQueryWordsOrNull(long))
        assertEquals(emptyList<String>(), offered(listOf(photo(2019, 3, name = "$long 1.jpg")), "word").titles())
    }

    @Test fun peopleAndAlbumsKeepTheirOrderAndTheirSixPlaces() = runBlocking {
        val page = (1..8).map { photo(2019, 6, folder = "Pictures/June $it/", name = "June_$it.jpg") }
        val suggester = ScopedSuggester(page, emptyList(), none, ScopedNamedPeople.None)
        val before = suggester.suggestions("jun")
        assertEquals((1..6).map { "June $it" }, before.titles())
        val after = suggester.monthsAndNames("jun")
        assertEquals(listOf("June 2019", "June"), after.titles())
        assertEquals("and they are the same with the months read", before, suggester.suggestions("jun"))
    }

    @Test fun aMonthIsTheOneOfThePhonesOwnClock() {
        // Half past midnight on 1 July in Tokyo is still 30 June in UTC.
        val tokyo = ZoneId.of("Asia/Tokyo")
        val page = listOf(photo(2019, 7, day = 1, zone = tokyo, hour = 0))
        fun rows(zone: String) = ScopedMonthsAndNames(page, timeZone = TimeZone.getTimeZone(zone)).matching("ju")
        assertEquals(listOf("July 2019"), rows("Asia/Tokyo").titles())
        assertEquals(listOf("June 2019"), rows("UTC").titles())
        rows("Asia/Tokyo").single().source.dateWindow!!.let { assertTrue(it.includes(page.single().takenAtMillis)) }
    }

    @Test fun thePageIsReadOnceAndTheNextLetterStopsTheReading() {
        val page = List(5_000) { photo(2015 + it % 5, 1 + it % 12) }
        var steps = 0
        assertThrows(CancellationException::class.java) {
            ScopedMonthsAndNames(page) { if (++steps == 3) throw CancellationException("the next letter") }
        }
        assertEquals("nothing went on after it", 3, steps)
        runBlocking {
            val suggester = ScopedSuggester(page, emptyList(), none, ScopedNamedPeople.None)
            suggester.suggestions("jun")
            assertFalse("people and albums do not wait for it", suggester.monthsAndNamesRead)
            suggester.monthsAndNames("jun")
            assertTrue(suggester.monthsAndNamesRead)
            assertEquals(MAX_SCOPED_DATES, suggester.monthsAndNames("june").size)
        }
    }

    /** Printed for the record; how fast a build machine is says nothing about right or wrong. */
    @Test fun aQuarterOfAMillionPhotos() {
        val page = List(250_000) { index ->
            val year = 2010 + index % 16; val month = 1 + index / 16 % 12; val day = 1 + index / 192 % 28
            MediaRecord(index + 1L, "content://media/external/images/media/${index + 1}",
                "IMG_%04d%02d%02d_%06d.jpg".format(Locale.ROOT, year, month, day, index), "Pictures/${index % 300}/", 1,
                1_262_340_000_000L + index * 2_000_000L, index % 10 == 0)
        }
        repeat(3) { round ->
            val start = System.nanoTime()
            val read = ScopedMonthsAndNames(page)
            val ready = System.nanoTime()
            val rows = read.matching("jun") + read.matching("img_2015")
            val done = System.nanoTime()
            println("250,000 photos, round $round: read in ${(ready - start) / 1_000_000} ms, " +
                "two letters in ${(done - ready) / 1_000} µs")
            assertEquals("two months and a name", 3, rows.size)
        }
    }

    private companion object {
        const val COAST = "Pictures/Coast/"
        const val NOW = 1_765_000_000_000L
    }
}
