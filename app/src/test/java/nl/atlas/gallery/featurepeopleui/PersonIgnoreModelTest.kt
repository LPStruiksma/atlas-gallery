package nl.atlas.gallery.featurepeopleui

import java.time.LocalDate
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.peopleWithPresentFaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * YEARS-1 (#586): Ignore is a state of its own beside Hide. Synthetic vectors and invented
 * names only.
 */
class PersonIgnoreModelTest {
    private fun id(n: Int) = NativeFaceObservationId(n.toString(16).padStart(32, '0'))
    private fun face(n: Int, x: Float, y: Float) =
        FaceEmbedding(id(n), "synthetic-v1", floatArrayOf(x, y))
    private val ada = PersonKey("synthetic-ada")
    private val bo = PersonKey("synthetic-bo")

    private fun people(): PeopleClusterReviewState {
        var s = PeopleClusterReviewState("grant-1", "rev-1", FaceClusterer.update(
            FaceClusterState.empty("synthetic-v1", 2, ClusterPolicy.SFACE_CONSERVATIVE),
            add = listOf(face(1, 1f, 0f), face(2, 1f, 0f), face(3, 1f, 0f),
                face(4, 0f, 1f), face(5, 0f, 1f), face(6, -1f, 0f))))
        for ((n, key, name) in listOf(Triple(1, ada, "Ada"), Triple(4, bo, "Bo"))) {
            val group = s.clusters.unknownClusters.single { id(n) in it.members }
            s = reviewPeopleCluster(s, PeopleReviewAction.NameCluster(group.id, key, name))!!
        }
        return s.copy(undoHistory = emptyList())
    }

    private fun names(s: PeopleClusterReviewState, includeHidden: Boolean = false,
                      hiddenOnly: Boolean = false, ignoredOnly: Boolean = false) =
        peopleAlbumsForGrant(s, s.permissionEpoch, s.sourceGeneration,
            includeHidden = includeHidden, hiddenOnly = hiddenOnly, ignoredOnly = ignoredOnly)
            .map { it.name }

    @Test fun ignoredPersonLeavesPeopleAndIsListedOnlyInIgnoredPeople() {
        val s = people().copy(ignored = setOf(ada))
        assertEquals(listOf("Bo"), names(s))
        assertEquals(listOf("Bo"), names(s, includeHidden = true))
        assertEquals(emptyList<String>(), names(s, hiddenOnly = true))
        assertEquals(listOf("Ada"), names(s, includeHidden = true, ignoredOnly = true))
    }

    @Test fun ignoredPersonIsNotOfferedAsSearchMergeOrSuggestion() {
        val s = people().copy(ignored = setOf(ada))
        assertEquals(emptyList<String>(), peopleSearchForGrant(s, s.permissionEpoch,
            s.sourceGeneration, "ada").map { it.name })
        assertEquals(emptyList<String>(),
            mergeCandidates(s, PersonPageTarget.Named(bo)).map { it.name })
        assertEquals(emptyList<String>(),
            nameSuggestions(s, PersonPageTarget.Named(bo), "a").map { it.name })
    }

    @Test fun hideAndIgnoreAreIndependent() {
        val hiddenOnly = apply(people(), PeopleReviewAction.SetPersonHidden(ada, true))
        assertEquals(listOf("Ada"), names(hiddenOnly, hiddenOnly = true))
        assertEquals(listOf("Ada", "Bo"), names(hiddenOnly, includeHidden = true))

        val both = hiddenOnly.copy(ignored = setOf(ada))
        assertEquals(emptyList<String>(), names(both, hiddenOnly = true))
        assertEquals(listOf("Ada"), names(both, includeHidden = true, ignoredOnly = true))

        // Stop ignoring clears only the ignore flag: Hide still applies.
        val restored = both.copy(ignored = emptySet())
        assertEquals(listOf("Bo"), names(restored))
        assertEquals(listOf("Ada"), names(restored, hiddenOnly = true))
        assertTrue(ada in restored.hidden)
    }

    @Test fun ignoredFlagSurvivesEveryReviewAction() {
        var s = people().copy(ignored = setOf(ada))
        s = apply(s, PeopleReviewAction.RenamePerson(bo, "Bo Two"))
        assertEquals(setOf(ada), s.ignored)
        s = apply(s, PeopleReviewAction.Undo)
        assertEquals(setOf(ada), s.ignored)
    }

    @Test fun ignoredPersonAsksNoSamePersonQuestion() {
        val s = people().copy(ignored = setOf(ada))
        assertNull(samePersonQuestion(s, PersonPageTarget.Named(ada)))
    }

    @Test fun queueAnswerIsRefusedOnceTheSubjectIsIgnored() {
        val s = people()
        val group = s.clusters.unknownClusters.single()
        val item = SamePersonQueueItem(PersonPageTarget.Named(ada), "Ada", 3, listOf(id(1)),
            group.id, group.members.size, listOf(id(6)))
        assertTrue(samePersonQueueStillAsks(s, item))
        assertFalse(samePersonQueueStillAsks(s.copy(ignored = setOf(ada)), item))
    }

    @Test fun pageFactsCarryIgnoreAndBirthDate() {
        val born = LocalDate.of(2010, 8, 20)
        val s = people().copy(ignored = setOf(ada), birthDates = mapOf(ada to born))
        val facts = personPageFacts(s, PersonPageTarget.Named(ada))!!
        assertTrue(facts.ignored)
        assertEquals(born, facts.birthDate)
        val other = personPageFacts(s, PersonPageTarget.Named(bo))!!
        assertFalse(other.ignored)
        assertNull(other.birthDate)
    }

    @Test fun typingTheWholeNameOfAnIgnoredPersonOffersThemInsteadOfASecondPersonOfThatName() {
        val s = people().copy(ignored = setOf(ada))
        val group = PersonPageTarget.Unnamed(s.clusters.unknownClusters.single().id)
        val offered = personNaming(s, group, "ada")
        assertEquals(ada, (offered as PersonNaming.OfferMerge).into.person)
        // Renaming the ignored person itself is not a clash with its own name.
        assertFalse(personNaming(s, PersonPageTarget.Named(ada), "ADA") is PersonNaming.OfferMerge)
    }

    @Test fun theQueueNeitherSuggestsNorRevealsAnIgnoredPerson() {
        val s = people()
        val group = s.clusters.unknownClusters.single()
        val item = SamePersonQueueItem(PersonPageTarget.Named(bo), "Bo", 2, listOf(id(4)),
            group.id, group.members.size, listOf(id(6)))
        val asked = captureQueueName(s, item, false, "scope")!!
        assertTrue(asked.naming(s, "scope", "Ada") is PersonNaming.OfferMerge)
        val ignoring = s.copy(ignored = setOf(ada))
        val again = captureQueueName(ignoring, item, false, "scope")!!
        assertEquals(emptyList<String>(), again.suggestions(ignoring, "scope", "A").map { it.name })
        assertEquals(PersonNaming.Invalid, again.naming(ignoring, "scope", "Ada"))
    }

    @Test fun aGroupThatNeedsSplittingLeavesBothListsWhenItsPersonIsIgnored() {
        val s = apply(people(), PeopleReviewAction.MarkMixedSides(setOf(PersonPageTarget.Named(ada))))
        assertEquals(listOf("Ada"), needsSplittingLists(s).visible.map { it.name })
        val ignoring = needsSplittingLists(s.copy(ignored = setOf(ada)))
        assertEquals(emptyList<String>(), (ignoring.visible + ignoring.hidden).map { it.name })
    }

    @Test fun aNameWhosePhotosAreGoneDoesNotMakeTheOthersForgetTheirIgnoreOrBirthDate() {
        val born = LocalDate.of(2010, 8, 20)
        val gone = PersonKey("synthetic-gone")
        val s = people().let { it.copy(names = it.names + (gone to "Cas"), ignored = setOf(ada),
            birthDates = mapOf(bo to born)) }
        val shown = peopleWithPresentFaces(s)
        assertEquals(setOf(ada, bo), shown.names.keys)
        assertEquals(setOf(ada), shown.ignored)
        assertEquals(mapOf(bo to born), shown.birthDates)
    }

    /** #2343: faces 1 to 3 and 4 to 5 look alike, 6 is somebody else; nobody has a name. */
    private fun strangers() = PeopleClusterReviewState("grant-1", "rev-1", FaceClusterer.update(
        FaceClusterState.empty("synthetic-v1", 2, ClusterPolicy.SFACE_CONSERVATIVE),
        add = listOf(face(1, 1f, 0f), face(2, 1f, 0f), face(3, 1f, 0f),
            face(4, 0f, 1f), face(5, 0f, 1f), face(6, -1f, 0f))))

    private fun groupOf(s: PeopleClusterReviewState, n: Int) =
        s.clusters.unknownClusters.single { id(n) in it.members }

    @Test fun anIgnoredGroupWithoutANameIsOnNoListAndAskedAboutByNone() {
        val open = strangers()
        val s = open.copy(ignoredFaces = setOf(id(1), id(2), id(3)))
        assertEquals(setOf(groupOf(s, 1).id), s.ignoredGroups)
        assertEquals(listOf(groupOf(s, 4), groupOf(s, 6)), s.shownGroups)
        assertEquals(open.clusters.unknownClusters, open.shownGroups)
        assertTrue(personPageFacts(s, PersonPageTarget.Unnamed(groupOf(s, 1).id))!!.ignored)
        assertFalse(personPageFacts(s, PersonPageTarget.Unnamed(groupOf(s, 4).id))!!.ignored)

        val marked = apply(s, PeopleReviewAction.MarkMixedSides(setOf(
            PersonPageTarget.Unnamed(groupOf(s, 1).id), PersonPageTarget.Unnamed(groupOf(s, 4).id))))
        assertEquals(listOf(groupOf(s, 4).id), needsSplitting(marked).map { it.cluster })
        val item = SamePersonQueueItem(PersonPageTarget.Unnamed(groupOf(s, 4).id), null, 2, listOf(id(4)),
            groupOf(s, 1).id, 3, listOf(id(1)))
        assertTrue(samePersonQueueStillAsks(open, item))
        assertFalse(samePersonQueueStillAsks(s, item))
    }

    @Test fun aNameEndsTheIgnoringOfAGroupAndUndoBringsItBack() {
        val s = strangers().copy(ignoredFaces = setOf(id(1), id(2), id(3), id(6)))
        val named = apply(s, PeopleReviewAction.NameCluster(groupOf(s, 1).id, ada, "Ada"))
        assertEquals(setOf(id(6)), named.ignoredFaces)
        assertEquals(s.ignoredFaces, apply(named, PeopleReviewAction.Undo).ignoredFaces)
        // Undo of an answer about others brings back nothing that was no longer ignored by then.
        val other = apply(s, PeopleReviewAction.NameCluster(groupOf(s, 4).id, bo, "Bo")).copy(ignoredFaces = emptySet())
        assertEquals(emptySet<NativeFaceObservationId>(), apply(other, PeopleReviewAction.Undo).ignoredFaces)
    }

    @Test fun aNameWhosePhotosAreGoneDoesNotMakeTheGroupsForgetTheirIgnore() {
        val s = strangers().copy(ignoredFaces = setOf(id(6)))
        assertEquals(s.ignoredFaces, peopleWithPresentFaces(s.copy(names = mapOf(ada to "Cas"))).ignoredFaces)
    }

    private fun apply(s: PeopleClusterReviewState, a: PeopleReviewAction) =
        reviewPeopleCluster(s, a)!!
}
