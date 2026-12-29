package nl.atlas.gallery

import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** DESIGN-8 (#142): what the sheet's header and "More from this evening" say, and when they say nothing. */
class ViewerSheetPartsTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val oldLocale = Locale.getDefault()
    private val oldZone = TimeZone.getDefault()

    @Before fun fixLocale() { Locale.setDefault(Locale.UK); TimeZone.setDefault(utc) }
    @After fun restoreLocale() { Locale.setDefault(oldLocale); TimeZone.setDefault(oldZone) }

    private fun at(day: Int, hour: Int, minute: Int = 0): Long = Calendar.getInstance(utc).apply {
        clear(); set(2026, Calendar.NOVEMBER, day, hour, minute) }.timeInMillis

    private fun item(id: Long, taken: Long) = MediaRecord(id, "content://synthetic/$id", "IMG_$id.jpg",
        "DCIM/ATLAS-SYNTHETIC/", 1L, taken, false)

    @Test fun headlineIsPlaceThenDateThenFileName() {
        val taken = at(20, 14, 32)
        // The phone and the JVM join date and time differently ("at 14:32", ", 14:32").
        val both = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date(taken))
        assertTrue(both, both.startsWith("20 November 2026") && both.endsWith("14:32"))
        assertEquals(ViewerSheetTitle(both, "Utrecht", false),
            viewerSheetTitle(" Utrecht ", taken, "IMG_1.jpg"))
        // The date is not said twice when it is the headline.
        assertEquals(ViewerSheetTitle("14:32", "20 November 2026", true), viewerSheetTitle(null, taken, "IMG_1.jpg"))
        assertEquals(ViewerSheetTitle(null, "Utrecht", false), viewerSheetTitle("Utrecht", null, "IMG_1.jpg"))
        assertEquals(ViewerSheetTitle(null, "IMG_1.jpg", false), viewerSheetTitle("  ", null, "IMG_1.jpg"))
    }

    @Test fun onlyTheSamePartOfTheSameDayCounts() {
        val items = listOf(item(1, at(21, 19)), item(2, at(20, 23, 59)), item(3, at(20, 19)), item(4, at(20, 18)),
            item(5, at(20, 17, 59)), item(6, at(19, 20)))
        val evening = viewerSameTime(items, 2, utc)!!
        assertEquals("More from this evening", evening.title)
        assertEquals(listOf(1, 3), evening.indices)
        // Alone in its part of the day, or without a date: no section at all.
        assertNull(viewerSameTime(items, 4, utc))
        assertNull(viewerSameTime(listOf(item(1, 0L), item(2, 0L)), 0, utc))
        assertNull(viewerSameTime(items, 99, utc))
    }

    @Test fun everyHourHasOneName() {
        for ((hour, name) in listOf(0 to "night", 4 to "night", 5 to "morning", 11 to "morning",
            12 to "afternoon", 17 to "afternoon", 18 to "evening", 23 to "evening"))
            assertEquals("More from this $name",
                viewerSameTime(listOf(item(1, at(20, hour)), item(2, at(20, hour, 30))), 0, utc)!!.title)
    }

    @Test fun aLongEveningShowsTheNearestTwelve() {
        val items = List(200) { item(it.toLong(), at(20, 19) - it) }
        assertEquals((94..99) + (101..106), viewerSameTime(items, 100, utc)!!.indices)
        assertEquals((1..12).toList(), viewerSameTime(items, 0, utc)!!.indices)
        assertEquals((187..198).toList(), viewerSameTime(items, 199, utc)!!.indices)
    }

    /** A list in another order (search relevance) claims nothing about the evening. */
    @Test fun aBrokenRunIsNotAnEvening() {
        val items = listOf(item(1, at(20, 19)), item(2, at(3, 9)), item(3, at(20, 19, 5)))
        assertNull(viewerSameTime(items, 0, utc))
    }
}
