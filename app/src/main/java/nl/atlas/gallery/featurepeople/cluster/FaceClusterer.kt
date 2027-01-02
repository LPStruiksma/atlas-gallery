package nl.atlas.gallery.featurepeople.cluster

import java.util.stream.IntStream
import nl.atlas.gallery.featureface.NativeFaceObservationId
import kotlin.math.sqrt

/**
 * Immutable clustering snapshot for ONE embedding model version. Embeddings
 * from different models are not comparable, so a model change means a new,
 * empty state (D2-2 re-embeds and mints new observations).
 *
 * The state holds every face vector it has been given (confirmed and
 * unknown), so later updates can re-place faces after a review change. At
 * 128 dimensions that is about 250 bytes per face (int8 vector, id, table slot).
 */
class FaceClusterState internal constructor(
    val modelVersion: String,
    val dimension: Int,
    val policy: ClusterPolicy,
    internal val faces: Map<NativeFaceObservationId, FaceEmbedding>,
    /** Unknown clusters, largest first, then by cluster ID. */
    val unknownClusters: List<UnknownFaceCluster>,
    val reviews: ClusterReviewFacts,
    /**
     * #580: unnamed faces shown under a named person without a question
     * ([ClusterPolicy.personMatchFloor]). They are in no unknown cluster and
     * are not confirmed: only [reviews] holds what a human said. Recomputed
     * by every update from the confirmed faces alone.
     */
    val matched: Map<NativeFaceObservationId, PersonMatch> = emptyMap(),
    /**
     * #2392: these groups and matches are what [FaceClusterer] makes of these faces and [reviews], so only what
     * a later answer changes has to be worked out ([AnswerPlacement]).
     */
    internal val settled: Boolean = false
) {
    /** The place in [unknownClusters]. Built on first use: a publication never needs it (#508 heap). */
    private val clusterByFace: FaceNumbers by lazy {
        FaceNumbers(unknownClusters.sumOf { it.members.size }).also { map ->
            for ((i, cluster) in unknownClusters.withIndex()) for (m in cluster.members) map[m] = i
        }
    }

    val faceCount: Int get() = faces.size

    /** The unknown cluster holding [observation], or null if confirmed, matched or absent. */
    fun clusterOf(observation: NativeFaceObservationId): FaceClusterId? =
        clusterByFace[observation].takeIf { it != FaceNumbers.NONE }?.let { unknownClusters[it].id }

    operator fun contains(observation: NativeFaceObservationId): Boolean =
        observation in faces

    companion object {
        /**
         * Bounds memory and runaway callers: 550k faces of a whole library
         * (#508, #2360), where publishing and reading the review at once stay
         * within 300 MB (PeopleHeapPeakProbe).
         */
        const val MAX_FACES = 550_000

        fun empty(modelVersion: String, dimension: Int, policy: ClusterPolicy): FaceClusterState {
            require(modelVersion.isNotBlank() && modelVersion.length <= 256 &&
                '\u0000' !in modelVersion) { "Invalid embedding model version" }
            require(dimension in 1..FaceEmbedding.MAX_DIMENSION) { "Invalid dimension" }
            return FaceClusterState(modelVersion, dimension, policy, emptyMap(),
                emptyList(), ClusterReviewFacts.NONE)
        }
    }
}

/**
 * Conservative incremental clustering:
 * 1. Each unplaced unknown face, in observation-ID order, joins the unknown
 *    cluster whose centroid is most similar, only if that similarity reaches
 *    the join threshold, no cannot-link fact vetoes it, and no second cluster
 *    is within the ambiguity margin. Otherwise it starts its own cluster.
 * 2. Clusters changed in this update are unioned with their most similar
 *    other cluster while the centroid similarity reaches the stricter merge
 *    threshold, no cannot-link fact vetoes the union, and no second cluster
 *    is within the ambiguity margin (so one face cannot bridge two people).
 * 3. Confirmed faces never enter an unknown cluster and are never moved,
 *    merged or reassigned. They only feed per-person centroids, from which an
 *    unknown cluster may receive one [PersonSuggestion] for human review.
 *
 * Review changes are applied first: newly confirmed faces leave their unknown
 * cluster, a cluster that now contains a cannot-link pair is dissolved and its
 * faces are re-placed, and a face whose confirmation was undone is re-placed.
 *
 * #580: [ClusterPolicy.linkage] picks the score those thresholds read.
 * [ClusterLinkage.MEAN_PAIR] scores a face by its mean cosine to a cluster's
 * members (and two clusters by the mean over all cross pairs) minus the crowd
 * term, so a cluster that holds different people scores low against everyone
 * instead of resembling everyone; [ClusterPolicy.sameFrameVeto] keeps two
 * faces of one picture apart like a cannot-link fact does.
 *
 * Results are deterministic for the same state and inputs, whatever the order
 * of [update]'s collections. Splitting one batch into several updates may
 * group borderline faces differently; it never violates a review fact.
 *
 * Pure CPU work, no I/O; call it on a background dispatcher.
 */
object FaceClusterer {

    /**
     * [approvedUnknownGroups] (SPLIT-2A, #233): unnamed groups a human approved
     * in this review. Each becomes one unknown cluster of its own, however
     * alike the groups are, and this update adds no face to it and unions no
     * clusters on similarity. Only an older "same person" answer
     * ([ClusterReviewFacts.sameUnknown]) can still join one with a cluster
     * from outside the split, when what stood against that answer has gone to
     * another group. Their cannot-link facts keep the groups apart after it.
     */
    fun update(
        state: FaceClusterState,
        add: Collection<FaceEmbedding> = emptyList(),
        remove: Collection<NativeFaceObservationId> = emptyList(),
        reviews: ClusterReviewFacts = state.reviews,
        approvedUnknownGroups: List<List<NativeFaceObservationId>> = emptyList()
    ): FaceClusterState = (if (add.isEmpty() && remove.isEmpty())
        AnswerPlacement.place(state, reviews, approvedUnknownGroups) else null)
        ?: updated(state, add, remove, reviews, approvedUnknownGroups, outside = null)

    /**
     * #2380: [update] of a [state] that holds only some of the unnamed groups. [outside] is told every
     * group that is about to look for one to be joined with, while the others are not there to be found.
     */
    internal fun updateSome(
        state: FaceClusterState, add: Collection<FaceEmbedding>, outside: (FaceSum) -> Unit
    ): FaceClusterState = updated(state, add, emptyList(), state.reviews, emptyList(), outside)

