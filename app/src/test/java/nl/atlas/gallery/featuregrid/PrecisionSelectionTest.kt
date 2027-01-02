package nl.atlas.gallery.featuregrid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1441: which photo "Select precisely" opens on, and when the way back may use the old scroll. */
class PrecisionSelectionTest {
    /** A [columns] wide block of photos without headings, [first] in its corner at [y]. */
    private fun block(first: Int, count: Int, columns: Int, side: Int, y: Int, gap: Int = 3) = (0 until count).map { n ->
        GridVisibleCell("k${first + n}", first + n, (n % columns) * (side + gap), y + (n / columns) * (side + gap), side, side)
    }

    private fun focus(cells: List<GridVisibleCell>, width: Int = 1080, top: Int = 300, bottom: Int = 2340,
        explicit: String? = null) = precisionFocus(cells, width, top, bottom, explicit)?.mediaKey

    @Test fun theCentreNearestToTheMiddleOfTheViewWins() {
        // A small photo that the middle (540, 1320) is inside of loses from none; here it lies nearer to the
        // EDGE of a wide photo, but nearer to the CENTRE of a small one. Pinches go by the edge.
        val wide = GridVisibleCell("wide", 4, 0, 1200, 535, 240)
        val small = GridVisibleCell("small", 9, 560, 1280, 80, 80)
        assertEquals("small", focus(listOf(wide, small)))
        assertEquals("wide", focalGridAnchor(listOf(wide, small), 540f, 1320f)?.mediaKey)
    }

    @Test fun atEqualDistanceTheEarlierPhotoWinsInAnyOrderOfTheCells() {
        // Four photos around the middle of the view.
        val cells = listOf(
            GridVisibleCell("k7", 7, 540, 1220, 100, 100), GridVisibleCell("k6", 6, 440, 1220, 100, 100),
            GridVisibleCell("k19", 19, 540, 1320, 100, 100), GridVisibleCell("k18", 18, 440, 1320, 100, 100))
        assertEquals("k6", focus(cells))
        assertEquals("k6", focus(cells.reversed()))
    }

    @Test fun theMiddleIsThatOfWhatIsUnderTheHeader() {
        val cells = block(0, 12 * 40, 12, 87, 0)
        val whole = precisionFocus(cells, 1080, 0, 2340)!!
        val under = precisionFocus(cells, 1080, 900, 2340)!!
        assertEquals(1170f, whole.y + whole.height / 2f, 45f)
        assertEquals(1620f, under.y + under.height / 2f, 45f)
    }

    @Test fun aPressedOrSpokenPhotoCountsOnlyWhileItIsInView() {
        val cells = block(100, 12 * 30, 12, 87, 10)
        val middle = focus(cells)
        assertEquals("k160", focus(cells, explicit = "k160")) // partly or wholly below the header
        assertEquals("under the header", middle, focus(cells, explicit = "k101"))
        assertEquals("scrolled away", middle, focus(cells, explicit = "k5"))
    }

    @Test fun withoutAPhotoInViewThereIsNone() {
        assertNull(focus(emptyList()))
        assertNull("behind the header", focus(block(0, 12, 12, 87, 100)))
        assertNull("below the screen", focus(block(0, 12, 12, 87, 2340)))
        assertNull("no size yet", focus(listOf(GridVisibleCell("k", 0, 500, 1000, 0, 0))))
    }

    @Test fun theWayBackIsNamedAfterTheOverview() {
        assertEquals("12 columns", returnLabel(GridDensity.MONTH.columns))
        assertEquals("28 columns", returnLabel(GridDensity.YEAR.columns))
        assertEquals(listOf(GridDensity.MONTH, GridDensity.YEAR), GridDensity.entries.filter { it.isOverview() })
        assertEquals(7, PRECISION_LEVEL.columns)
    }

    @Test fun theOldScrollIsOnlyForTheSameRows() {
        val photos = listOf(1, 2, 3)
        val publication = GridCatalogIdentity(photos, 4L)
        val window = GridViewportGeometry(1080, 2340, 9, 9, 3)
        val visit = PrecisionVisit(GridDensity.YEAR, 28, 5, 12, emptyList(), "k", 900f, publication, window)
        assertTrue(visit.isExactFor(GridCatalogIdentity(photos, 4L), window.copy(), 28))
        assertFalse("another access", visit.isExactFor(GridCatalogIdentity(photos, 5L), window, 28))
        assertFalse("another list", visit.isExactFor(GridCatalogIdentity(listOf(1, 2, 3, 4), 4L), window, 28))
        assertFalse("a turned phone", visit.isExactFor(publication, window.copy(widthPx = 2340, heightPx = 1080), 28))
        assertFalse("other columns", visit.isExactFor(publication, window, 60))
    }

    @Test fun theLandingStaysInsideTheLibrary() {
        // The first and the last photo of a library cannot come to the middle of the seven columns.
        val window = GridViewportGeometry(1080, 2340, 9, 9, 700)
        val index = buildGridTimelineIndex(700, { 1_790_000_000_000L - it * 3_600_000L }, { "k$it" }, TimelineSort.NEWEST,
            PRECISION_LEVEL, java.time.ZoneId.of("UTC"), java.util.Locale.ENGLISH, mergeSparseDaysBelow = 0,
            cancellationCheckpoint = {})
        val seven = planTimelineVisualRows(index, 7, window, 126)
        val first = seven.ladderGhost(0, .5f, 1300f, 300, 200)!!
        assertTrue(first.plan.atTop)
        val last = seven.ladderGhost(699, .5f, 1300f, 300, 200)!!
        assertEquals("it lies above the bottom bar", 2340f - 200f, last.anchor.bottom, 2f)
        val middle = seven.ladderGhost(350, .5f, 1300f, 300, 200)!!
        assertEquals("any other stays at its height", 1300f, middle.anchor.center.y, 1f)
    }
}
