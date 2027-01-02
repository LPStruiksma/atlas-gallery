package nl.atlas.gallery.featurepeopleui

import java.time.LocalDate
import java.util.Locale
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.identity.ReviewTally
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.ConfirmedFaces
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FacePair
import nl.atlas.gallery.featurepeople.cluster.IgnoredGroupMarks
import nl.atlas.gallery.featurepeople.cluster.MixedGroup
import nl.atlas.gallery.featurepeople.cluster.MixedGroupMarks
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.RejectedPerson
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster
import nl.atlas.gallery.featurepeople.cluster.withOnlyMixedGroupsChanged
import nl.atlas.gallery.featurepeople.splitcommit.SplitCommit
import nl.atlas.gallery.featurepeople.splitcommit.SplitCommitResult
import nl.atlas.gallery.featurepeople.splitinput.SplitSubject
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceSnapshot

/**
 * Human-authored identity decisions only. FaceClusterer supplies UNKNOWN groups
 * and optional suggestions; neither a suggestion nor a similarity score is an
 * identity assignment. This reducer does no I/O and never modifies image data.
 *
 * The caller persists the new review facts, names and undo journal atomically,
 * and supplies a fresh committed grant/source revision after a change. Until a
 * backend does that, the UI must remain read-only. A new scan or grant invalidates
 * the in-memory undo journal rather than replaying stale face identifiers.
 */
data class PeopleClusterReviewState(
    val permissionEpoch: String,
    val sourceGeneration: String,
    val clusters: FaceClusterState,
    val names: Map<PersonKey, String> = emptyMap(),
    val undoHistory: List<PeopleReviewCheckpoint> = emptyList(),
    /**
     * Named people the user hid from People (#551, Samsung "Hide this
     * person"). Their photos and facts are untouched; People ⋮ → Hidden
     * lists them and can show them again.
     */
    val hidden: Set<PersonKey> = emptySet(),
    /**
     * YEARS-1 (#586): people the owner ignores ("Ignore this person"). Stronger than [hidden],
     * who can still be found by name: an ignored person leaves People and its search, the names
     * and people offered while naming or merging, every "Same person?" question and Stories.
     * Their name, faces and photos stay, and People ⋮ → Ignored people brings them back.
     *
     * Stored beside the review, not in it: no review action and no Undo of one changes it, so
     * Hide and Ignore never undo each other.
     */
    val ignored: Set<PersonKey> = emptySet(),
    /** YEARS-1 (#586): the birth dates the owner typed. Never guessed, not from a face either. */
    val birthDates: Map<PersonKey, LocalDate> = emptyMap(),
    /**
     * #2343: the faces that were ignored with their group, which had no name. Beside the review as
     * [ignored] is, but for one thing: a face that goes to somebody with a name leaves it, and the
     * Undo of that answer brings it back. [ignoredGroups] are the groups that they make ignored ones.
     */
    val ignoredFaces: Set<NativeFaceObservationId> = emptySet()
) {
    init {
        require(permissionEpoch.isNotBlank() && sourceGeneration.isNotBlank())
        require(names.values.all(::validReviewedName))
        require(names.keys.containsAll(hidden)) { "A hidden person must be named" }
    }

    /** The "Same person?" list of this review. It took long to make, and goes when the review goes (#2349). */
    @Volatile internal var questions: SamePersonQueueCursor? = null

    /** The groups without a name that are ignored. Goes past every group, once. */
    val ignoredGroups: Set<FaceClusterId> by lazy { IgnoredGroupMarks.of(clusters.unknownClusters, ignoredFaces) }

    /** The groups without a name that People shows and asks about, in the order of [FaceClusterState.unknownClusters]. */
    val shownGroups: List<UnknownFaceCluster> by lazy {
        if (ignoredGroups.isEmpty()) clusters.unknownClusters
        else clusters.unknownClusters.filterNot { it.id in ignoredGroups }
    }

    /** Atlas asks questions about, and suggests, only named people who are not hidden or ignored. */
    fun asksAbout(person: PersonKey): Boolean =
        person in names && person !in hidden && person !in ignored
}

