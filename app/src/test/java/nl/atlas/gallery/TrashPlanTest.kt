package nl.atlas.gallery

import nl.atlas.gallery.featuretrash.TrashOp
import nl.atlas.gallery.featuretrash.TrashPlan
import nl.atlas.gallery.featuretrash.TrashRowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TRASH-1 (#1188): request planning for Restore / Delete forever / Empty. */
class TrashPlanTest {
    private fun img(id: Long) = "content://media/external/images/media/$id"
    private fun vid(id: Long) = "content://media/external/video/media/$id"

    @Test fun freezeDeduplicatesKeepsOrderAndDropsInvalid() {
        val frozen = TrashPlan.freeze(listOf(img(3), vid(1), img(3), "content://evil/x/1",
            "content://media/external/file/9", img(2), vid(1)))
        assertEquals(listOf(img(3), vid(1), img(2)), frozen)
    }

    @Test fun emptyInputPlansNothing() {
        assertTrue(TrashPlan.freeze(emptyList()).isEmpty())
        assertTrue(TrashPlan.batches(emptyList()).isEmpty())
    }

    @Test fun moreThanTwoThousandSplitsIntoBoundedBatchesWithNothingDropped() {
        val frozen = TrashPlan.freeze((1L..4_500L).map(::img))
        val batches = TrashPlan.batches(frozen)
        assertEquals(listOf(2_000, 2_000, 500), batches.map { it.size })
        assertEquals(frozen, batches.flatten())
        assertEquals(1, TrashPlan.batches(TrashPlan.freeze((1L..2_000L).map(::img))).size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun batchLimitAboveProviderLimitIsRefused() {
        TrashPlan.batches(listOf(img(1)), 2_001)
    }

    @Test fun onlyStillTrashedRowsAreSubmitted() {
        val batch = listOf(img(1), img(2), vid(3), vid(4))
        val now = mapOf(img(1) to TrashRowState.TRASHED, img(2) to TrashRowState.ACTIVE,
            vid(3) to TrashRowState.MISSING, vid(4) to TrashRowState.UNREADABLE)
        assertEquals(listOf(img(1)), TrashPlan.submittable(batch, now))
        // An active sentinel or a row absent from the requery is never submitted.
        assertTrue(TrashPlan.submittable(listOf(img(9)), emptyMap()).isEmpty())
    }

    @Test fun successIsReadFromTheProviderNotTheDialog() {
        val sent = listOf(img(1), img(2), vid(3))
        val after = mapOf(img(1) to TrashRowState.ACTIVE, img(2) to TrashRowState.TRASHED,
            vid(3) to TrashRowState.MISSING)
        assertEquals(listOf(img(1)), TrashPlan.succeeded(TrashOp.RESTORE, sent, after))
        assertEquals(listOf(vid(3)), TrashPlan.succeeded(TrashOp.DELETE_FOREVER, sent, after))
    }

    @Test fun expiryCopyIsHonest() {
        val now = 1_000_000L
        assertEquals("Deleted for good in 30 days", TrashPlan.expiryLabel(now + 30 * 86_400L, now))
        assertEquals("Deleted for good in 1 day", TrashPlan.expiryLabel(now + 60, now))
        assertEquals("Deletion date unavailable", TrashPlan.expiryLabel(null, now))
        assertEquals("Deletion date unavailable", TrashPlan.expiryLabel(now, now))
        assertEquals("Deletion date unavailable", TrashPlan.expiryLabel(now - 5, now))
    }

    @Test fun outcomeCopyCoversCancelPartialAndRemainder() {
        assertEquals("Cancelled. Everything is still in Trash.",
            TrashPlan.outcome(TrashOp.DELETE_FOREVER, cancelled = true, done = 0, remaining = 5, skipped = 0))
        assertEquals("Restored 2 items. Cancelled. 3 items still in Trash.",
            TrashPlan.outcome(TrashOp.RESTORE, cancelled = true, done = 2, remaining = 3, skipped = 0))
        assertEquals("Deleted forever 1 item. 1 item changed outside Atlas and were left alone.",
            TrashPlan.outcome(TrashOp.DELETE_FOREVER, false, done = 1, remaining = 0, skipped = 1))
        assertEquals("Restored 2000 items. 500 items still in Trash.",
            TrashPlan.outcome(TrashOp.RESTORE, false, done = 2000, remaining = 500, skipped = 0))
        assertEquals("Nothing changed. 1 item still in Trash.",
            TrashPlan.outcome(TrashOp.RESTORE, false, done = 0, remaining = 1, skipped = 0))
    }

    @Test fun emptyButtonNamesTheExactCount() {
        assertEquals("Empty Trash, 1 item", TrashPlan.emptyLabel(1))
        assertEquals("Empty Trash, 12 items", TrashPlan.emptyLabel(12))
    }

    @Test fun itemUriShape() {
        assertTrue(TrashPlan.isTrashItemUri(vid(7)))
        assertFalse(TrashPlan.isTrashItemUri("content://media/external/images/media/7/thumb"))
        assertFalse(TrashPlan.isTrashItemUri("file:///sdcard/a.jpg"))
    }
}
