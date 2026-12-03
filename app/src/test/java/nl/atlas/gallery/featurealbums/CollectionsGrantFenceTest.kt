package nl.atlas.gallery.featurealbums

import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionsGrantFenceTest {
    private val full = GalleryMediaGrant(true, true, false)
    private val partial = GalleryMediaGrant(false, false, true)
    private val off = GalleryMediaGrant(false, false, false)
    private val allowed = MediaRecord(1L, "content://media/external/images/media/1",
        "synthetic-allowed.jpg", "Pictures/Synthetic/", 100L, 1000L, false)
    private val revoked = allowed.copy(id = 2L,
        uri = "content://media/external/images/media/2", name = "synthetic-revoked.jpg")
    private val original = GalleryPublishedInventory(10L, listOf(allowed, revoked), full)

    @Test fun narrowingDoesNotReuseThePicturesDisplayPermission() {
        // Pictures intentionally retains the old inventory during refresh (#505).
        assertTrue(original.showable(partial))
        assertEquals("10", currentCollectionsGrant(original, full, 0L))
        assertNull(currentCollectionsGrant(original, partial, 0L))
        assertNull(currentCollectionsGrant(original, off, 0L))
        val narrowed = GalleryPublishedInventory(11L, listOf(allowed), partial)
        assertEquals("11", currentCollectionsGrant(narrowed, partial, 11L))
        assertNull(currentCollectionsGrant(narrowed, full, 0L))
    }

    @Test fun sameBitReselectionAndRestrictedRecreationWaitForFreshTicket() {
        val oldPartial = GalleryPublishedInventory(11L, listOf(allowed, revoked), partial)
        assertEquals("11", currentCollectionsGrant(oldPartial, partial, 11L))
        assertNull(currentCollectionsGrant(oldPartial, partial, 12L))
        assertNull(currentCollectionsGrant(oldPartial, partial, Long.MAX_VALUE))
        val newPartial = GalleryPublishedInventory(12L, listOf(allowed), partial)
        assertEquals("12", currentCollectionsGrant(newPartial, partial, 12L))
        assertNull(currentCollectionsGrant(newPartial.copy(fromCache = true), partial, 12L))
        assertNull(currentCollectionsGrant(original.copy(fromCache = true), full, 0L))
        assertNull(currentCollectionsGrant(original.copy(observedGrant = null), full, 0L))
    }
}