/**
 * Home's compact immutable read model. Unlike [PeopleClusterReviewState], this
 * contains no embedding vectors or unknown clusters. The store supplies only
 * names that own a processed, current-model face.
 */
data class PeopleHomeSummary(
    val permissionEpoch: String,
    val sourceGeneration: String,
    val people: Map<PersonKey, PeopleHomePerson>,
    /** #579: unnamed groups of 3+ faces, largest first. */
    val unnamed: List<PeopleHomeGroup> = emptyList()
) {
    init {
        require(permissionEpoch.isNotBlank() && sourceGeneration.isNotBlank())
    }
}

/** #579: an unnamed group on People; [anchorFaceUid] is opaque and also its cover. */
data class PeopleHomeGroup(val anchorFaceUid: String, val faceCount: Int)

data class PeopleHomePerson(
    val name: String,
    val faceCount: Int,
    /** Opaque observation identifier, not an image URI or file path. */
    val coverFaceUid: String,
    val mediaCount: Int = 0,
    val firstAppearanceMs: Long? = null,
    val mostRecentAppearanceMs: Long? = null,
    val photoCount: Int = mediaCount,
    val videoCount: Int = 0
) {
    init {
        require(mediaCount >= 0 && photoCount >= 0 && videoCount >= 0 &&
            photoCount.toLong() + videoCount.toLong() == mediaCount.toLong())
    }
}

/** Same visibility and sorting rules as [peopleAlbumsForGrant], without vectors. */
fun peopleHomeAlbumsForGrant(
    state: PeopleHomeSummary?,
    currentPermissionEpoch: String?,
    currentSourceGeneration: String?
): List<NativePersonSearchEntry> {
    if (state == null || state.permissionEpoch != currentPermissionEpoch ||
        state.sourceGeneration != currentSourceGeneration ||
        currentPermissionEpoch.isNullOrBlank() || currentSourceGeneration.isNullOrBlank()
    ) return emptyList()
    return state.people.map { (person, entry) ->
        NativePersonSearchEntry(person, entry.name, entry.faceCount)
    }.sortedWith(compareBy<NativePersonSearchEntry> { it.name.lowercase(Locale.ROOT) }
        .thenBy { it.person.value })
}

fun peopleHomeSearchForGrant(
    state: PeopleHomeSummary?,
    currentPermissionEpoch: String?,
    currentSourceGeneration: String?,
    query: String
): List<NativePersonSearchEntry> {
    val search = query.trim().lowercase(Locale.ROOT)
    if (search.length > 80 || search.any { Character.isISOControl(it) }) return emptyList()
    return peopleHomeAlbumsForGrant(state, currentPermissionEpoch, currentSourceGeneration)
        .asSequence().filter { search.isEmpty() || it.name.lowercase(Locale.ROOT).contains(search) }
        .take(40).toList()
}

/**
 * How many answers in a row Undo can take back. Each step keeps the whole library's groups as they were
 * (up to 11 MB at 338,000 faces), so without a limit a row of answers filled the memory (#2349).
 */
const val MAX_UNDO_STEPS = 5

/** Previous *complete* immutable cluster snapshot, not an inverse similarity guess. */
data class PeopleReviewCheckpoint(
    val clusters: FaceClusterState,
    val names: Map<PersonKey, String>,
    val hidden: Set<PersonKey> = emptySet(),
    /** #580: what the tap that left this checkpoint counted as, for Undo to take back. */
    val tally: ReviewTally? = null,
    /** #2343: the ignored faces that this answer gave to somebody with a name. */
    val ignoredFaces: Set<NativeFaceObservationId> = emptySet()
)

sealed interface PeopleReviewAction {
    /** Name an unknown group, creating a caller-chosen unique person key. */
    data class NameCluster(
        val cluster: FaceClusterId, val person: PersonKey, val name: String
    ) : PeopleReviewAction

    /** Explicitly attach one entire unknown group to an existing named person. */
    data class AssignCluster(
        val cluster: FaceClusterId, val person: PersonKey
    ) : PeopleReviewAction

