package nl.atlas.gallery.featurepeople.splitcommit

import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.FacePair
import nl.atlas.gallery.featurepeople.cluster.MixedGroup
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.RejectedPerson
import nl.atlas.gallery.featurepeople.identity.ReviewTally
import nl.atlas.gallery.featurepeople.identity.ReviewTap
import nl.atlas.gallery.featurepeople.splitinput.SplitSubject
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceGroup
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceSnapshot
import nl.atlas.gallery.featurepeople.splitplan.SplitFactCounts
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.prepareSplit
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.featurepeopleui.reviewTally
import nl.atlas.gallery.featurepersistence.ClusterPublication
import nl.atlas.gallery.featurepersistence.PeopleReviewRecords
import nl.atlas.gallery.featurepersistence.PeopleUndoJournal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SPLIT-2A (#233): what accepting a split changes. Synthetic ids and directions only. */
class SplitCommitTest {
    private val ada = PersonKey("synthetic-ada")
    private val bo = PersonKey("synthetic-bo")
    private val eva = PersonKey("synthetic-eva")
    // The measured rules People runs on, on directions that need no metric.
    private val policy = ClusterPolicy.SFACE_MEASURED.copy(metric = null)

    private fun id(n: Int) = NativeFaceObservationId(n.toString(16).padStart(32, '0'))
    private fun ids(faces: Iterable<Int>) = faces.map(::id).toSet()
    /** A face looking [degrees] away from face 0 of the plane. */
    private fun face(n: Int, degrees: Double, frame: Long = 0L) = FaceEmbedding(id(n), "synthetic-v1",
        floatArrayOf(Math.cos(Math.toRadians(degrees)).toFloat(),
            Math.sin(Math.toRadians(degrees)).toFloat()), frame = frame)

    private fun state(faces: List<FaceEmbedding>) = PeopleClusterReviewState("grant-1", "grant-1|people-review:4",
        FaceClusterer.update(FaceClusterState.empty("synthetic-v1", 2, policy), add = faces))

    private fun PeopleClusterReviewState.did(action: PeopleReviewAction) =
        requireNotNull(reviewPeopleCluster(this, action)) { "refused $action" }.copy(undoHistory = emptyList())

    private fun PeopleClusterReviewState.name(member: Int, person: PersonKey, name: String) =
        did(PeopleReviewAction.NameCluster(requireNotNull(clusters.clusterOf(id(member))), person, name))

    private fun group(key: String, faces: Collection<Int>) =
        SplitAcceptanceGroup(key, faces.map(::id), faces.sorted().take(2).map(::id))

    private fun PeopleClusterReviewState.accept(
        subject: SplitSubject, groups: List<Collection<Int>>, unsure: Collection<Int> = emptyList()
    ) = PeopleReviewAction.AcceptSplit(subject, SplitCommit.approval(clusters, sourceGeneration, subject,
        groups.mapIndexed { i, faces -> group("group-$i", faces) }, unsure.map(::id), true))

    /** The same approval, with [faces] as the examples of the group that holds them. */
    private fun PeopleReviewAction.AcceptSplit.shownBy(vararg faces: Int) = copy(approval = approval.copy(
        groups = approval.groups.map { g ->
            if (g.members.containsAll(ids(faces.asIterable()))) g.copy(exemplars = faces.map(::id)) else g }))

    private fun PeopleClusterReviewState.unnamed(member: Int) =
        SplitSubject.Unnamed(requireNotNull(clusters.clusterOf(id(member))))

    private fun FaceClusterState.groups() = unknownClusters.map { it.members.toSet() }.toSet()
    private fun FaceClusterState.shownWith(person: PersonKey) =
        SplitCommit.sourceFaces(this, SplitSubject.Named(person))

    /** The next publication: read back from the stored rows, then add newly scanned faces. */
    private fun publish(state: FaceClusterState, added: List<FaceEmbedding> = emptyList()): FaceClusterState {
        val stored = FaceClusterer.restore(state.modelVersion, policy, state.faces.values,
            ClusterPublication.membership(state).entries.groupBy({ it.value },
                { NativeFaceObservationId(it.key) }).values,
            PeopleReviewRecords.facts(PeopleReviewRecords.rows(state.reviews)))
        assertEquals("a reload changes nothing", state.groups(), stored.groups())
        assertEquals("a reload changes nothing", state.matched.keys, stored.matched.keys)
        return ClusterPublication.publish(stored, added)
    }

    /** Undo as the host does it: from the stored bytes, on a state without history. */
    private fun assertUndoRestores(before: PeopleClusterReviewState, action: PeopleReviewAction) {
        val after = before.did(action)
        val delta = requireNotNull(PeopleUndoJournal.capture(before, after, action))
        val stored = PeopleUndoJournal.decode(PeopleUndoJournal.encode(delta))
        assertEquals(delta, stored)
        val restored = requireNotNull(PeopleUndoJournal.restore(after, stored))
        assertEquals(before.names, restored.names)
        assertEquals(before.hidden, restored.hidden)
        assertEquals(before.clusters.reviews, restored.clusters.reviews)
        assertEquals("the exact earlier groups", ClusterPublication.membership(before.clusters),
            ClusterPublication.membership(restored.clusters))
        assertEquals(before.clusters.unknownClusters, restored.clusters.unknownClusters)
        assertEquals(before.clusters.matched, restored.clusters.matched)
        assertNull("the same Undo cannot be applied twice", PeopleUndoJournal.restore(restored, stored))
    }

    /** Ada: 1..6 confirmed and 7..9 added by the app, all alike. */
    private fun namedSource(): PeopleClusterReviewState {
        val named = state((1..6).map { face(it, 0.0) }).name(1, ada, "Ada")
        val state = named.copy(clusters = FaceClusterer.update(named.clusters,
            add = listOf(face(7, 0.0), face(8, 0.0), face(9, 0.0, frame = 9L))))
        assertEquals(ids(7..9), state.clusters.matched.keys)
        return state
    }

    private fun assertApart(facts: ClusterReviewFacts, vararg groups: Collection<Int>) {
        for (a in groups.indices) for (b in a + 1 until groups.size) assertTrue("no fact between $a and $b",
            facts.cannotLink.any { it.first in ids(groups[a]) && it.second in ids(groups[b]) ||
                it.first in ids(groups[b]) && it.second in ids(groups[a]) })
    }

    @Test fun aNamedPersonSplitsInTwoAndTheMajorityKeepsTheName() {
        val before = namedSource()
        val action = before.accept(SplitSubject.Named(ada), listOf(listOf(5, 6, 9), listOf(1, 2, 3, 4, 7, 8)))
        val after = before.did(action)
        assertEquals(mapOf(ada to "Ada"), after.names)
        assertEquals("nothing is confirmed without asking", ids(1..4), after.clusters.reviews.confirmed.keys)
        assertEquals(ids(listOf(1, 2, 3, 4, 7, 8)), after.clusters.shownWith(ada))
        assertEquals(setOf(ids(listOf(5, 6, 9))), after.clusters.groups())
        // Also face 9, which nobody had confirmed: the owner took it out too.
        assertEquals(ids(listOf(5, 6, 9)).map { RejectedPerson(it, ada) }.toSet(),
            after.clusters.reviews.rejectedPeople)
        assertApart(after.clusters.reviews, listOf(1, 2, 3, 4, 7, 8), listOf(5, 6, 9))
        PeopleReviewRecords.requireConsistent(after.clusters, after.names)
        assertUndoRestores(before, action)
    }

    @Test fun aNamedPersonSplitsInThree() {
        val before = namedSource()
        val action = before.accept(SplitSubject.Named(ada),
            listOf(listOf(1, 2, 3, 4, 7), listOf(5, 8), listOf(6, 9)))
        val after = before.did(action)
        assertEquals(mapOf(ada to "Ada"), after.names)
        assertEquals(ids(listOf(1, 2, 3, 4, 7)), after.clusters.shownWith(ada))
        assertEquals(setOf(ids(listOf(5, 8)), ids(listOf(6, 9))), after.clusters.groups())
        assertApart(after.clusters.reviews, listOf(1, 2, 3, 4, 7), listOf(5, 8), listOf(6, 9))
        assertUndoRestores(before, action)
    }

    @Test fun anUnnamedGroupSplitsInTwoOrThreeWithExactlyTheApprovedFaces() {
        // All faces are the same direction: only the approval tells them apart.
        val before = state((1..9).map { face(it, 0.0) })
        for (groups in listOf(listOf(listOf(1, 3, 5, 7, 9), listOf(2, 4, 6, 8)),
            listOf(listOf(1, 4, 7), listOf(2, 5, 8), listOf(3, 6, 9)))) {
            val action = before.accept(before.unnamed(1), groups)
            val after = before.did(action)
            assertEquals(groups.map { ids(it) }.toSet(), after.clusters.groups())
            assertTrue(after.names.isEmpty())
            assertTrue(after.clusters.reviews.confirmed.isEmpty())
            assertTrue("nobody was named, so nobody is rejected",
                after.clusters.reviews.rejectedPeople.isEmpty())
            assertApart(after.clusters.reviews, *groups.toTypedArray())
            assertUndoRestores(before, action)
        }
    }

    @Test fun withoutAClearMajorityTheNameMovesNowhere() {
        val before = namedSource()
        val even = before.accept(SplitSubject.Named(ada), listOf(listOf(1, 2, 3, 7, 8, 9), listOf(4, 5, 6)))
        assertNull(reviewPeopleCluster(before, even))
        assertEquals("SPLIT_UNSAFE_NAME_RETENTION", refusal(before, even).code)
        // Two of three confirmed faces is enough, however many added faces the other side has.
        val three = state((1..3).map { face(it, 0.0) }).name(1, ada, "Ada")
        val grown = three.copy(clusters = FaceClusterer.update(three.clusters,
            add = (4..9).map { face(it, 0.0) }))
        val after = grown.did(grown.accept(SplitSubject.Named(ada),
            listOf(listOf(3, 4, 5, 6, 7, 8, 9), listOf(1, 2))))
        assertEquals(ids(1..2), after.clusters.shownWith(ada))
    }

    @Test fun unsureFacesOfANamedPersonStayAlsoWhenTheExamplesThatFoundThemLeave() {
        // Face 10 looks like 8 and 9 (60 degrees) and hardly like 1..7 (0 degrees).
        val named = state((1..7).map { face(it, 0.0) } + (8..9).map { face(it, 60.0) }).name(1, ada, "Ada")
        assertEquals(ids(1..9), named.clusters.reviews.confirmed.keys)
        val before = named.copy(clusters = FaceClusterer.update(named.clusters,
            add = listOf(face(10, 64.0), face(11, 0.0))))
        assertEquals(ids(10..11), before.clusters.matched.keys)
        val action = before.accept(SplitSubject.Named(ada),
            listOf(listOf(1, 2, 3, 4, 5, 6, 11), listOf(8, 9)), listOf(7, 10))
        val after = before.did(action)
        val hers = listOf(1, 2, 3, 4, 5, 6, 7, 10, 11)
        assertEquals(ids(hers), after.clusters.shownWith(ada))
        assertEquals("an Unsure face is not confirmed", ids(1..7), after.clusters.reviews.confirmed.keys)
        assertEquals("and still there after new photos", ids(hers + 20),
            publish(after.clusters, listOf(face(20, 0.0))).shownWith(ada))
        val without = FaceClusterer.update(after.clusters,
            reviews = after.clusters.reviews.copy(placed = emptyMap()))
        assertFalse("by likeness alone 10 would leave", id(10) in without.matched)
        assertUndoRestores(before, action)
    }

    @Test fun unsureFacesOfAnUnnamedGroupStayBehindAsWhatIsLeftOfIt() {
        val before = state((1..8).map { face(it, 0.0) })
        val action = before.accept(before.unnamed(1), listOf(listOf(1, 2, 3), listOf(4, 5, 6)), listOf(7, 8))
        val after = before.did(action)
        assertEquals(setOf(ids(1..3), ids(4..6), ids(7..8)), after.clusters.groups())
        assertEquals(ids(7..8), after.clusters.reviews.unsure)
        assertUndoRestores(before, action)
    }

    /** 1..3 and 4..6 are two people, 7 and 8 are Unsure; all eight look the same. */
    private fun unsureSplit(): PeopleClusterReviewState {
        val before = state((1..8).map { face(it, 0.0) })
        return before.did(before.accept(before.unnamed(1), listOf(listOf(1, 2, 3), listOf(4, 5, 6)), listOf(7, 8)))
    }

    @Test fun namingAGroupDoesNotNameTheUnsureFaces() {
        val split = unsureSplit()
        val naming = PeopleReviewAction.NameCluster(split.clusters.clusterOf(id(1))!!, eva, "Eva")
        val after = split.did(naming)
        assertEquals("only the group that was named", ids(1..3), after.clusters.shownWith(eva))
        assertEquals(setOf(ids(4..6), ids(7..8)), after.clusters.groups())
        val later = publish(after.clusters, listOf(face(20, 0.0)))
        assertEquals("a new photo may be Eva, an Unsure one is not", ids(1..3) + id(20), later.shownWith(eva))
        assertTrue(ids(7..8) in later.groups())
        assertUndoRestores(split, naming)
    }

    @Test fun aNewLookAlikePhotoDoesNotPutTheUnsureFacesInAGroup() {
        // The new photo looks like everyone, or fits the Unsure faces best.
        for (degrees in listOf(0.0, 12.0)) {
            val before = state((1..6).map { face(it, 0.0) } + (7..8).map { face(it, 12.0) })
            val split = before.did(before.accept(before.unnamed(1),
                listOf(listOf(1, 2, 3), listOf(4, 5, 6)), listOf(7, 8)))
            var clusters = split.clusters
            for (round in 1..3) clusters = publish(clusters, listOf(face(20 + round, degrees)))
            val unsure = requireNotNull(clusters.clusterOf(id(7)))
            assertEquals(unsure, clusters.clusterOf(id(8)))
            assertTrue("$degrees: an Unsure face joined a group: ${clusters.groups()}",
                (1..6).none { clusters.clusterOf(id(it)) == unsure })
            val named = split.copy(clusters = clusters).name(1, eva, "Eva")
            assertTrue("$degrees: and was named with it",
                ids(7..8).none { it in named.clusters.shownWith(eva) })
        }
    }

    @Test fun groupingEverythingAgainKeepsTheUnsureFacesOutOfTheGroups() {
        val split = unsureSplit().clusters
        // What a new grouping rule does: the groups are dropped and every face is placed again.
        val again = FaceClusterer.restore(split.modelVersion, policy, split.faces.values, emptyList(),
            PeopleReviewRecords.facts(PeopleReviewRecords.rows(split.reviews)))
        assertTrue("${again.groups()}", ids(7..8) in again.groups())
        val without = FaceClusterer.restore(split.modelVersion, policy, split.faces.values, emptyList(),
            split.reviews.copy(unsure = emptySet()))
        assertFalse("likeness alone would put them in a group", ids(7..8) in without.groups())
    }

    @Test fun aHumanAnswerEndsUnsure() {
        val split = unsureSplit()
        fun cluster(n: Int) = split.clusters.clusterOf(id(n))!!
        // "Same person?" yes: one group from now on, also after new photos.
        val joined = split.did(PeopleReviewAction.JoinUnknownClusters(cluster(1), cluster(7)))
        assertTrue(joined.clusters.reviews.unsure.isEmpty())
        val later = publish(joined.clusters, listOf(face(20, 0.0)))
        val group = later.unknownClusters.single { id(1) in it.members }.members
        assertTrue("$group", group.containsAll(ids(listOf(1, 2, 3, 7, 8))) && group.none { it in ids(4..6) })
        assertEquals(ids(listOf(1, 2, 3, 7, 8)), joined.name(1, eva, "Eva").clusters.shownWith(eva))
        // "Same person?" no says nothing about the other group.
        assertEquals(ids(7..8), split.did(PeopleReviewAction.SeparateUnknownClusters(cluster(1), cluster(7)))
            .clusters.reviews.unsure)
        // A name, given to them or shared with a group.
        assertTrue(split.name(7, bo, "Bo").clusters.reviews.unsure.isEmpty())
        val evas = split.name(1, eva, "Eva")
        val assigned = evas.did(PeopleReviewAction.AssignCluster(evas.clusters.clusterOf(id(7))!!, eva))
        assertEquals(ids(listOf(1, 2, 3, 7, 8)), assigned.clusters.shownWith(eva))
        assertTrue(assigned.clusters.reviews.unsure.isEmpty())
        // Sorting them into groups of their own.
        val again = split.accept(split.unnamed(7), listOf(listOf(7), listOf(8)))
        assertTrue(split.did(again).clusters.reviews.unsure.isEmpty())
        assertUndoRestores(split, again)
    }

    @Test fun joiningAnotherGroupKeepsUnsureAboutTheSplit() {
        val before = state((1..8).map { face(it, 0.0) } + (11..12).map { face(it, 180.0) })
        val split = before.did(before.accept(before.unnamed(1), listOf(listOf(1, 2, 3), listOf(4, 5, 6)), listOf(7, 8)))
        val joined = split.did(PeopleReviewAction.JoinUnknownClusters(
            split.clusters.clusterOf(id(7))!!, split.clusters.clusterOf(id(11))!!))
        assertEquals("nobody said whether they are one of the two", ids(7..8), joined.clusters.reviews.unsure)
        assertTrue(ids(listOf(7, 8, 11, 12)) in publish(joined.clusters).groups())
    }

    @Test fun theGroupsDoNotMergeAgainNowOrAfterNewPhotos() {
        val before = state((1..11).map { face(it, 0.0) })
        val groups = listOf(listOf(1, 4, 7), listOf(2, 5, 8), listOf(3, 6, 9))
        val unsure = listOf(10, 11)
        var clusters = before.did(before.accept(before.unnamed(1), groups, unsure)).clusters
        for (round in 1..3) {
            // New photos of someone who looks like all three.
            clusters = publish(clusters, (0..3).map { face(20 * round + it, 1.0 * it) })
            val held = (groups + listOf(unsure)).map { faces -> faces.map { clusters.clusterOf(id(it)) }.toSet() }
            assertTrue("round $round: a group fell apart: $held", held.all { it.size == 1 && null !in it })
            assertEquals("round $round: groups merged again", 4, held.flatten().toSet().size)
        }
    }

    /** Ada keeps 1..4 and 6 (confirmed) and 7 and 8 (added by the app); 5 (confirmed) and 9 (added) leave. */
    private fun partOfAdaLeaves(vararg shownBy: Int): PeopleClusterReviewState {
        val before = namedSource()
        return before.did(before.accept(SplitSubject.Named(ada),
            listOf(listOf(1, 2, 3, 4, 6, 7, 8), listOf(5, 9))).shownBy(*shownBy))
    }

    /** All of Ada's faces are hers again, for good, and nothing of the split is in the way later. */
    private fun assertAdaIsWhole(after: PeopleClusterReviewState) {
        val facts = after.clusters.reviews
        assertEquals(ids(1..9), after.clusters.shownWith(ada))
        assertEquals("a kept face is still not confirmed", ids(listOf(1, 2, 3, 4, 5, 6, 9)), facts.confirmed.keys)
        assertTrue("${facts.cannotLink}", facts.cannotLink.isEmpty() && facts.splitApart.isEmpty())
        assertTrue("${facts.rejectedPeople}", facts.rejectedPeople.none { it.person == ada })
        assertEquals("also after new photos", ids(1..9) + id(30),
            publish(after.clusters, listOf(face(30, 0.0))).shownWith(ada))
        val again = after.accept(SplitSubject.Named(ada), listOf(listOf(1, 2, 3, 4, 5, 6, 7), listOf(8, 9)))
        assertEquals("Ada can be split again", ids(1..7), after.did(again).clusters.shownWith(ada))
    }

    @Test fun aGroupThatIsThatPersonAfterAllGoesBackWhole() {
        // The split's examples of Ada: faces the app added, or confirmed ones.
        for (examples in listOf(intArrayOf(7, 8), intArrayOf(1, 2), intArrayOf(1, 7))) {
            val split = partOfAdaLeaves(*examples)
            assertEquals(ids(listOf(1, 2, 3, 4, 6, 7, 8)), split.clusters.shownWith(ada))
            assertEquals(4, split.clusters.reviews.splitApart.size)
            val group = split.clusters.clusterOf(id(5))!!

            val add = PeopleReviewAction.AssignCluster(group, ada)
            assertAdaIsWhole(split.did(add))
            assertUndoRestores(split, add)

            val named = split.did(PeopleReviewAction.NameCluster(group, eva, "Eva"))
                .did(PeopleReviewAction.SetPersonHidden(eva, true))
            val merge = PeopleReviewAction.MergePeople(eva, ada)
            assertAdaIsWhole(named.did(merge))
            assertUndoRestores(named, merge)

            val first = PeopleReviewAction.ReassignFace(id(5), ada)
            val one = split.did(first)
            assertEquals("the other face stays out", ids(1..8), one.clusters.shownWith(ada))
            assertEquals(setOf(ids(listOf(9))), one.clusters.groups())
            assertUndoRestores(split, first)
            val second = PeopleReviewAction.ReassignFace(id(9), ada)
            assertAdaIsWhole(one.did(second))
            assertUndoRestores(one, second)
        }
    }

    @Test fun mergingAdaIntoTheNamedGroupKeepsTheFacesTheSplitLeftWithHer() {
        val split = partOfAdaLeaves(7, 8).name(5, eva, "Eva")
        val merge = PeopleReviewAction.MergePeople(ada, eva)
        val after = split.did(merge)
        assertEquals(ids(1..9), after.clusters.shownWith(eva))
        assertEquals(mapOf(id(7) to eva, id(8) to eva), after.clusters.reviews.placed)
        assertEquals(ids(1..9), publish(after.clusters).shownWith(eva))
        assertUndoRestores(split, merge)
    }

    @Test fun addingOneGroupBackKeepsTheOtherOneApart() {
        val before = namedSource()
        val split = before.did(before.accept(SplitSubject.Named(ada),
            listOf(listOf(1, 2, 3, 4, 7), listOf(5, 8), listOf(6, 9))))
        val add = PeopleReviewAction.AssignCluster(split.clusters.clusterOf(id(5))!!, ada)
        val after = split.did(add)
        assertEquals(ids(listOf(1, 2, 3, 4, 5, 7, 8)), after.clusters.shownWith(ada))
        assertApart(after.clusters.reviews, listOf(1, 2, 3, 4, 7), listOf(6, 9))
        assertApart(after.clusters.reviews, listOf(5, 8), listOf(6, 9))
        assertEquals(ids(listOf(6, 9)), after.clusters.reviews.rejectedPeople.map { it.observation }.toSet())
        assertUndoRestores(split, add)
        assertEquals("then the last one", ids(1..9), after.did(PeopleReviewAction.AssignCluster(
            after.clusters.clusterOf(id(6))!!, ada)).clusters.shownWith(ada))
    }

    @Test fun anotherNotTheSamePersonAnswerIsNotTakenBack() {
        // Before the split the owner said that 9 is not the same person as a face that stays.
        fun answered(kept: Int): PeopleClusterReviewState {
            val base = namedSource()
            val clusters = FaceClusterer.update(base.clusters, reviews = base.clusters.reviews.copy(
                cannotLink = setOf(FacePair.of(id(kept), id(9)))))
            return base.copy(clusters = clusters)
        }
        for ((kept, examples) in listOf(7 to intArrayOf(7, 8), 8 to intArrayOf(1, 2))) {
            val before = answered(kept)
            val split = before.did(before.accept(SplitSubject.Named(ada),
                listOf(listOf(1, 2, 3, 4, 6, 7, 8), listOf(5, 9))).shownBy(*examples))
            assertFalse(FacePair.of(id(kept), id(9)) in split.clusters.reviews.splitApart)
            val group = split.clusters.clusterOf(id(9))!!
            // Accepting it would quietly take [kept] from Ada.
            assertNull(reviewPeopleCluster(split, PeopleReviewAction.AssignCluster(group, ada)))
            assertNull(reviewPeopleCluster(split, PeopleReviewAction.ReassignFace(id(9), ada)))
            assertNull(reviewPeopleCluster(split.name(9, eva, "Eva"), PeopleReviewAction.MergePeople(eva, ada)))
            assertEquals("5 is free to go back", ids(1..8),
                split.did(PeopleReviewAction.ReassignFace(id(5), ada)).clusters.shownWith(ada))
        }
        // Taking faces out of a person without a split is such an answer too.
        val out = namedSource().did(PeopleReviewAction.SplitPerson(ada, setOf(id(5))))
        assertNull(reviewPeopleCluster(out, PeopleReviewAction.ReassignFace(id(5), ada)))
    }

    @Test fun addingAGroupBackToAnUnnamedSourceWorksOnceOneSideHasAName() {
        val split = unsureSplit().name(1, eva, "Eva")
        val add = PeopleReviewAction.AssignCluster(split.clusters.clusterOf(id(4))!!, eva)
        val after = split.did(add)
        assertEquals(ids(1..6), after.clusters.shownWith(eva))
        assertEquals("nobody said a word about these", setOf(ids(7..8)), after.clusters.groups())
        assertTrue(after.clusters.reviews.cannotLink.isEmpty())
        assertUndoRestores(split, add)
    }

    @Test fun aSplitNamedPersonDoesNotTakeItsFacesBack() {
        val before = namedSource()
        val after = before.did(before.accept(SplitSubject.Named(ada),
            listOf(listOf(1, 2, 3, 4, 7), listOf(5, 6, 8, 9))))
        val later = publish(publish(after.clusters, (20..24).map { face(it, 0.0) }), listOf(face(30, 0.0)))
        assertEquals("the new photos are still Ada's", ids(listOf(1, 2, 3, 4, 7, 20, 21, 22, 23, 24, 30)),
            later.shownWith(ada))
        assertEquals(setOf(ids(listOf(5, 6, 8, 9))), later.groups())
    }

    @Test fun namingOneGroupPullsNoFaceFromTheOther() {
        // Ada at 0 degrees; the two others look like each other, at 66.
        val named = state((1..6).map { face(it, 0.0) } + face(7, 66.0)).name(1, ada, "Ada")
        val before = named.copy(clusters = FaceClusterer.update(named.clusters,
            add = (8..12).map { face(it, 66.0) }))
        assertEquals(ids(8..12), before.clusters.matched.keys)
        val split = before.did(before.accept(SplitSubject.Named(ada),
            listOf((1..6).toList(), (7..9).toList(), (10..12).toList())))
        val naming = PeopleReviewAction.NameCluster(split.clusters.clusterOf(id(7))!!, eva, "Eva")
        val after = publish(split.did(naming).clusters, listOf(face(40, 180.0)))
        assertEquals(ids(7..9), after.shownWith(eva))
        assertTrue(ids(10..12) in after.groups())
        // Facts between groups name two faces a side: 12 is held by the split itself.
        val without = FaceClusterer.update(after, reviews = after.reviews.copy(placed = emptyMap()))
        assertEquals(eva, without.matched[id(12)]?.person)
        assertUndoRestores(split, naming)
    }

    @Test fun anotherNamedPersonDoesNotTakeAGroupApart() {
        // Bo looks like the second group; Ada's own faces sit in between.
        val both = state((1..4).map { face(it, 0.0) } + (5..6).map { face(it, 66.0) } +
            (11..13).map { face(it, 150.0) }).name(1, ada, "Ada").name(11, bo, "Bo")
        val before = both.copy(clusters = FaceClusterer.update(both.clusters, add = listOf(face(7, 67.0))))
        val split = before.did(before.accept(SplitSubject.Named(ada), listOf(listOf(1, 2, 3, 4), listOf(5, 6, 7))))
        // Bo gets more examples that look like the group.
        val grown = split.copy(clusters = FaceClusterer.update(split.clusters,
            add = (14..19).map { face(it, 100.0) }))
        assertEquals("they are Bo by the measured rule", ids(11..19), grown.clusters.shownWith(bo))
        val confirmed = grown.clusters.reviews.confirmed + ids(14..19).associateWith { bo }
        val later = publish(FaceClusterer.update(grown.clusters,
            reviews = grown.clusters.reviews.copy(confirmed = confirmed)))
        val without = FaceClusterer.update(later, reviews = later.reviews.copy(placed = emptyMap()))
        assertTrue("the same faces would go to Bo without the owner's split",
            ids(5..7).any { without.matched[it]?.person == bo })
        assertEquals(ids(11..19), later.shownWith(bo))
        assertTrue(ids(5..7).all { it !in later.matched })
        assertEquals(1, ids(5..7).map { later.clusterOf(it) }.toSet().size)
    }

    @Test fun aLaterAnswerEndsWhatTheSplitLeft() {
        val base = namedSource()
        val withBo = base.copy(clusters = FaceClusterer.update(base.clusters,
            add = (11..13).map { face(it, 180.0) })).name(11, bo, "Bo")
        val split = withBo.did(withBo.accept(SplitSubject.Named(ada),
            listOf(listOf(1, 2, 3, 4, 7, 8), listOf(5, 6, 9))))
        assertEquals(mapOf(id(5) to null, id(6) to null, id(9) to null, id(7) to ada, id(8) to ada),
            split.clusters.reviews.placed)
        val out = PeopleReviewAction.UnassignFace(id(7))
        assertEquals(setOf(id(5), id(6), id(9), id(8)), split.did(out).clusters.reviews.placed.keys)
        assertFalse(id(7) in split.did(out).clusters.matched)
        assertUndoRestores(split, out)
        val merged = split.did(PeopleReviewAction.MergePeople(ada, bo))
        assertEquals(bo, merged.clusters.reviews.placed[id(8)])
        assertEquals(bo, merged.clusters.matched[id(8)]?.person)
        val added = split.did(PeopleReviewAction.AssignCluster(split.clusters.clusterOf(id(5))!!, bo))
        assertEquals(ids(7..8), added.clusters.reviews.placed.keys)
        assertEquals(ids(listOf(5, 6, 9, 11, 12, 13)), added.clusters.shownWith(bo))
    }

    @Test fun aSplitGroupCanBeSplitAgain() {
        val before = state((1..9).map { face(it, 0.0) })
        val once = before.did(before.accept(before.unnamed(1), listOf((1..5).toList(), (6..9).toList())))
        val again = once.accept(once.unnamed(6), listOf(listOf(6, 8), listOf(7, 9)))
        assertEquals(setOf(ids(1..5), ids(listOf(6, 8)), ids(listOf(7, 9))), once.did(again).clusters.groups())
        assertUndoRestores(once, again)
    }

    @Test fun theNotOnePersonMarkOfTheSourceIsAnsweredAndUndoBringsItBack() {
        val unnamed = state((1..6).map { face(it, 0.0) } + (11..13).map { face(it, 180.0) })
        val marked = unnamed.did(PeopleReviewAction.MarkMixedGroups(
            setOf(unnamed.clusters.clusterOf(id(1))!!, unnamed.clusters.clusterOf(id(11))!!)))
        val other = MixedGroup.of(ids(11..13))
        assertEquals(setOf(MixedGroup.of(ids(1..6)), other), marked.clusters.reviews.mixedGroups)
        val action = marked.accept(marked.unnamed(1), listOf(listOf(1, 2, 3), listOf(4, 5, 6)))
        assertEquals("only the split group's mark goes", setOf(other),
            marked.did(action).clusters.reviews.mixedGroups)
        assertUndoRestores(marked, action)

        // A mark on a named person is about the confirmed faces, not the added ones.
        val named = namedSource().did(PeopleReviewAction.MarkMixedSides(setOf(PersonPageTarget.Named(ada))))
        assertEquals(setOf(MixedGroup.of(ids(1..6))), named.clusters.reviews.mixedGroups)
        val split = named.accept(SplitSubject.Named(ada), listOf(listOf(1, 2, 3, 4), listOf(5, 6, 7, 8, 9)))
        assertTrue(named.did(split).clusters.reviews.mixedGroups.isEmpty())
        assertUndoRestores(named, split)
    }

    @Test fun anOlderSamePersonAnswerDoesNotPullAnUnsureFaceIntoAGroup() {
        val apart = state(listOf(face(1, 0.0), face(2, 0.0), face(3, 0.0), face(4, 0.0), face(5, 180.0)))
        val joined = apart.did(PeopleReviewAction.JoinUnknownClusters(
            apart.clusters.clusterOf(id(1))!!, apart.clusters.clusterOf(id(5))!!))
        assertEquals(setOf(FacePair.of(id(1), id(5))), joined.clusters.reviews.sameUnknown)
        val action = joined.accept(joined.unnamed(1), listOf(listOf(1, 2), listOf(3, 4)), listOf(5))
        val after = joined.did(action)
        assertTrue(after.clusters.reviews.sameUnknown.isEmpty())
        assertEquals(setOf(ids(1..2), ids(3..4), ids(5..5)), publish(after.clusters).groups())
        assertUndoRestores(joined, action)
        // Straight between two groups the two answers contradict each other: the planner says so.
        val against = joined.accept(joined.unnamed(1), listOf(listOf(1, 2, 3, 4), listOf(5)))
        assertEquals("SPLIT_CONTRADICTORY_REVIEW_FACTS", refusal(joined, against).code)
    }

    @Test fun aHiddenPersonStaysHidden() {
        val before = namedSource().did(PeopleReviewAction.SetPersonHidden(ada, true))
        val action = before.accept(SplitSubject.Named(ada), listOf(listOf(1, 2, 3, 4, 7, 8, 9), listOf(5, 6)))
        assertEquals(setOf(ada), before.did(action).hidden)
        assertUndoRestores(before, action)
    }

    private fun refusal(state: PeopleClusterReviewState, action: PeopleReviewAction.AcceptSplit) =
        prepareSplit(state, action) as SplitCommitResult.Refused

    @Test fun aStaleOrEditedApprovalIsRefusedWithItsOwnReason() {
        val before = namedSource()
        val good = before.accept(SplitSubject.Named(ada), listOf(listOf(1, 2, 3, 4, 7, 8), listOf(5, 6, 9)))
        assertNotNull(reviewPeopleCluster(before, good))
        fun edited(change: (SplitAcceptanceSnapshot) -> SplitAcceptanceSnapshot) =
            good.copy(approval = change(good.approval))
        fun groups(vararg groups: List<Int>, unsure: List<Int> = emptyList()) = edited { it.copy(
            groups = groups.mapIndexed { i, faces -> group("group-$i", faces) }, unsure = unsure.map(::id)) }
        val cases = listOf(
            "SPLIT_NOT_APPROVED" to edited { it.copy(explicitlyApproved = false) },
            "SPLIT_STALE_SOURCE" to edited { it.copy(sourceRevision = "grant-1|people-review:3") },
            "SPLIT_SOURCE_MISSING" to good.copy(subject = SplitSubject.Named(bo)),
            "SPLIT_SOURCE_MISSING" to good.copy(subject = SplitSubject.Unnamed(
                nl.atlas.gallery.featurepeople.cluster.FaceClusterId(id(5)))),
            "SPLIT_SOURCE_CHANGED" to groups(listOf(1, 2, 3, 4, 7), listOf(5, 6, 9)),
            "SPLIT_SOURCE_CHANGED" to groups(listOf(1, 2, 3, 4, 7, 8), listOf(5, 6, 9, 99)),
            "SPLIT_SOURCE_CHANGED" to edited { it.copy(sourcePerson = bo) },
            "SPLIT_FACTS_CHANGED" to edited { it.copy(confirmed = it.confirmed - id(5)) },
            "SPLIT_FACTS_CHANGED" to edited { it.copy(confirmed = it.confirmed + (id(9) to ada)) },
            "SPLIT_FACTS_CHANGED" to edited { it.copy(
                existingCannotLink = setOf(FacePair.of(id(1), id(5)))) },
            "SPLIT_FACTS_CHANGED" to edited { it.copy(factCounts = SplitFactCounts(0, 0, 0, 0)) },
            "SPLIT_FACTS_CHANGED" to edited { it.copy(existingMixedGroups = setOf(MixedGroup.of(ids(1..6)))) },
            "SPLIT_DUPLICATE_FACE" to groups(listOf(1, 2, 3, 4, 7, 8), listOf(5, 6, 9, 8)),
            "SPLIT_DUPLICATE_FACE" to groups(listOf(1, 2, 3, 4, 7, 8), listOf(5, 6, 9), unsure = listOf(9)),
            "SPLIT_NO_CLEAR_SPLIT" to groups((1..9).toList()),
            "SPLIT_INVALID_EXEMPLARS" to edited { a -> a.copy(groups = a.groups.map {
                it.copy(exemplars = listOf(id(1))) }) })
        for ((code, action) in cases) {
            val refused = refusal(before, action)
            assertEquals(code, refused.code)
            assertTrue("$code says nothing", refused.detail.length > 20)
            assertFalse("a name is not a diagnostic", "Ada" in refused.detail)
            assertNull("$code still changed something", reviewPeopleCluster(before, action))
        }
        // The same tap after the source itself changed.
        val changed = before.did(PeopleReviewAction.UnassignFace(id(6)))
        assertEquals("SPLIT_SOURCE_CHANGED", refusal(changed, good).code)
        assertTrue(refusal(changed, good).detail.contains("1 approved faces are not in the source"))
    }

    @Test fun aSplitCountsTheFacesThatLeft() {
        val before = namedSource()
        assertEquals(ReviewTally(ReviewTap.TAKEN_OUT, 3), reviewTally(before,
            before.accept(SplitSubject.Named(ada), listOf(listOf(5, 6, 9), listOf(1, 2, 3, 4, 7, 8)))))
        assertEquals("only faces the app had added: the automatic adding was wrong",
            ReviewTally(ReviewTap.AUTO_TAKEN_OUT, 3), reviewTally(before,
                before.accept(SplitSubject.Named(ada), listOf((1..6).toList(), listOf(7, 8, 9)))))
        val unnamed = state((1..5).map { face(it, 0.0) })
        assertEquals(ReviewTally(ReviewTap.TAKEN_OUT, 2), reviewTally(unnamed,
            unnamed.accept(unnamed.unnamed(1), listOf(listOf(1, 2), listOf(3, 4, 5)))))
    }

    @Test fun addingFacesOneByOneMatchesTheSamePeopleAsFromNothing() {
        val before = namedSource()
        var clusters = before.did(before.accept(SplitSubject.Named(ada),
            listOf(listOf(1, 2, 3, 4, 7), listOf(5, 6)), listOf(8, 9))).clusters
        // 50 shares a picture with 51: one picture holds one Ada.
        for (added in listOf(face(50, 5.0, frame = 7L), face(51, 1.0, frame = 7L), face(52, 90.0), face(53, 0.0),
            // 9 is Unsure and stays Ada's, so this face in its picture is someone else.
            face(54, 0.0, frame = 9L))) {
            clusters = FaceClusterer.update(clusters, add = listOf(added))
            assertEquals(FaceClusterer.personMatches(clusters, policy.personMatchFloor), clusters.matched)
        }
        assertEquals(ids(listOf(1, 2, 3, 4, 7, 8, 9, 51, 53)), clusters.shownWith(ada))
    }

    @Test fun anApprovedGroupThatBreaksAFactIsAnErrorNotAGroup() {
        val before = state((1..4).map { face(it, 0.0) })
        for (groups in listOf(listOf(ids(1..2).toList(), ids(2..3).toList()), listOf(emptyList()),
            listOf(listOf(id(1), id(99))))) {
            val error = runCatching { FaceClusterer.update(before.clusters, approvedUnknownGroups = groups) }
                .exceptionOrNull()
            assertTrue("$groups: $error", error is IllegalArgumentException)
        }
        val split = before.clusters.reviews.copy(cannotLink = setOf(FacePair.of(id(1), id(2))))
        assertTrue(runCatching { FaceClusterer.update(before.clusters, reviews = split,
            approvedUnknownGroups = listOf(listOf(id(1), id(2)))) }.exceptionOrNull() is IllegalArgumentException)
    }
}
