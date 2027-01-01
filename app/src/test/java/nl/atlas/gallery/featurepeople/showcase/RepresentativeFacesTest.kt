package nl.atlas.gallery.featurepeople.showcase

import nl.atlas.gallery.featureface.FaceQualityScorer
import nl.atlas.gallery.featureface.NativeFaceObservationId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #170: the faces that stand for a group are clear, look like the person and differ from each other. */
class RepresentativeFacesTest {
    private fun id(n: Int) = NativeFaceObservationId("%032x".format(n))
    private val day = 24 * 3_600_000L

    private class Face(val shot: FaceShot, val vector: FloatArray)

    /** [look] turns the face away from the person's middle, [toward] says which way. */
    private fun face(n: Int, score: Float?, taken: Long? = n * day, look: Float = 0f, toward: Int = 1,
                     small: Boolean = false, frame: Long? = null, media: String = "m$n") =
        Face(FaceShot(id(n), media, taken, frame, score, score?.let { FaceQualityScorer.VERSION },
            score?.let { small }), FloatArray(8).also { it[0] = 1f; it[toward] += look })

    private var askedShots = 0
    private var askedVectors = 0
    private fun choose(group: List<Face>, count: Int, avoid: Set<String> = emptySet()): List<Int> {
        val byId = group.associateBy { it.shot.face }
        return RepresentativeFaces.choose(group.map { it.shot.face }, count, avoid,
            shots = { ids -> askedShots += ids.size; ids.map { byId.getValue(it).shot } },
            vectors = { ids -> askedVectors += ids.size; ids.associateWith { byId.getValue(it).vector } })
            .map { it.localHex.toInt(16) }
    }

    @Test fun theFirstFaceIsAClearOne() {
        val group = List(20) { face(it + 1, if (it == 13) 0.9f else 0.4f) }
        assertEquals(14, choose(group, 4).first())
    }

    @Test fun aClearFaceThatIsNotLikeTheOthersDoesNotStandForThem() {
        val group = List(20) { face(it + 1, 0.6f, look = 0.1f, toward = 1 + it % 3) } + face(21, 0.99f, look = 5f, toward = 7)
        assertFalse(21 in choose(group, 4))
    }

    @Test fun oneBurstDoesNotFillTheSample() {
        val burst = List(12) { face(it + 1, 0.95f, taken = 1_000_000L + it * 1_000L) }
        val others = List(3) { face(20 + it, 0.6f, taken = (it + 2) * day) }
        val chosen = choose(burst + others, 4)
        assertEquals(1, chosen.count { it <= 12 })
        assertTrue(chosen.first() <= 12)
    }

    @Test fun nextFacesShowAnotherLook() {
        // Two looks, equally clear: with and without glasses, say.
        val group = List(10) { face(it + 1, 0.8f, look = 0.4f, toward = 1) } +
            List(10) { face(it + 11, 0.8f, look = 0.4f, toward = 2) }
        val (first, second) = choose(group, 2)
        assertTrue("$first and $second", (first <= 10) != (second <= 10))
    }

    @Test fun aPhotoGoesBeforeAVideoFrameAndATinyFace() {
        val group = listOf(face(1, 0.75f, frame = 400L), face(2, 0.95f, small = true), face(3, 0.7f))
        assertEquals(listOf(3, 1, 2), choose(group, 3))
    }

    @Test fun unknownQualityIsTakenLastAndStillFills() {
        val group = List(6) { face(it + 1, null) } + face(9, 0.3f)
        val chosen = choose(group, 4)
        assertEquals(9, chosen.first())
        assertEquals(4, chosen.distinct().size)
        assertEquals(4, choose(List(30) { face(it + 1, null) }, 4).distinct().size)
    }

    @Test fun aHiddenPhotoOnlyWhenNothingElseIsLeft() {
        val group = List(5) { face(it + 1, 0.9f) } + face(6, 0.2f)
        assertEquals(listOf(6), choose(group, 1, avoid = List(5) { "m${it + 1}" }.toSet()))
        assertEquals(6, choose(group, 3, avoid = List(5) { "m${it + 1}" }.toSet()).first())
        assertEquals(6, choose(group, 6, avoid = List(6) { "m${it + 1}" }.toSet()).size)
    }

    @Test fun aFaceTheIndexDoesNotKnowIsTakenLast() {
        val chosen = RepresentativeFaces.choose(List(4) { id(it + 1) }, 4,
            shots = { listOf(face(3, 0.5f).shot) }, vectors = { emptyMap() })
        assertEquals(id(3), chosen.first())
        assertEquals(4, chosen.distinct().size)
    }

    @Test fun readsABoundedPartOfAnyGroupAndAnswersTheSame() {
        val group = List(30_000) { face(it + 1, (it % 97) / 97f, look = (it % 7) / 20f, toward = 1 + it % 7) }
        val chosen = choose(group, 4)
        assertEquals(RepresentativeFaces.MAX_SHOTS, askedShots)
        assertEquals(RepresentativeFaces.MAX_VECTORS, askedVectors)
        assertEquals(4, chosen.distinct().size)
        assertEquals(chosen, choose(group, 4))
    }

    @Test fun allFacesStartWithTheClearestOfEachMoment() {
        val burst = List(5) { face(it + 1, 0.9f - it * 0.01f, taken = 1_000_000L + it * 1_000L) }
        val video = List(3) { face(it + 10, 0.8f - it * 0.01f, taken = 5 * day, frame = it * 1_000L, media = "video") }
        val undated = List(2) { face(it + 20, 0.5f, taken = null) }
        val order = RepresentativeFaces.clearestOfEachMoment((undated + video + burst).map { it.shot })
            .map { it.face.localHex.toInt(16) }
        assertEquals(listOf(1, 10, 20, 21, 2, 11, 3, 12, 4, 5), order)
    }
}
