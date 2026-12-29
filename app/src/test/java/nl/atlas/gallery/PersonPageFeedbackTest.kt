package nl.atlas.gallery

import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.splitcommit.SplitCommit
import nl.atlas.gallery.featurepeople.splitinput.SplitSubject
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceGroup
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonNaming
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.mergeAction
import nl.atlas.gallery.featurepeopleui.personNaming
import nl.atlas.gallery.featurepeopleui.personPageFacts
import nl.atlas.gallery.featurepeopleui.removeAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.featurepeopleui.targetAfter
import nl.atlas.gallery.featurepersistence.PeopleUndoJournal
import nl.atlas.gallery.featurepersistence.PeopleUndoToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PERSON-FEEDBACK (#1649): each person-page action's undo plan, built from
 * the page's own helpers (removeAction, personNaming, Hide/Show, merge), on
 * synthetic faces only. Each plan is applied through the reducer and undone
 * through the same durable journal the host commits (#1750), and the page's
 * facts after Undo must equal the facts before the action.
 */
class PersonPageFeedbackTest {
    private val ada = PersonKey("synthetic-ada")
    private val bo = PersonKey("synthetic-bo")
    private val token = PeopleUndoToken("epoch-1", "people-review:9", "op-1")
    private fun faceId(n: Int) = NativeFaceObservationId(n.toString(16).padStart(32, '0'))
    private fun face(n: Int, x: Float, y: Float) =
        FaceEmbedding(faceId(n), "synthetic-v1", floatArrayOf(x, y))
    private fun uri(n: Int) = "content://synthetic/$n"
    private fun record(n: Int, video: Boolean = false) =
        MediaRecord(n.toLong(), uri(n), "synthetic-$n.jpg", "DCIM/", 1L, n * 1000L, video)

    /** Ada: faces 1-5 (one per photo), Bo: 6-7, one unnamed face 8. */
    private fun people(): PeopleClusterReviewState {
        var state = PeopleClusterReviewState("epoch-1", "epoch-1|people-review:8",
            FaceClusterer.update(
                FaceClusterState.empty("synthetic-v1", 2, ClusterPolicy.SFACE_CONSERVATIVE),
                add = (1..5).map { face(it, 1f, 0f) } +
                    listOf(face(6, 0f, 1f), face(7, 0f, 1f), face(8, -1f, 0f))))
        for ((n, person, name) in listOf(Triple(1, ada, "Ada"), Triple(6, bo, "Bo"))) {
            val group = state.clusters.unknownClusters.first { faceId(n) in it.members }
            state = requireNotNull(reviewPeopleCluster(state,
                PeopleReviewAction.NameCluster(group.id, person, name)))
        }
        return state.copy(undoHistory = emptyList())
    }
    private val facesByUri = (1..8).associate { uri(it) to setOf(faceId(it)) }

    /** Commit [action] and undo it through the persisted journal, as host + store do. */
    private fun commitThenUndo(
        before: PeopleClusterReviewState, action: PeopleReviewAction
    ): Pair<PeopleClusterReviewState, PeopleClusterReviewState> {
        val after = requireNotNull(reviewPeopleCluster(before, action)).copy(undoHistory = emptyList())
        val delta = requireNotNull(PeopleUndoJournal.capture(before, after, action)) {
            "no durable inverse for $action"
        }
        val cold = after.copy(sourceGeneration = "epoch-1|people-review:9")
        val undone = requireNotNull(PeopleUndoJournal.restore(cold,
            PeopleUndoJournal.decode(PeopleUndoJournal.encode(delta))))
        return after to undone
    }

    private fun accepted(undo: PeopleUndoToken? = token) =
        PeopleReviewOutcome.Accepted("people-review:9", undo)

    @Test fun removeTwoPhotosSaysSoAndUndoRestoresTheCount() {
        val state = people()
        val target = PersonPageTarget.Named(ada)
        val facts = requireNotNull(personPageFacts(state, target))
        val shown = (1..5).map { record(it) }
        val chosen = setOf(uri(2), uri(3))
        val action = requireNotNull(removeAction(facts, facesByUri, chosen))
        val change = removedChange(facts, facesByUri, shown, chosen)
        assertEquals("Removed 2 photos from Ada", change.done)
        assertEquals("2 photos are back in Ada", change.undone)

        val line = personPageFeedback(accepted(), change) as PersonPageFeedback.Done
        assertEquals("Removed 2 photos from Ada", line.text)
        assertEquals(token, line.undo!!.token)
        assertNull("Remove keeps the page where it is", line.undo!!.returnTo)

        val (after, undone) = commitThenUndo(state, action)
        assertEquals(3, personPageFacts(after, target)!!.faces.size)
        assertEquals(facts, personPageFacts(undone, target))
        assertEquals("2 photos are back in Ada",
            (personUndoFeedback(accepted(null), line.undo!!) as PersonPageFeedback.Done).text)
    }

    @Test fun removeCountsOnlyPhotosThatHoldThePersonAndNamesVideos() {
        val facts = requireNotNull(personPageFacts(people(), PersonPageTarget.Named(ada)))
        val shown = listOf(record(1), record(2, video = true), record(3), record(6))
        // uri(6) holds Bo's face, not Ada's: it does not leave Ada.
        assertEquals(PersonPageChange.Removed(1, 1, "Ada"),
            removedChange(facts, facesByUri, shown, setOf(uri(2), uri(3), uri(6))))
        assertEquals("Removed 2 items from Ada", PersonPageChange.Removed(1, 1, "Ada").done)
        assertEquals("Removed 1 video from Ada", PersonPageChange.Removed(0, 1, "Ada").done)
        assertEquals("1 photo is back in this group", PersonPageChange.Removed(1, 0, null).undone)
    }

    @Test fun hideAndShowNameThePersonAndUndoFlipsBack() {
        val state = people()
        val target = PersonPageTarget.Named(ada)
        val facts = requireNotNull(personPageFacts(state, target))
        val hide = PeopleReviewAction.SetPersonHidden(ada, true)
        val hidden = personPageChange(facts, hide)!!
        assertEquals("Ada is hidden", hidden.done)
        assertEquals("Ada is shown again", hidden.undone)
        val (after, undone) = commitThenUndo(state, hide)
        assertTrue(personPageFacts(after, target)!!.hidden)
        assertEquals(facts, personPageFacts(undone, target))

        val hiddenFacts = personPageFacts(after, target)!!
        val show = PeopleReviewAction.SetPersonHidden(ada, false)
        val shown = personPageChange(hiddenFacts, show)!!
        assertEquals("Ada is shown", shown.done)
        assertEquals("Ada is hidden again", shown.undone)
        val (_, reHidden) = commitThenUndo(after, show)
        assertEquals(hiddenFacts, personPageFacts(reHidden, target))
    }

    @Test fun firstNameUndoReturnsThePageToTheSameUnnamedGroup() {
        val state = people()
        val group = state.clusters.unknownClusters.single()
        val target = PersonPageTarget.Unnamed(group.id)
        val facts = requireNotNull(personPageFacts(state, target))
        val naming = personNaming(state, target, "  Cy ") as PersonNaming.Apply
        val action = naming.action as PeopleReviewAction.NameCluster
        assertEquals("Named Cy", personPageChange(facts, action)!!.done)

        val opened = NativePersonAlbumRequest(target, "")
        val line = personPageFeedback(accepted(), personPageChange(facts, action), opened)
            as PersonPageFeedback.Done
        val plan = line.undo!!
        assertSame("Undo returns to the opening the name was given on", opened, plan.returnTo)

        val (after, undone) = commitThenUndo(state, action)
        val named = targetAfter(target, action)
        assertNotNull(personPageFacts(after, named))
        assertNull("Undo removes the named person again", personPageFacts(undone, named))
        assertEquals("the unnamed group the page returns to exists with its faces",
            facts, personPageFacts(undone, plan.returnTo!!.target))
        assertEquals("No longer named Cy", plan.change.undone)
    }

    @Test fun renameUndoRestoresTheExactOldName() {
        val state = people()
        val target = PersonPageTarget.Named(ada)
        val facts = requireNotNull(personPageFacts(state, target))
        val action = (personNaming(state, target, "Ada Lovelace") as PersonNaming.Apply).action
        val change = personPageChange(facts, action)!!
        assertEquals("Renamed to Ada Lovelace", change.done)
        assertEquals("Renamed back to Ada", change.undone)
        val (after, undone) = commitThenUndo(state, action)
        assertEquals("Ada Lovelace", personPageFacts(after, target)!!.name)
        assertEquals(facts, personPageFacts(undone, target))
    }

    @Test fun mergeAndUnnamedRemoveConfirmWithoutAFakeUndo() {
        val state = people()
        val adaFacts = requireNotNull(personPageFacts(state, PersonPageTarget.Named(ada)))
        val merge = mergeAction(PersonPageTarget.Named(ada), bo)!!
        assertFalse(PeopleUndoJournal.supported(merge))
        // The host commits merges with undo = null; the line then has no button.
        val merged = personPageFeedback(accepted(null), personPageChange(adaFacts, merge, "Bo"))
            as PersonPageFeedback.Done
        assertEquals("Merged into Bo", merged.text)
        assertNull(merged.undo)

        val group = state.clusters.unknownClusters.single()
        val assign = mergeAction(PersonPageTarget.Unnamed(group.id), bo)!!
        assertEquals("Added to Bo", personPageChange(
            personPageFacts(state, PersonPageTarget.Unnamed(group.id)), assign, "Bo")!!.done)
        assertFalse(PeopleUndoJournal.supported(
            PeopleReviewAction.SplitUnknownCluster(group.id, setOf(faceId(8)))))
    }

    /** SPLIT-2A (#233): the one merge with a proved inverse gives back what a split took out. */
    @Test fun givingASplitGroupBackHasARealUndo() {
        val state = people()
        val subject = SplitSubject.Named(ada)
        val split = requireNotNull(reviewPeopleCluster(state, PeopleReviewAction.AcceptSplit(subject,
            SplitCommit.approval(state.clusters, state.sourceGeneration, subject,
                listOf((1..4).map(::faceId), listOf(faceId(5))).mapIndexed { i, faces ->
                    SplitAcceptanceGroup("group-$i", faces, faces.take(2)) }, emptyList(), true))))
            .copy(undoHistory = emptyList())
        val group = PersonPageTarget.Unnamed(requireNotNull(split.clusters.clusterOf(faceId(5))))
        val facts = requireNotNull(personPageFacts(split, group))
        val add = mergeAction(group, ada)!!
        val line = personPageFeedback(accepted(), personPageChange(facts, add, "Ada")) as PersonPageFeedback.Done
        assertEquals("Added to Ada", line.text)
        val (after, undone) = commitThenUndo(split, add)
        assertEquals(5, personPageFacts(after, PersonPageTarget.Named(ada))!!.faces.size)
        assertEquals(facts, personPageFacts(undone, group))
        assertEquals("No longer added to Ada",
            (personUndoFeedback(accepted(null), line.undo!!) as PersonPageFeedback.Done).text)
        assertEquals("No longer merged into Ada", PersonPageChange.Merged("Ada", group = false).undone)
    }

    @Test fun refusalSaysWhyKeepsTheRawReasonAndOffersNoUndo() {
        val error = IllegalStateException("synthetic disk full")
        val line = personPageFeedback(PeopleReviewOutcome.Refused("COMMIT_EXCEPTION",
            error.toString(), error), PersonPageChange.Hidden("Ada")) as PersonPageFeedback.Refused
        assertEquals("Couldn't save this change. Nothing was changed.", line.text)
        assertEquals("COMMIT_EXCEPTION", line.code)
        assertEquals(error.toString(), line.detail)
        assertSame("the original throwable reaches the log", error, line.error)
        for (code in listOf("NOT_LOADED", "NO_ACTION", "STALE_SNAPSHOT", "COMMIT_STALE",
                "SCOPE_REPLACED", "INVALID_ACTION", "REDUCER_EXCEPTION")) {
            val text = personRefusalText(code)
            assertTrue("$code: $text", text.endsWith("Nothing was changed.") ||
                text.endsWith("Try again.") || text.endsWith("Try again in a moment."))
            assertFalse("$code reads as a reason, not a code", text.contains(code))
        }
        assertEquals("an unknown code is named, never a bare error",
            "Couldn't save this change (NEW_CODE). Nothing was changed.", personRefusalText("NEW_CODE"))
        // Undo refusals.
        val plan = PersonPageUndoPlan(token, PersonPageChange.Hidden("Ada"), null)
        val stale = personUndoFeedback(PeopleReviewOutcome.Refused("UNDO_REPLACED", "newer write"), plan)
            as PersonPageFeedback.Refused
        assertEquals("Can't undo: People changed since. Nothing was changed.", stale.text)
        assertEquals("newer write", stale.detail)
        assertEquals("Couldn't undo (X). Nothing was changed.", personUndoRefusalText("X"))
    }

    @Test fun acceptedWithoutADescribedChangeShowsNothing() {
        assertNull(personPageFeedback(accepted(), null))
    }
}
