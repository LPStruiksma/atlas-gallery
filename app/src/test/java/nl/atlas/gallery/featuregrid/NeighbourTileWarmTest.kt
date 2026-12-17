package nl.atlas.gallery.featuregrid

import nl.atlas.gallery.featuremedia.microWarmFits
import nl.atlas.gallery.featuremedia.microWarmSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1442: which photos the idle neighbour warm visits, nearest the shown range first. */
class NeighbourTileWarmTest {
    @Test fun pastEachEdgeAlternatingThenTheShownRange() {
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

    @Test fun reachPastTheShownRange() {
        // 4 -> 7: a 119-cell screen around 44 shown photos ends within 75 of them.
        assertEquals(75, neighbourWarmExtra(119, 44, 7))
        // 4 -> 3: fewer cells than shown, one row each side.
        assertEquals(3, neighbourWarmExtra(24, 44, 3))
    }

    @Test fun broadNeighbourLevelsWarmEachMicroKeyOnce() {
        val levels = listOf(
            NeighbourWarmLevel(12, 88, 160),
            NeighbourWarmLevel(28, 38, 96)
        )
        val indices = neighbourMicroWarmIndices(
            20, 33, 1800, levels, count = 5000
        )
        // Each candidate belongs to one shared micro tier, not two copies
        // of the same original decode when the level windows overlap.
        assertEquals(indices.size, indices.toSet().size)
        assertTrue(indices.containsAll((20..33).toList()))
        assertTrue(indices.contains(34))
        assertTrue(indices.contains(19))
        assertTrue(indices.all { it in 0 until 5000 })
        assertTrue(indices.size > cellsPerScreen(28, 38, 1800))
    }

    @Test fun edgeAndEmptyMicroWindowsStayInBounds() {
        val level = listOf(NeighbourWarmLevel(28, 38, 96))
        assertEquals(emptyList<Int>(), neighbourMicroWarmIndices(0, 0, 2000, level, 0))
        val indices = neighbourMicroWarmIndices(0, 4, 2000, level, 5000)
        assertEquals(indices.size, indices.toSet().size)
        assertTrue(indices.all { it in 0 until 5000 })
    }

    @Test fun visiblePhotosArePrioritizedBeforeWideMicroNeighbours() {
        val levels = listOf(NeighbourWarmLevel(12, 88, 160), NeighbourWarmLevel(28, 38, 96))
        val indices = neighbourMicroWarmPriority(20, 33, 1800, levels, 5000)
        assertEquals((20..33).toList(), indices.take(14))
        assertEquals(indices.size, indices.toSet().size)
        assertEquals(neighbourMicroWarmIndices(20, 33, 1800, levels, 5000).toSet(), indices.toSet())
    }

    @Test fun visibleMicroPriorityIsClampedAtLibraryEdges() {
        val levels = listOf(NeighbourWarmLevel(28, 38, 96))
        val indices = neighbourMicroWarmPriority(0, 4, 2000, levels, 5000)
        assertEquals((0..4).toList(), indices.take(5))
        assertTrue(indices.all { it in 0 until 5000 })
        assertEquals(emptyList<Int>(), neighbourMicroWarmPriority(0, 0, 2000, levels, 0))
        assertEquals(emptyList<Int>(), neighbourMicroWarmPriority(5, 2, 2000, levels, 5000))
    }

    @Test fun microWarmUsesExistingHeadroomAndActualAllocation() {
        assertEquals(2, microWarmSlots(25, 100, 25))
        assertEquals(0, microWarmSlots(74, 100, 25))
        assertTrue(microWarmFits(74, 100, 1))
        assertFalse(microWarmFits(74, 100, 2))
        assertFalse(microWarmFits(75, 100, 1))
        assertFalse(microWarmFits(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(0, microWarmSlots(0, 100, 0))
    }

    @Test fun tall28ColumnNeighbourCannotQueueAnUnboundedMicroWindow() {
        val mib = 1024 * 1024
        val priority = neighbourMicroWarmPriority(
            2000, 2311, 2340, listOf(NeighbourWarmLevel(28, 38, 96)), 5000
        )
        val allowance = microWarmSlots(24 * mib, 48 * mib, 128 * 128 * 4)
        assertEquals(192, allowance)
        assertTrue(priority.size > 3_000)
        assertEquals((2000..2191).toList(), priority.take(allowance))
    }

    @Test fun warmStopsBeforeTheCacheEvictsShownTiles() {
        assertTrue(warmCacheHasRoom(10, 100))
        assertFalse(warmCacheHasRoom(75, 100))
        assertFalse(warmCacheHasRoom(0, 0))
    }
}
