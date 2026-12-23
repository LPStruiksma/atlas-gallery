package nl.atlas.gallery.featurepeople.splitcommit

import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FacePair
import nl.atlas.gallery.featurepeople.cluster.MixedGroup
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.RejectedPerson
import nl.atlas.gallery.featurepeople.splitinput.SplitSubject
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceGroup
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptancePlan
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptancePlanner
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceSnapshot
import nl.atlas.gallery.featurepeople.splitplan.SplitFactCounts
import nl.atlas.gallery.featurepeople.splitplan.SplitPlanRejection
import nl.atlas.gallery.featurepeople.splitplan.SplitPlanResult

/** What accepting a split changes, or the exact reason it changes nothing. */
sealed interface SplitCommitResult {
    data class Ready(
        val plan: SplitAcceptancePlan,
        /** "Not this person" for every face that leaves a named source. */
        val rejections: Set<RejectedPerson>,
        /** [ClusterReviewFacts.placed] for the source's unconfirmed faces. */
        val placed: Map<NativeFaceObservationId, PersonKey?>,
        /** [ClusterReviewFacts.unsure]: the Unsure faces of an unnamed source. */
        val unsure: Set<NativeFaceObservationId>,
        /** Older "same person" answers that would pull an Unsure face into a group. */
        val droppedSameUnknown: Set<FacePair>,
        /** "Not one person" marks this split answers. */
        val retiredMixedGroups: Set<MixedGroup>
    ) : SplitCommitResult

    /** [code] is stable and starts with `SPLIT_`; [detail] holds counts and field names only. */
    data class Refused(val code: String, val detail: String) : SplitCommitResult
}

/**
 * SPLIT-2A (#233): turns an approved split into review facts, against the
 * review state it is applied to. Pure; the People review transaction writes
 * the result and its Undo in one go, like every other review action.
 *
 * The approval holds what the owner saw. Nothing in it is trusted: the source,
 * its facts and their counts are read again from the live state, and the
 * plan is made here by [SplitAcceptancePlanner], so a changed or edited
 * approval is refused instead of written.
 *
 * - The group the planner lets keep the name stays with that person. Its
 *   unconfirmed faces stay shown there without being confirmed.
 * - Every other group becomes an unnamed group of its approved faces, and stays
 *   unnamed until a human names it. An older "same person" answer about a
 *   group outside the source can take effect in the same change, when the face
 *   that stood against it went to another group; the Undo takes that back too.
 * - Unsure faces stay with the source: with the named person, or as what is
 *   left of the unnamed group. There they are nobody's until a human says so:
 *   neither naming a group nor a new look-alike photo gives them to one.
 *
 * Saying later that a group is that person after all takes back the split's own
 * "not the same person" facts between those faces ([ClusterReviewFacts.splitApart]).
 *
 * Known limits:
 * - Two groups are kept apart by facts between at most
 *   [SplitAcceptancePlanner.MAX_EXEMPLARS_PER_SIDE] faces of each. Once all of
 *   those on one side are deleted or given to someone else, two groups that are
 *   still unnamed can merge again on likeness.
 * - Regrouping everything (a new grouping rule) keeps those facts and where
 *   faces were left, but may move the other faces between unnamed groups.
 * - The People names backup does not hold where a split left faces; see
 *   `FaceIndexStore.exportNativeNamesSnapshot`.
 */
object SplitCommit {

    /** The faces People shows for [subject] now; empty when it no longer exists. */
    fun sourceFaces(clusters: FaceClusterState, subject: SplitSubject): Set<NativeFaceObservationId> =
        when (subject) {
            is SplitSubject.Named -> HashSet<NativeFaceObservationId>().also { out ->
                for ((face, person) in clusters.reviews.confirmed)
                    if (person == subject.person && face in clusters) out += face
                for ((face, match) in clusters.matched) if (match.person == subject.person) out += face
            }
            is SplitSubject.Unnamed -> clusters.unknownClusters
                .firstOrNull { it.id == subject.cluster }?.members?.toHashSet() ?: emptySet()
        }

    /**
     * The approval of [groups] and [unsure] as shown on [clusters] at review
     * [generation]. [explicitlyApproved] only for the owner's Accept tap.
     */
    fun approval(
        clusters: FaceClusterState, generation: String, subject: SplitSubject,
        groups: List<SplitAcceptanceGroup>, unsure: List<NativeFaceObservationId>,
        explicitlyApproved: Boolean
    ): SplitAcceptanceSnapshot {
        val faces = groups.flatMapTo(HashSet()) { it.members }.apply { addAll(unsure) }
        val person = (subject as? SplitSubject.Named)?.person
        val facts = factsAbout(clusters.reviews, faces, person)
        return SplitAcceptanceSnapshot(
            sourceRevision = generation, sourcePerson = person, groups = groups, unsure = unsure,
            confirmed = facts.confirmed, existingCannotLink = facts.cannotLink,
            existingSameUnknown = facts.sameUnknown, existingRejectedPeople = facts.rejectedPeople,
            factCounts = counts(clusters.reviews), explicitlyApproved = explicitlyApproved,
            existingMixedGroups = facts.mixedGroups)
    }