    private fun updated(
        state: FaceClusterState, add: Collection<FaceEmbedding>,
        remove: Collection<NativeFaceObservationId>, reviews: ClusterReviewFacts,
        approvedUnknownGroups: List<List<NativeFaceObservationId>>, outside: ((FaceSum) -> Unit)?
    ): FaceClusterState {
        val removeSet = remove.toHashSet()
        // A state never changes, so without a change of faces the next one shares the table (#2349).
        val changed = if (add.isEmpty() && removeSet.isEmpty()) null
            else FaceTable.copyOf(state.faces, more = add.size)
        val faces = changed ?: state.faces
        for (r in removeSet) changed!!.remove(r)
        for (e in add) {
            require(e.modelVersion == state.modelVersion) {
                "Embedding model version differs from the cluster state; start a new state"
            }
            require(e.dimension == state.dimension) { "Embedding dimension mismatch" }
            require(changed!!.add(e)) {
                "Duplicate face observation; a rescan must mint a new observation ID"
            }
        }
        require(faces.size <= FaceClusterState.MAX_FACES) { "Face clustering limit exceeded" }

        // #580: unnamed faces that are a named person by the measured rule
        // stay out of the unknown clusters. The examples are the confirmed
        // faces only, so while those, the human vetoes and the matched faces
        // themselves stay as they were, only the added faces need a score.
        val matched = when {
            state.policy.personMatchFloor <= 0f -> emptyMap()
            reviews === state.reviews &&
                removeSet.none { it in reviews.confirmed || it in state.matched } &&
                add.none { it.observation in reviews.confirmed || it.observation in reviews.placed } ->
                PersonMatcher.extend(state.matched, faces, add.map { it.observation },
                    reviews, state.dimension, state.policy)
            else -> PersonMatcher.all(faces, reviews, state.dimension, state.policy)
        }

        val work = grouped(faces, faces.size, state.unknownClusters, faces.keys, reviews, matched,
            state.dimension, state.policy, approvedUnknownGroups, outside)
        return FaceClusterState(state.modelVersion, state.dimension, state.policy,
            faces, work.export(state.policy), reviews, matched, settled = outside == null)
    }

    /**
     * #2392: the unnamed groups that [clusters] become under [reviews], as the members of each, when these are all
     * that change or come near something that does; [others] are faces in none of them. [outside] as in [updateSome].
     */
    internal fun regrouped(
        state: FaceClusterState, clusters: Collection<UnknownFaceCluster>, others: Collection<NativeFaceObservationId>,
        reviews: ClusterReviewFacts, matched: Map<NativeFaceObservationId, PersonMatch>,
        approvedUnknownGroups: List<List<NativeFaceObservationId>>, outside: (FaceSum) -> Unit
    ): List<List<NativeFaceObservationId>> {
        val all = ArrayList(others)
        for (cluster in clusters) all += cluster.members
        return grouped(state.faces, all.size, clusters, all, reviews, matched, state.dimension, state.policy,
            approvedUnknownGroups, outside).groups()
    }

    /** [count]: how many faces [all] and [clusters] are of; [faces] may hold more. */
    private fun grouped(
        faces: Map<NativeFaceObservationId, FaceEmbedding>, count: Int, clusters: Collection<UnknownFaceCluster>,
        all: Iterable<NativeFaceObservationId>, reviews: ClusterReviewFacts,
        matched: Map<NativeFaceObservationId, PersonMatch>, dimension: Int, policy: ClusterPolicy,
        approvedUnknownGroups: List<List<NativeFaceObservationId>>, outside: ((FaceSum) -> Unit)?
    ): Work {
        val work = Work(dimension, faces, count, reviews, policy, outside)
        val approved = HashSet<NativeFaceObservationId>()
        for (group in approvedUnknownGroups) {
            require(group.isNotEmpty() && group.all {
                it in faces && it !in reviews.confirmed && it !in matched && approved.add(it)
            }) { "An approved unknown group is empty, overlaps another or holds a named face" }
            require(!work.containsCannotLinkPair(group)) {
                "An approved unknown group holds two faces that are not the same person"
            }
        }

        // Carry surviving unknown clusters over, applying removals and reviews.
        for (cluster in clusters) {
            val kept = cluster.members.filter {
                it in faces && it !in reviews.confirmed && it !in matched && it !in approved
            }
            if (kept.isEmpty()) continue
            if (work.containsCannotLinkPair(kept)) continue // dissolved: re-placed below
            work.newCluster(kept, dirty = kept.size != cluster.members.size)
        }

        // Everything unknown and not yet in a cluster: new faces, dissolved
        // clusters, and faces whose confirmation was undone.
        val toPlace = all
            .filter { it !in reviews.confirmed && it !in matched && it !in approved &&
                !work.isPlaced(it) }
            .sortedBy { it.localHex }
        for (face in toPlace) work.place(faces.getValue(face), policy)
        // After placement, so no other face joins an approved group here.
        for (group in approvedUnknownGroups) work.newCluster(group, dirty = false)
        // #580 human "same person" answers, in a fixed order, before the
        // automatic unions (which then see the joined clusters).
        if (reviews.sameUnknown.isNotEmpty()) {
            for (pair in reviews.sameUnknown.sortedWith(
                compareBy<FacePair> { it.first.localHex }.thenBy { it.second.localHex })) {
                work.link(pair.first, pair.second)
            }
        }
        if (approvedUnknownGroups.isEmpty()) work.mergeDirty(policy)
        return work
    }

    /**
     * #580: the named person each unnamed face of [state] matches at [floor],
     * computed from nothing (the confirmed faces are the only examples).
     * With [ClusterPolicy.personMatchFloor] as [floor] this equals
     * [FaceClusterState.matched].
     */
    fun personMatches(state: FaceClusterState, floor: Float): Map<NativeFaceObservationId, PersonMatch> =
        PersonMatcher.all(state.faces, state.reviews, state.dimension, state.policy, floor)

    /**
     * Rebuilds a state from persisted membership (for example after a process
     * restart) without re-deriving clusters. Faces not listed in any cluster
     * are placed as new; [clusters] must be disjoint and reference [faces].
     */
    fun restore(
        modelVersion: String,
        policy: ClusterPolicy,
        faces: Collection<FaceEmbedding>,
        clusters: Collection<Collection<NativeFaceObservationId>>,
        reviews: ClusterReviewFacts
    ): FaceClusterState {
        require(faces.isNotEmpty() || clusters.isEmpty()) { "Clusters without faces" }
        val dimension = faces.firstOrNull()?.dimension ?: 1
        val byId = tableOf(modelVersion, dimension, faces)
        val seen = HashSet<NativeFaceObservationId>()
        val restored = ArrayList<UnknownFaceCluster>(clusters.size)
        for (members in clusters) {
            require(members.isNotEmpty()) { "Empty persisted cluster" }
            for (m in members) {
                require(m in byId) { "Persisted cluster references an unknown face" }
                require(seen.add(m)) { "Persisted clusters overlap" }
            }
            val sorted = members.sortedBy { it.localHex }
            restored.add(UnknownFaceCluster(FaceClusterId(sorted.first()), sorted, null))
        }
        val base = FaceClusterState(modelVersion, dimension, policy, byId, restored,
            ClusterReviewFacts.NONE)
        return update(base, reviews = reviews)
    }

