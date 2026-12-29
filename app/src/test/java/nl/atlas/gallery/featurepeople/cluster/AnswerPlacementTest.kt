package nl.atlas.gallery.featurepeople.cluster

import nl.atlas.gallery.featureface.NativeFaceObservationId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * #2392: an answer worked out for the faces and groups it can change gives what working out the whole library
 * gives, also where every group is close to several others and to several people.
 */
class AnswerPlacementTest {
    private val dim = 12
    private val policy = ClusterPolicy(joinThreshold = 0.45f, ambiguityMargin = 0f, mergeThreshold = 0.45f,
        suggestThreshold = 0.5f, suggestMargin = 0.08f, linkage = ClusterLinkage.MEAN_PAIR, crowdWeight = 1f,
        sameFrameVeto = true, groupThreshold = 0.35f, groupMinSize = 3, personMatchFloor = 0.45f)

    private fun <T> Random.of(list: List<T>): T = list[nextInt(list.size)]
    private fun Random.direction() = FloatArray(dim) { nextGaussian().toFloat() }
    private fun Random.uid() = NativeFaceObservationId("%016x%016x".format(nextLong(), nextLong()))

    /** Two or three faces per picture; a few in a crowded region. */
    private fun Random.faces(count: Int, people: List<FloatArray>): List<FaceEmbedding> = List(count) {
        val person = of(people)
        val noise = 0.3f + nextFloat() * 1.2f
        val other = direction()
        FaceEmbedding(uid(), "model", FloatArray(dim) { i -> person[i] + noise * other[i] },
            crowd = if (nextInt(5) == 0) nextFloat() * 0.2f else 0f, frame = if (nextInt(9) == 0) 0L else 1L + it / 3)
    }

    /** One to three things said at once, of any kind there is, new ones and ones taken back. */
    private fun Random.answer(state: FaceClusterState): Pair<ClusterReviewFacts, List<List<NativeFaceObservationId>>> {
        val old = state.reviews
        val confirmed = HashMap(old.confirmed)
        val apart = HashSet(old.cannotLink)
        val rejected = HashSet(old.rejectedPeople)
        val same = HashSet(old.sameUnknown)
        val placed = HashMap(old.placed)
        val unsure = HashSet(old.unsure)
        var approved = emptyList<List<NativeFaceObservationId>>()
        val all = state.faces.keys.sortedBy { it.localHex }
        val groups = state.unknownClusters.filter { it.members.size > 1 }.ifEmpty { state.unknownClusters }
        val taken = (confirmed.keys + state.matched.keys).sortedBy { it.localHex }
        fun person() = PersonKey("person-${nextInt(6)}")
        repeat(if (nextInt(3) == 0) 3 else 1) {
            when (nextInt(14)) {
                0, 1, 2 -> if (groups.isNotEmpty()) person().let { p -> of(groups).members.forEach { confirmed[it] = p } }
                3 -> if (taken.isNotEmpty()) of(taken).let { confirmed.remove(it); rejected += RejectedPerson(it, person()) }
                4 -> if (taken.isNotEmpty()) confirmed[of(taken)] = person()
                5 -> person().let { from -> val to = person(); confirmed.replaceAll { _, p -> if (p == from) to else p } }
                6 -> if (groups.isNotEmpty()) person().let { p -> of(groups).members.forEach { rejected += RejectedPerson(it, p) } }
                7 -> if (rejected.isNotEmpty()) rejected -= of(rejected.sortedBy { it.observation.localHex })
                8 -> (of(all) to of(all)).let { (a, b) -> if (a != b) apart += FacePair.of(a, b) }
                9 -> of(state.unknownClusters + state.unknownClusters.take(3)).members.let { some ->
                    val cut = some.take(1 + some.size / 3)
                    for (a in cut) for (b in some - cut.toSet()) apart += FacePair.of(a, b)
                }
                10 -> if (apart.isNotEmpty()) apart -= of(apart.sortedBy { it.first.localHex + it.second.localHex })
                11 -> (of(all) to of(all)).let { (a, b) -> if (a != b) same += FacePair.of(a, b) }
                12 -> if (placed.isNotEmpty()) of(placed.keys.sortedBy { it.localHex }).let { placed -= it; unsure -= it }
                else -> { // A split: some to a person, some to groups of their own and some to neither.
                    val some = (if (nextBoolean() && groups.isNotEmpty()) of(groups).members else taken.shuffled(this).take(9))
                    val parts = some.groupBy { nextInt(4) }
                    val p = person()
                    if (confirmed.values.any { it == p }) parts[0].orEmpty().forEach { confirmed -= it; placed[it] = p }
                    val own = listOfNotNull(parts[1], parts[2])
                    for (part in own) for (face in part) { confirmed -= face; placed[face] = null; unsure -= face }
                    for (face in parts[3].orEmpty()) { confirmed -= face; placed[face] = null; unsure += face }
                    if (own.size == 2) for (a in own[0]) for (b in own[1]) apart += FacePair.of(a, b)
                    approved = own
                }
            }
        }
        for (face in confirmed.keys) { placed -= face; unsure -= face }
        approved = approved.filter { part -> part.all { a -> a in placed && placed[a] == null &&
            part.none { b -> a != b && FacePair.of(a, b) in apart } } }
        return ClusterReviewFacts(confirmed, apart, rejected, same, placed = placed, unsure = unsure) to approved
    }

