package nl.atlas.gallery.featurepeople.cluster

import nl.atlas.gallery.featureface.NativeFaceObservationId
import kotlin.math.sqrt

/**
 * #2392: the sum of a group's unit vectors in a fifth of the room of a [FaceSum]: whole numbers of a step of its
 * own, with how far that is from the sum itself. Enough to tell which groups are nowhere near something.
 */
internal class SmallSum private constructor(
    val steps: ByteArray, val step: Float, /** The length of the difference with the sum. */ val off: Float,
    /** The length of the sum. */ val length: Float, /** Mean [FaceEmbedding.crowd]. */ val crowd: Float
) {
    companion object {
        fun of(sum: DoubleArray, faces: List<FaceEmbedding>): SmallSum {
            var most = 0.0
            var square = 0.0
            for (x in sum) { most = maxOf(most, Math.abs(x)); square += x * x }
            val step = (most / 127).toFloat()
            var off = 0.0
            val steps = ByteArray(sum.size) { i ->
                val n = if (step == 0f) 0 else Math.round(sum[i] / step).toInt().coerceIn(-127, 127)
                val left = sum[i] - n.toDouble() * step
                off += left * left
                n.toByte()
            }
            var crowd = 0.0
            for (face in faces) crowd += face.crowd
            return SmallSum(steps, step, sqrt(off).toFloat(), sqrt(square).toFloat(), (crowd / faces.size).toFloat())
        }
    }
}

/** What an answer says otherwise than the facts before it. */
private class ChangedFacts(before: ClusterReviewFacts, after: ClusterReviewFacts) {
    /** The people who gained or lost a confirmed face. */
    val people = HashSet<PersonKey>()
    /** The faces a fact names that came, went or says something else. */
    val faces = HashSet<NativeFaceObservationId>()
    /** Pairs that are two people since. */
    val apart = ArrayList<FacePair>()

    init {
        fun owners(some: Map<NativeFaceObservationId, PersonKey>, other: Map<NativeFaceObservationId, PersonKey>) {
            ConfirmedFaces.of(some).eachOtherThan(other) { face, person -> faces += face; people += person }
        }
        owners(before.confirmed, after.confirmed)
        owners(after.confirmed, before.confirmed)
        fun placed(some: Map<NativeFaceObservationId, PersonKey?>, other: Map<NativeFaceObservationId, PersonKey?>) {
            for ((face, person) in some) if (face !in other || other[face] != person) faces += face
        }
        placed(before.placed, after.placed)
        placed(after.placed, before.placed)
        for (r in before.rejectedPeople) if (r !in after.rejectedPeople) faces += r.observation
        for (r in after.rejectedPeople) if (r !in before.rejectedPeople) faces += r.observation
        fun pairs(some: Set<FacePair>, other: Set<FacePair>, new: Boolean) {
            for (pair in some) if (pair !in other) {
                faces += pair.first
                faces += pair.second
                if (new) apart += pair
            }
        }
        pairs(before.cannotLink, after.cannotLink, new = false)
        pairs(after.cannotLink, before.cannotLink, new = true)
    }
}

/**
 * #2392: [FaceClusterer.update] for an answer about a library that is as that update left it, without working out
 * again what the answer cannot change. A match can only change for a face the answer names, for one that is near a
 * person who gained or lost a confirmed face, and for the others in the same picture. A group only when it loses a
 * face, takes one in, holds two faces that are two people since, is joined with another by the owner, or comes near
 * a group that does; those are regrouped as [NewFacePlacement] does it. The outcome is that of the whole update.
 */
internal object AnswerPlacement {

