package nl.atlas.gallery.featuregrid

import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** EDITORIAL-1 (#2028): a day opens with its lede, and a big day with one large photo. */
class DayHeroRowsTest {
    private val density = 2.8125f
    private val band = 225

    private fun options(stop: GalleryZoomStop, widthDp: Int = 384) =
        dayLayoutOptions(stop, (widthDp * density).toInt(), 2340, density, band)

    private fun day(day: Long, count: Int, landscapeAt: Int? = null, videos: Set<Int> = emptySet()) = List(count) { i ->
        DayMedia("$day/$i", if (i == landscapeAt) 1.5f else .75f, day, isVideo = i in videos)
    }

    // A big day whose first landscape photo is its sixth, a small day, and a big day with none.
    private val items = day(300, 31, landscapeAt = 5, videos = setOf(2, 9)) + day(299, 19, landscapeAt = 1) + day(298, 24)

    private fun RatioLayout.places() = rows.flatMap { row -> List(row.mediaCount) { row.mediaIndexAt(it) } }

    @Test fun aBigDayOpensWithOnePhotoAsWideAsThePageAndTheOthersFollowInOrder() {
        for ((stop, dp) in listOf(GalleryZoomStop.LARGE to 228f, GalleryZoomStop.MEDIUM to 180f)) {
            val layout = planDayRows(items, options(stop))
            val heroes = layout.rows.filter { it.isHero }
            assertEquals("the first landscape photo, else the first one", listOf(5, 50), heroes.map { it.mediaIndexAt(0) })
            for (hero in heroes) {
                assertEquals(listOf(layout.options.contentWidthPx), hero.cellWidthsPx)
                assertEquals(dp * density, hero.heightPx.toFloat(), 1f)
                assertEquals(band, hero.headerPx)
            }
            assertEquals("every photo once, a day's hero first",
                listOf(5) + (0..4) + (6..49) + (50..73), layout.places())
            layout.rows.zipWithNext { a, b ->
                assertEquals(a.topPx + a.headerPx + a.heightPx + layout.options.gapPx, b.topPx)
            }
            assertTrue(layout.rows.filterNot { it.isHero }.all { it.heightPx <= options(stop).targetRowHeightPx })
        }
        assertFalse("one photo a row is already as wide as the page",
            planDayRows(items, options(GalleryZoomStop.ORIGINAL)).hasHeroes)
    }

    @Test fun everyPlaceAndPhotoFindEachOtherAndTheirRow() {
        val layout = planDayRows(items, options(GalleryZoomStop.LARGE))
        layout.places().forEachIndexed { place, media ->
            assertEquals(place, layout.placeOf(media))
            assertEquals(media, layout.mediaAtPlace(place))
            val row = layout.rows[layout.rowIndexOf(media)]
            assertTrue(media in List(row.mediaCount) { row.mediaIndexAt(it) })
            val cell = layout.dayCrossVisibleCells(row.topPx, 2000).first { !it.header && it.slotIndex == media }
            assertEquals(layout.dayCrossAnchorRect(media, row.topPx).left, cell.left.toFloat(), 0f)
        }
        // The heading takes the whole day, hero and all.
        assertEquals(0..30, layout.dayMediaRange(0))
    }

    @Test fun aDragFromTheHeroTakesWhatLiesUnderTheFingerNotWhatLiesBetweenTheirTimes() {
        val layout = planDayRows(items, options(GalleryZoomStop.LARGE))
        val order = layout.inReadingOrder(items)
        val hero = ratioHitMedia(layout, listOf(0 to 0), 0, 500f, band + 40f)!!
        val below = ratioHitMedia(layout, listOf(0 to 0, 1 to layout.rows[1].topPx.toInt()), 0, 80f,
            layout.rows[1].topPx + 20f)!!
        assertEquals(listOf("300/5", "300/0"), (hero..below).map { order[it].key })
        val plain = planDayRows(day(1, 5), options(GalleryZoomStop.LARGE))
        val five = day(1, 5)
        assertSame(five, plain.inReadingOrder(five))
        assertSame("the grid still knows its own list", items, order.inLibraryOrder())
        assertSame(five, five.inLibraryOrder())
    }

    @Test fun theFirstScreensRowsNameTheSamePhotosAsTheWholePlan() {
        // The large photo is among the first rows' own, and far past them in the library.
        for (hero in listOf(5, 250)) {
            val library = day(300, 300, landscapeAt = hero) + day(299, 300, landscapeAt = 7)
            val full = planDayRows(library, options(GalleryZoomStop.MEDIUM))
            val first = planDayRowsFirstViewport(library, options(GalleryZoomStop.MEDIUM))
            assertTrue("only part of the library", first.mediaCount < 250 && first.hasHeroes)
            val order = first.inReadingOrder(library)
            assertEquals("300/$hero", order[0].key)
            for (place in 0 until first.mediaCount) {
                assertEquals(full.inReadingOrder(library)[place], order[place])
                assertEquals(full.rowIndexOf(full.mediaAtPlace(place)), first.rowIndexOf(first.mediaAtPlace(place)))
            }
            assertEquals("every photo once", library.toSet(), order.toSet())
            assertTrue(first.holds(hero))
            assertFalse(first.holds(if (hero > first.mediaCount) first.mediaCount - 1 else first.mediaCount))
        }
    }

    @Test fun videosDoNotMakeADayBigAndAreNeverItsHero() {
        fun heroOf(day: List<DayMedia>) =
            planDayRows(day, options(GalleryZoomStop.LARGE)).rows.first().takeIf { it.isHero }?.mediaIndexAt(0)
        assertNull(heroOf(day(1, 21, videos = setOf(0, 1))))
        assertEquals(2, heroOf(day(1, 22, videos = setOf(0, 1))))
        assertEquals("a wide panorama would lose most of itself", 0,
            heroOf(List(20) { DayMedia("$it", if (it == 3) 5f else 1f, 1L) }))
    }

    @Test fun aPhoneOnItsSideKeepsToRows() {
        assertTrue(planDayRows(items, options(GalleryZoomStop.LARGE, widthDp = 480)).hasHeroes)
        assertFalse(planDayRows(items, options(GalleryZoomStop.LARGE, widthDp = 780)).hasHeroes)
    }

    @Test fun theLedeSaysTheDayAndAPlainCount() {
        val layout = planDayRows(items, options(GalleryZoomStop.MEDIUM))
        assertEquals(listOf(DayGroup(29, 2), DayGroup(19, 0), DayGroup(24, 0)), layout.rows.mapNotNull { it.day })
        val today = LocalDate.of(2026, 12, 31)
        fun lede(date: LocalDate, showMonth: Boolean = false) =
            dayLedeText(date.toEpochDay(), DayGroup(31, 2), showMonth, today, Locale.UK)
        assertEquals(DayLedeText("6", "Sunday", "31 photos and 2 videos", "Sunday 6 December, 31 photos and 2 videos"),
            lede(LocalDate.of(2026, 12, 6)))
        assertEquals("Today", lede(today).line)
        val named = dayLedeText(LocalDate.of(2026, 12, 6).toEpochDay(), DayGroup(3, 0), false, today, Locale.UK, "Santorini")
        assertEquals(DayLedeText("6", "Sunday, Santorini", "3 photos", "Sunday 6 December, Santorini, 3 photos"), named)
        assertEquals("Yesterday", lede(today.minusDays(1)).line)
        assertEquals("November \u00b7 31 photos and 2 videos", lede(LocalDate.of(2026, 11, 30), showMonth = true).count)
        assertEquals("November 2025 \u00b7 31 photos and 2 videos", lede(LocalDate.of(2025, 11, 30), showMonth = true).count)
    }

    @Test fun onlyTheFirstDayOfAnotherMonthNamesIt() {
        val days = listOf("2026-12-02", "2026-12-01", "2026-11-30", "2026-11-29", "2025-11-29")
            .map { DayMedia(it, 1f, LocalDate.parse(it).toEpochDay()) }
        assertEquals(listOf(false, false, true, false, true),
            planDayRows(days, options(GalleryZoomStop.LARGE)).rows.map { it.day!!.newMonth })
    }

    @Test fun theHeadlineNamesTheMonthOnScreenAndCountsIt() {
        val zone = ZoneId.of("Europe/Amsterdam")
        fun media(id: Long, date: String, video: Boolean = false) = MediaRecord(id, "content://synthetic/$id", "p$id",
            "DCIM/ATLAS-TEST/", 1L, LocalDate.parse(date).atTime(0, 30).atZone(zone).toInstant().toEpochMilli(), isVideo = video)
        val library = listOf(media(1, "2026-12-01"), media(2, "2026-11-30", video = true), media(3, "2026-11-12"),
            media(4, "2026-11-01"), media(5, "2025-11-01"))
        val month = MonthOnScreen(library, { 0 }, { it.takenAtMillis }, zone, Locale.UK)
        assertEquals(PicturesMonth("December", "2026", "1 photo"), month.value)
        for (index in 1..3) assertEquals(PicturesMonth("November", "2026", "2 photos and 1 video"),
            picturesMonthAt(library, index, { it.takenAtMillis }, zone, Locale.UK))
        assertEquals("November 2025", picturesMonthAt(library, 4, { it.takenAtMillis }, zone, Locale.UK)?.inBar)
        assertNull(MonthOnScreen(library, { -1 }, { it.takenAtMillis }, zone, Locale.UK).value)
        assertNull(MonthOnScreen(emptyList(), { 0 }, { it.takenAtMillis }, zone, Locale.UK).value)
    }
}
