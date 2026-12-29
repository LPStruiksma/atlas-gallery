package nl.atlas.gallery.featurepeople.cluster

import nl.atlas.gallery.featureface.search.FaceSearchCorpus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #2360: the limits on the face path, and the table that must not shrink on its first add. */
class FaceLimitTest {
    @Test fun groupingTakesTheOwnersLibraryWithRoomToSpare() {
        assertTrue(FaceClusterState.MAX_FACES >= 550_000)
    }

    @Test fun searchByFaceTakesAtLeastAsManyFacesAsGroupingDoes() {
        assertTrue(FaceSearchCorpus.MAX_FACES >= FaceClusterState.MAX_FACES)
    }

    @Test fun aPreSizedTableDoesNotShrinkOnItsFirstAdd() {
        val keys = FrameKeys(1_000)
        val size = keys.capacity
        keys.add(7L)
        assertEquals(size, keys.capacity)
        assertTrue(7L in keys)
    }

    @Test fun aTableStillGrowsWhenItIsFull() {
        val keys = FrameKeys(2)
        val size = keys.capacity
        for (k in 1L..100L) keys.add(k)
        assertTrue(keys.capacity > size)
        for (k in 1L..100L) assertTrue(k in keys)
    }
}