    private fun tableOf(modelVersion: String, dimension: Int, faces: Collection<FaceEmbedding>): FaceTable {
        val byId = FaceTable(faces.size)
        for (f in faces) {
            require(f.modelVersion == modelVersion) { "Embedding model version mismatch" }
            require(f.dimension == dimension) { "Embedding dimension mismatch" }
            require(byId.add(f)) { "Duplicate face observation" }
        }
        require(byId.size <= FaceClusterState.MAX_FACES) { "Face clustering limit exceeded" }
        return byId
    }

    /**
     * #2389: [restore] of what an [update] with these [reviews] left, and nothing has changed since: then no face
     * and no group moves, and only what is not stored is worked out. Every one of [faces] is confirmed, or in one
     * of [groups], or one of [matched] with its person. Null when the matches cannot be those of these faces.
     */
    internal fun restoreAtRest(
        modelVersion: String, policy: ClusterPolicy, faces: Collection<FaceEmbedding>,
        groups: Collection<List<FaceEmbedding>>, matched: Collection<Pair<FaceEmbedding, PersonKey>>,
        reviews: ClusterReviewFacts
    ): FaceClusterState? {
        val dimension = faces.first().dimension
        val byId = tableOf(modelVersion, dimension, faces)
        val matches = PersonMatcher.stored(matched, byId, reviews, dimension, policy) ?: return null
        val suggestions = Suggestions(byId, reviews, dimension, policy)
        val clusters = suggestions.clusters(groups)
        clusters.sortWith(LARGEST_FIRST)
        return FaceClusterState(modelVersion, dimension, policy, byId, clusters, reviews, matches, settled = true)
    }

    /**
     * #2389: [state] after [steps], placements of new faces in the library it was of, one after the other. The
     * same as [restore] of that library now. Null when a step is not about [state].
     */
    internal fun follow(state: FaceClusterState, steps: List<PlacedFaces>): FaceClusterState? {
        if (steps.isEmpty()) return state
        val added = steps.sumOf { it.new.size }
        if (state.faceCount + added > FaceClusterState.MAX_FACES) return null
        val faces = FaceTable.copyOf(state.faces, more = added)
        val anchors = steps.flatMapTo(HashSet()) { step -> step.groups.flatMap { it.anchors } }
        val before = state.unknownClusters.filter { it.id.anchor in anchors }.associateTo(HashMap()) { it.id.anchor to it.members }
        val gone = before.keys.toHashSet()
        val now = before // The groups any step is about, by their anchors at that step.
        val matched = MatchedFaces.copyOf(state.matched)
        for (step in steps) {
            for (face in step.new) if (face.modelVersion != state.modelVersion || !faces.add(face)) return null
            for (group in step.groups) {
                val members = ArrayList(group.new)
                for (anchor in group.anchors) members += now.remove(anchor) ?: return null
                now[members.minBy { it.localHex }] = members
            }
            for ((face, match) in step.matched) matched[face] = match
        }
        val mixed = steps.last().mixedGroups
        val reviews = if (mixed == state.reviews.mixedGroups) state.reviews else state.reviews.copy(mixedGroups = mixed)
        val suggestions = Suggestions(faces, reviews, state.dimension, state.policy)
        val clusters = ArrayList<UnknownFaceCluster>(state.unknownClusters.size + added)
        for (group in state.unknownClusters) if (group.id.anchor !in gone) clusters += group
        for (members in now.values) clusters += suggestions.cluster(members.map { faces.getValue(it) })
        clusters.sortWith(LARGEST_FIRST)
        return FaceClusterState(state.modelVersion, state.dimension, state.policy, faces, clusters, reviews, matched,
            state.settled)
    }

    internal val LARGEST_FIRST = compareByDescending<UnknownFaceCluster> { it.members.size }
        .thenBy { it.id.anchor.localHex }

