package nl.atlas.gallery.featurepeople.cluster

import java.util.stream.IntStream
import nl.atlas.gallery.featureface.NativeFaceObservationId

/**
 * #580: the named person an unnamed face is shown under without a question,
 * and the crowd-corrected mean cosine to that person's confirmed faces.
 * Engine-made and never a review fact: a human "not this person" ends it.
 */
data class PersonMatch(val person: PersonKey, val mean: Float)

/**
 * #580: which unnamed faces are, by the measured rule, a named person
 * ([ClusterPolicy.personMatchFloor]; the rule and its numbers are described
 * at nl.atlas.gallery.featurepeople.identity.NamedPersonMatches).
 *
 * Only confirmed faces are examples, so the result is a pure function of the
 * faces and the review facts: [all] computes it from nothing, and [extend]
 * gives the same result for a state that only gained unnamed faces, by
 * scoring just those.
 *
 * SPLIT-2A (#233): a face an accepted split left somewhere
 * ([ClusterReviewFacts.placed]) is not scored. It stays with the person it was
 * left with ([held]), or with nobody.
 */
internal object PersonMatcher {
    const val MIN_EXAMPLES = 3

    private class People(
        val keys: List<PersonKey>,
        val indexOf: Map<PersonKey, Int>,
        val sums: FloatArray,
        val crowd: FloatArray,
        val counts: IntArray,
        val frames: List<Set<Long>>
    )

    private class Tentative(val face: NativeFaceObservationId, val person: PersonKey,
                            val mean: Float, val frame: Long)

    /**
     * The people with at least [minExamples] confirmed faces, or just those in
     * [only]. The pictures of [held] faces count as taken by their person.
     */
    private fun people(
        faces: Map<NativeFaceObservationId, FaceEmbedding>, reviews: ClusterReviewFacts, dim: Int,
        held: Map<NativeFaceObservationId, PersonMatch> = emptyMap(),
        minExamples: Int = MIN_EXAMPLES, only: Set<PersonKey>? = null
    ): People? {
        val membersOf = HashMap<PersonKey, ArrayList<NativeFaceObservationId>>()
        reviews.confirmed.eachFace { face, person ->
            if ((only == null || person in only) && face in faces)
                membersOf.getOrPut(person) { ArrayList() }.add(face)
        }
        val heldFrames = HashMap<PersonKey, HashSet<Long>>()
        for ((face, match) in held) {
            heldFrames.getOrPut(match.person) { HashSet() }.add(faces.getValue(face).frame)
        }
        val keys = membersOf.filterValues { it.size >= minExamples }.keys.sortedBy { it.value }
        if (keys.isEmpty()) return null
        val p = keys.size
        val indexOf = HashMap<PersonKey, Int>(p * 2)
        val sums = FloatArray(p * dim)
        val crowd = FloatArray(p)
        val counts = IntArray(p)
        val frames = ArrayList<Set<Long>>(p)
        val scratch = FloatArray(dim)
        for ((k, person) in keys.withIndex()) {
            indexOf[person] = k
            val seen = HashSet<Long>()
            heldFrames[person]?.let(seen::addAll)
            // A fixed order: float sums must not depend on the map's order.
            val members = membersOf.getValue(person).sortedBy { it.localHex }
            val base = k * dim
            for (m in members) {
                val face = faces.getValue(m)
                face.unitInto(scratch)
                for (d in 0 until dim) sums[base + d] += scratch[d]
                crowd[k] += face.crowd
                if (face.frame != 0L) seen += face.frame
            }
            crowd[k] /= members.size
            counts[k] = members.size
            frames += seen
        }
        return People(keys, indexOf, sums, crowd, counts, frames)
    }

    /** Per face: the people (as indexes) a human answer keeps it away from. */
    private fun barred(
        people: People, reviews: ClusterReviewFacts
    ): Map<NativeFaceObservationId, Set<Int>> {
        val barred = HashMap<NativeFaceObservationId, HashSet<Int>>()
        for (r in reviews.rejectedPeople) {
            val k = people.indexOf[r.person] ?: continue
            barred.getOrPut(r.observation) { HashSet() }.add(k)
        }
        for (pair in reviews.cannotLink) {
            reviews.confirmed[pair.first]?.let(people.indexOf::get)?.let {
                barred.getOrPut(pair.second) { HashSet() }.add(it)
            }
            reviews.confirmed[pair.second]?.let(people.indexOf::get)?.let {
                barred.getOrPut(pair.first) { HashSet() }.add(it)
            }
        }
        return barred
    }