    private fun FaceClusterState.unsettled() =
        FaceClusterState(modelVersion, dimension, policy, faces, unknownClusters, reviews, matched)

    private fun assertSame(moment: String, whole: FaceClusterState, quick: FaceClusterState) {
        assertEquals("$moment, groups", whole.unknownClusters.map { it.id to it.members }, quick.unknownClusters.map { it.id to it.members })
        assertEquals("$moment, matched", whole.matched, quick.matched)
        for ((a, b) in whole.unknownClusters.zip(quick.unknownClusters)) {
            assertEquals("$moment, suggested", a.suggestion?.person, b.suggestion?.person)
            // A sum depends in its last bits on the order it was made in.
            assertEquals(moment, a.suggestion?.similarity ?: 0f, b.suggestion?.similarity ?: 0f, 1e-6f)
        }
        assertEquals(whole.reviews, quick.reviews)
    }

    @Test fun theSameAsInTheWholeLibrary() {
        var answers = 0
        var kept = 0
        var groups = 0
        var matches = 0
        var suggestions = 0
        for (seed in 1L..SEEDS) {
            val random = Random(seed)
            val people = List(4 + random.nextInt(30)) { random.direction() }
            var state = FaceClusterer.update(FaceClusterState.empty("model", dim, policy),
                add = random.faces(40 + random.nextInt(160), people))
            for (step in 1..14) {
                val (facts, approved) = random.answer(state)
                val moment = "seed $seed step $step"
                val whole = FaceClusterer.update(state.unsettled(), reviews = facts, approvedUnknownGroups = approved)
                val quick = checkNotNull(AnswerPlacement.place(state, facts, approved)) { moment }
                assertSame(moment, whole, quick)
                assertSame(state.faces, quick.faces)
                answers++
                groups += quick.unknownClusters.size
                val before = state.unknownClusters.associateBy { it.id }
                kept += quick.unknownClusters.count { before[it.id] === it }
                if (quick.matched.size != state.matched.size) matches++
                suggestions += quick.unknownClusters.count { it.suggestion != null && it.suggestion != before[it.id]?.suggestion }
                state = quick
            }
        }
        assertTrue("$answers answers, $kept of $groups groups kept, $matches matched others, $suggestions suggested",
            kept > groups / 2 && matches > answers / 5 && suggestions > answers / 3)
    }

    /**
     * A sum in a byte per number loses what is small beside its largest number. Three faces with one large number and,
     * in one of them, five hundred small ones: what is lost there is what brings another face near enough.
     */
    @Test fun aGroupIsFoundAlsoByWhatItsSmallSumLeavesOut() {
        val size = 512
        val rule = policy.copy(groupThreshold = 0.45f)
        val random = Random(1)
        fun face(first: Float, others: Float, frame: Long) =
            FaceEmbedding(random.uid(), "model", FloatArray(size) { if (it == 0) first else others }, crowd = 0f, frame = frame)
        val group = listOf(face(1f, 1f / 127, 1), face(1f, 0f, 2), face(1f, 0f, 3))
        val other = face(0.42f, 0.04f, 4)
        val named = FaceClusterer.update(FaceClusterState.empty("model", size, rule), add = group + other,
            reviews = ClusterReviewFacts(mapOf(other.observation to PersonKey("somebody"))))
        val whole = FaceClusterer.update(named.unsettled(), reviews = ClusterReviewFacts.NONE)
        assertEquals(4, whole.unknownClusters.single().members.size)
        assertSame("one face back", whole, checkNotNull(AnswerPlacement.place(named, ClusterReviewFacts.NONE, emptyList())))
    }

    private companion object { val SEEDS = System.getenv("ATLAS_ANSWER_SEEDS")?.toLong() ?: 150L }
}
