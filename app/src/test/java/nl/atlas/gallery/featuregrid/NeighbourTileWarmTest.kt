package nl.atlas.gallery.featuregrid

import org.junit.Assert.assertEquals
import org.junit.Test

/** #1442: which photos the idle neighbour warm visits, nearest the shown range first. */
class NeighbourTileWarmTest {
    @Test fun oneScreenPastEachEdgeAlternatingThenTheShownRange() {
        assertEquals(listOf(13, 9, 14, 8, 10, 11, 12), neighbourWarmOrder(10, 12, 2, 100))
    }

    @Test fun clampedAtTheEndsOfTheLibrary() {
        assertEquals(listOf(3, 4, 0, 1, 2), neighbourWarmOrder(0, 2, 2, 5))
        assertEquals(emptyList<Int>(), neighbourWarmOrder(0, 2, 2, 0))
        assertEquals(emptyList<Int>(), neighbourWarmOrder(5, 2, 2, 10))
    }

    @Test fun screenOfASevenColumnLevelOnTheS24() {
        // 1080 px wide, 7 columns of about 149 px, 2340 px high: 15 + 2 rows.
        assertEquals(7 * 17, cellsPerScreen(7, 149, 2340))
        assertEquals(3 * 2, cellsPerScreen(3, 0, 0)) // a zero side never divides by zero
    }
}