    /** Null when that is not known of [state], or it is not done in [NewFacePlacement.MAX_ROUNDS]. */
    fun place(
        state: FaceClusterState, reviews: ClusterReviewFacts,
        approvedUnknownGroups: List<List<NativeFaceObservationId>>
    ): FaceClusterState? {
        val policy = state.policy
        if (!state.settled || policy.linkage != ClusterLinkage.MEAN_PAIR || policy.personMatchFloor <= 0f) return null
        val changed = ChangedFacts(state.reviews, reviews)
        val matched = PersonMatcher.answered(state.matched, state.faces, state.reviews, reviews,
            changed.faces, changed.people, state.dimension, policy)

        // The faces that leave their group, and those that need one.
        val leaving = HashSet<String>()
        for (group in approvedUnknownGroups) for (face in group) leaving += face.localHex
        val alone = ArrayList<NativeFaceObservationId>()
        fun unnamed(face: NativeFaceObservationId) = face in state.faces && face !in reviews.confirmed && face !in matched
        for (face in changed.faces) if (face in reviews.confirmed && face !in state.reviews.confirmed) leaving += face.localHex
        ConfirmedFaces.of(state.reviews.confirmed).eachOtherThan(reviews.confirmed) { face, _ ->
            if (unnamed(face)) alone += face
        }
        if (matched !== state.matched) {
            for (face in matched.keys) if (face !in state.matched) leaving += face.localHex
            for (face in state.matched.keys) if (face !in state.reviews.confirmed && unnamed(face)) alone += face
        }

        // Where the faces that something is said about are.
        val groups = state.unknownClusters
        val groupOf = HashMap<String, Int>()
        for (hex in leaving) groupOf[hex] = NONE
        for (face in changed.faces) groupOf[face.localHex] = NONE
        for (pair in reviews.sameUnknown) { groupOf[pair.first.localHex] = NONE; groupOf[pair.second.localHex] = NONE }
        val inside = LinkedHashSet<Int>()
        val asked = BooleanArray(groups.size)
        for ((i, group) in groups.withIndex()) for (face in group.members) {
            if (groupOf.replace(face.localHex, i) == null) continue
            if (face.localHex in leaving) inside += i
            if (face in changed.faces) asked[i] = true
        }
        fun at(face: NativeFaceObservationId) = groupOf[face.localHex] ?: NONE
        // A group that is not one person falls apart, and each of its faces looks for another.
        val placing = LinkedHashSet(alone)
        for (pair in changed.apart) at(pair.first).takeIf { it != NONE && it == at(pair.second) }?.let { group ->
            inside += group
            placing += groups[group].members
        }
        // An answer that two groups are one is given again every time, to all that are not one yet.
        for (pair in reviews.sameUnknown) {
            if (at(pair.first) == at(pair.second) || !unnamed(pair.first) || !unnamed(pair.second)) continue
            for (group in listOf(at(pair.first), at(pair.second))) if (group != NONE) inside += group
        }

        val library = Groups(state)
        var now = emptyList<List<NativeFaceObservationId>>()
        if (inside.isNotEmpty() || alone.isNotEmpty() || approvedUnknownGroups.isNotEmpty()) {
            var reached = LinkedHashSet<Int>()
            for (face in placing) library.near(FaceSum(state.faces.getValue(face).unit, state.faces.getValue(face).crowd, 1),
                joining = true) { if (it !in inside) reached += it }
            var rounds = 0
            do {
                if (rounds++ == NewFacePlacement.MAX_ROUNDS) return null
                inside += reached
                reached = LinkedHashSet()
                now = FaceClusterer.regrouped(state, inside.map(groups::get), alone, reviews, matched,
                    approvedUnknownGroups) { sum ->
                    library.near(sum, joining = false) { if (it !in inside) reached += it }
                }
            } while (reached.isNotEmpty())
        }

        // A question about a group is asked again when the group, an answer about it or a person in it changed.
        library.nearPeople(changed.people, state.reviews, asked)
        library.nearPeople(changed.people, reviews, asked)
        val clusters = ArrayList<UnknownFaceCluster>(groups.size + alone.size)
        val suggestions = FaceClusterer.Suggestions(state.faces, reviews, state.dimension, policy)
        fun cluster(members: List<NativeFaceObservationId>) = suggestions.cluster(members.map(state.faces::getValue))
        for ((i, group) in groups.withIndex()) {
            if (i !in inside) clusters += if (asked[i]) cluster(group.members) else group
        }
        for (members in now) clusters += cluster(members)
        clusters.sortWith(FaceClusterer.LARGEST_FIRST)
        return FaceClusterState(state.modelVersion, state.dimension, policy, state.faces, clusters, reviews, matched,
            settled = true)
    }

    private const val NONE = -1

    /** The groups of [state] in arrays, to go through all of them quickly. */
    private class Groups(private val state: FaceClusterState) {
        private val policy = state.policy
        private val dimension = state.dimension
        private val count = state.unknownClusters.size
        /** Of a group of one face that face, of another one the steps of its sum. */
        private val lone = arrayOfNulls<FaceEmbedding>(count)
        private val steps = arrayOfNulls<ByteArray>(count)
        private val step = FloatArray(count)
        private val off = FloatArray(count)
        private val length = FloatArray(count)
        private val crowd = FloatArray(count)
        private val sizes = IntArray(count)