    /**
     * #579 second pass, run after [update] by cluster publication:
     * 1. Every face of a cluster smaller than [ClusterPolicy.attachMinSize]
     *    moves to the most similar cluster of at least that size when it
     *    reaches [ClusterPolicy.attachThreshold] against that cluster's
     *    centroid (as it was before this pass, so the result does not depend
     *    on visiting order) and no cannot-link fact vetoes it.
     * 2. Clusters of at least that size are unioned, most similar pair first,
     *    while their current centroids reach [ClusterPolicy.mergeThreshold]
     *    and no cannot-link fact vetoes the union. Re-scoring the current
     *    centroids before every union stops a chain of pairs from pulling two
     *    different people together.
     *
     * Confirmed faces are never in an unknown cluster, so they are never
     * moved, and an unknown face never joins a confirmed person. Faces that
     * fit nowhere stay in their small cluster. Deterministic for the same
     * state. Returns [state] itself when nothing moves or the pass is off.
     */
    fun consolidate(state: FaceClusterState): FaceClusterState {
        val policy = state.policy
        val minSize = policy.attachMinSize
        if (minSize == 0 || state.unknownClusters.size < 2) return state
        val dim = state.dimension
        val clusters = state.unknownClusters // largest first, then anchor
        val bigCount = clusters.indexOfFirst { it.members.size < minSize }
            .let { if (it < 0) clusters.size else it }
        if (bigCount == 0) return state

        val cannotLink = HashMap<NativeFaceObservationId, MutableList<NativeFaceObservationId>>()
        for (p in state.reviews.cannotLink) {
            cannotLink.getOrPut(p.first) { ArrayList(2) }.add(p.second)
            cannotLink.getOrPut(p.second) { ArrayList(2) }.add(p.first)
        }
        // Group index of every unknown face; small clusters keep their own index.
        val groupOf = HashMap<NativeFaceObservationId, Int>(state.faceCount * 2)
        val groups = ArrayList<MutableList<NativeFaceObservationId>>(clusters.size)
        for ((i, c) in clusters.withIndex()) {
            groups.add(c.members.toMutableList())
            for (m in c.members) groupOf[m] = i
        }
        val sums = Array(bigCount) { DoubleArray(dim) }
        val scratch = FloatArray(dim)
        for (i in 0 until bigCount) for (m in clusters[i].members) {
            state.faces.getValue(m).unitInto(scratch)
            val s = sums[i]
            for (d in 0 until dim) s[d] += scratch[d]
        }
        // Frozen unit centroids for step 1.
        val dirs = FloatArray(bigCount * dim)
        for (i in 0 until bigCount) {
            val n = norm(sums[i])
            if (n == 0.0) continue
            for (d in 0 until dim) dirs[i * dim + d] = (sums[i][d] / n).toFloat()
        }
        fun vetoed(face: NativeFaceObservationId, group: Int): Boolean =
            cannotLink[face]?.any { groupOf[it] == group } == true

        var moved = false
        val cut = policy.attachThreshold
        for (i in bigCount until clusters.size) {
            for (face in clusters[i].members) {
                state.faces.getValue(face).unitInto(scratch)
                var best = -1
                var bestSim = Float.NEGATIVE_INFINITY
                for (b in 0 until bigCount) {
                    val base = b * dim
                    var dot = 0f
                    for (d in 0 until dim) dot += scratch[d] * dirs[base + d]
                    // Strictly greater: ties keep the earlier (larger, then lower anchor) cluster.
                    if (dot > bestSim) { bestSim = dot; best = b }
                }
                if (best < 0 || bestSim < cut) continue
                if (vetoed(face, best)) continue
                groups[i].remove(face)
                groups[best].add(face)
                groupOf[face] = best
                val s = sums[best]
                for (d in 0 until dim) s[d] += scratch[d]
                moved = true
            }
        }

        // Step 2: union big clusters, best pair first, re-scored live.
        val parent = IntArray(bigCount) { it }
        fun find(x: Int): Int { var r = x; while (parent[r] != r) r = parent[r]; return r }
        data class Pair(val a: Int, val b: Int, val sim: Double)
        val pairs = ArrayList<Pair>()
        val norms = DoubleArray(bigCount) { norm(sums[it]) }
        for (a in 0 until bigCount) for (b in a + 1 until bigCount) {
            val sim = cosine(sums[a], norms[a], sums[b], norms[b])
            if (sim >= policy.mergeThreshold) pairs.add(Pair(a, b, sim))
        }
        pairs.sortWith(compareByDescending<Pair> { it.sim }.thenBy { it.a }.thenBy { it.b })
        for (p in pairs) {
            val ra = find(p.a)
            val rb = find(p.b)
            if (ra == rb) continue
            val sim = cosine(sums[ra], norm(sums[ra]), sums[rb], norm(sums[rb]))
            if (sim < policy.mergeThreshold) continue
            val (small, other) = if (groups[ra].size <= groups[rb].size) ra to rb else rb to ra
            if (groups[small].any { vetoed(it, other) }) continue
            for (m in groups[small]) groupOf[m] = other
            groups[other].addAll(groups[small])
            groups[small].clear()
            for (d in 0 until dim) sums[other][d] += sums[small][d]
            parent[small] = other
            moved = true
        }
        if (!moved) return state
        return restore(state.modelVersion, policy, state.faces.values,
            groups.filter { it.isNotEmpty() }, state.reviews)
    }

    private fun cosine(a: DoubleArray, na: Double, b: DoubleArray, nb: Double): Double {
        if (na == 0.0 || nb == 0.0) return Double.NEGATIVE_INFINITY
        var dot = 0.0
        for (i in a.indices) dot += a[i] * b[i]
        return dot / (na * nb)
    }

