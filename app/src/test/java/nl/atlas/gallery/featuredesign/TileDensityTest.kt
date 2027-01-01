package nl.atlas.gallery.featuredesign

import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurealbums.ALBUMS_MEDIUM
import nl.atlas.gallery.featurealbums.ALBUMS_TILE_LABELS
import nl.atlas.gallery.featurealbums.albumColumnsMinSize
import nl.atlas.gallery.featurepeopleui.PEOPLE_COMPACT
import nl.atlas.gallery.featurepeopleui.PEOPLE_EXPANDED
import nl.atlas.gallery.featurepeopleui.PEOPLE_TILE_LABELS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PINCH-ALL (#1643): the tile-size ladder, pinch tracker, control and View sheet section. */
class TileDensityTest {
    private val slop = 8f

    /** Feeds a two-finger span sequence; returns the tracker after the fingers lift. */
    private fun pinch(stops: Int, initial: Int, spans: List<Float>, canStart: Boolean = true) =
        TileDensityPinchTracker(stops, initial, slop).apply {
            spans.forEach { onSample(2, it, 100f, 200f, canStart) }
            onSample(0, Float.NaN, Float.NaN, Float.NaN)
        }

    private fun ramp(from: Float, to: Float, steps: Int = 12) =
        (0..steps).map { from + (to - from) * it / steps }

    @Test fun pinchInOnExpandedGoesToCompactAndSpreadComesBack() {
        assertEquals(PEOPLE_COMPACT, pinch(2, PEOPLE_EXPANDED, ramp(300f, 150f)).destination())
        assertEquals(PEOPLE_EXPANDED, pinch(2, PEOPLE_COMPACT, ramp(150f, 300f)).destination())
    }

    @Test fun ladderEndsClampAndOneGestureMovesOneStopAtATime() {
        // Spreading on the largest stop or pinching on the smallest changes nothing.
        assertNull(pinch(2, PEOPLE_EXPANDED, ramp(150f, 400f)).destination())
        assertNull(pinch(3, 2, ramp(400f, 100f)).destination())
        // Albums Medium: a modest pinch in is Small, a modest spread Large.
        assertEquals(2, pinch(3, ALBUMS_MEDIUM, ramp(300f, 190f)).destination())
        assertEquals(0, pinch(3, ALBUMS_MEDIUM, ramp(190f, 300f)).destination())
    }

    @Test fun aStrongPinchStillMovesOnlyOneStop() {
        // Large to Small would be two stops: one gesture lands on Medium (frame 14).
        assertEquals(1, pinch(3, 0, ramp(400f, 60f, 40)).destination())
        assertEquals(1, pinch(3, 2, ramp(60f, 400f, 40)).destination())
    }

    @Test fun movementWithinSlopIsNoPinchAndConsumesNothing() {
        val tracker = TileDensityPinchTracker(3, 1, slop)
        assertFalse(tracker.onSample(2, 200f, 0f, 0f))
        assertFalse(tracker.onSample(2, 205f, 0f, 0f))
        assertFalse(tracker.started)
        assertNull(tracker.destination())
        // Past slop the pinch is claimed and every later sample, lifts included, is consumed.
        assertTrue(tracker.onSample(2, 230f, 0f, 0f))
        assertTrue(tracker.onSample(1, 230f, 0f, 0f))
    }

    @Test fun pinchingBackBeforeReleaseReturnsToTheStartingStop() {
        val there = ramp(300f, 220f)
        assertNull(pinch(3, 1, there + ramp(220f, 300f)).destination())
    }

    @Test fun aHeldAlbumOrOpenKeyboardNeverStartsAPinch() {
        val held = pinch(3, 1, ramp(300f, 100f), canStart = false)
        assertFalse(held.started)
        assertNull(held.destination())
    }

    @Test fun anAddedFingerRebaselinesInsteadOfJumping() {
        val tracker = TileDensityPinchTracker(3, 1, slop)
        tracker.onSample(2, 200f, 0f, 0f)
        // A third finger lands far out: the span jumps but nothing is claimed.
        assertFalse(tracker.onSample(3, 400f, 0f, 0f))
        assertFalse(tracker.started)
    }

    @Test fun controlClampsPersistsAndCountsChanges() {
        val stored = mutableListOf<Int>()
        val control = TileDensityControl("albums", ALBUMS_TILE_LABELS, 7) { stored += it }
        assertEquals("out-of-range start clamps", 2, control.stop)
        assertFalse(control.select(2))
        assertTrue(control.step(-1))
        assertEquals("Medium", control.label)
        assertTrue(control.select(-5))
        assertEquals(0, control.stop)
        assertFalse("no step past the largest", control.step(-1))
        assertEquals(listOf(1, 0), stored)
        assertEquals(2, control.changes)
    }

    @Test fun viewSheetOffersTheSamesStopsWithTheCurrentOneSelected() {
        val control = TileDensityControl("people", PEOPLE_TILE_LABELS, PEOPLE_COMPACT)
        var picked = -1
        val section = tileDensitySection(control, listOf("rows", "side by side")) { picked = it }
        assertEquals("Tile size", section.title)
        val radios = section.choices.map { it as AtlasViewChoice.Radio }
        assertEquals(listOf("Expanded", "Large", "Medium", "Small"), radios.map { it.label })
        assertEquals((0..3).map { "atlas-view-people-$it" }, radios.map { it.id })
        assertEquals(listOf(false, true, false, false), radios.map { it.selected })
        assertEquals(listOf("rows", "side by side", null, null), radios.map { it.hint })
        radios[0].onSelect()
        assertEquals(PEOPLE_EXPANDED, picked)
    }

    /** #2527: rows, then two, three and four people across, on every common phone width. */
    @Test fun peopleStopsAreRowsThenTwoThreeAndFourAcross() {
        val density = androidx.compose.ui.unit.Density(3f)
        for (width in listOf(360, 384, 411)) assertEquals("$width dp", listOf(1, 2, 3, 4),
            PEOPLE_TILE_LABELS.indices.map { stop ->
                with(nl.atlas.gallery.featurepeopleui.peopleColumns(stop)) {
                    density.calculateCrossAxisCellSizes((width - 32) * 3, 12 * 3).size
                }
            })
    }

    @Test fun albumStopsAreTwoThreeAndFourAcrossOnS24Portrait() {
        // 360 dp minus two 18 dp gutters, 12 dp gaps: what GridCells.Adaptive fits.
        fun across(min: Float): Int { var n = 1; while ((n + 1) * min + n * 12f <= 324f) n++; return n }
        assertEquals(listOf(2, 3, 4), (0..2).map { across(albumColumnsMinSize(96.dp, it).value) })
        // Large text keeps the host's Medium (140 dp) and scales the others with it.
        assertEquals(140f, albumColumnsMinSize(140.dp, ALBUMS_MEDIUM).value, 0.01f)
    }
}
