package nl.atlas.gallery.featuregrid

import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** #2209: a tile on a level the pinch jumped to falls back to any decoded level. */
class TimelineTileFallbackTest {
    // Request sizes per level: LARGE..YEAR shrink with more columns.
    private val sizes = intArrayOf(360, 270, 154, 90, 40)

    @Test fun yearReachedFromRowsFallsBackToEveryLevelNearestFirst() {
        assertArrayEquals(intArrayOf(90, 154, 270, 360),
            timelineTileFallbackPixels(4, sizes[4]) { sizes[it] })
    }

    @Test fun middleLevelTriesBothNeighboursBeforeFurtherLevels() {
        assertArrayEquals(intArrayOf(270, 90, 360, 40),
            timelineTileFallbackPixels(2, sizes[2]) { sizes[it] })
    }

    @Test fun ownSizeAndDuplicatesAreNeverCandidates() {
        val same = intArrayOf(200, 200, 154, 90, 90)
        assertArrayEquals(intArrayOf(154, 90),
            timelineTileFallbackPixels(0, 200) { same[it] })
    }
}