        init {
            for ((i, group) in state.unknownClusters.withIndex()) {
                sizes[i] = group.members.size
                if (group.members.size == 1) {
                    val face = state.faces.getValue(group.members[0])
                    lone[i] = face
                    step[i] = face.scale
                    length[i] = 1f
                    crowd[i] = face.crowd
                    continue
                }
                val sum = group.sum ?: sumOf(group).also { group.sum = it }
                steps[i] = sum.steps
                step[i] = sum.step
                off[i] = sum.off
                length[i] = sum.length
                crowd[i] = sum.crowd
            }
        }

        private fun sumOf(group: UnknownFaceCluster): SmallSum {
            val faces = group.members.map(state.faces::getValue)
            val sum = DoubleArray(dimension)
            val unit = FloatArray(dimension)
            for (face in faces) { face.unitInto(unit); for (d in sum.indices) sum[d] += unit[d] }
            return SmallSum.of(sum, faces)
        }

        private val found = HashMap<Probe, IntArray>()
        private class Probe(val sum: FaceSum, val joining: Boolean) {
            private val hash = sum.vector.contentHashCode()
            override fun hashCode() = hash
            override fun equals(other: Any?) = other is Probe && other.joining == joining &&
                other.sum.faces == sum.faces && other.sum.crowd == sum.crowd && other.sum.vector.contentEquals(sum.vector)
        }

        /** As [GroupSums.near], once for a sum that comes by in every round. */
        fun near(probe: FaceSum, joining: Boolean, found: (Int) -> Unit) =
            this.found.getOrPut(Probe(probe, joining)) { search(probe, joining) }.forEach(found)

        private fun search(probe: FaceSum, joining: Boolean): IntArray {
            val out = ArrayList<Int>()
            val far = lengthOf(probe.vector)
            for (group in 0 until count) {
                val most = dotOf(group, probe.vector) * step[group] + off[group] * far
                val score = most / (probe.faces.toFloat() * sizes[group]) - policy.crowdWeight * (probe.crowd + crowd[group]) / 2f
                if (score >= GroupSums.cut(policy, probe.faces, sizes[group], joining) - FaceClusterer.FILTER_SLACK) out += group
            }
            return out.toIntArray()
        }

        /** Sets [near] for every group whose suggestion one of [people], with the faces of [reviews], may have a say in. */
        fun nearPeople(people: Set<PersonKey>, reviews: ClusterReviewFacts, near: BooleanArray) {
            val sums = HashMap<PersonKey, FloatArray>()
            val unit = FloatArray(dimension)
            reviews.confirmed.eachFace { face, person ->
                val confirmed = (if (person in people) state.faces[face] else null) ?: return@eachFace
                confirmed.unitInto(unit)
                val sum = sums.getOrPut(person) { FloatArray(dimension) }
                for (d in sum.indices) sum[d] += unit[d]
            }
            // Below this it is neither suggested nor the reason that somebody else is not.
            val cut = policy.suggestThreshold - policy.suggestMargin - SLACK
            for (sum in sums.values) {
                val far = lengthOf(sum)
                for (group in 0 until count) {
                    if (near[group]) continue
                    val most = dotOf(group, sum) * step[group] + off[group] * far
                    if (most >= cut * far * length[group]) near[group] = true
                }
            }
        }

        private fun dotOf(group: Int, vector: FloatArray): Float {
            val face = lone[group]
            return if (face != null) face.dot(vector) else dot(steps[group]!!, vector)
        }

        private fun lengthOf(vector: FloatArray): Float {
            var square = 0f
            for (x in vector) square += x * x
            return sqrt(square)
        }

        /** A face's own vector is this much longer or shorter than one at the most, by its rounding. */
        private companion object { const val SLACK = 0.02f }
    }
}

/** The product of [vector], from [at] in it, and [steps]. */
internal fun dot(steps: ByteArray, vector: FloatArray, at: Int = 0): Float {
    var a0 = 0f; var a1 = 0f; var a2 = 0f; var a3 = 0f
    var i = 0
    while (i < steps.size - 3) {
        a0 += steps[i] * vector[at + i]
        a1 += steps[i + 1] * vector[at + i + 1]
        a2 += steps[i + 2] * vector[at + i + 2]
        a3 += steps[i + 3] * vector[at + i + 3]
        i += 4
    }
    while (i < steps.size) { a0 += steps[i] * vector[at + i]; i++ }
    return (a0 + a1) + (a2 + a3)
}