    /** Merge two *confirmed* identities; source label disappears until Undo. */
    data class MergePeople(
        val source: PersonKey, val target: PersonKey
    ) : PeopleReviewAction

    /** Mark a proper subset of an unknown group as "not the same person". */
    data class SplitUnknownCluster(
        val cluster: FaceClusterId,
        val selected: Set<NativeFaceObservationId>
    ) : PeopleReviewAction

    /**
     * Remove faces from a named person: confirmed ones (at least one must
     * stay) and, #580, faces the engine added on its own.
     */
    data class SplitPerson(
        val person: PersonKey,
        val selected: Set<NativeFaceObservationId>
    ) : PeopleReviewAction

    /** Move one observation to a named person, never from similarity alone. */
    data class ReassignFace(
        val face: NativeFaceObservationId, val target: PersonKey
    ) : PeopleReviewAction

    /** Take one observation out of its person (confirmed or added by the engine), returning it to Unknown. */
    data class UnassignFace(val face: NativeFaceObservationId) : PeopleReviewAction

    /** An explicit "not this person" decision about a suggested identity. */
    data class RejectSuggestion(
        val cluster: FaceClusterId, val person: PersonKey
    ) : PeopleReviewAction

    /**
     * #580 "Same person?" answered yes for two unnamed groups: they become
     * one group and stay one, also after a regroup. Refused when a "not the
     * same person" fact stands between any two of their faces.
     */
    data class JoinUnknownClusters(
        val first: FaceClusterId, val second: FaceClusterId
    ) : PeopleReviewAction

    /** "Same person?" answered no: never grouped together, never asked again. */
    data class SeparateUnknownClusters(
        val first: FaceClusterId, val second: FaceClusterId
    ) : PeopleReviewAction

    /**
     * #580 "Same person?" on a named person's page answered no for an unnamed
     * group: none of its faces is offered for that person again.
     */
    data class SeparateClusterFromPerson(
        val cluster: FaceClusterId, val person: PersonKey
    ) : PeopleReviewAction

    /** Give a confirmed person another name (Samsung "Edit name"). */
    data class RenamePerson(val person: PersonKey, val name: String) : PeopleReviewAction

    /**
     * HUB-1B (#211) "Not one person": each of [groups] (one or both sides of
     * a Same person? question) is an unnamed group that mixes several
     * people. One review intent, one atomic commit. Nothing is joined, split
     * or rejected: the groups only stop being asked about in Same person?
     * and are listed by [needsSplitting] until their membership changes
     * substantially ([MixedGroupMarks]). Marking a marked group again changes
     * nothing. Refused for a group of one face, which cannot mix two people.
     */
    data class MarkMixedGroups(val groups: Set<FaceClusterId>) : PeopleReviewAction

    /**
     * HUB-1C: an atomic mixed mark for either or both visible sides of a question.
     * Unlike MarkMixedGroups, this also accepts a named confirmed person.
     */
    data class MarkMixedSides(val sides: Set<PersonPageTarget>) : PeopleReviewAction

    /**
     * SPLIT-2A (#233): the owner accepted a split of [subject] into two or more
     * people. [approval] is what they saw ([SplitCommit.approval]); it is
     * checked and planned again on the live state. One change, one Undo.
     */
    data class AcceptSplit(
        val subject: SplitSubject, val approval: SplitAcceptanceSnapshot
    ) : PeopleReviewAction

    /** Hide a named person from People, or show them again (#551). */
    data class SetPersonHidden(val person: PersonKey, val hidden: Boolean) : PeopleReviewAction

    data object Undo : PeopleReviewAction
}

private fun validReviewedName(value: String): Boolean {
    val cleaned = value.trim()
    return cleaned.isNotEmpty() && cleaned.length <= 80 &&
        cleaned == value && value.none { Character.isISOControl(it) }
}

