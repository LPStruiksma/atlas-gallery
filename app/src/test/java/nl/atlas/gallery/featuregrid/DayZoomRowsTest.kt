package nl.atlas.gallery.featuregrid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** BRAND-L8 (#661): real-shape day stops, on the S24+ frame of the pre-build sheet. */
class DayZoomRowsTest {
    private val density = 2.8125f
    private val header = 120

    private fun options(stop: GalleryZoomStop, width: Int = 1080, headerPx: Int = header) =
        dayLayoutOptions(stop, width, 2340, density, headerPx)

    /** The page's width between its margins, on the frame's 1080 px. */
    private val page = options(GalleryZoomStop.LARGE).asRatioOptions().contentWidthPx

    // The sheet's day sample (tools/design/lapis_screens.py DAY_RATIOS), two days.
    private val sample = listOf(1.5f, 0.75f, 1.0f, 4.2f, 0.56f, 1.33f, 1.78f, 0.8f, 1.5f,
        0.45f, 1.0f, 1.33f, 2.4f, 0.75f, 1.5f, 1.0f).mapIndexed { i, r ->
        DayMedia("k$i", r, if (i < 9) 20_000L else 19_999L)
    }

    private fun RatioLayout.assertCovers(items: List<DayMedia>) {
        var next = 0
        var top = 0L
        for ((index, row) in rows.withIndex()) {
            assertEquals(next, row.firstMediaIndex)
            assertEquals(top, row.topPx)
            val used = row.leadingPx + row.cellWidthsPx.sum() + options.gapPx * (row.mediaCount - 1)
            assertTrue("row $index fits the width", used <= options.contentWidthPx)
            for (m in row.firstMediaIndex until row.firstMediaIndex + row.mediaCount) {
                assertEquals(index, rowIndexOf(m))
                // One day per row: a row never mixes days.
                assertEquals(items[row.firstMediaIndex].day, items[m].day)
            }
            next += row.mediaCount
            top += row.headerPx + row.heightPx + options.gapPx
        }
        assertEquals(items.size, next)
        val last = rows.last()
        assertEquals(last.cellsTopPx + last.heightPx, contentHeightPx)
    }

    /** No crop: each tile's shape equals the photo's up to whole-pixel rounding. */
    private fun RatioLayout.assertRealShapes(items: List<DayMedia>) {
        for (row in rows) for (j in 0 until row.mediaCount) {
            val ratio = items[row.firstMediaIndex + j].displayAspectRatio!!.toDouble()
            val w = row.cellWidthsPx[j].toDouble()
            val h = row.heightPx.toDouble()
            // Rounding moves width by < 1 px and height by < 0.5 px (plus the balancing pixel).
            val slack = 1.5 / h + 1.5 * ratio / h
            assertEquals("tile ${row.firstMediaIndex + j} keeps ratio $ratio", ratio, w / h,
                ratio * 0.02 + slack)
        }
    }

    @Test fun originalIsOnePhotoPerRowFullWidthAndTallPortraitsCentredNarrower() {
        val items = listOf(1.5f, 0.75f, 0.45f, 4.2f).mapIndexed { i, r -> DayMedia("o$i", r, 1L) }
        val layout = planDayRows(items, options(GalleryZoomStop.ORIGINAL))
        layout.assertCovers(items)
        layout.assertRealShapes(items)
        assertTrue(layout.rows.all { it.mediaCount == 1 })
        val maxH = (520 * density).toInt() + 1
        // 1.5 landscape: full width.
        assertEquals(page, layout.rows[0].cellWidthsPx.single())
        assertEquals(0, layout.rows[0].leadingPx)
        // 0.75 portrait: as wide as the page, under the 520 dp (1463 px) cap.
        assertTrue(layout.rows[1].heightPx <= maxH)
        // 0.45 portrait: capped at 520 dp and centred.
        val tall = layout.rows[2]
        assertEquals((520 * density).toInt().toDouble(), tall.heightPx.toDouble(), 1.0)
        assertTrue(tall.cellWidthsPx.single() < page)
        assertEquals((page - tall.cellWidthsPx.single()) / 2, tall.leadingPx)
        // Panorama: full width, short.
        assertEquals(page, layout.rows[3].cellWidthsPx.single())
        assertEquals(page / 4.2, layout.rows[3].heightPx.toDouble(), 1.0)
        // Only the first row of the day carries the heading.
        assertEquals(listOf(header, 0, 0, 0), layout.rows.map { it.headerPx })
    }

    @Test fun largeAndMediumRowsFillTheWidthAtOrBelowTargetWithRealShapes() {
        for (stop in listOf(GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM)) {
            val opts = options(stop)
            val items = List(400) { i ->
                DayMedia("m$i", listOf(1.5f, 0.75f, 1f, 0.56f, 1.33f, 1.78f, 0.8f, 2.4f)[i % 8], i / 19L)
            }
            val layout = planDayRows(items, opts)
            layout.assertCovers(items)
            layout.assertRealShapes(items)
            for ((index, row) in layout.rows.withIndex()) {
                val lastOfDay = index == layout.rows.lastIndex ||
                    items[layout.rows[index + 1].firstMediaIndex].day != items[row.firstMediaIndex].day
                if (!lastOfDay) {
                    assertTrue("$stop row $index fills", row.spansFullWidth)
                    assertTrue("$stop row $index at or below target",
                        row.heightPx <= opts.targetRowHeightPx)
                } else {
                    // The day's last row: target height, never stretched.
                    assertTrue(row.heightPx <= opts.targetRowHeightPx)
                }
            }
        }
    }

    @Test fun measuredPhotosPerRowMatchTheApprovedLadder() {
        // The sheet measures ~3 per row at LARGE and ~4 at MEDIUM on its library.
        val ratios = listOf(1.5f, 0.75f, 1.0f, 1.33f, 0.56f, 1.78f, 0.8f, 1.5f, 1.0f, 1.33f, 0.75f, 1.0f)
        val items = List(5_000) { i -> DayMedia("r$i", ratios[i % ratios.size], 0L) }
        fun perRow(stop: GalleryZoomStop): Double {
            val rows = planDayRows(items, options(stop)).rows.dropLast(1)
            return rows.sumOf { it.mediaCount }.toDouble() / rows.size
        }
        val large = perRow(GalleryZoomStop.LARGE)
        val medium = perRow(GalleryZoomStop.MEDIUM)
        assertTrue("LARGE ~3 per row, was $large", large in 2.5..3.6)
        assertTrue("MEDIUM ~4 per row, was $medium", medium in 3.4..4.8)
        assertTrue(medium > large)
    }

    @Test fun panoramaTakesItsOwnFullWidthRowAndTheRowBeforeItMayNotStretchFar() {
        val opts = options(GalleryZoomStop.LARGE)
        val layout = planDayRows(sample, opts)
        layout.assertCovers(sample)
        layout.assertRealShapes(sample)
        val pano = layout.rows.single { it.firstMediaIndex == 3 }
        assertEquals(1, pano.mediaCount)
        assertEquals(page, pano.cellWidthsPx.single())
        assertTrue(pano.heightPx < opts.targetRowHeightPx)
        val before = layout.rows[layout.rows.indexOf(pano) - 1]
        assertTrue(before.heightPx <= (opts.targetRowHeightPx * DAY_PARTIAL_ROW_GROWTH).toInt() + 1)
    }

    @Test fun eachDayStartsANewRowUnderItsHeadingAndUndatedSortsHaveNone() {
        val layout = planDayRows(sample, options(GalleryZoomStop.MEDIUM))
        val headed = layout.rows.filter { it.headerPx > 0 }.map { it.firstMediaIndex }
        assertEquals(listOf(0, 9), headed)
        val undated = sample.map { it.copy(day = null) }
        assertTrue(planDayRows(undated, options(GalleryZoomStop.MEDIUM)).rows.all { it.headerPx == 0 })
        val noBand = planDayRows(sample, options(GalleryZoomStop.MEDIUM, headerPx = 0))
        assertTrue(noBand.rows.all { it.headerPx == 0 })
    }

    @Test fun dayHeadingSelectionNeverCrossesAnUndatedGroup() {
        for (stop in listOf(GalleryZoomStop.ORIGINAL, GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM)) {
            for (days in listOf(listOf(20_000L, 20_000L, null, null, 19_999L, 19_999L),
                listOf(null, null, 19_999L, 19_999L, 20_000L, 20_000L),
                listOf(20_000L, 20_000L, null, null))) {
                val items = days.mapIndexed { i, day -> DayMedia("k$i", 1f, day) }
                for (band in listOf(header, 0)) {
                    val layout = planDayRows(items, options(stop, headerPx = band))
                    for (i in days.indices.filter { days[it] != null && (it == 0 || days[it - 1] != days[it]) }) {
                        val row = layout.rowIndexOf(i)
                        val expected = (i until days.size).takeWhile { days[it] == days[i] }
                        val range = layout.dayMediaRange(row)
                        assertEquals(expected, range.toList())
                        val dayKeys = range.map { items[it].key }
                        val unrelated = items.indices.filter { it !in expected }.map { items[it].key }.toSet()
                        val selected = toggleDaySelection(unrelated, dayKeys)
                        assertEquals(unrelated + dayKeys, selected)
                        assertEquals(unrelated, toggleDaySelection(selected, dayKeys))
                    }
                }
            }
        }
    }

    @Test fun fastScrollMonthUsesLocalCalendarAcrossUtcDayAndZoneBoundaries() {
        val before = java.time.Instant.parse("2026-11-30T22:30:00Z").toEpochMilli()
        val after = java.time.Instant.parse("2026-11-30T23:30:00Z").toEpochMilli()
        val amsterdam = java.time.ZoneId.of("Europe/Amsterdam")
        val utc = java.time.ZoneId.of("UTC")
        val locale = java.util.Locale.US
        assertEquals(before / 86_400_000L, after / 86_400_000L)
        // The helper receives the active sort timestamp, for created or modified dates.
        assertEquals("November 2026", dayRowsMonthLabel(before, amsterdam, locale))
        assertEquals("December 2026", dayRowsMonthLabel(after, amsterdam, locale))
        assertEquals("November 2026", dayRowsMonthLabel(after, utc, locale))
    }

    @Test fun scrollTargetAndHitTestingAccountForHeadingsAndCentring() {
        // Enough photos after the second that its scroll target is not clamped at the end.
        val items = listOf(DayMedia("a", 0.45f, 3L), DayMedia("b", 1.5f, 3L)) +
            List(20) { DayMedia("c$it", 1f, 4L) }
        val layout = planDayRows(items, options(GalleryZoomStop.ORIGINAL))
        val tall = layout.rows[0]
        // The heading band is not a photo; the centred photo starts at leadingPx.
        assertNull(ratioHitMedia(layout, listOf(0 to 0), 0, 540f, header / 2f))
        assertEquals(0, ratioHitMedia(layout, listOf(0 to 0), 0, 540f, header + 10f))
        val anchor = focalRatioAnchor(layout, listOf(RatioVisibleRow(0, 0)),
            layout.options.horizontalInsetPx + tall.leadingPx + 5f, header + 5f) { items[it].key }
        assertNotNull(anchor)
        assertEquals("a", anchor!!.mediaKey)
        assertTrue(anchor.fractionX < 0.1f)
        assertTrue(anchor.fractionY < 0.1f)
        // Restoring the anchor puts the photo (not its heading) under the focus.
        val target = layout.scrollTarget(1, 0f, 0f)
        val second = layout.rows[1]
        assertFalse(target.clampedByBounds)
        assertEquals(second.cellsTopPx, layout.rows[target.firstRowIndex].topPx +
            target.firstRowScrollOffsetPx.toLong())
    }

    @Test fun malformedRatiosAndNarrowWindowsNeverBreakThePlanner() {
        val values = listOf(null, Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY,
            0f, -1f, 0.00001f, 100000f, 0.08f, 16f)
        val items = List(200) { DayMedia("$it", values[it % values.size], it / 7L) }
        for (stop in listOf(GalleryZoomStop.ORIGINAL, GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM)) {
            for (width in listOf(12, 40, 360, 1080, 2400)) {
                val opts = dayLayoutOptions(stop, width, 800, 3f, 30)
                val layout = planDayRows(items, opts)
                assertEquals(items.size, layout.rows.sumOf { it.mediaCount })
                for (row in layout.rows) {
                    assertTrue(row.cellWidthsPx.all { it > 0 })
                    assertTrue(row.leadingPx + row.cellWidthsPx.sum() +
                        opts.gapPx * (row.mediaCount - 1) <= width - 2 * opts.insetPx)
                }
            }
        }
    }

    @Test fun squareStopsAreNotDayStops() {
        assertTrue(GalleryZoomStop.entries.filter { it.isDayStop() } ==
            listOf(GalleryZoomStop.ORIGINAL, GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM))
        assertFalse(GalleryZoomStop.SMALL.isDayStop())
    }

    @Test fun plansA150kLibraryQuickly() {
        val ratios = floatArrayOf(1.5f, 0.75f, 1f, 1.78f, 0.56f, 4.2f, 1.33f)
        val items = List(150_000) { i -> DayMedia("content://media/$i", ratios[i % 7], i / 40L) }
        for (stop in listOf(GalleryZoomStop.ORIGINAL, GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM)) {
            planDayRows(items, options(stop)) // warm
            val start = System.nanoTime()
            val layout = planDayRows(items, options(stop))
            val ms = (System.nanoTime() - start) / 1e6
            assertEquals(150_000, layout.mediaCount)
            // Generous CI bound; the planner runs off the main thread.
            assertTrue("$stop planned in $ms ms", ms < 2_000)
            assertTrue(abs(layout.contentHeightPx) > 0)
        }
    }
}
