package nl.atlas.gallery.featurepeople.splitcommit

import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.MixedGroup
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceGroup
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptancePlanner
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceSnapshot
import nl.atlas.gallery.featurepeople.splitplan.SplitFactCounts
import nl.atlas.gallery.featurepeople.splitplan.SplitPlanResult
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.applyCurrentPeopleReviewCommand
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/** Only synthetic observation IDs and embeddings. */
class SplitCommitTest {
    private fun id(n: Int) = NativeFaceObservationId(n.toString(16).padStart(32, '0'))
    private val person = PersonKey("synthetic-person")
    private fun source(): PeopleClusterReviewState {
        val empty = FaceClusterState.empty("synthetic-v1", 2, ClusterPolicy.SFACE_CONSERVATIVE)
        val faces = (1..6).map { FaceEmbedding(id(it), "synthetic-v1", floatArrayOf(1f, 0f)) }
        val state = FaceClusterer.update(empty, add = faces)
        val named = reviewPeopleCluster(PeopleClusterReviewState(
            "synthetic-grant", "synthetic-revision", state),
            PeopleReviewAction.NameCluster(state.unknownClusters.single().id, person, "Synthetic"))!!
        return named.copy(undoHistory = emptyList())
    }

    private fun approved(state: PeopleClusterReviewState): SplitPlanResult {
        val all = state.clusters.reviews
        return SplitAcceptancePlanner.plan(SplitAcceptanceSnapshot(
            state.sourceGeneration,
            person,
            listOf(
                SplitAcceptanceGroup("first", (1..4).map(::id), listOf(id(1))),
                SplitAcceptanceGroup("second", listOf(id(5), id(6)), listOf(id(5)))
            ),
            emptyList(),
            all.confirmed,
            all.cannotLink,
            all.sameUnknown,
            all.rejectedPeople,
            SplitFactCounts(all.confirmed.size.toLong(), all.cannotLink.size.toLong(),
                all.rejectedPeople.size.toLong(), all.sameUnknown.size.toLong(),
                all.mixedGroups.size.toLong()),
            explicitlyApproved = true,
            existingMixedGroups = all.mixedGroups
        ))
    }

    @Test fun approvedUnnamedPartitionPreservesNonExemplarMembers() {
        val empty = FaceClusterState.empty("synthetic-v1", 2, ClusterPolicy.SFACE_CONSERVATIVE)
        val faces = (1..6).map { FaceEmbedding(id(it), "synthetic-v1", floatArrayOf(1f, 0f)) }
        val state = FaceClusterer.update(empty, add = faces)
        val before = PeopleClusterReviewState("synthetic-grant", "synthetic-revision", state)
        val facts = state.reviews
        val plan = SplitAcceptancePlanner.plan(SplitAcceptanceSnapshot(
            before.sourceGeneration, null,
            listOf(SplitAcceptanceGroup("odd", listOf(id(1), id(3), id(5)), listOf(id(1))),
                SplitAcceptanceGroup("even", listOf(id(2), id(4), id(6)), listOf(id(2)))),
            emptyList(), facts.confirmed, facts.cannotLink, facts.sameUnknown, facts.rejectedPeople,
            SplitFactCounts(0, 0, 0, 0), explicitlyApproved = true
        )) as SplitPlanResult.Ready
        val after = reviewPeopleCluster(before, PeopleReviewAction.AcceptSplit(
            plan.plan, (1..6).map(::id).toSet()))!!
        assertEquals(setOf(setOf(id(1), id(3), id(5)), setOf(id(2), id(4), id(6))),
            after.clusters.unknownClusters.map { it.members.toSet() }.toSet())
        assertEquals(before.clusters.unknownClusters.map { it.members.toSet() }.toSet(),
            reviewPeopleCluster(after, PeopleReviewAction.Undo)!!.clusters.unknownClusters
                .map { it.members.toSet() }.toSet())
    }

