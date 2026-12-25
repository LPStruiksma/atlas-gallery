package nl.atlas.gallery.featuregrid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1442, #1913: which photos the idle neighbour warm visits, nearest the fingers first, and how many. */
class NeighbourTileWarmTest {
    @Test fun fromTheMiddleOfTheScreenOutwards() {
        assertEquals(listOf(11, 12, 10, 13, 9, 14, 8), neighbourWarmOrder(10, 12, 2, 100))
    }

    @Test fun onlyAsManyAsStayInMemory() {
        assertEquals(listOf(11, 12, 10), neighbourWarmOrder(10, 12, 2, 100, room = 3))
        assertEquals(emptyList<Int>(), neighbourWarmOrder(10, 12, 2, 100, room = 0))
    }

    @Test fun clampedAtTheEndsOfTheLibrary() {
        assertEquals(listOf(1, 2, 0, 3, 4), neighbourWarmOrder(0, 2, 2, 5))
        assertEquals(listOf(1), neighbourWarmOrder(1, 1, 0, 2))
        assertEquals(emptyList<Int>(), neighbourWarmOrder(0, 2, 2, 0))
        assertEquals(emptyList<Int>(), neighbourWarmOrder(5, 2, 2, 10))
    }

    @Test fun screenOfASevenColumnLevelOnTheS24() {
        // 1080 px wide, 7 columns of about 149 px, 2340 px high: 15 + 2 rows.
        assertEquals(7 * 17, cellsPerScreen(7, 149, 2340))
        assertEquals(3 * 2, cellsPerScreen(3, 0, 0)) // a zero side never divides by zero
    }

    @Test fun reachPastTheShownRange() {
        // 4 -> 7: a 119-cell screen around 44 shown photos ends within 75 of them.
        assertEquals(75, neighbourWarmExtra(119, 44, 7))
        // 4 -> 3: fewer cells than shown, one row each side.
        assertEquals(3, neighbourWarmExtra(24, 44, 3))
    }

    @Test fun warmStopsBeforeTheCacheEvictsShownTiles() {
        assertTrue(warmCacheHasRoom(10, 100))
        assertFalse(warmCacheHasRoom(75, 100))
        assertFalse(warmCacheHasRoom(0, 0))
    }
}
