package nl.atlas.gallery.featuregrid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * #1442: the pinch layer picks up tiles that reach the memory cache after its
 * first lookup (emulator shard 1 showed empty layer tiles 93+ on the last
 * layer frame while the real grid's first frame had their photos).
 */
class PinchCrossLayerLateTileTest {
    private val wanted = { i: Int -> i != 0 } // slot 0 is a date header

    @Test fun lateTilesAreFilledInAndKeptOnes() {
        val current = listOf(null, "a", null, null)
        val cache = mapOf(2 to "c")
        val filled = fillMissingTiles(current, wanted) { cache[it] }
        assertEquals(listOf(null, "a", "c", null), filled)
        assertEquals(listOf(3), missingTileIndices(filled!!, wanted))
    }

    @Test fun nothingNewMeansNoRedraw() {
        val current = listOf(null, "a", null)
        assertNull(fillMissingTiles(current, wanted) { null })
    }

    @Test fun headersAndPresentTilesAreNeverLookedUp() {
        val asked = ArrayList<Int>()
        fillMissingTiles(listOf(null, "a", null), wanted) { asked += it; null }
        assertEquals(listOf(2), asked)
        assertEquals(emptyList<Int>(), missingTileIndices(listOf(null, "a"), wanted))
    }
}
