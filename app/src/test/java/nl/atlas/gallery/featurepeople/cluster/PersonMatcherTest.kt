package nl.atlas.gallery.featurepeople.cluster

import nl.atlas.gallery.featureface.NativeFaceObservationId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** Characterization tests for the pure-Kotlin named-person matcher. */
class PersonMatcherTest {
    private val person = PersonKey("person")
    private var nextId = 1

    private fun face(vararg vector: Float, frame: Long = 0L) = FaceEmbedding(
        NativeFaceObservationId("%032x".format(nextId++)), "model", vector, frame = frame
    )

    private fun policy(floor: Float = 0.8f) = ClusterPolicy.SFACE_MEASURED.copy(
        metric = null,
        personMatchFloor = floor
    )

    private fun fixture(
        examples: List<FaceEmbedding>,
        candidates: List<FaceEmbedding>,
        key: PersonKey = person
    ): Pair<Map<NativeFaceObservationId, FaceEmbedding>, ClusterReviewFacts> {
        val faces = (examples + candidates).associateBy { it.observation }
        val reviews = ClusterReviewFacts(examples.associate { it.observation to key })
        return faces to reviews
    }

    private fun direction(cosine: Float): FloatArray =
        floatArrayOf(cosine, sqrt(1f - cosine * cosine))

    @Test fun allWithNoFacesIsEmpty() {
        assertTrue(PersonMatcher.all(emptyMap(), ClusterReviewFacts.NONE, 2, policy()).isEmpty())
    }

    @Test fun allWithNoReviewsIsEmpty() {
        val candidate = face(1f, 0f)
        assertTrue(PersonMatcher.all(mapOf(candidate.observation to candidate),
            ClusterReviewFacts.NONE, 2, policy()).isEmpty())
    }

    @Test fun extendWithNoAddedFacesReturnsTheSameMap() {
        val old = mapOf(face(1f, 0f).observation to PersonMatch(person, 0.9f))
        assertSame(old, PersonMatcher.extend(old, emptyMap(), emptyList(),
            ClusterReviewFacts.NONE, 2, policy()))
    }

    @Test fun oneExactCandidateMatches() {
        val examples = List(PersonMatcher.MIN_EXAMPLES) { face(1f, 0f) }
        val candidate = face(1f, 0f)
        val (faces, reviews) = fixture(examples, listOf(candidate))

        val match = PersonMatcher.all(faces, reviews, 2, policy()).getValue(candidate.observation)

        assertEquals(person, match.person)
        assertEquals(1f, match.mean, 0.0001f)
    }

    @Test fun extendAddsOneExactCandidate() {
        val examples = List(PersonMatcher.MIN_EXAMPLES) { face(1f, 0f) }
        val candidate = face(1f, 0f)
        val (faces, reviews) = fixture(examples, listOf(candidate))

        assertEquals(setOf(candidate.observation), PersonMatcher.extend(
            emptyMap(), faces, listOf(candidate.observation), reviews, 2, policy()).keys)
    }

    @Test fun nearestOfSeveralPeopleWins() {
        val near = PersonKey("near")
        val far = PersonKey("far")
        val nearExamples = List(PersonMatcher.MIN_EXAMPLES) { face(1f, 0f) }
        val farExamples = List(PersonMatcher.MIN_EXAMPLES) { face(0f, 1f) }
        val candidate = face(*direction(0.9f))
        val faces = (nearExamples + farExamples + candidate).associateBy { it.observation }
        val reviews = ClusterReviewFacts(
            nearExamples.associate { it.observation to near } +
                farExamples.associate { it.observation to far }
        )

        assertEquals(near, PersonMatcher.all(faces, reviews, 2, policy(0.85f))
            .getValue(candidate.observation).person)
    }

    @Test fun tieBetweenPeopleProducesNoMatch() {
        val a = PersonKey("a")
        val b = PersonKey("b")
        val aExamples = List(PersonMatcher.MIN_EXAMPLES) { face(1f, 0f) }
        val bExamples = List(PersonMatcher.MIN_EXAMPLES) { face(1f, 0f) }
        val candidate = face(1f, 0f)
        val faces = (aExamples + bExamples + candidate).associateBy { it.observation }
        val reviews = ClusterReviewFacts(
            aExamples.associate { it.observation to a } +
                bExamples.associate { it.observation to b }
        )

        assertTrue(PersonMatcher.all(faces, reviews, 2, policy()).isEmpty())
    }

    @Test fun candidateJustBelowFloorDoesNotMatch() {
        val examples = List(PersonMatcher.MIN_EXAMPLES) { face(1f, 0f) }
        val candidate = face(*direction(0.79f))
        val (faces, reviews) = fixture(examples, listOf(candidate))

        assertTrue(PersonMatcher.all(faces, reviews, 2, policy(0.8f)).isEmpty())
    }

    @Test fun candidateJustAboveFloorMatches() {
        val examples = List(PersonMatcher.MIN_EXAMPLES) { face(1f, 0f) }
        val candidate = face(*direction(0.81f))
        val (faces, reviews) = fixture(examples, listOf(candidate))

        assertEquals(setOf(candidate.observation),
            PersonMatcher.all(faces, reviews, 2, policy(0.8f)).keys)
    }

    @Test fun examplesJustBelowMinimumDoNotEnableMatching() {
        val examples = List(PersonMatcher.MIN_EXAMPLES - 1) { face(1f, 0f) }
        val candidate = face(1f, 0f)
        val (faces, reviews) = fixture(examples, listOf(candidate))

        assertTrue(PersonMatcher.all(faces, reviews, 2, policy()).isEmpty())
    }

    @Test fun examplesAtMinimumEnableMatching() {
        val examples = List(PersonMatcher.MIN_EXAMPLES) { face(1f, 0f) }
        val candidate = face(1f, 0f)
        val (faces, reviews) = fixture(examples, listOf(candidate))

        assertEquals(setOf(candidate.observation), PersonMatcher.all(faces, reviews, 2, policy()).keys)
    }

    @Test fun zeroFloorDisablesMatching() {
        val examples = List(PersonMatcher.MIN_EXAMPLES) { face(1f, 0f) }
        val candidate = face(1f, 0f)
        val (faces, reviews) = fixture(examples, listOf(candidate))

        assertTrue(PersonMatcher.all(faces, reviews, 2, policy(0f)).isEmpty())
    }

    @Test fun zeroLengthEmbeddingIsRejectedBeforeMatching() {
        assertThrows(IllegalArgumentException::class.java) { face(0f, 0f) }
    }

    @Test fun nanEmbeddingIsRejectedBeforeMatching() {
        assertThrows(IllegalArgumentException::class.java) { face(Float.NaN, 0f) }
    }

    @Test fun dimensionMismatchPreservesCurrentIndexFailure() {
        val examples = List(PersonMatcher.MIN_EXAMPLES) { face(1f, 0f, 0f) }
        val candidate = face(1f, 0f, 0f)
        val (faces, reviews) = fixture(examples, listOf(candidate))

        assertThrows(ArrayIndexOutOfBoundsException::class.java) {
            PersonMatcher.all(faces, reviews, 2, policy())
        }
    }

    @Test fun equalScoresInOneFrameUseTheLowestObservationId() {
        val examples = List(PersonMatcher.MIN_EXAMPLES) { face(1f, 0f) }
        val first = face(1f, 0f, frame = 7L)
        val second = face(1f, 0f, frame = 7L)
        val (faces, reviews) = fixture(examples, listOf(first, second))

        assertEquals(setOf(first.observation), PersonMatcher.all(faces, reviews, 2, policy()).keys)
    }
}
