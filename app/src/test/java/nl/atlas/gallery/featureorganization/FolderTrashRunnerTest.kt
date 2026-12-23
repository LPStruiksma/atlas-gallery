package nl.atlas.gallery.featureorganization

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featuretrash.TrashRowState
import org.junit.Assert.assertEquals
import org.junit.Test

/** #1854: Delete folder plan and the outcome counted from IS_TRASHED. */
class FolderTrashRunnerTest {
    private val folder = AlbumBucketKey("external_primary", "Pictures/Trips/")

    private fun record(i: Int, video: Boolean = false, path: String = folder.relativePath) = MediaRecord(
        i.toLong(), "content://media/external_primary/images/media/$i", "IMG_$i.jpg", path, 1L, 0L, video,
        volumeName = folder.volumeName)

    private fun scope(complete: Boolean = true, hidden: Boolean = false, system: Boolean = false) =
        AlbumManageScope(folder, physical = true, complete = complete,
            hasHiddenOrExcludedMembers = hidden, systemFolder = system)

    private fun plan(members: List<MediaRecord>, scope: AlbumManageScope = scope()) =
        FolderTrashRunner({ scope }, { members }).plan(folder)

    private val uris = (1..3).map { record(it).uri }
    private fun states(vararg s: TrashRowState) = uris.zip(s.toList()).toMap()

    @Test fun plansExactlyTheFoldersItems() {
        val plan = plan(listOf(record(1), record(2, video = true))) as FolderTrashPlan.Accepted
        assertEquals(uris.take(2), plan.uris)
        assertEquals(1, plan.videos)
    }

    @Test fun refusesHiddenPartialAccessSystemEmptyOverCapAndStale() {
        fun reason(p: FolderTrashPlan) = (p as FolderTrashPlan.Refused).reason
        val one = listOf(record(1))
        assertEquals(AlbumManageRefusal.HIDDEN_MEMBERS, reason(plan(one, scope(hidden = true))))
        assertEquals(AlbumManageRefusal.INCOMPLETE_SCOPE, reason(plan(one, scope(complete = false))))
        assertEquals(AlbumManageRefusal.SYSTEM_FOLDER, reason(plan(one, scope(system = true))))
        assertEquals(AlbumManageRefusal.NO_MEMBERS, reason(plan(emptyList())))
        assertEquals(AlbumManageRefusal.TOO_MANY_ITEMS, reason(plan((1..2_001).map { record(it) })))
        assertEquals(AlbumManageRefusal.STALE_MEMBERSHIP,
            reason(plan(listOf(record(1, path = "Pictures/Other/")))))
    }

    @Test fun allTrashed() {
        val outcome = folderTrashOutcome(uris, 1, states(
            TrashRowState.TRASHED, TrashRowState.TRASHED, TrashRowState.TRASHED), consented = true)
        assertEquals(uris, outcome.trashed)
        assertEquals("Moved 2 photos and 1 video from Trips to Trash", folderTrashMessage("Trips", outcome))
    }

    @Test fun partialOffersUndoOnlyForWhatWasTrashed() {
        val outcome = folderTrashOutcome(uris, 0, states(
            TrashRowState.TRASHED, TrashRowState.ACTIVE, TrashRowState.MISSING), consented = true)
        assertEquals(uris.take(1), outcome.trashed)
        assertEquals("Moved 1 of 3 photos to Trash. 1 stayed in Trips. 1 not confirmed.",
            folderTrashMessage("Trips", outcome))
    }

    @Test fun cancelledAndUnchanged() {
        val active = states(TrashRowState.ACTIVE, TrashRowState.ACTIVE, TrashRowState.ACTIVE)
        assertEquals("Delete canceled · your folder is unchanged",
            folderTrashMessage("Trips", folderTrashOutcome(uris, 0, active, consented = false)))
        assertEquals("Nothing was moved to Trash. Your folder is unchanged",
            folderTrashMessage("Trips", folderTrashOutcome(uris, 0, active, consented = true)))
    }

    @Test fun failedRequeryClaimsNothing() {
        val outcome = folderTrashOutcome(uris, 0, emptyMap(), consented = true)
        assertEquals(emptyList<String>(), outcome.trashed)
        assertEquals("Moved 0 of 3 photos to Trash. 3 not confirmed.", folderTrashMessage("Trips", outcome))
    }
}