/** No stale callback may use a different page object, grant, or source version. */
fun currentPeopleReviewActionOrNull(
    rendered: PeopleClusterReviewState?,
    action: PeopleReviewAction,
    currentPermissionEpoch: String?,
    currentSourceGeneration: String?,
    liveAtAction: PeopleClusterReviewState?
): PeopleReviewAction? =
    if (rendered != null && liveAtAction === rendered &&
        !currentPermissionEpoch.isNullOrBlank() &&
        !currentSourceGeneration.isNullOrBlank() &&
        rendered.permissionEpoch == currentPermissionEpoch &&
        rendered.sourceGeneration == currentSourceGeneration
    ) action else null

/**
 * #447: why a review tap was refused before anything was written. [reason] is the word in the
 * log line, [code] the host's own code for the same refusal, which words the message.
 */
enum class PeopleReviewRefusal(val reason: String, val code: String) {
    /** No snapshot to compare with: the page or the host is between two of them. */
    NO_LIVE("no-live", "STALE_SNAPSHOT"),
    EPOCH("epoch", "SCOPE_REPLACED"),
    GENERATION("generation", "STALE_SNAPSHOT"),
    /** Same grant and same generation, but another object. */
    STALE_SNAPSHOT("stale-snapshot", "STALE_SNAPSHOT")
}

/** The reason [currentPeopleReviewActionOrNull] refuses with the same arguments; null when it allows. */
fun peopleReviewRefusal(
    rendered: PeopleClusterReviewState?,
    currentPermissionEpoch: String?,
    currentSourceGeneration: String?,
    liveAtAction: PeopleClusterReviewState?
): PeopleReviewRefusal? = when {
    rendered == null || liveAtAction == null -> PeopleReviewRefusal.NO_LIVE
    currentPermissionEpoch.isNullOrBlank() || rendered.permissionEpoch != currentPermissionEpoch ||
        liveAtAction.permissionEpoch != rendered.permissionEpoch -> PeopleReviewRefusal.EPOCH
    currentSourceGeneration.isNullOrBlank() || rendered.sourceGeneration != currentSourceGeneration ||
        liveAtAction.sourceGeneration != rendered.sourceGeneration -> PeopleReviewRefusal.GENERATION
    liveAtAction !== rendered -> PeopleReviewRefusal.STALE_SNAPSHOT
    else -> null
}

/** #447: search a log for "ATLAS_REVIEW refused" when a People tap seems lost. No names, no IDs. */
fun reviewRefusedLine(action: String, reason: String, where: String): String =
    "ATLAS_REVIEW refused action=$action reason=$reason where=$where"

const val REVIEW_LOG_TAG = "ATLAS_REVIEW"

/**
 * Command envelope for a storage owner: source equality MUST be rechecked
 * when the transaction starts, not just when the Compose button was tapped.
 */
data class PeopleClusterReviewCommand(
    val expectedState: PeopleClusterReviewState,
    val action: PeopleReviewAction
)

fun applyCurrentPeopleReviewCommand(
    liveState: PeopleClusterReviewState?,
    command: PeopleClusterReviewCommand
): PeopleClusterReviewState? =
    if (liveState === command.expectedState) reviewPeopleCluster(liveState, command.action)
    else null

private fun PeopleClusterReviewState.unknown(id: FaceClusterId): UnknownFaceCluster? =
    clusters.unknownClusters.firstOrNull { it.id == id }

/** SPLIT-2A (#233): faces nobody confirmed that a split left with [person], and that are shown there. */
private fun FaceClusterState.leftWith(person: PersonKey): Set<NativeFaceObservationId> =
    if (reviews.placed.isEmpty()) emptySet() else reviews.placed.keys.filterTo(HashSet()) {
        reviews.placed[it] == person && matched[it]?.person == person
    }

private fun cannotJoin(
    combined: Set<NativeFaceObservationId>,
    facts: ClusterReviewFacts
): Boolean = facts.cannotLink.any { it.first in combined && it.second in combined }