    /** Crowd-corrected mean cosine of a face (as [unit]) to person [k]'s confirmed faces. */
    private const val AT_ONCE = 512

    private fun mean(people: People, k: Int, unit: FloatArray, crowd: Float, dim: Int, w: Float): Float {
        var dot = 0f
        val base = k * dim
        for (d in 0 until dim) dot += unit[d] * people.sums[base + d]
        return dot / people.counts[k] - w * (crowd + people.crowd[k]) / 2f
    }

    /**
     * SPLIT-2A (#233): the unconfirmed faces an accepted split left with a
     * person. No score is asked of them, but the person must still have a
     * confirmed face, no human answer may stand against it, and one picture
     * still holds one face of a person.
     */
    private fun held(
        faces: Map<NativeFaceObservationId, FaceEmbedding>, reviews: ClusterReviewFacts,
        dim: Int, w: Float
    ): Map<NativeFaceObservationId, PersonMatch> {
        val candidates = ArrayList<Pair<NativeFaceObservationId, PersonKey>>()
        for ((face, person) in reviews.placed) {
            if (person != null && face in faces && face !in reviews.confirmed) candidates += face to person
        }
        if (candidates.isEmpty()) return emptyMap()
        val people = people(faces, reviews, dim, minExamples = 1,
            only = candidates.mapTo(HashSet()) { it.second }) ?: return emptyMap()
        val barred = barred(people, reviews)
        val unit = FloatArray(dim)
        val out = ArrayList<Tentative>(candidates.size)
        for ((id, person) in candidates) {
            val k = people.indexOf[person] ?: continue
            if (barred[id]?.contains(k) == true) continue
            val face = faces.getValue(id)
            if (face.frame != 0L && face.frame in people.frames[k]) continue
            face.unitInto(unit)
            out += Tentative(id, person, mean(people, k, unit, face.crowd, dim, w), face.frame)
        }
        return resolve(out)
    }

    /**
     * Per face: the one person it fits, before the one-face-per-picture rule. [known] (#2392): a match that this
     * gave the face when only [moved] were other than they are now; it fitted nobody else then, so nor does it now.
     */
    private fun score(
        people: People, faces: Map<NativeFaceObservationId, FaceEmbedding>,
        candidates: Iterable<NativeFaceObservationId>, reviews: ClusterReviewFacts,
        dim: Int, w: Float, floor: Float,
        moved: Set<PersonKey> = emptySet(), known: (NativeFaceObservationId) -> PersonMatch? = { null }
    ): List<Tentative> {
        val barred = barred(people, reviews)
        val everybody = people.keys.indices
        val some = everybody.filter { people.keys[it] in moved }
        val unit = FloatArray(dim)
        val out = ArrayList<Tentative>()
        for (id in candidates) {
            if (id in reviews.confirmed || id in reviews.placed) continue
            val face = faces[id] ?: continue
            face.unitInto(unit)
            var best = -1
            var bestMean = Float.NEGATIVE_INFINITY
            var reaching = 0
            val had = known(id)
            if (had != null && had.person !in moved) {
                best = people.indexOf.getValue(had.person)
                bestMean = had.mean
                reaching = 1
            }
            for (k in if (had == null) everybody else some) {
                val mean = mean(people, k, unit, face.crowd, dim, w)
                if (mean < floor) continue
                // A person a human answer bars still counts as "also fits".
                reaching++
                if (mean > bestMean) { bestMean = mean; best = k }
            }
            if (reaching != 1) continue
            if (barred[id]?.contains(best) == true) continue
            if (face.frame != 0L && face.frame in people.frames[best]) continue
            out += Tentative(id, people.keys[best], bestMean, face.frame)
        }
        return out
    }

