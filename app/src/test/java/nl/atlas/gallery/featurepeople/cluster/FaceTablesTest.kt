package nl.atlas.gallery.featurepeople.cluster

import kotlin.random.Random
import nl.atlas.gallery.featureface.NativeFaceObservationId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** #2349: the compact tables answer exactly as the java.util collections they replace. */
class FaceTablesTest {
    private fun id(n: Int) = NativeFaceObservationId("%032x".format(n))
    private fun face(n: Int) = FaceEmbedding(id(n), "m", floatArrayOf(1f, 0f))

    private fun assertSameAs(expected: Map<NativeFaceObservationId, FaceEmbedding>, table: FaceTable, ids: Int) {
        assertEquals(expected.size, table.size)
        for (n in 0 until ids) assertSame("$n", expected[id(n)], table[id(n)])
        assertEquals(expected.keys, table.keys.toSet())
        assertEquals(expected.size, table.values.count())
        for ((key, value) in table) assertSame(expected[key], value)
    }

    /** Few slots and many removals: a removed face must not hide the ones that were pushed past it. */
    @Test fun aFaceTableIsAHashMapThroughRandomAddsAndRemoves() {
        for (seed in 0 until 40) {
            val random = Random(seed)
            val ids = 10 + random.nextInt(300)
            val expected = HashMap<NativeFaceObservationId, FaceEmbedding>()
            val table = FaceTable(0)
            repeat(1_500) {
                val n = random.nextInt(ids)
                if (random.nextInt(100) < 55) {
                    if (id(n) !in expected) face(n).let { expected[id(n)] = it; assertTrue(table.add(it)) }
                } else { expected.remove(id(n)); table.remove(id(n)) }
            }
            assertSameAs(expected, table, ids)
        }
    }

    @Test fun facesWhoseNumbersHashAlikeAreTwo() {
        val random = Random(3)
        val seen = HashMap<Int, NativeFaceObservationId>()
        var one = id(0)
        var other: NativeFaceObservationId? = null
        while (other == null) {
            one = NativeFaceObservationId("%016x%016x".format(random.nextLong(), random.nextLong()))
            other = seen.put(one.localHex.hashCode(), one)?.takeIf { it != one }
        }
        val table = FaceTable(2)
        assertTrue(table.add(FaceEmbedding(one, "m", floatArrayOf(1f, 0f))))
        assertNull(table[other])
        assertTrue(table.add(FaceEmbedding(other, "m", floatArrayOf(0f, 1f))))
        assertEquals(listOf(one, other), listOf(one, other).map { table[it]?.observation })
    }

    /** #2392: also from as many faces as several threads look through. */
    @Test fun theFacesATestSaysYesToAreFoundOnceEach() {
        for (count in listOf(0, 1, 40, 30_000)) {
            val table = FaceTable(count)
            repeat(count) { table.add(face(it)) }
            for (some in listOf(table, table.toMap())) for (every in listOf(1, 3, count + 1)) {
                val expected = (0 until count step every).map(::id)
                val found = FaceTable.observations(some) { it.observation.localHex.toInt(16) % every == 0 }
                assertEquals("$count, every $every", expected, found.sortedBy { it.localHex })
            }
        }
    }

    @Test fun aCopyLeavesTheOriginalAsItWas() {
        val original = FaceTable(3)
        val faces = List(100, ::face).onEach { original.add(it) }
        val copy = FaceTable.copyOf(original, 50)
        copy.remove(id(7))
        copy.add(face(500))
        assertSameAs(faces.associateBy { it.observation }, original, 501)
        assertNull(copy[id(7)])
        assertEquals(100, copy.size)
        // One with other slots, and one of a map that is no face table.
        for (from in listOf(original, faces.associateBy { it.observation })) {
            val larger = FaceTable.copyOf(from, 900)
            for (n in 100 until 1_000) assertTrue(larger.add(face(n)))
            for (face in faces) assertSame(face, larger[face.observation])
            assertEquals(1_000, larger.size)
        }
    }

    @Test fun numbersAnswerAsAMapAndSayWhenThereIsNone() {
        val random = Random(1)
        val expected = HashMap<NativeFaceObservationId, Int>()
        val numbers = FaceNumbers()
        repeat(5_000) {
            val n = random.nextInt(2_000)
            expected[id(n)] = it
            numbers[id(n)] = it
        }
        for (n in 0 until 2_100) {
            assertEquals(expected[id(n)] ?: FaceNumbers.NONE, numbers[id(n)])
            assertEquals(id(n) in expected, id(n) in numbers)
        }
    }

    @Test fun frameKeysAreASetWithoutZero() {
        val random = Random(2)
        val expected = HashSet<Long>()
        val keys = FrameKeys(1)
        val more = FrameKeys(4)
        repeat(3_000) {
            val key = random.nextLong(-1_500, 1_500)
            if (it % 2 == 0) keys.add(key) else more.add(key)
            if (key != 0L) expected += key
        }
        keys.addAll(more)
        for (key in -1_600L..1_600L) assertEquals("$key", key in expected, key in keys)
        assertTrue(keys.any { it == expected.first() })
        assertFalse(keys.any { it == 0L || it > 1_500 })
    }
}
