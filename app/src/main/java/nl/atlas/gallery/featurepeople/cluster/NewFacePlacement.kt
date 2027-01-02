package nl.atlas.gallery.featurepeople.cluster

import nl.atlas.gallery.featureface.NativeFaceObservationId

/**
 * #2380: all that [ClusterLinkage.MEAN_PAIR] reads of some faces when it compares them with others: the
 * sum of their unit vectors, their mean [FaceEmbedding.crowd] and how many they are.
 */
internal class FaceSum(val vector: FloatArray, val crowd: Float, val faces: Int) {
    companion object {
        fun of(faces: List<FaceEmbedding>, dimension: Int): FaceSum {
            val sum = DoubleArray(dimension)
            val unit = FloatArray(dimension)
            var crowd = 0.0
            for (face in faces) {
                face.unitInto(unit)
                for (i in 0 until dimension) sum[i] += unit[i]
                crowd += face.crowd
            }
            return FaceSum(FloatArray(dimension) { sum[it].toFloat() }, (crowd / faces.size).toFloat(), faces.size)
        }
    }
}

/** The [FaceSum] of every unnamed group, in flat arrays: a large library has tens of thousands. */
internal class GroupSums(capacity: Int, private val dimension: Int) {
    private var anchors = arrayOfNulls<String>(capacity)
    private var vectors = FloatArray(capacity * dimension)
    private var crowds = FloatArray(capacity)
    private var sizes = IntArray(capacity)
    var size = 0
        private set

    fun add(anchor: String, sum: FaceSum) {
        if (size == anchors.size) {
            val more = maxOf(16, size + size / 2)
            anchors = anchors.copyOf(more)
            vectors = vectors.copyOf(more * dimension)
            crowds = crowds.copyOf(more)
            sizes = sizes.copyOf(more)
        }
        anchors[size] = anchor
        sum.vector.copyInto(vectors, size * dimension)
        crowds[size] = sum.crowd
        sizes[size] = sum.faces
        size++
    }

    fun anchor(group: Int): String = anchors[group]!!
    fun faces(group: Int): Int = sizes[group]

    /**
     * [found] gets every group that may reach the cut [policy] sets against [probe]: to be joined with it
     * or, with [joining], to take it in as a new face. Stored sums are rounded, so one that is short of the
     * cut by less than that counts too; [FaceClusterer] then compares the faces themselves.
     */
    fun near(probe: FaceSum, joining: Boolean, policy: ClusterPolicy, found: (Int) -> Unit) {
        val vector = probe.vector
        for (group in 0 until size) {
            val cut = cut(policy, probe.faces, sizes[group], joining)
            val base = group * dimension
            var a0 = 0f; var a1 = 0f; var a2 = 0f; var a3 = 0f
            var i = 0
            while (i < dimension - 3) {
                a0 += vector[i] * vectors[base + i]
                a1 += vector[i + 1] * vectors[base + i + 1]
                a2 += vector[i + 2] * vectors[base + i + 2]
                a3 += vector[i + 3] * vectors[base + i + 3]
                i += 4
            }
            while (i < dimension) { a0 += vector[i] * vectors[base + i]; i++ }
            val mean = ((a0 + a1) + (a2 + a3)) / (probe.faces.toFloat() * sizes[group])
            val score = mean - policy.crowdWeight * (probe.crowd + crowds[group]) / 2f
            if (score >= cut - FaceClusterer.FILTER_SLACK) found(group)
        }
    }

    companion object {
        /** The lowest score at which [faces] can be joined with a group of [size] or, with [joining], be taken in. */
        fun cut(policy: ClusterPolicy, faces: Int, size: Int, joining: Boolean): Float {
            val large = policy.groupMinSize > 0 && size >= policy.groupMinSize
            var cut = policy.mergeThreshold
            if (large && faces >= policy.groupMinSize) cut = minOf(cut, policy.groupThreshold)
            if (joining) cut = minOf(cut, if (large) policy.groupThreshold else policy.joinThreshold)
            return cut
        }
    }
}

/**
 * #2380: puts a few new faces into a grouped library without the faces of the groups they do not touch.
 *
 * [FaceClusterer.update] compares a new face with every group, and a group that changed with every other
 * one; the groups that come near neither stay as they are. Which ones may come near is known from their
 * [FaceSum]s alone. So this runs the same update on the groups near a new face, and once more with those
 * that a changed group came near, until there are none left out. The outcome is that of the update of
 * the whole library.
 *
 * That holds for a library at rest: one that an update made, with nothing but new faces since. Such an
 * update moves nothing by itself, so all that changes comes from the new faces.
 */
internal object NewFacePlacement {
    /** Rounds in which changed groups reach others; one more every time groups are joined in a chain. */
    const val MAX_ROUNDS = 24

