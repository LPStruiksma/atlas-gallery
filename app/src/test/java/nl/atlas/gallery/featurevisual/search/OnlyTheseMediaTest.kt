package nl.atlas.gallery.featurevisual.search

import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** FIND-2 (#181): the index of one screen, read in the engine's own pages. */
class OnlyTheseMediaTest {
    private fun key(n: Int) = "k%04d".format(n)

    /** One vector for each of [count] items, and two for every fifth (a video). */
    private class Index(count: Int, key: (Int) -> String) : VisualVectorSource {
        override val modelVersion = "test:1"
        val rows = (0 until count).flatMap { n ->
            if (n % 5 == 0) listOf(VisualMedia(key(n), "r", 0L), VisualMedia(key(n), "r", 1000L))
            else listOf(VisualMedia(key(n), "r", null))
        }
        var reads = 0
        override fun page(after: VisualVectorCursor?, limit: Int): List<VisualIndexedVector> {
            reads++
            val from = if (after == null) 0
                else rows.indexOfFirst { it.key == after.mediaKey && it.frameMs == after.frameMs } + 1
            return rows.drop(from).take(limit).map {
                VisualIndexedVector(it, modelVersion, floatArrayOf(1f), VisualVectorCursor("e", modelVersion, it.key, it.frameMs))
            }
        }
        override fun lookup(media: VisualMedia): FloatArray? = null
    }

    /** Reads as the engine does: a page shorter than asked for is the last one. */
    private fun readAll(source: VisualVectorSource, limit: Int): List<VisualMedia> {
        val all = ArrayList<VisualMedia>()
        var after: VisualVectorCursor? = null
        while (true) {
            val page = source.page(after, limit)
            all += page.map { it.media }
            if (page.size < limit) return all
            after = page.last().cursor
        }
    }

    @Test fun everyItemOfTheScreenIsReadWhateverThePageSize() {
        val index = Index(200, ::key)
        val keys = setOf(0, 3, 4, 77, 100, 199).mapTo(HashSet(), ::key)
        val expected = index.rows.filter { it.key in keys }
        for (limit in listOf(1, 2, 3, 7, 50, 500))
            assertEquals("pages of $limit", expected, readAll(OnlyTheseMedia(index, keys) { true }, limit))
    }

    @Test fun aRevokeStopsTheReadingBetweenPages() {
        val index = Index(200, ::key)
        var allowed = 3
        val page = OnlyTheseMedia(index, setOf(key(199))) { allowed-- > 0 }.page(null, 10)
        assertTrue(page.isEmpty())
        assertEquals(3, index.reads)
    }
}
