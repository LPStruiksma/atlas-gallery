package nl.atlas.gallery.featurepeopleui

import nl.atlas.gallery.featureface.NativeFaceObservationId
import java.security.MessageDigest
import nl.atlas.gallery.featurepeople.cluster.ConfirmedFaces
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.MixedGroupMarks
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster
import nl.atlas.gallery.featurepeople.cluster.eachFace
import nl.atlas.gallery.featurepeople.identity.PersonHypothesis
import nl.atlas.gallery.featurepeople.identity.SamePersonHypotheses
import nl.atlas.gallery.featurepeople.identity.SamePersonHypothesis

/**
 * #580: one open "Same person?" question of the whole library. [subject] is
 * the larger side (a named person or an unnamed group), [other] the unnamed
 * group that may be the same person. The sample faces are what the screen
 * shows of each side: one portrait is often not enough to tell.
 */
data class SamePersonQueueItem(
    val subject: PersonPageTarget,
    /** Null for an unnamed group. */
    val subjectName: String?,
    val subjectFaces: Int,
    val subjectSamples: List<NativeFaceObservationId>,
    val other: FaceClusterId,
    val otherFaces: Int,
    val otherSamples: List<NativeFaceObservationId>
) {
    /** Stable for one question while neither side changes: what Skip remembers. */
    val key: String get() = when (subject) {
        is PersonPageTarget.Named -> "n:" + subject.person.value
        is PersonPageTarget.Unnamed -> "u:" + subject.cluster.anchor.localHex
    } + "|" + other.anchor.localHex
}

/** All faces of both sides of [item] in [state], the subject first; null when either is gone. */
internal fun samePersonSideFaces(
    state: PeopleClusterReviewState, item: SamePersonQueueItem
): Pair<List<NativeFaceObservationId>, List<NativeFaceObservationId>>? {
    fun group(id: FaceClusterId) = state.clusters.unknownClusters.firstOrNull { it.id == id }?.members
    val subject = when (val side = item.subject) {
        is PersonPageTarget.Unnamed -> group(side.cluster)
        is PersonPageTarget.Named -> ConfirmedFaces.of(state.clusters.reviews.confirmed).of(side.person)
            .filter { it in state.clusters }.sortedBy { it.localHex }
    }?.takeIf { it.isNotEmpty() } ?: return null
    return subject to (group(item.other) ?: return null)
}

/**
 * HUB-1C: opaque Skip identity for this exact authorized scope and both actual
 * sets of faces. A same-sized membership edit on EITHER side invalidates it.
 * No raw person, anchor or observation identifier is written to preferences.
 */
fun samePersonSkipFingerprint(
    state: PeopleClusterReviewState, item: SamePersonQueueItem,
    scope: String = state.permissionEpoch
): String? = SamePersonSkipTokens(state, scope).of(item)

/**
 * [samePersonSkipFingerprint] for many questions about one [state]. The screen asks for all of them on
 * the main thread, so the library is gone through once here and not once per question (#2349). Not thread-safe.
 */
class SamePersonSkipTokens(private val state: PeopleClusterReviewState, private val scope: String) {
    private val unknown by lazy(LazyThreadSafetyMode.NONE) { state.clusters.unknownClusters.associateBy { it.id } }
    private val confirmed by lazy(LazyThreadSafetyMode.NONE) {
        val people = HashMap<PersonKey, ArrayList<NativeFaceObservationId>>()
        state.clusters.reviews.confirmed.eachFace { face, person -> people.getOrPut(person) { ArrayList() }.add(face) }
        for (faces in people.values) faces.sortBy { it.localHex }
        people
    }
    private val tokens = HashMap<SamePersonQueueItem, String?>()

    fun of(item: SamePersonQueueItem): String? = tokens.getOrPut(item) { make(item) }