/** What [action] would change in [state], or the exact reason it is refused (#233). */
fun prepareSplit(
    state: PeopleClusterReviewState, action: PeopleReviewAction.AcceptSplit
): SplitCommitResult = SplitCommit.prepare(state.clusters, state.names.keys,
    state.sourceGeneration, action.subject, action.approval)

/** #2736: what an answer left as it was is the same object after it, so Undo holds no copy of it. */
private fun <T> T.orAsIn(before: T): T = if (this == before) before else this

/** No partial write: invalid, ambiguous, stale or contradictory actions return null. */
fun reviewPeopleCluster(
    state: PeopleClusterReviewState,
    action: PeopleReviewAction
): PeopleClusterReviewState? {
    if (action == PeopleReviewAction.Undo) {
        val previous = state.undoHistory.lastOrNull() ?: return null
        return state.copy(clusters = previous.clusters, names = previous.names,
            hidden = previous.hidden, undoHistory = state.undoHistory.dropLast(1),
            ignoredFaces = state.ignoredFaces + previous.ignoredFaces)
    }

    val prior = state.clusters.reviews
    val confirmed = ConfirmedFaces.copyOf(prior.confirmed)
    val cannotLink = prior.cannotLink.toMutableSet()
    val rejected = prior.rejectedPeople.toMutableSet()
    val same = prior.sameUnknown.toMutableSet()
    val mixed = prior.mixedGroups.toMutableSet()
    val placed = prior.placed.toMutableMap()
    val unsure = prior.unsure.toMutableSet()
    val splitApart = prior.splitApart.toMutableSet()
    var approvedGroups = emptyList<List<NativeFaceObservationId>>()
    val names = state.names.toMutableMap()
    val hidden = state.hidden.toMutableSet()

    fun addBarriers(
        selected: Set<NativeFaceObservationId>,
        rest: Collection<NativeFaceObservationId>
    ): Boolean {
        // Bound a potentially quadratic user split before allocating the pairs.
        if (selected.size.toLong() * rest.size > ClusterReviewFacts.MAX_FACTS -
            cannotLink.size.toLong()) return false
        for (a in selected) for (b in rest) cannotLink.add(FacePair.of(a, b))
        return cannotLink.size <= ClusterReviewFacts.MAX_FACTS
    }

    /**
     * The owner says [moved] are [target]. False when a "not the same person"
     * answer stands between them and [target]'s faces.
     *
     * SPLIT-2A (#233): this answer is newer than a split that kept them apart,
     * so what the split itself wrote between exactly these faces goes. The
     * faces it left with [target] count as [target]'s, or they would quietly
     * leave that person. "Not [target]" ends for [moved], as the two facts
     * contradict each other.
     */
    fun joinPerson(moved: Set<NativeFaceObservationId>, target: PersonKey): Boolean {
        val theirs = confirmed.of(target) + state.clusters.leftWith(target)
        fun between(pair: FacePair) = pair.first in moved && pair.second in theirs ||
            pair.second in moved && pair.first in theirs
        val takenBack = splitApart.filter(::between)
        splitApart.removeAll(takenBack)
        cannotLink.removeAll(takenBack)
        if (cannotLink.any(::between)) return false
        for (f in moved) rejected.remove(RejectedPerson(f, target))
        return true
    }

    when (action) {
        is PeopleReviewAction.NameCluster -> {
            val cluster = state.unknown(action.cluster) ?: return null
            val name = action.name.trim()
            if (!validReviewedName(name) || action.person in names ||
                action.person in confirmed.values) return null
            if (cluster.members.any { it in confirmed }) return null
            names[action.person] = name
            for (f in cluster.members) confirmed[f] = action.person
        }
        is PeopleReviewAction.AssignCluster -> {
            val cluster = state.unknown(action.cluster) ?: return null
            if (action.person !in names ||
                !joinPerson(cluster.members.toSet(), action.person)) return null
            for (f in cluster.members) confirmed[f] = action.person
        }
        is PeopleReviewAction.MergePeople -> {
            if (action.source == action.target || action.source !in names ||
                action.target !in names) return null
            if (!joinPerson(confirmed.of(action.source) +
                    state.clusters.leftWith(action.source), action.target)) return null
            for (f in confirmed.of(action.source)) confirmed[f] = action.target
            for ((f, p) in prior.placed) if (p == action.source) placed[f] = action.target
            names.remove(action.source)
            // The merged person keeps the target's visibility (#551).
            hidden.remove(action.source)
        }
        is PeopleReviewAction.SplitUnknownCluster -> {
            val cluster = state.unknown(action.cluster) ?: return null
            val selected = action.selected
            if (selected.isEmpty() || selected.size >= cluster.members.size ||
                !cluster.members.containsAll(selected)) return null
            if (!addBarriers(selected, cluster.members.filterNot { it in selected })) return null
        }
        is PeopleReviewAction.SplitPerson -> {
            if (action.person !in names) return null
            val owned = confirmed.of(action.person)
            // #580: faces the engine added on its own are shown with the
            // person and can be taken out like any other; they hold no
            // confirmation to drop, only a "not this person" to store.
            val added = state.clusters.matched.filterValues { it.person == action.person }.keys
            val ownedOut = action.selected.filterTo(HashSet()) { it in owned }
            if (action.selected.isEmpty() || ownedOut.size >= owned.size ||
                !action.selected.all { it in owned || it in added }) return null
            if (!addBarriers(ownedOut, owned.filterNot { it in ownedOut })) return null
            for (f in action.selected) {
                confirmed.remove(f)
                rejected.add(RejectedPerson(f, action.person))
            }
        }
        is PeopleReviewAction.ReassignFace -> {
            if (action.target !in names || action.face !in state.clusters ||
                confirmed[action.face] == action.target ||
                !joinPerson(setOf(action.face), action.target)) return null
            confirmed[action.face] = action.target
        }
        is PeopleReviewAction.UnassignFace -> {
            val source = confirmed.remove(action.face)
                ?: state.clusters.matched[action.face]?.person ?: return null
            rejected.add(RejectedPerson(action.face, source))
        }
        is PeopleReviewAction.RejectSuggestion -> {
            val cluster = state.unknown(action.cluster) ?: return null
            if (cluster.suggestion?.person != action.person) return null
            for (f in cluster.members) rejected.add(RejectedPerson(f, action.person))
        }
        is PeopleReviewAction.JoinUnknownClusters -> {
            val a = state.unknown(action.first) ?: return null
            val b = state.unknown(action.second) ?: return null
            if (a.id == b.id || same.size >= ClusterReviewFacts.MAX_FACTS) return null
            val both = (a.members + b.members).toSet()
            if (cannotJoin(both, prior)) return null
            same.add(FacePair.of(a.id.anchor, b.id.anchor))
            // The owner now says which group the Unsure faces belong to (#233).
            if (both.any { it in placed && placed[it] == null && it !in unsure }) unsure.removeAll(both)
        }
        is PeopleReviewAction.SeparateUnknownClusters -> {
            val a = state.unknown(action.first) ?: return null
            val b = state.unknown(action.second) ?: return null
            if (a.id == b.id || cannotLink.size >= ClusterReviewFacts.MAX_FACTS) return null
            // One pair is enough: a fact between any two faces keeps their groups apart.
            cannotLink.add(FacePair.of(a.id.anchor, b.id.anchor))
            val inA = a.members.toSet()
            val inB = b.members.toSet()
            same.removeAll { (it.first in inA && it.second in inB) ||
                (it.first in inB && it.second in inA) }
        }
        is PeopleReviewAction.SeparateClusterFromPerson -> {
            val cluster = state.unknown(action.cluster) ?: return null
            if (action.person !in names) return null
            for (f in cluster.members) rejected.add(RejectedPerson(f, action.person))
        }
        is PeopleReviewAction.MarkMixedGroups -> {
            if (action.groups.size !in 1..2) return null
            for (id in action.groups) {
                val cluster = state.unknown(id) ?: return null
                if (cluster.members.size !in MixedGroup.MIN_MEMBERS..MixedGroup.MAX_MEMBERS)
                    return null
                mixed.add(MixedGroup.of(cluster.members))
            }
            if (mixed.size > ClusterReviewFacts.MAX_FACTS) return null
        }
        is PeopleReviewAction.MarkMixedSides -> {
            if (action.sides.size !in 1..2) return null
            for (side in action.sides) {
                val members = when (side) {
                    is PersonPageTarget.Unnamed ->
                        state.unknown(side.cluster)?.members ?: return null
                    is PersonPageTarget.Named -> {
                        if (!state.asksAbout(side.person)) return null
                        confirmed.of(side.person).toList()
                    }
                }
                if (members.size !in MixedGroup.MIN_MEMBERS..MixedGroup.MAX_MEMBERS)
                    return null
                mixed.add(MixedGroup.of(members))
            }
            if (mixed.size > ClusterReviewFacts.MAX_FACTS) return null
        }
        is PeopleReviewAction.AcceptSplit -> {
            val split = prepareSplit(state, action) as? SplitCommitResult.Ready ?: return null
            for (release in split.plan.releaseConfirmations) confirmed.remove(release.observation)
            rejected.addAll(split.rejections)
            cannotLink.addAll(split.plan.newCannotLinks)
            splitApart.addAll(split.plan.newCannotLinks)
            same.removeAll(split.droppedSameUnknown)
            mixed.removeAll(split.retiredMixedGroups)
            placed.putAll(split.placed)
            unsure.removeAll(split.placed.keys)
            unsure.addAll(split.unsure)
            approvedGroups = split.plan.unnamedGroups.map { it.members }
        }
        is PeopleReviewAction.RenamePerson -> {
            val name = action.name.trim()
            if (action.person !in names || !validReviewedName(name) ||
                names[action.person] == name) return null
            names[action.person] = name
        }
        is PeopleReviewAction.SetPersonHidden -> {
            if (action.person !in names) return null
            if (action.hidden) { if (!hidden.add(action.person)) return null }
            else if (!hidden.remove(action.person)) return null
        }
        PeopleReviewAction.Undo -> return null // handled before mutation
    }
    if (confirmed.size > ClusterReviewFacts.MAX_FACTS ||
        rejected.size > ClusterReviewFacts.MAX_FACTS) return null
    // A later answer about a face ends where a split left it (#233).
    placed.entries.removeAll { (face, person) -> face in confirmed || person != null &&
        (person !in names || RejectedPerson(face, person) in rejected) }
    unsure.retainAll(placed.keys)
    val newFacts = ClusterReviewFacts(
        confirmed = confirmed.orAsIn(prior.confirmed), cannotLink = cannotLink.orAsIn(prior.cannotLink),
        rejectedPeople = rejected.orAsIn(prior.rejectedPeople), sameUnknown = same.orAsIn(prior.sameUnknown),
        mixedGroups = mixed.orAsIn(prior.mixedGroups), placed = placed.orAsIn(prior.placed),
        unsure = unsure.orAsIn(prior.unsure), splitApart = splitApart.orAsIn(prior.splitApart)
    )
    if (newFacts == prior && names == state.names && hidden == state.hidden) return null
    val updated = when {
        // Names and visibility alone never re-cluster (and keep the same object).
        newFacts == prior -> state.clusters
        // HUB-1B (#211): a "not one person" answer moves no face either.
        newFacts.copy(mixedGroups = prior.mixedGroups) == prior ->
            state.clusters.withOnlyMixedGroupsChanged(newFacts)
        // This re-clusters only unknowns; confirmed faces are explicitly excluded
        // by FaceClusterer and may never be silently relabelled. Marked groups
        // keep their mark through it unless they changed substantially.
        else -> MixedGroupMarks.carry(state.clusters,
            FaceClusterer.update(state.clusters, reviews = newFacts,
                approvedUnknownGroups = approvedGroups))
    }
    // #586: a new name is somebody new, also under a key that a merge has freed. The store does the same.
    val new = names.keys - state.names.keys
    // #2343: a face of somebody with a name is ignored no longer.
    val known = state.ignoredFaces.filterTo(HashSet()) { it in confirmed || it in updated.matched }
    return state.copy(clusters = updated, names = names.toMap(), hidden = hidden.toSet(),
        ignored = state.ignored - new, birthDates = state.birthDates - new,
        ignoredFaces = if (known.isEmpty()) state.ignoredFaces else state.ignoredFaces - known,
        undoHistory = state.undoHistory.takeLast(MAX_UNDO_STEPS - 1) +
            PeopleReviewCheckpoint(state.clusters, state.names, state.hidden,
                reviewTally(state, action), known))
}