    /** The groups that were read, [before] and [after]; the new faces matched to a person are in [after]. */
    class Placed(val before: FaceClusterState, val after: FaceClusterState)

    /**
     * [facts] are the review facts without the confirmed faces, which are in no group; [examples] stand
     * for those. [read] gives the faces of a group by its anchor and how many its sum was made of, or null
     * when it has others. Null: that, or not done in [MAX_ROUNDS]; place them with the whole library.
     */
    fun place(
        modelVersion: String, policy: ClusterPolicy, dimension: Int, groups: GroupSums,
        examples: Map<PersonKey, FaceSum>, facts: ClusterReviewFacts, added: List<FaceEmbedding>,
        read: (String, Int) -> List<FaceEmbedding>?
    ): Placed? {
        require(policy.linkage == ClusterLinkage.MEAN_PAIR && policy.attachMinSize == 0 &&
            facts.confirmed.isEmpty()) { "Only the mean of a group is known here" }
        val new = FaceTable(added.size)
        for (face in added) require(new.add(face)) { "Duplicate face observation" }
        val matched = PersonMatcher.matchNew(examples, new, dimension, policy)
        val unnamed = added.filter { it.observation !in matched }

        val inside = LinkedHashMap<Int, List<FaceEmbedding>>()
        var reached = LinkedHashSet<Int>()
        for (face in unnamed) {
            groups.near(FaceSum(face.unit, face.crowd, 1), joining = true, policy) { reached += it }
        }
        repeat(MAX_ROUNDS) {
            for (group in reached) inside[group] = read(groups.anchor(group), groups.faces(group)) ?: return null
            reached = LinkedHashSet()
            val before = state(modelVersion, policy, dimension, inside.values, facts)
            val after = FaceClusterer.updateSome(before, unnamed) { changed ->
                groups.near(changed, joining = false, policy) { if (it !in inside) reached += it }
            }
            if (reached.isEmpty()) return Placed(before, withMatched(MixedGroupMarks.carry(before, after), new, matched))
        }
        return null
    }

    private fun state(
        modelVersion: String, policy: ClusterPolicy, dimension: Int,
        groups: Collection<List<FaceEmbedding>>, facts: ClusterReviewFacts
    ): FaceClusterState {
        val faces = FaceTable(groups.sumOf { it.size })
        val clusters = groups.map { group ->
            for (face in group) require(faces.add(face)) { "Face in two clusters" }
            val members = group.map { it.observation }.sortedBy { it.localHex }
            UnknownFaceCluster(FaceClusterId(members.first()), members, null)
        }
        return FaceClusterState(modelVersion, dimension, policy, faces, clusters, facts)
    }

    private fun withMatched(
        state: FaceClusterState, new: Map<NativeFaceObservationId, FaceEmbedding>,
        matched: Map<NativeFaceObservationId, PersonMatch>
    ): FaceClusterState {
        if (matched.isEmpty()) return state
        val faces = FaceTable.copyOf(state.faces, more = matched.size)
        for (face in matched.keys) faces.add(new.getValue(face))
        return FaceClusterState(state.modelVersion, state.dimension, state.policy, faces,
            state.unknownClusters, state.reviews, matched)
    }
}

/**
 * #2389: what a [NewFacePlacement] changed, so that a state from before it can follow without reading the
 * library again ([FaceClusterer.follow]). Holds the new faces only: the groups are told by their anchors.
 */
internal class PlacedFaces private constructor(
    val new: List<FaceEmbedding>, val groups: List<Group>,
    val matched: Map<NativeFaceObservationId, PersonMatch>, val mixedGroups: Set<MixedGroup>
) {
    /** A group with new faces or made of others: all of those with [anchors] before it, and [new]. */
    class Group(val anchors: List<NativeFaceObservationId>, val new: List<NativeFaceObservationId>)

    companion object {
        /** Null when a group lost a face, which a placement does not do. */
        fun of(placed: NewFacePlacement.Placed): PlacedFaces? {
            val before = placed.before
            val after = placed.after
            val old = before.unknownClusters.associateBy { it.id }
            val groups = after.unknownClusters.mapNotNull { group ->
                val (known, new) = group.members.partition { it in before }
                val from = known.mapTo(LinkedHashSet()) { before.clusterOf(it) ?: return null }.map { old.getValue(it) }
                if (from.sumOf { it.members.size } != known.size) return null
                if (from.size == 1 && new.isEmpty()) null else Group(from.map { it.id.anchor }, new)
            }
            return PlacedFaces(after.faces.values.filter { it.observation !in before }, groups, after.matched,
                after.reviews.mixedGroups)
        }
    }
}
