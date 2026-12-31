package nl.atlas.gallery.featurepeople.cluster

import nl.atlas.gallery.featureface.NativeFaceObservationId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * #2380: new faces placed next to the groups they come near are placed as in the whole library, also where
 * every group is close to several others and one new face can pull a chain of them together.
 */
class NewFacePlacementTest {
    private val dim = 12
    private val policy = ClusterPolicy(joinThreshold = 0.45f, ambiguityMargin = 0f, mergeThreshold = 0.45f,
        suggestThreshold = 0.5f, suggestMargin = 0.08f, linkage = ClusterLinkage.MEAN_PAIR, crowdWeight = 1f,
        sameFrameVeto = true, groupThreshold = 0.35f, groupMinSize = 3, personMatchFloor = 0.45f)

    private fun <T> Random.of(list: List<T>): T = list[nextInt(list.size)]
    private fun Random.direction() = FloatArray(dim) { nextGaussian().toFloat() }
    private fun Random.uid() = NativeFaceObservationId("%016x%016x".format(nextLong(), nextLong()))

    /** Two or three faces per picture; a few in a crowded region. */
    private fun Random.faces(count: Int, people: List<FloatArray>, picture: Long): List<FaceEmbedding> = List(count) {
        val person = of(people)
        val noise = 0.4f + nextFloat() * 1.2f
        val other = direction()
        FaceEmbedding(uid(), "model", FloatArray(dim) { i -> person[i] + noise * other[i] },
            crowd = if (nextInt(5) == 0) nextFloat() * 0.2f else 0f, frame = picture + it / 3)
    }

    private fun Random.answers(state: FaceClusterState): ClusterReviewFacts {
        val all = state.faces.keys.sortedBy { it.localHex }
        val confirmed = HashMap(state.reviews.confirmed)
        val apart = HashSet(state.reviews.cannotLink)
        val same = HashSet(state.reviews.sameUnknown)
        val mixed = HashSet(state.reviews.mixedGroups)
        state.unknownClusters.filter { it.members.size > 1 }.takeIf { it.isNotEmpty() }?.let { groups ->
            if (nextInt(3) == 0) of(groups).members.forEach { confirmed[it] = PersonKey("person-${nextInt(4)}") }
            if (nextInt(2) == 0) mixed += MixedGroup.of(of(groups).members)
        }
        repeat(nextInt(4)) {
            val (a, b) = of(all) to of(all)
            if (a == b || a in confirmed || b in confirmed) return@repeat
            val pair = FacePair.of(a, b)
            if (nextBoolean()) { if (pair !in same) apart += pair } else if (pair !in apart) same += pair
        }
        return ClusterReviewFacts(confirmed, apart, sameUnknown = same, mixedGroups = mixed)
    }

    private fun sums(state: FaceClusterState) = GroupSums(4, dim).also { sums ->
        for (g in state.unknownClusters)
            sums.add(g.id.anchor.localHex, FaceSum.of(g.members.map { state.faces.getValue(it) }, dim))
    }

    private fun groups(state: FaceClusterState) = state.unknownClusters.associate { it.id.anchor to it.members }

    @Test fun theSameAsInTheWholeLibrary() {
        var read = 0
        var stored = 0
        var rounds = 0
        var joined = 0
        for (seed in 1L..400L) {
            val random = Random(seed)
            val people = List(6 + random.nextInt(30)) { random.direction() }
            var state = FaceClusterer.update(FaceClusterState.empty("model", dim, policy),
                add = random.faces(40 + random.nextInt(160), people, 1L))
            repeat(3) { state = FaceClusterer.update(state, reviews = random.answers(state)) }
            val review = state
            val steps = ArrayList<PlacedFaces>()
            for (step in 1L..4L) {
                val new = random.faces(1 + random.nextInt(if (random.nextInt(3) == 0) 25 else 4), people, 1_000L * step)
                val whole = MixedGroupMarks.carry(state, FaceClusterer.update(state, add = new))
                val byAnchor = state.unknownClusters.associateBy { it.id.anchor.localHex }
                var reads = 0
                val placed = checkNotNull(NewFacePlacement.place("model", policy, dim, sums(state),
                    PersonMatcher.examples(state.faces, state.reviews, dim),
                    state.reviews.copy(confirmed = emptyMap()), new) { anchor, faces ->
                    reads++
                    byAnchor.getValue(anchor).members.map { state.faces.getValue(it) }.also { assertEquals(faces, it.size) }
                })
                val moment = "seed $seed step $step"
                assertEquals("$moment read a group twice", placed.before.unknownClusters.size, reads)
                assertEquals(moment, groups(whole),
                    groups(state) - groups(placed.before).keys + groups(placed.after))
                assertEquals(moment, whole.matched, state.matched + placed.after.matched)
                assertEquals(moment, whole.reviews.mixedGroups, placed.after.reviews.mixedGroups)
                steps += checkNotNull(PlacedFaces.of(placed)) { moment }
                val followed = checkNotNull(FaceClusterer.follow(review, steps)) { moment }
                assertEquals(moment, groups(whole), groups(followed))
                assertEquals(moment, whole.matched, followed.matched)
                assertEquals(moment, whole.reviews, followed.reviews)
                assertEquals(moment, whole.faceCount, followed.faceCount)
                for (face in whole.faces.values) {
                    assertSame(moment, face, followed.faces[face.observation])
                }
                read += reads
                stored += state.unknownClusters.size
                joined += placed.before.unknownClusters.size + new.size - placed.after.matched.size -
                    placed.after.unknownClusters.size
                state = whole
            }
        }
        assertTrue("read $read of $stored groups, joined $joined", read < stored * 3 / 4 && joined > 1_000)
    }

    @Test fun aGroupThatIsNotWhatWasSummedIsLeftToTheWholeLibrary() {
        val random = Random(1)
        val people = listOf(random.direction())
        val state = FaceClusterer.update(FaceClusterState.empty("model", dim, policy), add = random.faces(9, people, 1L))
        assertNull(NewFacePlacement.place("model", policy, dim, sums(state), emptyMap(), ClusterReviewFacts.NONE,
            random.faces(3, people, 9L)) { _, _ -> null })
    }
}