/** Metadata only: host must resolve observation IDs against its CURRENT grant. */
data class NativePersonAlbum(
    val person: PersonKey,
    val name: String,
    val observations: List<NativeFaceObservationId>,
    /** Only keys supplied from the already-authorized visible media inventory. */
    val mediaKeys: List<String>
)

/** Safe People search entry; not a face-recognition result or an auto-assignment. */
data class NativePersonSearchEntry(
    val person: PersonKey,
    val name: String,
    val accessiblePhotos: Int
)

/**
 * The named people People shows. Hidden people (#551) are left out unless
 * [includeHidden]; [hiddenOnly] lists just them (People ⋮ → Hidden).
 * An ignored person (#586), hidden or not, is only in the [ignoredOnly] list
 * (People ⋮ → Ignored people).
 */
fun peopleAlbumsForGrant(
    state: PeopleClusterReviewState?,
    currentPermissionEpoch: String?,
    currentSourceGeneration: String?,
    authorizedMediaByFace: Map<NativeFaceObservationId, String> = emptyMap(),
    includeHidden: Boolean = false,
    hiddenOnly: Boolean = false,
    ignoredOnly: Boolean = false
): List<NativePersonAlbum> {
    if (state == null || state.permissionEpoch != currentPermissionEpoch ||
        state.sourceGeneration != currentSourceGeneration ||
        currentPermissionEpoch.isNullOrBlank() || currentSourceGeneration.isNullOrBlank()
    ) return emptyList()
    val byPerson = state.clusters.reviews.confirmed.entries.groupBy({ it.value }, { it.key })
    val addedTo = state.clusters.matched.entries.groupBy({ it.value.person }, { it.key })
    return state.names.mapNotNull { (person, name) ->
        val isHidden = person in state.hidden
        if (ignoredOnly != (person in state.ignored)) return@mapNotNull null
        if (!ignoredOnly && (hiddenOnly && !isHidden || !hiddenOnly && !includeHidden && isHidden))
            return@mapNotNull null
        // Confirmed faces first (the cover is one of them), then the faces
        // the engine added on its own (#580).
        val faces = (byPerson[person]?.sortedBy { it.localHex } ?: return@mapNotNull null) +
            addedTo[person].orEmpty().sortedBy { it.localHex }
        NativePersonAlbum(person, name, faces,
            faces.mapNotNull { authorizedMediaByFace[it] }.distinct())
    }.sortedWith(compareBy<NativePersonAlbum> { it.name.lowercase(Locale.ROOT) }
        .thenBy { it.person.value })
}

fun peopleSearchForGrant(
    state: PeopleClusterReviewState?,
    currentPermissionEpoch: String?,
    currentSourceGeneration: String?,
    query: String,
    authorizedMediaByFace: Map<NativeFaceObservationId, String> = emptyMap()
): List<NativePersonSearchEntry> {
    val search = query.trim().lowercase(Locale.ROOT)
    if (search.length > 80 || search.any { Character.isISOControl(it) }) return emptyList()
    // Search still finds a hidden person by name, like Samsung's search.
    return peopleAlbumsForGrant(state, currentPermissionEpoch,
        currentSourceGeneration, authorizedMediaByFace, includeHidden = true)
        .asSequence().filter { search.isEmpty() ||
            it.name.lowercase(Locale.ROOT).contains(search) }
        .take(40)
        .map { NativePersonSearchEntry(it.person, it.name, it.mediaKeys.size) }
        .toList()
}