    @Test fun releasedAutoMatchesStayUnknownAfterAcceptedSplit() {
        val original = source()
        val extra = (7..10).map { FaceEmbedding(id(it), "synthetic-v1", floatArrayOf(1f, 0f)) }
        val before = original.copy(clusters = FaceClusterer.update(original.clusters, add = extra))
        assertEquals(4, before.clusters.matched.size)
        val facts = before.clusters.reviews
        val plan = SplitAcceptancePlanner.plan(SplitAcceptanceSnapshot(
            before.sourceGeneration, person,
            listOf(SplitAcceptanceGroup("kept", (1..6).map(::id), listOf(id(1))),
                SplitAcceptanceGroup("released", (7..10).map(::id), listOf(id(7)))),
            emptyList(), facts.confirmed, facts.cannotLink, facts.sameUnknown, facts.rejectedPeople,
            SplitFactCounts(6, 0, 0, 0), explicitlyApproved = true
        )) as SplitPlanResult.Ready
        val after = reviewPeopleCluster(before, PeopleReviewAction.AcceptSplit(
            plan.plan, (1..10).map(::id).toSet()))!!
        for (n in 7..10) {
            assertFalse(id(n) in after.clusters.matched)
            assertTrue(after.clusters.reviews.rejectedPeople.contains(
                nl.atlas.gallery.featurepeople.cluster.RejectedPerson(id(n), person)))
        }
        assertEquals(setOf((7..10).map(::id).toSet()),
            after.clusters.unknownClusters.map { it.members.toSet() }.toSet())
    }

    @Test fun acceptedSplitRetiresItsMixedSourceAndUndoRestoresIt() {
        val state = source()
        val sourceFaces = (1..6).map(::id)
        val mixed = MixedGroup.of(sourceFaces)
        val marked = state.copy(clusters = FaceClusterer.update(state.clusters,
            reviews = state.clusters.reviews.copy(mixedGroups = setOf(mixed))))
        val ready = approved(marked) as SplitPlanResult.Ready
        val result = reviewPeopleCluster(marked, PeopleReviewAction.AcceptSplit(
            ready.plan, sourceFaces.toSet()))!!
        assertTrue(result.clusters.reviews.mixedGroups.isEmpty())
        assertEquals(setOf(mixed), reviewPeopleCluster(result,
            PeopleReviewAction.Undo)!!.clusters.reviews.mixedGroups)
    }

    @Test fun approvedNamedSplitIsOneCheckpointAndUndoRestoresEveryFact() {
        val state = source()
        val ready = approved(state) as SplitPlanResult.Ready
        val action = PeopleReviewAction.AcceptSplit(ready.plan, (1..6).map(::id).toSet())
        val result = applyCurrentPeopleReviewCommand(state,
            PeopleClusterReviewCommand(state, action))!!
        assertEquals(1, result.undoHistory.size)
        assertEquals(setOf(id(5), id(6)),
            ready.plan.releaseConfirmations.map { it.observation }.toSet())
        assertEquals(4, result.clusters.reviews.confirmed.size)
        assertTrue(result.clusters.reviews.cannotLink.isNotEmpty())
        assertEquals(state.clusters.reviews,
            reviewPeopleCluster(result, PeopleReviewAction.Undo)!!.clusters.reviews)
        assertEquals(state.names,
            reviewPeopleCluster(result, PeopleReviewAction.Undo)!!.names)
    }

    @Test fun staleSourceOrReusedCommandCannotChangeReview() {
        val state = source()
        val plan = (approved(state) as SplitPlanResult.Ready).plan
        val command = PeopleClusterReviewCommand(state,
            PeopleReviewAction.AcceptSplit(plan, (1..6).map(::id).toSet()))
        assertNull(applyCurrentPeopleReviewCommand(state.copy(), command))
        assertNull(reviewPeopleCluster(state.copy(sourceGeneration = "new-source"),
            command.action))
        val committed = applyCurrentPeopleReviewCommand(state, command)!!
        assertNull(applyCurrentPeopleReviewCommand(committed, command))
    }

    @Test fun incompleteOrTamperedSourceRefusesWithoutPartialChanges() {
        val state = source()
        val plan = (approved(state) as SplitPlanResult.Ready).plan
        assertNull(reviewPeopleCluster(state, PeopleReviewAction.AcceptSplit(
            plan, (1..5).map(::id).toSet())))
        assertNull(reviewPeopleCluster(state, PeopleReviewAction.AcceptSplit(
            plan.copy(newCannotLinks = emptyList()), (1..6).map(::id).toSet())))
        assertEquals(6, state.clusters.reviews.confirmed.size)
        assertTrue(state.undoHistory.isEmpty())
    }
}