    /**
     * Cluster bookkeeping in dense slots so the hot loops scan flat arrays.
     *
     * Speed-ups over #409, all exact (they give the same states as #409):
     * - Each cluster's centroid norm is cached and refreshed only when the
     *   cluster changes, instead of being recomputed for every comparison.
     * - A float copy of each unit centroid feeds a cheap pre-filter. A pair
     *   whose float cosine is below a threshold by more than [FILTER_SLACK]
     *   is certainly below it in double too, so it is skipped; every pair
     *   that passes is scored with #409's double arithmetic.
     * - Scans are remembered. A slot's "scan" compares its centroid with every
     *   live slot; the near pairs (possible unions) are recorded on both
     *   sides. A new singleton's placement scan doubles as its first scan.
     *   When a dirty cluster is unioned later, a pair is re-tested only if one
     *   side changed since the other scanned it. Clusters changed since their
     *   last scan are kept in change order ([pendHead]) so they are found
     *   without walking every slot.
     * - Dirty clusters are kept in anchor order in a sorted map.
     * - #508: a one-face cluster keeps no double sum; its sum is its face's
     *   unit vector, read exactly as the sum would hold it (0.0 + u[i]). A
     *   double sum is allocated when a second face joins. Most clusters of a
     *   large library are such singletons (strangers), which saved about
     *   1 KB per stranger.
     */
    private class Work(
        private val dimension: Int,
        private val faces: Map<NativeFaceObservationId, FaceEmbedding>,
        /** How many of [faces] this is about, so how many clusters there can be. */
        private val count: Int,
        private val reviews: ClusterReviewFacts,
        private val policy: ClusterPolicy,
        private val outside: ((FaceSum) -> Unit)? = null
    ) {
        private val meanPair = policy.linkage == ClusterLinkage.MEAN_PAIR
        private val crowdWeight = policy.crowdWeight.toDouble()
        private val frameVeto = policy.sameFrameVeto
        private var capacity = 16
        /** Sum of the members' crowd values (MEAN_PAIR only). */
        private var crowdSums = DoubleArray(capacity)
        /**
         * Frame keys of the members, only for [ClusterPolicy.sameFrameVeto] and
         * only for a cluster of two or more faces: a singleton's key is its
         * face's (#508: most clusters of a large library are singletons).
         */
        private var frames = arrayOfNulls<FrameKeys>(capacity)
        /** [UNSURE_SIDE] and [GROUP_SIDE] of the members (SPLIT-2A, #233). */
        private var sides = IntArray(capacity)
        /** Sum of a cluster with two or more faces; null for a singleton. */
        private var sums = arrayOfNulls<DoubleArray>(capacity)
        /** The face of a singleton cluster; null for a larger one. */
        private var single = arrayOfNulls<FaceEmbedding>(capacity)
        private val decoded = FloatArray(dimension)
        private val faceUnit = FloatArray(dimension)
        // A clean restore needs norms for suggestions but never compares clusters.
        // Materialize directions only at the first scan. With 128 dimensions each
        // new page costs at most 128 KiB without copying any existing directions.
        private val directionPages = arrayOfNulls<FloatArray>((count + PAGE_SIZE - 1) / PAGE_SIZE)
        private var comparing = false
        private var norms = DoubleArray(capacity)
        private var members = arrayOfNulls<MutableList<NativeFaceObservationId>>(capacity)
        private var anchors = arrayOfNulls<String>(capacity)
        /** Logical time of the slot's last change; (slot, version) names one centroid. */
        private var version = LongArray(capacity)
        /** Logical time of the slot's last scan, valid only while >= its version. */
        private var scannedAt = LongArray(capacity)
        /** Near slots found by scans of or against this slot: (slot, version) pairs. */
        private var near = arrayOfNulls<LongList>(capacity)
        private var dirtyKey = arrayOfNulls<String>(capacity)
        private var seen = IntArray(capacity)
        private var seenStamp = 0
        /** Doubly linked list of live slots not scanned since their last change. */
        private var pendPrev = IntArray(capacity)
        private var pendNext = IntArray(capacity)
        private var pending = BooleanArray(capacity)
        private var pendHead = -1
        private var pendTail = -1
        private val freeSlots = IntList()
        private var live = IntArray(capacity)
        private var liveAt = IntArray(capacity)
        private var liveCount = 0
        private var slotCount = 0
        private var clock = 0L

        private val handleOf = FaceNumbers(count)
        private val dirty = java.util.TreeMap<String, Int>()
        private val probe = FloatArray(dimension)
        private val nearScratch = IntList()

        private val cannotLink: Map<NativeFaceObservationId, Set<NativeFaceObservationId>> =
            HashMap<NativeFaceObservationId, MutableSet<NativeFaceObservationId>>().also { m ->
                for (p in reviews.cannotLink) {
                    m.getOrPut(p.first) { HashSet() }.add(p.second)
                    m.getOrPut(p.second) { HashSet() }.add(p.first)
                }
            }

        fun isPlaced(face: NativeFaceObservationId) = face in handleOf

        fun containsCannotLinkPair(group: List<NativeFaceObservationId>): Boolean {
            if (cannotLink.isEmpty() || group.size < 2) return false
            val set = group.toHashSet()
            return group.any { f -> cannotLink[f]?.any { it in set } == true }
        }

        private fun allocate(): Int {
            if (freeSlots.size > 0) return freeSlots.pop()
            if (slotCount == capacity) grow()
            return slotCount++
        }

        private fun grow() {
            val c = capacity * 2
            crowdSums = crowdSums.copyOf(c)
            frames = frames.copyOf(c)
            sides = sides.copyOf(c)
            sums = sums.copyOf(c)
            single = single.copyOf(c)
            norms = norms.copyOf(c)
            members = members.copyOf(c)
            anchors = anchors.copyOf(c)
            version = version.copyOf(c)
            scannedAt = scannedAt.copyOf(c)
            near = near.copyOf(c)
            dirtyKey = dirtyKey.copyOf(c)
            seen = seen.copyOf(c)
            pendPrev = pendPrev.copyOf(c)
            pendNext = pendNext.copyOf(c)
            pending = pending.copyOf(c)
            live = live.copyOf(c)
            liveAt = liveAt.copyOf(c)
            capacity = c
        }

        fun newCluster(group: List<NativeFaceObservationId>, dirty: Boolean): Int {
            val h = allocate()
            if (group.size == 1) {
                single[h] = faces.getValue(group[0])
                sums[h] = null
            } else {
                val sum = DoubleArray(dimension)
                for (f in group) {
                    faces.getValue(f).unitInto(decoded)
                    for (i in 0 until dimension) sum[i] += decoded[i]
                }
                single[h] = null
                sums[h] = sum
            }
            for (f in group) handleOf[f] = h
            var crowd = 0.0
            for (f in group) crowd += faces.getValue(f).crowd
            crowdSums[h] = crowd
            frames[h] = if (!frameVeto || group.size == 1) null else FrameKeys(group.size).also { set ->
                for (f in group) set.add(faces.getValue(f).frame)
            }
            members[h] = group.toMutableList()
            sides[h] = group.fold(0) { all, f -> all or side(f) }
            anchors[h] = group.minOf { it.localHex }
            dirtyKey[h] = null
            live[liveCount] = h
            liveAt[h] = liveCount
            liveCount++
            changed(h)
            if (dirty) markDirty(h)
            return h
        }

        /** Refreshes the cached norm and any active direction cache after a change. */
        private fun changed(h: Int) {
            val sum = sums[h]
            var s = 0.0
            if (sum != null) {
                for (i in 0 until dimension) { val x = sum[i]; s += x * x }
            } else {
                single[h]!!.unitInto(decoded)
                for (i in 0 until dimension) { val x = decoded[i].toDouble(); s += x * x }
            }
            norms[h] = sqrt(s)
            if (comparing) writeDirection(h)
            version[h] = ++clock
            scannedAt[h] = -1
            near[h]?.clear()
            unpend(h)
            pend(h)
        }

        private fun prepareDirections() {
            if (comparing) return
            comparing = true
            for (k in 0 until liveCount) writeDirection(live[k])
        }

        private fun writeDirection(h: Int) {
            val page = h / PAGE_SIZE
            val dirs = directionPages[page] ?: FloatArray(
                minOf(PAGE_SIZE, count - page * PAGE_SIZE) * dimension
            ).also { directionPages[page] = it }
            val base = (h % PAGE_SIZE) * dimension
            val sum = sumOf(h, sumScratchA)
            val n = norms[h]
            for (i in 0 until dimension) {
                dirs[base + i] = if (n == 0.0) 0f else (sum[i] / n).toFloat()
            }
        }

        private fun release(h: Int) {
            val at = liveAt[h]
            val last = live[--liveCount]
            live[at] = last
            liveAt[last] = at
            members[h] = null
            frames[h] = null
            anchors[h] = null
            near[h] = null
            sums[h] = null
            single[h] = null
            version[h] = ++clock
            scannedAt[h] = -1
            unpend(h)
            freeSlots.add(h)
        }

        private fun pend(h: Int) {
            pending[h] = true
            pendPrev[h] = pendTail
            pendNext[h] = -1
            if (pendTail >= 0) pendNext[pendTail] = h else pendHead = h
            pendTail = h
        }

        private fun unpend(h: Int) {
            if (!pending[h]) return
            pending[h] = false
            val p = pendPrev[h]
            val n = pendNext[h]
            if (p >= 0) pendNext[p] = n else pendHead = n
            if (n >= 0) pendPrev[n] = p else pendTail = p
        }

        private fun markDirty(h: Int) {
            val key = dirtyKey[h]
            if (key != null) dirty.remove(key)
            val a = anchors[h]!!
            dirty[a] = h
            dirtyKey[h] = a
        }

        private fun clearDirty(h: Int) {
            val key = dirtyKey[h] ?: return
            dirty.remove(key)
            dirtyKey[h] = null
        }

        /** Float cosine between [probe] and slot [o]'s unit centroid. */
        private fun approx(o: Int): Float {
            val dirs = directionPages[o / PAGE_SIZE]!!
            val base = (o % PAGE_SIZE) * dimension
            var a0 = 0f; var a1 = 0f; var a2 = 0f; var a3 = 0f
            var i = 0
            val end4 = dimension - 3
            while (i < end4) {
                a0 += probe[i] * dirs[base + i]
                a1 += probe[i + 1] * dirs[base + i + 1]
                a2 += probe[i + 2] * dirs[base + i + 2]
                a3 += probe[i + 3] * dirs[base + i + 3]
                i += 4
            }
            while (i < dimension) { a0 += probe[i] * dirs[base + i]; i++ }
            return (a0 + a1) + (a2 + a3)
        }

        /** Slot [h]'s sum as #409 holds it: a double sum, or a singleton's unit. */
        private fun sumOf(h: Int, out: DoubleArray): DoubleArray {
            sums[h]?.let { return it }
            single[h]!!.unitInto(decoded)
            for (i in 0 until dimension) out[i] = decoded[i].toDouble()
            return out
        }
        private val sumScratchA = DoubleArray(dimension)
        private val sumScratchB = DoubleArray(dimension)

        /**
         * A unit face vector against slot [o]: #409's cosine to the centroid
         * sum, or under [ClusterLinkage.MEAN_PAIR] the mean cosine to the
         * members minus the crowd term. The mean is `dot / count`; since
         * `|sum| <= count` it never exceeds the cosine when that is positive,
         * and the crowd term only lowers it, so the float pre-filter on the
         * centroid cosine stays a safe upper bound for both linkages.
         */
        private fun exactFace(unit: FloatArray, o: Int, crowd: Float = 0f): Double {
            val n = norms[o]
            if (n == 0.0) return Double.NEGATIVE_INFINITY
            val sum = sumOf(o, sumScratchA)
            var dot = 0.0
            for (i in 0 until dimension) dot += unit[i] * sum[i]
            if (!meanPair) return dot / n
            val count = members[o]!!.size
            return dot / count - crowdWeight * (crowd + crowdSums[o] / count) / 2
        }

        /** Two slots: #409's cosine between the centroid sums, or the MEAN_PAIR score (see [exactFace]). */
        private fun exactPair(a: Int, b: Int): Double {
            val na = norms[a]
            val nb = norms[b]
            if (na == 0.0 || nb == 0.0) return Double.NEGATIVE_INFINITY
            val sa = sumOf(a, sumScratchA)
            val sb = sumOf(b, sumScratchB)
            var dot = 0.0
            for (i in 0 until dimension) dot += sa[i] * sb[i]
            if (!meanPair) return dot / (na * nb)
            val ca = members[a]!!.size
            val cb = members[b]!!.size
            return dot / (ca.toDouble() * cb) -
                crowdWeight * (crowdSums[a] / ca + crowdSums[b] / cb) / 2
        }

        /** The cut a face must reach against slot [o]: the group cut once [o] is big enough. */
        private fun joinCutFor(o: Int, policy: ClusterPolicy): Float =
            if (policy.groupMinSize > 0 && members[o]!!.size >= policy.groupMinSize) policy.groupThreshold
            else policy.joinThreshold

        /** The cut for unioning [a] and [b]: the group cut only when both are big enough. */
        private fun mergeCutFor(a: Int, b: Int, policy: ClusterPolicy): Float =
            if (policy.groupMinSize > 0 && members[a]!!.size >= policy.groupMinSize &&
                members[b]!!.size >= policy.groupMinSize) minOf(policy.groupThreshold, policy.mergeThreshold)
            else policy.mergeThreshold

        /** Slot [h]'s own double sum, allocated from its singleton face if needed. */
        private fun ownSum(h: Int): DoubleArray {
            sums[h]?.let { return it }
            val sum = DoubleArray(dimension)
            single[h]!!.unitInto(decoded)
            for (i in 0 until dimension) sum[i] += decoded[i]
            sums[h] = sum
            single[h] = null
            return sum
        }

        fun place(face: FaceEmbedding, policy: ClusterPolicy) {
            prepareDirections()
            val unit = faceUnit
            face.unitInto(unit)
            unit.copyInto(probe)
            val lowJoin = if (policy.groupMinSize > 0) minOf(policy.joinThreshold, policy.groupThreshold)
                else policy.joinThreshold
            val lowMerge = if (policy.groupMinSize > 0) minOf(policy.mergeThreshold, policy.groupThreshold)
                else policy.mergeThreshold
            val joinCut = lowJoin - FILTER_SLACK
            val mergeCut = lowMerge - FILTER_SLACK
            var best = -1
            var bestSim = Double.NEGATIVE_INFINITY
            var secondSim = Double.NEGATIVE_INFINITY
            for (k in 0 until liveCount) {
                val h = live[k]
                val a = approx(h)
                if (a >= mergeCut) nearScratch.add(h)
                if (a < joinCut) continue
                val sim = exactFace(unit, h, face.crowd)
                if (sim < joinCutFor(h, policy)) continue
                if (vetoes(face.observation, h) || heldApart(side(face.observation), sides[h])) continue
                if (frameVeto && face.frame != 0L && hasFrame(h, face.frame)) continue
                if (sim > bestSim || (sim == bestSim && anchorLess(h, best))) {
                    if (best >= 0) secondSim = maxOf(secondSim, bestSim)
                    best = h; bestSim = sim
                } else if (sim > secondSim) {
                    secondSim = sim
                }
            }
            val ambiguous = best >= 0 && bestSim - secondSim < policy.ambiguityMargin
            if (best < 0 || ambiguous) {
                // The new singleton's centroid is this face (up to float
                // rounding, far inside FILTER_SLACK), so this scan is also its
                // union scan against every slot alive now.
                val h = newCluster(listOf(face.observation), dirty = true)
                finishScan(h)
                return
            }
            nearScratch.clear()
            members[best]!!.add(face.observation)
            sides[best] = sides[best] or side(face.observation)
            crowdSums[best] += face.crowd
            if (frameVeto) ownFrames(best).add(face.frame)
            val sum = ownSum(best)
            for (i in 0 until dimension) sum[i] += unit[i]
            handleOf[face.observation] = best
            if (face.observation.localHex < anchors[best]!!) anchors[best] = face.observation.localHex
            changed(best)
            markDirty(best)
        }

        /**
         * Slot [h] has just been compared with every other live slot, and
         * [nearScratch] holds the near ones: mark it scanned and record each
         * near pair on both sides.
         */
        private fun finishScan(h: Int) {
            scannedAt[h] = clock
            unpend(h)
            val mine = near[h] ?: LongList().also { near[h] = it }
            val vh = version[h]
            for (j in 0 until nearScratch.size) {
                val o = nearScratch[j]
                if (o == h) continue
                mine.add(o.toLong()); mine.add(version[o])
                val theirs = near[o] ?: LongList().also { near[o] = it }
                theirs.add(h.toLong()); theirs.add(vh)
            }
            nearScratch.clear()
        }

        /**
         * Collects into [nearScratch] every slot that might reach [cut] against
         * slot [h], each once. If [h] is unchanged since its last scan, only
         * its recorded near pairs and the slots changed since that scan need
         * checking; any other slot either was in that scan or has scanned
         * [h] since, and recorded the pair if it was near.
         */
        private fun candidates(h: Int, cut: Float): Boolean {
            val dirs = directionPages[h / PAGE_SIZE]!!
            val hBase = (h % PAGE_SIZE) * dimension
            for (i in 0 until dimension) probe[i] = dirs[hBase + i]
            val since = scannedAt[h]
            if (since < 0 || since < version[h]) {
                outside?.invoke(faceSum(h))
                for (k in 0 until liveCount) {
                    val o = live[k]
                    if (o != h && approx(o) >= cut) nearScratch.add(o)
                }
                return true // a fresh scan, to be recorded
            }
            val stamp = ++seenStamp
            seen[h] = stamp
            val list = near[h]
            if (list != null) {
                var j = 0
                while (j < list.size) {
                    val o = list[j].toInt()
                    if (members[o] != null && version[o] == list[j + 1] && seen[o] != stamp) {
                        seen[o] = stamp
                        nearScratch.add(o)
                    }
                    j += 2
                }
            }
            var o = pendTail
            while (o >= 0 && version[o] > since) {
                if (seen[o] != stamp) {
                    seen[o] = stamp
                    if (approx(o) >= cut) nearScratch.add(o)
                }
                o = pendPrev[o]
            }
            return false
        }

        private fun faceSum(h: Int): FaceSum {
            val sum = sumOf(h, sumScratchA)
            val count = members[h]!!.size
            return FaceSum(FloatArray(dimension) { sum[it].toFloat() }, (crowdSums[h] / count).toFloat(), count)
        }

        /** Union dirty clusters with their best partner until nothing changes. */
        fun mergeDirty(policy: ClusterPolicy) {
            if (dirty.isEmpty()) return
            prepareDirections()
            val mergeCut = (if (policy.groupMinSize > 0) minOf(policy.mergeThreshold, policy.groupThreshold)
                else policy.mergeThreshold) - FILTER_SLACK
            while (dirty.isNotEmpty()) {
                val h = dirty.pollFirstEntry()!!.value
                dirtyKey[h] = null
                val fresh = candidates(h, mergeCut)
                var partner = -1
                var partnerSim = Double.NEGATIVE_INFINITY
                var secondSim = Double.NEGATIVE_INFINITY
                for (j in 0 until nearScratch.size) {
                    val o = nearScratch[j]
                    val sim = exactPair(h, o)
                    if (sim < mergeCutFor(h, o, policy)) continue
                    if (sim <= secondSim) continue
                    if (clustersVeto(h, o)) continue
                    if (sim > partnerSim || (sim == partnerSim && anchorLess(o, partner))) {
                        secondSim = maxOf(secondSim, partnerSim)
                        partner = o; partnerSim = sim
                    } else {
                        secondSim = sim
                    }
                }
                if (fresh) finishScan(h) else nearScratch.clear()
                // Same ambiguity rule as joining: a cluster that resembles two
                // others about equally is left alone rather than bridging them.
                if (partner < 0 || partnerSim - secondSim < policy.ambiguityMargin) continue
                absorb(into = h, from = partner)
                markDirty(h)
            }
        }

        private fun absorb(into: Int, from: Int) {
            clearDirty(from)
            val moved = members[from]!!
            for (f in moved) handleOf[f] = into
            members[into]!!.addAll(moved)
            sides[into] = sides[into] or sides[from]
            crowdSums[into] += crowdSums[from]
            if (frameVeto) {
                val target = ownFrames(into)
                val set = frames[from]
                if (set != null) target.addAll(set)
                else target.add(single[from]!!.frame)
            }
            val target = ownSum(into)
            val source = sumOf(from, sumScratchA)
            for (i in 0 until dimension) target[i] += source[i]
            val movedAnchor = anchors[from]!!
            if (movedAnchor < anchors[into]!!) anchors[into] = movedAnchor
            release(from)
            changed(into)
        }

        /**
         * A human said [a] and [b] are one person: union their clusters,
         * unless a "not the same person" fact stands between any two of
         * their faces. Scores and the same-picture rule do not apply to a
         * human answer. Faces that are confirmed or gone are skipped.
         */
        fun link(a: NativeFaceObservationId, b: NativeFaceObservationId) {
            val ha = handleOf[a]
            val hb = handleOf[b]
            if (ha == FaceNumbers.NONE || hb == FaceNumbers.NONE) return
            if (ha == hb) return
            // "Not the same person" and two faces in one picture both beat a
            // stored yes: it is replayed on every publication, and a face
            // scanned later may put the two groups in the same picture.
            if (clustersVeto(ha, hb)) return
            val small = if (members[ha]!!.size <= members[hb]!!.size) ha else hb
            val other = if (small == ha) hb else ha
            absorb(into = other, from = small)
            markDirty(other)
        }

        private fun vetoes(face: NativeFaceObservationId, h: Int): Boolean =
            cannotLink[face]?.any { handleOf[it] == h } == true

        /**
         * SPLIT-2A (#233): a face the owner was Unsure about, or one of a group
         * a split made. [ClusterReviewFacts.unsure] ends with the answer that
         * joins the two, so that answer is not held back here.
         */
        private fun side(face: NativeFaceObservationId): Int = when {
            reviews.unsure.isEmpty() || face !in reviews.placed -> 0
            face in reviews.unsure -> UNSURE_SIDE
            reviews.placed[face] == null -> GROUP_SIDE
            else -> 0
        }

        private fun heldApart(a: Int, b: Int): Boolean =
            a and UNSURE_SIDE != 0 && b and GROUP_SIDE != 0 ||
                a and GROUP_SIDE != 0 && b and UNSURE_SIDE != 0

        private fun clustersVeto(a: Int, b: Int): Boolean {
            if (heldApart(sides[a], sides[b])) return true
            val small = if (members[a]!!.size <= members[b]!!.size) a else b
            val other = if (small == a) b else a
            if (frameVeto) {
                val set = frames[small]
                if (set == null) {
                    val key = single[small]!!.frame
                    if (key != 0L && hasFrame(other, key)) return true
                } else if (set.any { hasFrame(other, it) }) return true
            }
            return members[small]!!.any { vetoes(it, other) }
        }

        private fun hasFrame(h: Int, key: Long): Boolean =
            frames[h]?.contains(key) ?: (single[h]!!.frame == key)

        /** Slot [h]'s own frame set, allocated from its singleton face if needed (before [ownSum]). */
        private fun ownFrames(h: Int): FrameKeys {
            frames[h]?.let { return it }
            val set = FrameKeys(2)
            single[h]?.let { set.add(it.frame) }
            frames[h] = set
            return set
        }

        private fun anchorLess(a: Int, b: Int): Boolean = b < 0 || anchors[a]!! < anchors[b]!!

        fun groups(): List<List<NativeFaceObservationId>> = List(liveCount) { members[live[it]]!! }

        fun export(policy: ClusterPolicy): List<UnknownFaceCluster> {
            val suggestions = Suggestions(faces, reviews, dimension, policy)
            val out = ArrayList<UnknownFaceCluster>(liveCount)
            for (k in 0 until liveCount) {
                val h = live[k]
                val sorted = members[h]!!.sortedBy { it.localHex }
                out.add(UnknownFaceCluster(FaceClusterId(sorted.first()), sorted,
                    suggestions.of(sorted, sumOf(h, sumScratchA), norms[h])))
            }
            out.sortWith(LARGEST_FIRST)
            return out
        }
    }

