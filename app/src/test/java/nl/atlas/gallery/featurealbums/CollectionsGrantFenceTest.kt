package nl.atlas.gallery.featurealbums

import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertFalse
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
    @Test fun refusedActionsReportActualSafePredicatesAndAllowedActionsStayQuiet() {
        val messages = mutableListOf<String>()
        val report: (String) -> Unit = { messages.add(it) }
        assertTrue(collectionsActionCurrent("10", full, full, original, original, 10L,
            true, report))
        assertTrue(messages.isEmpty())

        assertFalse(collectionsActionCurrent("10", full, partial, original,
            original.copy(), 11L, false, report))
        val rejection = messages.single()
        for (predicate in listOf("grantMatches=false", "publicationIdentical=false",
            "scopeMatches=false", "ticketSatisfied=false", "grantTokenMatches=false",
            "hiddenSnapshotMatches=false", "renderedEpoch=10", "currentEpoch=10",
            "requiredEpoch=11")) {
            assertTrue(predicate, rejection.contains(predicate))
        }
        assertFalse(rejection.contains(allowed.uri))
        assertFalse(rejection.contains(allowed.name))
        messages.clear()
        assertFalse(collectionsActionCurrent(null, full, full, original, original, 10L,
            true, report))
        assertTrue(messages.single().contains("renderedTokenPresent=false"))
    }

    @Test fun rowRejectionReportsFailedPredicateAndAllowedRowStaysQuiet() {
        val messages = mutableListOf<String>()
        val report: (String) -> Unit = { messages.add(it) }
        for (predicate in listOf("albumVisible", "peopleIdentical",
            "reviewedMemberPresent", "nativeMemberPresent")) {
            assertTrue(collectionsActionCheck(predicate, true, report))
            assertFalse(collectionsActionCheck(predicate, false, report))
        }
        assertEquals(listOf("albumVisible=false", "peopleIdentical=false",
            "reviewedMemberPresent=false", "nativeMemberPresent=false"), messages)
    }
}
