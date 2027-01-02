package nl.atlas.gallery.featurepeople.cluster

import kotlin.random.Random
import nl.atlas.gallery.featureface.NativeFaceObservationId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** #2736: the pages answer exactly as the java.util.HashMap they replace, and what a copy shares stays as it was. */
class FacePagesTest {
    private fun id(n: Int) = NativeFaceObservationId("%032x".format(n))
    private fun person(n: Int) = PersonKey("person-$n")

    private fun assertSameAs(expected: Map<NativeFaceObservationId, PersonKey>, faces: ConfirmedFaces, ids: Int) {
        assertEquals(expected.size, faces.size)
        for (n in 0 until ids) {
            assertEquals("$n", expected[id(n)], faces[id(n)])
            assertEquals("$n", id(n) in expected, id(n) in faces)
        }
        assertEquals(expected.keys, faces.keys.toSet())
        assertEquals(expected.values.groupingBy { it }.eachCount(), faces.values.groupingBy { it }.eachCount())
        assertEquals(expected, faces.entries.associate { it.key to it.value })
        val each = HashMap<NativeFaceObservationId, PersonKey>()
        faces.eachFace { face, person -> assertNull(each.put(face, person)) }
        assertEquals(expected, each)
        assertTrue(expected == faces && faces == expected && faces.hashCode() == expected.hashCode())
    }

    /** An answer goes on from the last state or, after Undo, from one before it. None of them may change for it. */
    @Test fun everyCopyStaysAsItWasThroughRandomAnswersAndUndo() {
        for (seed in 0 until 25) {
            val random = Random(seed)
            val ids = 10 + random.nextInt(1_500)
            var expected = HashMap<NativeFaceObservationId, PersonKey>()
            var faces = ConfirmedFaces()
            val before = ArrayList<Pair<Map<NativeFaceObservationId, PersonKey>, ConfirmedFaces>>()
            repeat(4_000) {
                val face = id(random.nextInt(ids))
                if (random.nextInt(100) < 60) person(random.nextInt(9)).let { expected[face] = it; faces[face] = it }
                else assertEquals(expected.remove(face), faces.remove(face))
                if (random.nextInt(150) == 0) {
                    before += expected to faces
                    val from = if (random.nextInt(4) == 0) before[random.nextInt(before.size)] else before.last()
                    expected = HashMap(from.first)
                    faces = ConfirmedFaces.copyOf(from.second)
                }
            }
            for ((then, kept) in before + (expected to faces)) assertSameAs(then, kept, ids)
        }
    }

    @Test fun whatTwoMapsSayOtherwiseIsFoundAlsoWhereTheyShareNothing() {
        for (seed in 0 until 25) {
            val random = Random(seed)
            val some = List(random.nextInt(2_000)) { id(random.nextInt(3_000)) to person(random.nextInt(5)) }.toMap()
            val one = ConfirmedFaces.of(some)
            val copy = ConfirmedFaces.copyOf(one)
            repeat(random.nextInt(30)) {
                val face = id(random.nextInt(3_000))
                if (random.nextBoolean()) copy.remove(face) else copy[face] = person(random.nextInt(5))
            }
            val apart = ConfirmedFaces(random.nextInt(9_000)).also {
                for ((face, person) in copy.entries.shuffled(random)) it[face] = person
            }
            fun other(a: Map<NativeFaceObservationId, PersonKey>, b: Map<NativeFaceObservationId, PersonKey>) =
                HashMap<NativeFaceObservationId, PersonKey>().also { ConfirmedFaces.of(a).eachOtherThan(b) { f, p -> it[f] = p } }
            for (b in listOf(copy, apart, HashMap(copy))) {
                assertEquals(some.filter { (face, person) -> copy[face] != person }, other(one, b))
                assertEquals(copy.filter { (face, person) -> some[face] != person }, other(b, one))
                assertEquals(some == copy.toMap(), one == b)
                assertEquals(copy, b)
            }
        }
    }

    @Test fun anAnswerAboutAFewFacesKeepsNearlyAllPages() {
        val all = ConfirmedFaces(150_000)
        for (n in 0 until 150_000) all[id(n)] = person(n % 300)
        val answered = ConfirmedFaces.copyOf(all)
        for (n in 0 until 10) answered[id(n * 1_000)] = person(7_000)
        answered.remove(id(77))
        val pages = all.slots / (FacePages.LOW + 1)
        val shared = (0 until all.slots step FacePages.LOW + 1).count { answered.sharesPage(it, all) }
        // A face that is taken out may move others, into the next page at most.
        assertTrue("$shared of $pages", pages >= 1_000 && shared in pages - 13 until pages - 5)
        // What is said again is no change.
        val same = ConfirmedFaces.copyOf(all)
        for (n in 0 until 1_000) same[id(n)] = person(n % 300)
        assertTrue((0 until all.slots step FacePages.LOW + 1).all { same.sharesPage(it, all) })
        assertNotEquals(all, answered)
    }

    @Test fun aFaceAndAPersonHaveOneText() {
        fun other(text: String) = String(text.toCharArray())
        val faces = List(500) { FaceEmbedding(id(it), "m", floatArrayOf(1f, 0f)) }
        val rows = (0 until 600).associate { NativeFaceObservationId(other(id(it).localHex)) to PersonKey(other("person")) }
        val confirmed = ConfirmedFaces.of(rows)
        confirmed.shareKeysWith(faces.associateBy { it.observation })
        assertSameAs(rows, confirmed, 700)
        val own = faces.associate { it.observation.localHex to it.observation.localHex }
        for (face in confirmed.keys) own[face.localHex]?.let { assertSame(it, face.localHex) }
        val person = confirmed.values.first().value
        for (one in confirmed.values) assertSame(person, one.value)
    }

    @Test fun theFacesOfOnePerson() {
        val faces = ConfirmedFaces.of((0 until 900).associate { id(it) to person(it % 7) })
        assertEquals((0 until 900).filter { it % 7 == 3 }.map(::id).toSet(), faces.of(person(3)))
        assertEquals(emptySet<NativeFaceObservationId>(), faces.of(person(8)))
    }

    @Test fun aMatchIsTheOneThatWasPutIn() {
        val match = PersonMatch(person(1), 0.5f)
        val matched = MatchedFaces.of(mapOf(id(1) to match))
        val copy = MatchedFaces.copyOf(matched)
        copy[id(2)] = match
        assertSame(match, copy[id(1)])
        assertEquals(setOf(id(1)), matched.keys.toSet())
        assertEquals(setOf(id(1), id(2)), copy.keys.toSet())
    }
}
