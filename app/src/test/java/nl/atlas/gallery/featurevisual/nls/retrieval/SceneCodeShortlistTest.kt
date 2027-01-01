package nl.atlas.gallery.featurevisual.nls.retrieval

import java.nio.ByteBuffer
import kotlin.random.Random
import nl.atlas.gallery.featurevisual.store.ResidentCodes
import nl.atlas.gallery.featurevisual.store.VisualCodeSnapshot
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualRowDelta
import nl.atlas.gallery.featurevisual.store.VisualRowStamp
import nl.atlas.gallery.featurevisual.store.VisualVectorCode
import nl.atlas.gallery.featurevisual.store.VisualVectorCodec
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #2322: scoring every row on its stored int8 codes and decoding only the
 * shortlist gives exactly the top K of decoding every row.
 */
class SceneCodeShortlistTest {
    private val d = SceneCandidateRanking.DIMENSION

    private fun normalized(v: FloatArray): FloatArray {
        val n = kotlin.math.sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(v.size) { v[it] / n }
    }

    private fun code(key: String, vector: FloatArray, frame: Long? = null): VisualVectorCode {
        val q = VisualVectorCodec.encode(vector)
        return VisualVectorCode(VisualMedia(key, "r1", frame), "m", q.bytes, q.scale,
            VisualVectorCursor("e", "m", key, frame))
    }

    private fun exactTop(query: FloatArray, rows: List<VisualVectorCode>, k: Int, excluded: Set<String>) =
        (SceneCandidateRanking.rank(query, rows.map {
            SceneCandidateRanking.Candidate(it.media.key, it.media.revision, it.media.frameMs, it.decode())
        }.iterator(), k, { true }, excludedMediaKeys = excluded) as SceneCandidateRanking.Result.Ranked).hits

    private fun viaShortlist(query: FloatArray, rows: List<VisualVectorCode>, k: Int, excluded: Set<String>) =
        exactTop(query, SceneCodeShortlist.select(query, rows.iterator(), k, excluded).codes, k, excluded)

    @Test fun shortlistKeepsTheExactTopKAcrossManyQueries() {
        val random = Random(3)
        // Clustered vectors so many scores are close together near the cut.
        val centres = List(8) { FloatArray(d) { random.nextFloat() - 0.5f } }
        val rows = (0 until 6_000).map { i ->
            val c = centres[i % centres.size]
            code("k%05d".format(i), FloatArray(d) { c[it] + 0.05f * (random.nextFloat() - 0.5f) })
        }
        repeat(25) { n ->
            val query = normalized(centres[n % centres.size].copyOf().also { it[n] += 0.3f })
            for (k in listOf(1, 20, 100)) {
                val excluded = setOf("k00008", "k00016")
                assertEquals("query $n k $k", exactTop(query, rows, k, excluded), viaShortlist(query, rows, k, excluded))
            }
        }
    }

    @Test fun duplicatesTieByKeyAsTheExactRanking() {
        val v = FloatArray(d) { if (it < 4) 1f else 0f }
        val rows = (0 until 300).map { code("dup-%03d".format(299 - it), v) }
        val query = normalized(v)
        assertEquals(exactTop(query, rows, 50, emptySet()), viaShortlist(query, rows, 50, emptySet()))
    }

    @Test fun countsMatchTheWholeScan() {
        val random = Random(9)
        val rows = (0 until 500).map { code("k$it", FloatArray(d) { random.nextFloat() - .5f }) } +
            code("k-moment", FloatArray(d) { random.nextFloat() - .5f }, 2_000L)
        val result = SceneCodeShortlist.select(normalized(FloatArray(d) { 1f }), rows.iterator(), 10, setOf("k1"))
        assertEquals(501, result.scanned)
        assertEquals(0, result.skippedInvalid)
        assertEquals(10 + SceneCodeShortlist.MARGIN, result.codes.size)
    }

    /** A copy of [rows], which are in key order, as the file of one reads. */
    private fun copyOf(rows: List<VisualVectorCode>, dimension: Int): VisualCodeSnapshot {
        val codes = ByteBuffer.allocateDirect(rows.size * VisualCodeSnapshot.stride(dimension))
        val names = java.io.ByteArrayOutputStream()
        for (row in rows) {
            codes.put(row.codes).putFloat(row.scale).putLong(row.codes.sumOf { it * it }.toLong())
                .putLong(row.media.frameMs ?: -1L).putLong(names.size().toLong())
                .putInt(row.media.key.length).putInt(row.media.revision.length).putInt(0)
            names.write((row.media.key + row.media.revision).toByteArray())
        }
        codes.rewind()
        return VisualCodeSnapshot("m", dimension, rows.size, VisualRowStamp(1L, 0L), codes,
            ByteBuffer.wrap(names.toByteArray()), "copy", emptyList())
    }

    /** The copy is scored in stretches by several threads; what comes out must not show it. */
    @Test fun aCopyLongerThanOneStretchGivesWhatTheRowsOneByOneGive() {
        val random = Random(17)
        val size = 16
        fun row(i: Int, revision: String = "r1") = VisualVectorCodec.encode(FloatArray(size) { random.nextFloat() - .5f }).let {
            VisualVectorCode(VisualMedia("k%06d".format(i), revision, if (i % 9 == 0) 500L else null), "m", it.bytes, it.scale,
                VisualVectorCursor("e", "m", "k%06d".format(i), if (i % 9 == 0) 500L else null))
        }
        val rows = List(70_000, ::row)
        val changed = (0 until 70_000 step 1_777).map { row(it, "r2") }
        val resident = ResidentCodes(copyOf(rows, size),
            VisualRowDelta(changed.mapTo(HashSet()) { it.media.key }, changed, VisualRowStamp(1L, 0L)), "e")
        val now = rows.filter { it.media.key !in resident.delta.keys } + changed
        val excluded = (0 until 70_000 step 31).mapTo(HashSet()) { "k%06d".format(it) }
        for (some in listOf(null, (0 until 70_000 step 3).mapTo(HashSet()) { "k%06d".format(it) })) repeat(4) {
            val query = normalized(FloatArray(size) { random.nextFloat() - .5f })
            val served = now.filter { some == null || it.media.key in some }
            val whole = SceneCodeShortlist.select(query, served.iterator(), 40, excluded)
            val fast = SceneCodeShortlist.selectResident(query, resident, 40, excluded, some)
            assertEquals(whole.codes.map { it.media }, fast.codes.map { it.media })
            assertEquals(whole.scanned, fast.scanned)

            val found = ArrayList<VisualMedia>()
            val scanned = SceneCodeShortlist.scoresOver(query, resident, .6, some, 512, { false }) { found += it.media }
            assertEquals(served.size, scanned)
            assertEquals(served.filter { code ->
                code.codes.indices.sumOf { query[it].toDouble() * code.codes[it] } /
                    kotlin.math.sqrt(code.codes.sumOf { it * it }.toDouble()) >= .6
            }.map { it.media }, found)
            assertTrue(found.size > 100)
        }
    }

    @Test fun anAllZeroStoredRowFailsAsDecodeDoes() {
        val zero = VisualVectorCode(VisualMedia("z", "r1"), "m", ByteArray(d), 0.01f, VisualVectorCursor("e", "m", "z", null))
        assertThrows(IllegalArgumentException::class.java) {
            SceneCodeShortlist.select(normalized(FloatArray(d) { 1f }), listOf(zero).iterator(), 5, emptySet())
        }
        assertThrows(IllegalArgumentException::class.java) { zero.decode() }
    }
}