    /** [people] are the named people of the state that [clusters] and [generation] belong to. */
    fun prepare(
        clusters: FaceClusterState, people: Set<PersonKey>, generation: String,
        subject: SplitSubject, approval: SplitAcceptanceSnapshot
    ): SplitCommitResult {
        if (!approval.explicitlyApproved) return refused(SplitPlanRejection.NOT_APPROVED, approval)
        if (approval.sourceRevision != generation) return SplitCommitResult.Refused(
            "SPLIT_STALE_SOURCE",
            "Approved at review ${approval.sourceRevision}, People is now at $generation")
        val person = (subject as? SplitSubject.Named)?.person
        val source = sourceFaces(clusters, subject)
        if (source.isEmpty() || person != null && person !in people) return SplitCommitResult.Refused(
            "SPLIT_SOURCE_MISSING", if (person != null) "The named person no longer holds any face"
                else "The unnamed group no longer exists with this anchor")
        val approved = approval.groups.flatMapTo(HashSet()) { it.members }.apply { addAll(approval.unsure) }
        val left = source.count { it !in approved }
        val foreign = approved.count { it !in source }
        if (left > 0 || foreign > 0 || approval.sourcePerson != person) return SplitCommitResult.Refused(
            "SPLIT_SOURCE_CHANGED", "Of ${source.size} faces in the source, $left are not in the " +
                "approval; $foreign approved faces are not in the source; approved for this source: " +
                (approval.sourcePerson == person))
        val live = factsAbout(clusters.reviews, source, person)
        val liveCounts = counts(clusters.reviews)
        val changed = listOfNotNull(
            "confirmed".takeIf { approval.confirmed != live.confirmed },
            "cannotLink".takeIf { approval.existingCannotLink != live.cannotLink },
            "sameUnknown".takeIf { approval.existingSameUnknown != live.sameUnknown },
            "rejectedPeople".takeIf { approval.existingRejectedPeople != live.rejectedPeople },
            "mixedGroups".takeIf { approval.existingMixedGroups != live.mixedGroups },
            "factCounts (approved ${approval.factCounts}, now $liveCounts)"
                .takeIf { approval.factCounts != liveCounts })
        if (changed.isNotEmpty()) return SplitCommitResult.Refused("SPLIT_FACTS_CHANGED",
            "Review facts differ from the approval: " + changed.joinToString())

        val plan = when (val result = SplitAcceptancePlanner.plan(approval)) {
            is SplitPlanResult.Rejected -> return refused(result.reason, approval)
            is SplitPlanResult.Ready -> result.plan
        }
        val leaving = plan.unnamedGroups.flatMap { it.members }
        val staying = plan.keptNames.flatMap { it.members } + plan.unsureStayWithSource
        val placed = HashMap<NativeFaceObservationId, PersonKey?>()
        for (face in leaving) placed[face] = null
        for (face in staying) if (face !in live.confirmed) placed[face] = person
        // Also for faces nobody confirmed: the owner said they are not this person.
        val rejections = if (person == null) emptySet()
            else leaving.mapTo(HashSet()) { RejectedPerson(it, person) }
        val reviews = clusters.reviews
        val rejectedTotal = reviews.rejectedPeople.size + rejections.count { it !in reviews.rejectedPeople }
        val placedTotal = reviews.placed.size + placed.keys.count { it !in reviews.placed }
        if (maxOf(rejectedTotal, placedTotal) > ClusterReviewFacts.MAX_FACTS) return SplitCommitResult.Refused(
            code(SplitPlanRejection.FACT_LIMIT_EXCEEDED), "rejectedPeople would be $rejectedTotal and " +
                "placed $placedTotal, the limit is ${ClusterReviewFacts.MAX_FACTS}")
        val unsure = plan.unsureStayWithSource.toHashSet()
        val out = leaving.toHashSet()
        return SplitCommitResult.Ready(plan, rejections, placed,
            unsure = if (person == null) unsure else emptySet(),
            droppedSameUnknown = live.sameUnknown.filterTo(HashSet()) {
                it.first in unsure && it.second in out || it.first in out && it.second in unsure
            },
            retiredMixedGroups = live.mixedGroups)
    }

    private fun code(reason: SplitPlanRejection) = "SPLIT_" + reason.name

    private fun refused(reason: SplitPlanRejection, approval: SplitAcceptanceSnapshot) =
        SplitCommitResult.Refused(code(reason), "Split planner refused: ${reason.name}; group sizes " +
            "${approval.groups.map { it.members.size }}, unsure ${approval.unsure.size}, " +
            "confirmed ${approval.confirmed.size}, counts ${approval.factCounts}")

    private fun counts(all: ClusterReviewFacts) = SplitFactCounts(
        confirmed = all.confirmed.size.toLong(), cannotLink = all.cannotLink.size.toLong(),
        rejectedPeople = all.rejectedPeople.size.toLong(), sameUnknown = all.sameUnknown.size.toLong(),
        mixedGroups = all.mixedGroups.size.toLong())

    /** The facts of [all] that speak only about [faces], the source of a split. */
    private fun factsAbout(
        all: ClusterReviewFacts, faces: Set<NativeFaceObservationId>, person: PersonKey?
    ): ClusterReviewFacts {
        val confirmed = all.confirmed.filterKeys { it in faces }
        // A mark on a named person is about the confirmed faces (HUB-1C), one
        // on an unnamed group about all of it. Hash those once, not per mark.
        val marks = if (all.mixedGroups.isEmpty()) emptySet() else
            listOf(faces, confirmed.filterValues { it == person }.keys)
                .filter { it.size in MixedGroup.MIN_MEMBERS..MixedGroup.MAX_MEMBERS }
                .mapTo(HashSet()) { MixedGroup.of(it) }
                .filterTo(HashSet()) { it in all.mixedGroups }
        return ClusterReviewFacts(
            confirmed = confirmed,
            cannotLink = all.cannotLink.filterTo(HashSet()) { it.first in faces && it.second in faces },
            rejectedPeople = all.rejectedPeople.filterTo(HashSet()) { it.observation in faces },
            sameUnknown = all.sameUnknown.filterTo(HashSet()) { it.first in faces && it.second in faces },
            mixedGroups = marks)
    }
}