    /** Of several faces of one picture that fit one person, only the best stands. */
    private fun resolve(tentative: List<Tentative>): Map<NativeFaceObservationId, PersonMatch> {
        val out = MatchedFaces(tentative.size)
        val perFrame = HashMap<Pair<Long, PersonKey>, Tentative>()
        for (t in tentative) {
            if (t.frame == 0L) { out[t.face] = PersonMatch(t.person, t.mean); continue }
            val key = t.frame to t.person
            val had = perFrame[key]
            if (had == null || t.mean > had.mean ||
                (t.mean == had.mean && t.face.localHex < had.face.localHex)) perFrame[key] = t
        }
        for (t in perFrame.values) out[t.face] = PersonMatch(t.person, t.mean)
        return out
    }

    /** #2380: what a new face is compared with: the people with enough confirmed faces, by those alone. */
    fun examples(
        faces: Map<NativeFaceObservationId, FaceEmbedding>, reviews: ClusterReviewFacts, dim: Int,
        only: Set<PersonKey>? = null
    ): Map<PersonKey, FaceSum> {
        val people = people(faces, reviews, dim, only = only) ?: return emptyMap()
        return people.keys.withIndex().associate { (k, person) ->
            person to FaceSum(people.sums.copyOfRange(k * dim, (k + 1) * dim), people.crowd[k], people.counts[k])
        }
    }

    /**
     * #2380: the matches [extend] adds for [added], from the [examples] of the state they come into.
     * No human answer is about a new face, and no older face is in its picture.
     */
    fun matchNew(
        examples: Map<PersonKey, FaceSum>, added: Map<NativeFaceObservationId, FaceEmbedding>,
        dim: Int, policy: ClusterPolicy
    ): Map<NativeFaceObservationId, PersonMatch> {
        val floor = policy.personMatchFloor
        if (floor <= 0f || policy.linkage != ClusterLinkage.MEAN_PAIR || examples.isEmpty()) return emptyMap()
        val keys = examples.keys.sortedBy { it.value }
        val sums = FloatArray(keys.size * dim)
        keys.forEachIndexed { k, person -> examples.getValue(person).vector.copyInto(sums, k * dim) }
        val people = People(keys, keys.withIndex().associate { it.value to it.index }, sums,
            FloatArray(keys.size) { examples.getValue(keys[it]).crowd },
            IntArray(keys.size) { examples.getValue(keys[it]).faces }, List(keys.size) { emptySet() })
        return resolve(score(people, added, added.keys, ClusterReviewFacts.NONE, dim, policy.crowdWeight, floor))
    }

    /**
     * #2389: [all], when that gave each of [matched] its person: only how alike they are is worked out, against
     * that one person. Null when these are not people, or not faces of theirs, that [all] would have given.
     */
    fun stored(
        matched: Collection<Pair<FaceEmbedding, PersonKey>>, faces: Map<NativeFaceObservationId, FaceEmbedding>,
        reviews: ClusterReviewFacts, dim: Int, policy: ClusterPolicy
    ): Map<NativeFaceObservationId, PersonMatch>? {
        val floor = policy.personMatchFloor
        if (floor <= 0f || policy.linkage != ClusterLinkage.MEAN_PAIR) return emptyMap<NativeFaceObservationId, PersonMatch>()
            .takeIf { matched.isEmpty() }
        val held = held(faces, reviews, dim, policy.crowdWeight)
        val people = people(faces, reviews, dim, held)
        val out = MatchedFaces(matched.size)
        // Over all cores (#2389): tens of thousands of faces, each against its person.
        val all = matched as? List ?: matched.toList()
        val means = FloatArray(all.size)
        if (people != null) IntStream.range(0, (all.size + AT_ONCE - 1) / AT_ONCE).parallel().forEach { page ->
            val unit = FloatArray(dim)
            for (i in page * AT_ONCE until minOf(all.size, (page + 1) * AT_ONCE)) {
                val (face, person) = all[i]
                val k = people.indexOf[person] ?: continue
                face.unitInto(unit)
                means[i] = mean(people, k, unit, face.crowd, dim, policy.crowdWeight)
            }
        }
        var kept = 0
        for ((i, match) in all.withIndex()) {
            val (face, person) = match
            val id = face.observation
            if (reviews.placed.isNotEmpty() && id in reviews.placed) {
                out[id] = held[id] ?: return null
                kept++
                continue
            }
            if (people?.indexOf?.get(person) == null || means[i] < floor) return null
            out[id] = PersonMatch(person, means[i])
        }
        return out.takeIf { kept == held.size }
    }