    private fun make(item: SamePersonQueueItem): String? {
        val subject = when (val side = item.subject) {
            is PersonPageTarget.Unnamed -> unknown[side.cluster]?.members?.sortedBy { it.localHex }
            is PersonPageTarget.Named ->
                if (state.asksAbout(side.person)) confirmed[side.person].orEmpty() else null
        } ?: return null
        val other = unknown[item.other]?.members ?: return null
        if (subject.size != item.subjectFaces || other.size != item.otherFaces) return null
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(text: String) = digest.update(text.toByteArray(Charsets.UTF_8))
        fun members(sorted: List<NativeFaceObservationId>) =
            sorted.forEachIndexed { i, face -> if (i > 0) add(","); add(face.localHex) }
        add("same-person-skip-v1|" + scope + "|" + item.key + "|subject:")
        members(subject)
        add("|other:")
        members(other.sortedBy { it.localHex })
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/** [items] in asking order and how many questions are [open] in all (skipped ones included). */
data class SamePersonQueue(val items: List<SamePersonQueueItem>, val open: Int)

/**
 * #580: every open "Same person?" question in one list, so the owner can
 * answer them in a row instead of opening each person's page. The questions
 * are the ones the pages ask ([samePersonQuestion]): hidden and ignored
 * people ask nothing. Order: the answer that would move the most faces first, then the
 * engine's own strength, so the largest loose pieces go first. [skipped]
 * questions ([SamePersonQueueItem.key]) are left out of [SamePersonQueue.items].
 * HUB-1B (#211): a question one of whose sides is marked "not one person"
 * ([MixedGroupMarks.marked]) is no question at all: it is left out of both
 * the items and the [SamePersonQueue.open] count, and every other question
 * stays as it was. An ignored group (#2343) is asked about by none either.
 *
 * Reads every unnamed group's vectors; call it off the main thread. The
 * screen reads the same list through [SamePersonQueueCursor], which stops
 * as soon as it has the next few questions.
 */
fun samePersonQueue(
    state: PeopleClusterReviewState?,
    skipped: Set<String> = emptySet(),
    limit: Int = SAME_PERSON_QUEUE_LIMIT,
    samples: Int = SAME_PERSON_QUEUE_SAMPLES
): SamePersonQueue {
    require(limit in 1..10_000 && samples in 1..16) { "Invalid queue size" }
    if (state == null) return SamePersonQueue(emptyList(), 0)
    val cursor = SamePersonQueueCursor(state, samples = samples)
    while (!cursor.done) cursor.step()
    val all = cursor.items
    return SamePersonQueue(all.asSequence().filter { it.key !in skipped }.take(limit).toList(),
        all.size)
}

/**
 * #580 PERF: the [samePersonQueue] list of one [state], found in asking order
 * one step at a time. The list is ordered by the size of the unnamed group
 * asked about, and every question about one group is scored when that group
 * is reached, so the questions about the largest groups are known after a
 * few small steps instead of after scoring every pair of the library
 * (minutes on a phone with thousands of groups).
 *
 * While reading, every question that passes the engine's floors is listed.
 * Once [done], the list is cut exactly as [SamePersonHypotheses.of] and
 * [SamePersonHypotheses.forPeople] cut it (the strongest
 * [unnamedLimit] pairs of unnamed groups and [namedLimit] questions about
 * named people), so the
 * finished list is the one the whole-library pass gave.
 *
 * [step] reads the next run of equally sized groups and is all-or-nothing:
 * a step cancelled through its checkpoint leaves the cursor as it was.
 * Steps are serialized; [items] and [done] may be read from any thread.
 */
class SamePersonQueueCursor(
    val state: PeopleClusterReviewState,
    private val samples: Int = SAME_PERSON_QUEUE_SAMPLES,
    private val unnamedLimit: Int = SamePersonHypotheses.MAX_GROUPS,
    private val namedLimit: Int = SAME_PERSON_QUEUE_NAMED_LIMIT
) {
    init { require(samples in 1..16 && unnamedLimit > 0 && namedLimit > 0) { "Invalid queue size" } }

    private val clusters = state.clusters
    private val groups = clusters.unknownClusters
    /** HUB-1B (#211): groups marked "not one person" are asked about by no question, nor are ignored ones (#2343). */
    private val unasked: Set<FaceClusterId> = MixedGroupMarks.marked(clusters) + state.ignoredGroups
    /** A confirmed named person can also be mixed; never ask about that side until its actual membership changes. */
    private var mixedPeople: Set<PersonKey> = emptySet()
    private var ready = false
    private var pairs: SamePersonHypotheses.PairIndex? = null
    private var people: SamePersonHypotheses.PeopleIndex? = null
    /** #2736: of every named person the number of faces and the few that a question shows, not all of them. */
    private var confirmed: Map<PersonKey, Pair<Int, List<NativeFaceObservationId>>> = emptyMap()
    /** The groups that [pairs] asks about. */
    private var byId: Map<FaceClusterId, UnknownFaceCluster> = emptyMap()
    @Volatile private var position = 0
    @Volatile private var found: List<SamePersonQueueItem> = emptyList()
    private val scored = ArrayList<Scored>()

    private class Scored(
        val item: SamePersonQueueItem,
        val strength: Float,
        val named: PersonHypothesis?,
        val unnamed: SamePersonHypothesis?
    )

    /** The questions found so far, in asking order. */
    val items: List<SamePersonQueueItem> get() = found

    /** True once every group has been read: [items] is then the whole list. */
    val done: Boolean get() = position >= groups.size

    private fun sample(faces: List<NativeFaceObservationId>): List<NativeFaceObservationId> {
        if (faces.size <= samples) return faces
        // Evenly spread, so the samples are not all from one burst of photos.
        return List(samples) { faces[(it.toLong() * faces.size / samples).toInt()] }
    }

    private fun prepare() {
        if (ready) return
        val asking = state.names.keys.filterTo(HashSet(), state::asksAbout)
        if (asking.isNotEmpty()) {
            people = SamePersonHypotheses.PeopleIndex.of(clusters, asking)
            val faces = HashMap<PersonKey, ArrayList<NativeFaceObservationId>>()
            clusters.reviews.confirmed.eachFace { face, person ->
                if (face in clusters) faces.getOrPut(person) { ArrayList() }.add(face)
            }
            confirmed = faces.mapValues { (_, own) -> own.size to sample(own.sortedBy { it.localHex }) }
        }
        mixedPeople = MixedGroupMarks.markedPeople(clusters).keys
        pairs = SamePersonHypotheses.PairIndex.of(clusters)
        pairs?.let { byId = groups.subList(0, it.size).associateBy { group -> group.id } }
        ready = true
    }

    /** Reads the next run of equally sized groups; [checkpoint] may throw to cancel. */
    @Synchronized fun step(checkpoint: () -> Unit = {}) {
        if (done) return
        prepare()
        val bucket = ArrayList<Scored>()
        val named = ArrayList<PersonHypothesis>()
        val unnamed = ArrayList<SamePersonHypothesis>()
        var at = position
        val size = groups[at].members.size
        while (at < groups.size && groups[at].members.size == size) {
            checkpoint()
            val group = groups[at]
            if (group.id in unasked) { at++; continue }
            people?.let { index ->
                named.clear()
                index.forGroup(group, named)
                for (q in named) {
                    val (faces, own) = confirmed[q.person] ?: continue
                    if (q.person in mixedPeople) continue
                    bucket += Scored(SamePersonQueueItem(PersonPageTarget.Named(q.person),
                        state.names[q.person], faces, own,
                        group.id, size, sample(group.members)), q.strength, q, null)
                }
            }
            pairs?.let { index ->
                if (at < index.size) {
                    unnamed.clear()
                    index.pairsWithSecond(at, unnamed)
                    for (q in unnamed) {
                        if (q.first in unasked) continue
                        val first = byId[q.first] ?: continue
                        bucket += Scored(SamePersonQueueItem(PersonPageTarget.Unnamed(q.first),
                            null, first.members.size, sample(first.members),
                            group.id, size, sample(group.members)), q.strength, null, q)
                    }
                }
            }
            at++
        }
        bucket.sortWith(compareByDescending<Scored> { it.strength }.thenBy { it.item.key })
        scored += bucket
        if (at >= groups.size) cut()
        found = scored.map { it.item }
        position = at
    }

    /** The whole-library pass's limits, applied with its own ordering. */
    private fun cut() {
        val unnamed = scored.mapNotNull { it.unnamed }
        val named = scored.mapNotNull { it.named }
        val keepUnnamed: Set<SamePersonHypothesis>? =
            if (unnamed.size <= unnamedLimit) null
            else unnamed.sortedWith(compareByDescending<SamePersonHypothesis> { it.strength }
                .thenByDescending { it.firstFaces + it.secondFaces }
                .thenBy { it.first.anchor.localHex }.thenBy { it.second.anchor.localHex })
                .take(unnamedLimit).toHashSet()
        val keepNamed: Set<PersonHypothesis>? =
            if (named.size <= namedLimit) null
            else named.sortedWith(compareByDescending<PersonHypothesis> { it.strength }
                .thenByDescending { it.groupFaces }
                .thenBy { it.person.value }.thenBy { it.group.anchor.localHex })
                .take(namedLimit).toHashSet()
        if (keepUnnamed == null && keepNamed == null) return
        scored.retainAll { entry ->
            entry.unnamed?.let { keepUnnamed == null || it in keepUnnamed }
                ?: entry.named?.let { keepNamed == null || it in keepNamed } ?: true
        }
    }
}

/**
 * HUB-1B (#211): "Not one person" for the [subject] side, the [other] side
 * or both sides of [item], as one review action. Null when no unnamed side
 * is chosen: a named person is never marked mixed.
 */
fun samePersonQueueMixed(
    item: SamePersonQueueItem, subject: Boolean, other: Boolean
): PeopleReviewAction.MarkMixedGroups? {
    val groups = LinkedHashSet<FaceClusterId>()
    val subjectSide = item.subject
    if (subject && subjectSide is PersonPageTarget.Unnamed) groups += subjectSide.cluster
    if (other) groups += item.other
    return if (groups.isEmpty()) null else PeopleReviewAction.MarkMixedGroups(groups)
}

/** HUB-1C: either or both named/unnamed sides, in one all-or-nothing intent. */
fun samePersonQueueMixedSides(
    item: SamePersonQueueItem, subject: Boolean, other: Boolean
): PeopleReviewAction.MarkMixedSides? {
    val sides = LinkedHashSet<PersonPageTarget>()
    if (subject) sides += item.subject
    if (other) sides += PersonPageTarget.Unnamed(item.other)
    return if (sides.isEmpty()) null else PeopleReviewAction.MarkMixedSides(sides)
}

/**
 * #170: "Not this person" for [faces] of one side of [item]: they leave that group or person and are
 * kept apart from it, as on its own page. Null when [state] asks something else now, when a face is
 * not in that side, or when nothing would be left of it.
 */
internal fun samePersonRemove(
    state: PeopleClusterReviewState, item: SamePersonQueueItem, subject: Boolean, faces: Set<NativeFaceObservationId>
): PeopleReviewAction? {
    if (!samePersonQueueStillAsks(state, item)) return null
    val (first, second) = samePersonSideFaces(state, item) ?: return null
    val own = (if (subject) first else second).toHashSet()
    if (faces.isEmpty() || faces.size >= own.size || !own.containsAll(faces)) return null
    val named = item.subject as? PersonPageTarget.Named
    return if (subject && named != null) PeopleReviewAction.SplitPerson(named.person, faces)
    else PeopleReviewAction.SplitUnknownCluster(
        if (subject) (item.subject as PersonPageTarget.Unnamed).cluster else item.other, faces)
}

/** The owner's answer to [item]: the same action its person page would send. */
fun samePersonQueueAnswer(item: SamePersonQueueItem, same: Boolean): PeopleReviewAction =
    samePersonAnswer(item.subject,
        SamePersonQuestion(item.other, item.otherFaces, item.other.anchor), same)

const val SAME_PERSON_QUEUE_LIMIT = 50
const val SAME_PERSON_QUEUE_SAMPLES = 4
/** Questions about named people kept in the finished list (the old forPeople limit). */
const val SAME_PERSON_QUEUE_NAMED_LIMIT = 10_000

/**
 * True while [live] still asks [item] exactly as it was shown: both sides
 * exist with the same number of faces, a named side is still named and
 * neither is ignored or hidden. The queue screen sends an answer only then, so an answer tapped
 * from an older list never acts on a group that changed meanwhile.
 */
fun samePersonQueueStillAsks(live: PeopleClusterReviewState, item: SamePersonQueueItem): Boolean {
    val sizes = live.shownGroups.associate { it.id to it.members.size }
    if (sizes[item.other] != item.otherFaces) return false
    return when (val subject = item.subject) {
        is PersonPageTarget.Named -> live.asksAbout(subject.person)
        is PersonPageTarget.Unnamed -> sizes[subject.cluster] == item.subjectFaces
    }
}