    /** The named person an unnamed group resembles enough to ask about ([PersonSuggestion]). */
    internal class Suggestions(
        faces: Map<NativeFaceObservationId, FaceEmbedding>, reviews: ClusterReviewFacts,
        private val dimension: Int, private val policy: ClusterPolicy
    ) {
        private val personKeys: Array<PersonKey>
        private val personSums: Array<DoubleArray>
        private val personNorms: DoubleArray
        /** The people a human answer keeps a face away from. */
        private val rejectedBy = HashMap<NativeFaceObservationId, MutableSet<PersonKey>>()

        init {
            val people = HashMap<PersonKey, DoubleArray>()
            reviews.confirmed.eachFace { face, person ->
                faces[face]?.let { addInto(people.getOrPut(person) { DoubleArray(dimension) }, it.unit) }
            }
            personKeys = people.keys.toTypedArray()
            personSums = Array(personKeys.size) { people.getValue(personKeys[it]) }
            personNorms = DoubleArray(personKeys.size) { norm(personSums[it]) }
            fun rejects(face: NativeFaceObservationId, person: PersonKey) {
                rejectedBy.getOrPut(face) { HashSet() }.add(person)
            }
            for (r in reviews.rejectedPeople) rejects(r.observation, r.person)
            for (p in reviews.cannotLink) {
                if (p.second in faces) reviews.confirmed[p.second]?.let { rejects(p.first, it) }
                if (p.first in faces) reviews.confirmed[p.first]?.let { rejects(p.second, it) }
            }
        }

        /** The unnamed group of [faces], with its suggestion. */
        fun cluster(faces: List<FaceEmbedding>): UnknownFaceCluster =
            cluster(faces, DoubleArray(dimension), FloatArray(dimension))

        /** [cluster] of each of [groups], over all cores (#2389): every group is held against every person. */
        fun clusters(groups: Collection<List<FaceEmbedding>>): MutableList<UnknownFaceCluster> {
            val all = groups as? List ?: groups.toList()
            val made = arrayOfNulls<UnknownFaceCluster>(all.size)
            IntStream.range(0, (all.size + CLUSTERS_AT_ONCE - 1) / CLUSTERS_AT_ONCE).parallel().forEach { part ->
                val sum = DoubleArray(dimension)
                val unit = FloatArray(dimension)
                for (i in part * CLUSTERS_AT_ONCE until minOf(all.size, (part + 1) * CLUSTERS_AT_ONCE))
                    made[i] = cluster(all[i], sum, unit)
            }
            return made.mapTo(ArrayList(made.size)) { it!! }
        }

        private fun cluster(faces: List<FaceEmbedding>, sum: DoubleArray, unit: FloatArray): UnknownFaceCluster {
            val sorted = if (faces.size == 1) faces else faces.sortedBy { it.observation.localHex }
            // In this order, as [restore] adds them: the last bits of a sum depend on it.
            sum.fill(0.0)
            for (face in sorted) { face.unitInto(unit); addInto(sum, unit) }
            val members = sorted.map { it.observation }
            return UnknownFaceCluster(FaceClusterId(members.first()), members, of(members, sum, norm(sum))).also {
                if (sorted.size > 1) it.sum = SmallSum.of(sum, sorted)
            }
        }

        fun of(members: List<NativeFaceObservationId>, sum: DoubleArray, na: Double): PersonSuggestion? {
            if (personKeys.isEmpty()) return null
            val rejected = HashSet<PersonKey>()
            if (rejectedBy.isNotEmpty()) for (f in members) rejectedBy[f]?.let(rejected::addAll)
            var best: PersonKey? = null
            var bestSim = Double.NEGATIVE_INFINITY
            var secondSim = Double.NEGATIVE_INFINITY
            for (p in personKeys.indices) {
                val person = personKeys[p]
                if (person in rejected) continue
                val nb = personNorms[p]
                val sim = if (na == 0.0 || nb == 0.0) {
                    Double.NEGATIVE_INFINITY
                } else {
                    val pSum = personSums[p]
                    var dot = 0.0
                    for (i in 0 until dimension) dot += sum[i] * pSum[i]
                    dot / (na * nb)
                }
                // A zero-norm centroid (cancelling vectors) has no direction.
                if (!sim.isFinite()) continue
                val current = best
                if (current == null || sim > bestSim ||
                    (sim == bestSim && person.value < current.value)) {
                    secondSim = maxOf(secondSim, bestSim)
                    best = person; bestSim = sim
                } else if (sim > secondSim) {
                    secondSim = sim
                }
            }
            if (best == null || bestSim < policy.suggestThreshold) return null
            if (bestSim - secondSim < policy.suggestMargin) return null
            return PersonSuggestion(best, bestSim.toFloat())
        }
    }

    /**
     * How far a float cosine may sit below a threshold and still be scored
     * exactly. Float error on a dot of unit vectors is about dim * 6e-8
     * (under 1e-4 at the 1,024-d maximum), so 1e-3 is a wide safety margin.
     */
    internal const val FILTER_SLACK = 1e-3f
    private const val UNSURE_SIDE = 1
    private const val GROUP_SIDE = 2
    private const val PAGE_SIZE = 256
    private const val CLUSTERS_AT_ONCE = 64

    private fun addInto(sum: DoubleArray, unit: FloatArray) {
        for (i in sum.indices) sum[i] += unit[i]
    }

    private fun norm(v: DoubleArray): Double {
        var s = 0.0
        for (x in v) s += x * x
        return sqrt(s)
    }
}

private class IntList {
    private var a = IntArray(16)
    var size = 0
        private set
    fun add(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun pop(): Int = a[--size]
    fun clear() { size = 0 }
}

private class LongList {
    private var a = LongArray(8)
    var size = 0
        private set
    fun add(v: Long) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun clear() { size = 0 }
}
