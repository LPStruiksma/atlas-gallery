package nl.atlas.gallery.featuresearch

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FIND-COMBO-2 (#1919): typed date words -> one absolute Date window. Synthetic clock only. */
class SearchDatePhraseTest {
    private val ams = TimeZone.getTimeZone("Europe/Amsterdam")
    private val now = at(2026, 12, 11, 20) // a Friday evening in December

    private fun at(y: Int, m: Int, d: Int, h: Int = 0, zone: TimeZone = ams): Long =
        Calendar.getInstance(zone).apply { clear(); set(y, m - 1, d, h, 0, 0) }.timeInMillis

    private fun parse(typed: String, nowMillis: Long = now, zone: TimeZone = ams) =
        parseSearchDatePhrase(typed, nowMillis, zone)

    private fun assertWindow(typed: String, start: Long, endExclusive: Long, label: String,
                             remainder: String = "") {
        val p = parse(typed)
        assertNotNull(typed, p)
        p!!
        assertEquals("$typed start", start, p.window.startInclusiveMillis)
        assertEquals("$typed end", endExclusive, p.window.endExclusiveMillis)
        assertEquals("$typed label", label, p.label)
        assertEquals("$typed remainder", remainder, p.remainder)
    }

    @Test fun yearsMonthsAndDaysInEnglishAndDutch() {
        assertWindow("2023", at(2023, 1, 1), at(2024, 1, 1), "2023")
        assertWindow("May 2023", at(2023, 5, 1), at(2023, 6, 1), "May 2023")
        assertWindow("mei 2023", at(2023, 5, 1), at(2023, 6, 1), "May 2023")
        assertWindow("okt 2021", at(2021, 10, 1), at(2021, 11, 1), "October 2021")
        assertWindow("12 May 2023", at(2023, 5, 12), at(2023, 5, 13), "12 May 2023")
        assertWindow("May 12, 2023", at(2023, 5, 12), at(2023, 5, 13), "12 May 2023")
        assertWindow("12 mei 2023", at(2023, 5, 12), at(2023, 5, 13), "12 May 2023")
        assertWindow("2023-05-12", at(2023, 5, 12), at(2023, 5, 13), "12 May 2023")
    }

    @Test fun seasonsBothLanguagesAndWinterNeedsBothYears() {
        assertWindow("summer 2023", at(2023, 6, 1), at(2023, 9, 1), "Summer 2023")
        assertWindow("zomer 2023", at(2023, 6, 1), at(2023, 9, 1), "Summer 2023")
        assertWindow("herfst 2020", at(2020, 9, 1), at(2020, 12, 1), "Autumn 2020")
        assertWindow("voorjaar 2022", at(2022, 3, 1), at(2022, 6, 1), "Spring 2022")
        assertWindow("winter 2023/24", at(2023, 12, 1), at(2024, 3, 1), "Winter 2023/24")
        assertWindow("winter 2023/2024", at(2023, 12, 1), at(2024, 3, 1), "Winter 2023/24")
        // "winter 2023" could be Jan-Feb 2023 or Dec 2023-Feb 2024: no season chip.
        // The year alone is still a plain, honest suggestion.
        assertEquals("2023", parse("winter 2023")!!.label)
        assertEquals("winter", parse("winter 2023")!!.remainder)
        assertNull(parse("winter 2023/26"))
    }

    @Test fun rangesInWordsAndDashes() {
        assertWindow("2019 to 2021", at(2019, 1, 1), at(2022, 1, 1), "2019 – 2021")
        assertWindow("2019-2021", at(2019, 1, 1), at(2022, 1, 1), "2019 – 2021")
        assertWindow("2019–2021", at(2019, 1, 1), at(2022, 1, 1), "2019 – 2021")
        assertWindow("van 2019 tot 2021", at(2019, 1, 1), at(2022, 1, 1), "2019 – 2021")
        assertWindow("2019 tot en met 2021", at(2019, 1, 1), at(2022, 1, 1), "2019 – 2021")
        assertWindow("between 2019 and 2021", at(2019, 1, 1), at(2022, 1, 1), "2019 – 2021")
        assertWindow("tussen 2019 en 2021", at(2019, 1, 1), at(2022, 1, 1), "2019 – 2021")
        assertWindow("May 2019 to June 2020", at(2019, 5, 1), at(2020, 7, 1), "May 2019 – Jun 2020")
        assertWindow("may to june 2023", at(2023, 5, 1), at(2023, 7, 1), "May 2023 – Jun 2023")
        assertWindow("12 to 18 may 2023", at(2023, 5, 12), at(2023, 5, 19), "12 May 2023 – 18 May 2023")
        // Codex P2 on #1922: both full Dutch day endpoints with "tot en met" fit.
        assertWindow("van 12 mei 2019 tot en met 3 juni 2020", at(2019, 5, 12), at(2020, 6, 4),
            "12 May 2019 – 3 Jun 2020")
        assertWindow("Mila van 12 mei 2019 tot en met 3 juni 2020", at(2019, 5, 12), at(2020, 6, 4),
            "12 May 2019 – 3 Jun 2020", "Mila")
    }

    @Test fun relativeWordsResolveOnceToAbsoluteWindows() {
        assertWindow("last year", at(2025, 1, 1), at(2026, 1, 1), "2025")
        assertWindow("vorig jaar", at(2025, 1, 1), at(2026, 1, 1), "2025")
        assertWindow("this year", at(2026, 1, 1), at(2027, 1, 1), "2026")
        assertWindow("last month", at(2026, 11, 1), at(2026, 12, 1), "November 2026")
        assertWindow("vorige maand", at(2026, 11, 1), at(2026, 12, 1), "November 2026")
        assertWindow("last May", at(2026, 5, 1), at(2026, 6, 1), "May 2026")
        assertWindow("vorige december", at(2025, 12, 1), at(2026, 1, 1), "December 2025")
        assertWindow("last summer", at(2026, 6, 1), at(2026, 9, 1), "Summer 2026")
        assertWindow("afgelopen zomer", at(2026, 6, 1), at(2026, 9, 1), "Summer 2026")
        assertWindow("last winter", at(2025, 12, 1), at(2026, 3, 1), "Winter 2025/26")
        assertWindow("yesterday", at(2026, 12, 10), at(2026, 12, 11), "10 Dec 2026")
        assertWindow("gisteren", at(2026, 12, 10), at(2026, 12, 11), "10 Dec 2026")
        // Early in the year, "last May" is the previous year's May.
        assertEquals(at(2025, 5, 1), parse("last may", at(2026, 3, 2))!!.window.startInclusiveMillis)
        // "afgelopen jaar" can mean the past 12 months: stays text.
        assertNull(parse("afgelopen jaar"))
        // Last month in January crosses the year.
        assertEquals(at(2025, 12, 1), parse("last month", at(2026, 1, 15))!!.window.startInclusiveMillis)
    }

    @Test fun otherWordsStayAsRemainderInTheUsersSpelling() {
        assertWindow("Holiday zomer 2023", at(2023, 6, 1), at(2023, 9, 1), "Summer 2023", "Holiday")
        assertWindow("Mila 2019 to 2021 beach", at(2019, 1, 1), at(2022, 1, 1), "2019 – 2021", "Mila beach")
        assertWindow("Daan last May", at(2026, 5, 1), at(2026, 6, 1), "May 2026", "Daan")
    }

    @Test fun ambiguousOrUnparseableWordsStayText() {
        listOf("may", "mei", "summer", "jan", "5/6/2023", "12-05-2023", "1899", "1969", "2100",
            "beach", "IMG_2023", "2021 to 2019", "Holiday 2021 to 2019", "31 june 2023",
            "2023-13-01", "2023-05-00", "0 may 2023", "", "   ").forEach { assertNull(it, parse(it)) }
    }

    @Test fun leapDayIsADayOnlyInLeapYears() {
        assertWindow("29 feb 2024", at(2024, 2, 29), at(2024, 3, 1), "29 Feb 2024")
        assertNull(parse("29 feb 2023"))
        assertWindow("februari 2024", at(2024, 2, 1), at(2024, 3, 1), "February 2024")
    }

    @Test fun daylightSavingDaysKeepLocalMidnights() {
        // 26 March 2023: Amsterdam skips 02:00 -> 03:00, a 23-hour day.
        val spring = parse("26 March 2023")!!.window
        assertEquals(23L * 3_600_000L, spring.endExclusiveMillis - spring.startInclusiveMillis)
        // 29 October 2023: 25-hour day.
        val autumn = parse("29 oktober 2023")!!.window
        assertEquals(25L * 3_600_000L, autumn.endExclusiveMillis - autumn.startInclusiveMillis)
        // A photo at 23:30 local on the DST day belongs to that day, not the next.
        assertTrue(spring.includes(at(2023, 3, 26, 23) + 30 * 60_000L))
        assertTrue(!spring.includes(at(2023, 3, 27)))
    }

    @Test fun windowIsAbsoluteOnceChosen() {
        val picked = parse("last year")!!.window
        // A later clock (New Year) does not move a chip already chosen.
        assertEquals(at(2025, 1, 1), picked.startInclusiveMillis)
        assertEquals(at(2026, 1, 1), parse("last year", at(2027, 1, 2))!!.window.startInclusiveMillis)
        assertEquals(at(2025, 1, 1), picked.startInclusiveMillis)
    }

    @Test fun describeReadsBackEveryShapeWeStore() {
        assertEquals("2023", describeSearchDateWindow(SearchDateWindow(at(2023, 1, 1), at(2024, 1, 1)), ams))
        assertEquals("Before 2025", describeSearchDateWindow(SearchDateWindow(1L, at(2025, 1, 1)), ams))
        assertEquals("Summer 2023", describeSearchDateWindow(SearchDateWindow(at(2023, 6, 1), at(2023, 9, 1)), ams))
        assertEquals("Custom dates", describeSearchDateWindow(
            SearchDateWindow(at(2023, 6, 1, 5), at(2023, 9, 1)), ams))
        // Year chips from the Search filter panel describe the same way.
        val options = localSearchDateOptions(now, ams)
        assertEquals("2026", describeSearchDateWindow(options[1].window!!, ams))
        assertEquals("2025", describeSearchDateWindow(options[2].window!!, ams))
    }

    @Test fun overlongQueryIsNotParsedIntoABroaderDate() {
        val tooMany = (1..13).joinToString(" ") { "w$it" } + " 2023"
        assertNull(parse(tooMany))
    }
}
