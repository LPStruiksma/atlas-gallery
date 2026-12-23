package nl.atlas.gallery.featuregrid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** PINCH-FLOW-1 (#1912): the two-layer pinch's geometry over real-shape day stops. */
class DayCrossGeometryTest {
    private val density = 2.8125f
    private val header = 120
    private val viewport = 2000

    // 400 synthetic photos over 40 days, mixed shapes (no private data).
    private val items = (0 until 400).map { i ->
        val ratio = listOf(1.5f, 0.75f, 1.0f, 1.33f, 0.56f, 1.78f, 0.8f, 2.4f)[i % 8]
        DayMedia("k$i", ratio, 20_000L - i / 10)
    }

    private fun plan(stop: GalleryZoomStop) =
        planDayRows(items, dayLayoutOptions(stop, 1080, viewport, density, header))

    @Test
    fun visibleCellsMatchTheListThatWouldDrawThem() {
        val layout = plan(GalleryZoomStop.LARGE)
        val scroll = layout.rows[12].topPx + 37
        val cells = layout.dayCrossVisibleCells(scroll, viewport)
        assertTrue(cells.isNotEmpty())
        // Every photo row on screen is complete and in order, at its planned place.
        for (cell in cells.filter { !it.header }) {
            val row = layout.rows[layout.rowIndexOf(cell.slotIndex)]
            assertEquals(row.cellsTopPx - scroll, cell.top.toLong())
            assertEquals(row.heightPx, cell.height)
            assertEquals(layout.cellLeft(row, cell.slotIndex - row.firstMediaIndex), cell.left)
        }
        // First drawn row reaches the top edge; nothing starts below the bottom.
        assertTrue(cells.first().top + cells.first().height > 0)
        assertTrue(cells.all { it.top < viewport })
        // Headings are addressed by row and are full width.
        cells.filter { it.header }.forEach {
            assertTrue(layout.rows[it.slotIndex].headerPx > 0)
            assertEquals(1080, it.width)
        }
    }

    @Test
    fun ghostPutsThePinchedPhotoInTheFingersRow() {
        val focusY = 900f
        for (stop in listOf(GalleryZoomStop.ORIGINAL, GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM)) {
            val layout = plan(stop)
            for (index in listOf(120, 201, 305)) {
                val ghost = layout.dayCrossGhost(index, 0.5f, focusY)
                assertNotNull(ghost); ghost!!
                // Brief rev 2: the vertical centre stays at the fingers (within a pixel).
                assertTrue("$stop $index", abs(ghost.anchor.center.y - focusY) <= 1f)
                // The anchor rect is one of the drawn cells.
                assertTrue(ghost.cells.any { !it.header && it.slotIndex == index &&
                    it.left.toFloat() == ghost.anchor.left && it.top.toFloat() == ghost.anchor.top })
            }
        }
    }

    @Test
    fun ghostUnderAHeaderDrawnOverTheRowsStaysAtTheFingers() {
        // #1439: the header covers the list's top padding, so row 0 rests below it.
        val layout = plan(GalleryZoomStop.LARGE)
        val padded = layout.dayCrossGhost(201, 0.5f, 900f, topPaddingPx = 300)!!
        assertEquals(900f, padded.anchor.center.y, 1f)
        assertTrue(padded.cells.any { !it.header && it.slotIndex == 201 && it.top.toFloat() == padded.anchor.top })
        // The list is told the same place: its offsets count from below the padding.
        assertEquals(padded.anchor,
            layout.dayCrossAnchorRect(201, layout.scrollTopFor(padded.target) - 300))
        val top = layout.dayCrossGhost(0, 0.5f, 1500f, topPaddingPx = 300)!!
        assertEquals("the first row rests under the header", 300, top.cells.first().top)
    }

    @Test
    fun ghostClampsAtTheLibraryTopInsteadOfShowingSpaceAbove() {
        val layout = plan(GalleryZoomStop.MEDIUM)
        val ghost = layout.dayCrossGhost(0, 0.5f, 1500f)!!
        assertEquals(0, ghost.target.firstRowIndex)
        assertEquals(0, ghost.target.firstRowScrollOffsetPx)
        assertEquals(0, ghost.cells.first().top)
    }

    @Test
    fun ghostRejectsUnknownPhotosAndBadFocus() {
        val layout = plan(GalleryZoomStop.LARGE)
        assertNull(layout.dayCrossGhost(-1, 0.5f, 10f))
        assertNull(layout.dayCrossGhost(400, 0.5f, 10f))
        assertNull(layout.dayCrossGhost(5, 0.5f, Float.NaN))
    }

    @Test
    fun anchorRectAtTheGhostScrollMatchesTheScrollTarget() {
        val layout = plan(GalleryZoomStop.ORIGINAL)
        val ghost = layout.dayCrossGhost(150, 0.25f, 700f)!!
        val top = layout.scrollTopFor(ghost.target)
        assertEquals(ghost.anchor, layout.dayCrossAnchorRect(150, top))
        assertEquals(700f, ghost.anchor.top + ghost.anchor.height * 0.25f, 1f)
    }

    @Test
    fun frameStaysOnTheDayLadderAndOvershootScalesTheEdgeStop() {
        assertEquals(CrossFrame(0, 1, 0.25f, 0f), dayCrossFrame(0.25f))
        assertEquals(CrossFrame(1, 2, 0.5f, 0f), dayCrossFrame(1.5f))
        assertEquals(CrossFrame(2, 2, 0f, 0f), dayCrossFrame(3.4f))
        assertEquals(CrossFrame(0, 1, 0f, 0f), dayCrossFrame(-1f))
        assertEquals(1f, dayCrossOvershootScale(1.3f), 0f)
        // Pinching in past MEDIUM toward the squares shrinks it, one 1.5x per stop.
        assertEquals(1f / 1.5f, dayCrossOvershootScale(3f), 1e-4f)
        assertEquals(1.5f, dayCrossOvershootScale(-1f), 1e-4f)
        assertEquals(1f, dayCrossOvershootScale(Float.NaN), 0f)
    }

    @Test
    fun anchorGlidesContinuouslyBetweenStops() {
        // crossAnchorAt over two day ghosts: no jump anywhere on the way.
        val focus = androidx.compose.ui.geometry.Offset(300f, 900f)
        val rest = listOf(GalleryZoomStop.ORIGINAL, GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM)
            .map { plan(it).dayCrossGhost(201, 0.5f, focus.y)!!.anchor }
        var last = crossAnchorAt(dayCrossFrame(0f), { rest[it] }, focus)
        var v = 0f
        while (v <= 2f) {
            val now = crossAnchorAt(dayCrossFrame(v), { rest[it] }, focus)
            assertTrue("x step at $v", abs(now.left - last.left) < 40f)
            assertTrue("width step at $v", abs(now.width - last.width) < 40f)
            assertEquals("row kept at $v", focus.y, now.center.y, 1.5f)
            last = now
            v += 0.02f
        }
    }

    @Test
    fun candidateSizesAreLargestFirstAndIncludeTheGridMaximum() {
        val layout = plan(GalleryZoomStop.LARGE)
        val cells = layout.dayCrossVisibleCells(0, viewport)
        val sizes = dayCrossCandidatePixels(cells, emptyList())
        assertEquals(900, sizes.first())
        assertTrue(sizes.toList().zipWithNext().all { (a, b) -> a > b })
    }

    @Test
    fun warmTargetsCoverEveryTileTheEnteringLayerDrawsAtItsOwnSize() {
        val plan = plan(GalleryZoomStop.MEDIUM)
        val anchors = listOf(10 to 200f, 40 to 900f)
        val targets = plan.dayCrossWarmTargets(anchors)
        for ((index, y) in anchors) {
            val ghost = plan.dayCrossGhost(index, 0.5f, y)
            assertNotNull(ghost)
            for (cell in ghost!!.cells.filter { !it.header }) {
                assertEquals(gridPreviewRequestPixels(cell.width, cell.height), targets[cell.slotIndex])
            }
        }
        assertTrue(targets.keys.all { it in 0 until plan.mediaCount })
        assertTrue(plan.dayCrossWarmTargets(emptyList()).isEmpty())
        assertTrue(plan.dayCrossWarmTargets(listOf(-1 to 0f)).isEmpty())
    }
}