    fun all(
        faces: Map<NativeFaceObservationId, FaceEmbedding>, reviews: ClusterReviewFacts,
        dim: Int, policy: ClusterPolicy, floor: Float = policy.personMatchFloor
    ): Map<NativeFaceObservationId, PersonMatch> {
        if (floor <= 0f || policy.linkage != ClusterLinkage.MEAN_PAIR) return emptyMap()
        val held = held(faces, reviews, dim, policy.crowdWeight)
        val people = people(faces, reviews, dim, held) ?: return held
        val scored = resolve(score(people, faces, faces.keys, reviews, dim, policy.crowdWeight, floor))
        return if (held.isEmpty()) scored
            else MatchedFaces.copyOf(scored).also { for ((face, match) in held) it[face] = match }
    }

    /**
     * #2392: [all] under the facts [after] an answer, when [old] is that under those [before] it. [named] are the
     * faces that something is said about otherwise, [people] those who gained or lost a confirmed face. Another face
     * can only change its person when it is near one of [people], or in one picture with a face that may do so.
     */
    fun answered(
        old: Map<NativeFaceObservationId, PersonMatch>, faces: Map<NativeFaceObservationId, FaceEmbedding>,
        before: ClusterReviewFacts, after: ClusterReviewFacts,
        named: Set<NativeFaceObservationId>, people: Set<PersonKey>, dim: Int, policy: ClusterPolicy
    ): Map<NativeFaceObservationId, PersonMatch> {
        val w = policy.crowdWeight
        val leftBefore = if (before.placed.isEmpty()) emptyMap() else old.filterKeys { it in before.placed }
        val left = held(faces, after, dim, w)
        val near = named.toHashSet()
        for (examples in listOf(before, after).mapNotNull { people(faces, it, dim, only = people) }) {
            near += FaceTable.observations(faces) { face -> examples.keys.indices.any { k ->
                face.dot(examples.sums, k * dim) * face.scale / examples.counts[k] -
                    w * (face.crowd + examples.crowd[k]) / 2f >= policy.personMatchFloor - FaceClusterer.FILTER_SLACK
            } }
        }
        val pictures = FrameKeys(near.size)
        for (id in near) faces[id]?.let { pictures.add(it.frame) }
        if (pictures.any { true }) near += FaceTable.observations(faces) { it.frame in pictures }

        val fresh = people(faces, after, dim, left)
            ?.let { resolve(score(it, faces, near, after, dim, w, policy.personMatchFloor, people) { id ->
                old[id]?.takeIf { id !in before.placed }
            }) }.orEmpty()
        if (left == leftBefore && near.all { it in leftBefore || old[it] == fresh[it] }) return old
        // #2736: most matches stay what they are, and so do the pages of them.
        val out = MatchedFaces.copyOf(old)
        for (face in leftBefore.keys + near) {
            val match = left[face] ?: fresh[face]
            if (match == null) out.remove(face) else out[face] = match
        }
        for ((face, match) in left) out[face] = match
        return out
    }

    /**
     * [old] is [all] of the same faces without [added], under the same review
     * facts; none of [added] is confirmed or placed by a split, and no face
     * of [old] left. A face
     * that lost its picture to a better one earlier can only return when that
     * one leaves, which the caller handles by calling [all].
     */
    fun extend(
        old: Map<NativeFaceObservationId, PersonMatch>,
        faces: Map<NativeFaceObservationId, FaceEmbedding>,
        added: Collection<NativeFaceObservationId>, reviews: ClusterReviewFacts,
        dim: Int, policy: ClusterPolicy
    ): Map<NativeFaceObservationId, PersonMatch> {
        val floor = policy.personMatchFloor
        if (floor <= 0f || policy.linkage != ClusterLinkage.MEAN_PAIR) return emptyMap()
        if (added.isEmpty()) return old
        val held = if (reviews.placed.isEmpty()) emptyMap() else old.filterKeys { it in reviews.placed }
        val people = people(faces, reviews, dim, held) ?: return old
        val fresh = score(people, faces, added, reviews, dim, policy.crowdWeight, floor)
        if (fresh.isEmpty()) return old
        val tentative = ArrayList<Tentative>(old.size + fresh.size)
        for ((face, match) in old) {
            tentative += Tentative(face, match.person, match.mean, faces.getValue(face).frame)
        }
        tentative += fresh
        return resolve(tentative)
    }
}
