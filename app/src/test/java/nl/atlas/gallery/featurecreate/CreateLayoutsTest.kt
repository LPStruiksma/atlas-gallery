package nl.atlas.gallery.featurecreate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** CREATE-1 (#1596): layout maths, eligibility and GIF timing. */
class CreateLayoutsTest {

    @Test fun everyLayoutHasExactlyItsCountOfCellsAndTilesTheCanvas() {
        for (n in 2..6) {
            val layouts = CollageLayouts.forCount(n)
            assertTrue("count $n has layouts", layouts.size >= 3)
            for (layout in layouts) {
                assertEquals(layout.id, n, layout.cells.size)
                val area = layout.cells.sumOf { (it.width * it.height).toDouble() }
                assertEquals(layout.id, 1.0, area, 1e-4)
                // Every unit point is covered by exactly one cell (sample a grid).
                for (x in 0 until 24) for (y in 0 until 24) {
                    val px = (x + .5f) / 24; val py = (y + .5f) / 24
                    val hits = layout.cells.count { px >= it.left && px < it.left + it.width && py >= it.top && py < it.top + it.height }
                    assertEquals("${layout.id} at $px,$py", 1, hits)
                }
            }
        }
        assertTrue(CollageLayouts.forCount(1).isEmpty())
        assertTrue(CollageLayouts.forCount(7).isEmpty())
    }

    @Test fun designDefaultsStayFirstForMatchingPhotos() {
        val portrait = 3f / 4
        assertEquals("4-grid", CollageLayouts.ordered(4, List(4) { portrait }).first().id)
        assertEquals("2-side", CollageLayouts.ordered(2, List(2) { portrait }).first().id)
        assertEquals("5-two-over-three", CollageLayouts.ordered(5, List(5) { 1f }).first().id)
    }

    @Test fun cropLossPrefersTheFittingLayout() {
        val landscapes = List(2) { 16f / 9 }
        val stacked = CollageLayouts.forCount(2).first { it.id == "2-stack" }
        val side = CollageLayouts.forCount(2).first { it.id == "2-side" }
        assertTrue(CollageLayouts.cropLoss(stacked, landscapes) < CollageLayouts.cropLoss(side, landscapes))
    }

    @Test fun cellRectsKeepTheGapInsideAndNoneAtTheEdges() {
        val grid = CollageLayouts.forCount(4).first { it.id == "4-grid" }
        val rects = CollageLayouts.cellRects(grid, 2160, 2880, 22)
        assertEquals(PxRect(0, 0, 1069, 1429), rects[0])
        assertEquals(PxRect(1091, 0, 2160, 1429), rects[1])
        assertEquals(PxRect(0, 1451, 1069, 2880), rects[2])
        assertEquals(22, rects[1].left - rects[0].right)
        assertEquals(22, rects[2].top - rects[0].bottom)
    }

    @Test fun swapTradesOnlyTwoCells() {
        assertEquals(listOf("a", "d", "c", "b"), CollageLayouts.swapped(listOf("a", "b", "c", "d"), 1, 3))
        assertEquals(listOf("a", "b"), CollageLayouts.swapped(listOf("a", "b"), 0, 5))
    }

    @Test fun eligibilityMatchesTheSheet() {
        assertTrue(CreateEligibility.kinds(1, false).isEmpty())
        assertEquals(listOf(CreateKind.COLLAGE, CreateKind.GIF), CreateEligibility.kinds(2, false))
        assertEquals(listOf(CreateKind.COLLAGE, CreateKind.GIF), CreateEligibility.kinds(6, false))
        assertEquals(listOf(CreateKind.GIF), CreateEligibility.kinds(7, false))
        assertEquals(listOf(CreateKind.GIF), CreateEligibility.kinds(50, false))
        assertTrue(CreateEligibility.kinds(51, false).isEmpty())
        assertFalse(CreateEligibility.offersCreate(4, anyVideo = true))
    }

    @Test fun centreCropAndGifFrameSize() {
        assertEquals(PxRect(500, 0, 3500, 3000), CreateGeometry.centerCrop(4000, 3000, 1f))
        assertEquals(PxRect(0, 375, 4000, 2625), CreateGeometry.centerCrop(4000, 3000, 16f / 9))
        assertEquals(720 to 540, CreateGeometry.gifFrameSize(4000, 3000))
        assertEquals(540 to 720, CreateGeometry.gifFrameSize(3000, 4000))
        assertEquals(400 to 300, CreateGeometry.gifFrameSize(400, 300))
    }

    @Test fun speedSnapsToTenthsAndReadsTheSame() {
        assertEquals(50, CreateGeometry.delayCentis(0.5f))
        assertEquals(10, CreateGeometry.delayCentis(0.02f))
        assertEquals(100, CreateGeometry.delayCentis(3f))
        assertEquals(30, CreateGeometry.delayCentis(0.27f))
        assertEquals("0.5 s per photo", CreateGeometry.speedLabel(0.5f))
        assertEquals("1 s per photo", CreateGeometry.speedLabel(1f))
    }
}
