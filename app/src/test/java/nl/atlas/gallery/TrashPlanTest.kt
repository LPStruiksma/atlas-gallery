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
        assertEquals("2 restored. Cancelled. 3 items still in Trash.",
            TrashPlan.outcome(TrashOp.RESTORE, cancelled = true, done = 2, remaining = 3, skipped = 0))
        // #1648: Android said no without asking anybody.
        assertEquals("Everything is still in Trash: Android returned result code 0.", TrashPlan.outcome(
            TrashOp.DELETE_FOREVER, cancelled = true, done = 0, remaining = 5, skipped = 0, "Android returned result code 0"))
        assertEquals("2 restored. 3 items still in Trash: Android returned result code 0.", TrashPlan.outcome(
            TrashOp.RESTORE, cancelled = true, done = 2, remaining = 3, skipped = 0, "Android returned result code 0"))
        assertEquals("1 deleted forever. 1 item changed outside Atlas and was left alone.",
            TrashPlan.outcome(TrashOp.DELETE_FOREVER, false, done = 1, remaining = 0, skipped = 1))
        assertEquals("2000 restored. 500 items still in Trash.",
            TrashPlan.outcome(TrashOp.RESTORE, false, done = 2000, remaining = 500, skipped = 0))
        assertEquals("Nothing changed. 1 item still in Trash.",
            TrashPlan.outcome(TrashOp.RESTORE, false, done = 0, remaining = 1, skipped = 0))
        // The provider's own reason is kept whole, never a generic label.
        assertEquals("3 restored. 2 items still in Trash: android.os.ParcelableException: unable to update row.",
            TrashPlan.outcome(TrashOp.RESTORE, false, 3, 2, 0,
                reason = "android.os.ParcelableException: unable to update row"))
        assertEquals("Restore again, 2 items", TrashPlan.againLabel(TrashOp.RESTORE, 2))
        assertEquals("Delete forever again, 1 item", TrashPlan.againLabel(TrashOp.DELETE_FOREVER, 1))
    }

    @Test fun sectionsFollowRealExpiryNewestFirstWithUnknownLast() {
        val now = 1_000_000L
        val day = 86_400L
        data class R(val id: Int, val exp: Long?)
        val rows = listOf(R(1, now + 29 * day), R(2, null), R(3, now + 29 * day - 10),
            R(4, now + 3 * day), R(5, now - 1))
        val got = TrashPlan.sections(rows, { it.exp }, now)
        assertEquals(listOf("Deleted for good in 29 days", "Deleted for good in 3 days",
            "Deletion date unavailable"), got.map { it.first })
        assertEquals(listOf(listOf(1, 3), listOf(4), listOf(2, 5)), got.map { s -> s.second.map { it.id } })
        assertEquals("2 photos and 1 video", TrashPlan.kindsLabel(2, 1))
        assertEquals("1 photo", TrashPlan.kindsLabel(1, 0))
        assertEquals("3 videos", TrashPlan.kindsLabel(0, 3))
        assertEquals("0:38", TrashPlan.durationLabel(38_400))
        assertEquals("1:02:03", TrashPlan.durationLabel(3_723_000))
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
