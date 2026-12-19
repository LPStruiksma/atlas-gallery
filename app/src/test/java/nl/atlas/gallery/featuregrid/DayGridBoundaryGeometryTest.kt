package nl.atlas.gallery.featuregrid

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DayGridBoundaryGeometryTest {
    private val linear: (Float) -> Float = { it }

    @Test fun realShapeToSevenColumnsKeepsOneContinuousAnchor() {
        val day = Rect(12f, 180f, 212f, 320f)
        val grid = Rect(258f, 190f, 308f, 240f)
        val frame = dayGridBoundaryFrame(.5f, day, grid, 320f, linear)
        assertEquals(125f, frame.anchor.width, .001f)
        assertEquals(frame.anchor.left, frame.dayPose.map(Offset(day.left, day.top)).x, .001f)
        assertEquals(frame.anchor.left, frame.gridPose.map(Offset(grid.left, grid.top)).x, .001f)
        assertEquals(0f, frame.dayHeaderAlpha, .001f)
        assertEquals(0f, frame.gridHeaderAlpha, .001f)
        assertTrue(frame.dayAlpha == 1f || frame.gridAlpha == 1f)
    }

    @Test fun edgeColumnAndRoundTripStayOnScreen() {
        val day = Rect(250f, 100f, 350f, 220f)
        val grid = Rect(302f, 110f, 350f, 158f)
        for (step in 0..100) {
            val out = dayGridBoundaryFrame(step / 100f, day, grid, 320f, linear).anchor
            assertTrue(out.left >= 0f)
            assertTrue(out.right <= 320f)
        }
        val returned = dayGridBoundaryFrame(0f, day, grid, 320f, linear).anchor
        assertEquals(220f, returned.left, .001f)
        assertEquals(320f, returned.right, .001f)
    }

    @Test fun releaseUsesPointTwoPointEightGatesInBothDirections() {
        assertEquals(0, dayGridBoundarySettle(.79f, startedAtDay = true))
        assertEquals(1, dayGridBoundarySettle(.8f, startedAtDay = true))
        assertEquals(1, dayGridBoundarySettle(.21f, startedAtDay = false))
        assertEquals(0, dayGridBoundarySettle(.2f, startedAtDay = false))
    }

    @Test fun leavingHostWaitsForDestinationScrollCommit() {
        val host = DayGridBoundaryHost()
        host.begin(DayGridBoundaryAnchor("media", 7, .5f, .5f, Offset(40f, 80f)), 0f)
        host.update(.75f)
        assertFalse(host.canUnmountLeaving())
        assertEquals(.75f, host.position, .001f)
        host.commitDestinationScroll()
        assertTrue(host.canUnmountLeaving())
        host.clear()
        assertTrue(host.canUnmountLeaving())
    }
}
