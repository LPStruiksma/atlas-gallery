package nl.atlas.gallery.featurevisual.store

import android.app.Application
import java.util.Locale
import kotlin.random.Random
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneSearchResult
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.search.StoreVisualVectorSource
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #2322: the vector pages of a scene query. On the owner's phone, with 110k of
 * 272k photos indexed, comparing a query with the index took 24 s, because the
 * keyset continuation could not use the index range: each page walked every
 * processed row from the start again. These pin the row-value range in the
 * query plan, the same rows in the same order for every page size, and the
 * same scene results from the code shortlist as from decoded vectors.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VisualVectorPageQueryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val model = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
    private val dimension = 768

    private fun unit(random: Random) = FloatArray(dimension) { random.nextFloat() - 0.5f }

    /** Photos (some never indexed) and two videos with moments, in key order mixed together. */
    private fun fill(store: VisualIndexStore, epoch: String, photos: Int, seed: Int = 7) {
        val random = Random(seed)
        val media = (0 until photos).map { VisualMedia("photo-%05d".format(it), "r1") } +
            listOf(VisualMedia("photo-00010x", "r1"), VisualMedia("photo-00500x", "r1"))
        store.beginSnapshot(epoch)
        media.chunked(VisualIndexStore.MAX_BATCH).forEach { store.stageBatch(epoch, it) }
        store.commitSnapshot(epoch, model, dimension)
        // Every third photo stays queued, so processed rows are interleaved with others.
        val indexed = media.filterIndexed { i, m -> m.key.endsWith("x") || i % 3 != 2 }
        for (chunk in indexed.chunked(256)) {
            val leases = store.claimAuthorized(epoch, model, chunk, chunk.size)
            assertEquals(chunk.size, leases.size)
            val photosOnly = leases.filterNot { it.media.key.endsWith("x") }
            val videos = leases.filter { it.media.key.endsWith("x") }.map { lease ->
                VisualMomentsWrite(lease, listOf(0L, 2_000L, 4_000L).map { VisualMoment(it, unit(random)) })
            }
            assertTrue(store.completeBatch(photosOnly.map { VisualVectorWrite(it, unit(random)) },
                emptyList(), videos))
        }
    }

    private fun all(store: VisualIndexStore, epoch: String, limit: Int): List<VisualVectorCode> {
        val out = ArrayList<VisualVectorCode>()
        var after: VisualVectorCursor? = null
        while (true) {
            val page = store.loadActiveVectorCodes(epoch, model, after, limit)
            out += page
            if (page.size < limit) return out
            after = page.last().cursor
        }
    }

    @Test fun continuedPagesSeekTheIndexRangeInsteadOfRescanning() {
        VisualIndexStore(app).use { store ->
            fill(store, "e1", 30)
            val db = store.readableDatabase
            fun plan(sql: String, args: Array<String>): String =
                db.rawQuery("EXPLAIN QUERY PLAN $sql", args).use { c ->
                    buildList { while (c.moveToNext()) add(c.getString(3)) }.joinToString(" | ")
                }
            val args = arrayOf(model, "$dimension", "photo-00003", "-1", "512")
            val photos = plan(VisualIndexStore.activePhotoPageSql(true), args)
            val moments = plan(VisualIndexStore.activeMomentPageSql(true), args)
            // The continuation is part of the index search, not a filter after it.
            assertTrue(photos, photos.startsWith("SEARCH c USING INDEX catalog_queue (state=? AND (media_key,frame_ms)>(?,?))"))
            assertTrue(moments, moments.startsWith("SEARCH m USING INDEX sqlite_autoindex_moments_1 ((media_key,frame_ms)>(?,?))"))
            // Already in (key, frame) order: no sort of everything after the cursor.
            assertTrue(photos, "TEMP B-TREE" !in photos)
            assertTrue(moments, "TEMP B-TREE" !in moments)
        }
    }

    @Test fun everyPageSizeGivesTheSameRowsInOrder() {
        VisualIndexStore(app).use { store ->
            fill(store, "e1", 700)
            val whole = all(store, "e1", 512).map { it.cursor }
            // 2 of 3 of 700 photos plus 2 videos of 3 moments.
            assertEquals(467 + 6, whole.size)
            assertEquals(whole.sortedWith(compareBy({ it.mediaKey }, { it.frameMs ?: -1L })), whole)
            for (limit in listOf(1, 7, 64, 333)) {
                assertEquals("limit $limit", whole, all(store, "e1", limit).map { it.cursor })
            }
            // The decoded API reads the same rows and decodes the same codes.
            val decoded = store.loadActiveVectors("e1", model, null, 512)
            val codes = store.loadActiveVectorCodes("e1", model, null, 512)
            assertEquals(decoded.map { it.cursor }, codes.map { it.cursor })
            decoded.zip(codes).forEach { (d, c) -> assertTrue(d.vector.contentEquals(c.decode())) }
        }
    }

    @Test fun shortlistedSceneSearchEqualsTheDecodedScan() {
        VisualIndexStore(app).use { store ->
            fill(store, "e1", 1_500, seed = 11)
            val random = Random(5)
            val store1 = StoreVisualVectorSource(store, "e1", model)
            // The same store read through the decoded pages only.
            val decodedOnly = object : VisualVectorSource by store1 {}
            for (query in listOf("man standing", "two people at the beach", "no dog")) {
                val text = FloatArray(dimension) { random.nextFloat() - 0.5f }.let { v ->
                    val n = kotlin.math.sqrt(v.sumOf { (it * it).toDouble() }).toFloat(); FloatArray(dimension) { v[it] / n }
                }
                val encoder = SceneTextEncoder { _, _ -> text }
                val excluded = setOf("photo-00004", "photo-00100")
                fun run(source: VisualVectorSource) = VisualQueryEngine(source, { excluded })
                    .searchScene(query, Locale.ENGLISH, encoder)
                val fast = run(store1)
                val slow = run(decodedOnly)
                assertTrue("$query: $fast", fast is SceneSearchResult.Ranked)
                assertEquals(query, slow, fast)
                fast as SceneSearchResult.Ranked
                assertTrue(fast.hits.none { it.media.key in excluded })
            }
            // Allowed keys (chips) limit the shortlist like the decoded scan.
            val allowed = (0 until 1_500 step 5).map { "photo-%05d".format(it) }.toSet()
            val text = FloatArray(dimension).also { it[0] = 1f }
            val encoder = SceneTextEncoder { _, _ -> text }
            fun run(source: VisualVectorSource) = VisualQueryEngine(source)
                .searchScene("man standing", Locale.ENGLISH, encoder, observedCounts = { nl.atlas.gallery.featurevisual.search.SceneObservedCounts() },
                    allowedMediaKeys = allowed)
            assertEquals(run(object : VisualVectorSource by store1 {}), run(store1))
        }
    }

    @Test fun revokedMidScanStillPublishesNothingOnTheFastPath() {
        VisualIndexStore(app).use { store ->
            fill(store, "e1", 1_600)
            var pages = 0
            val source = object : nl.atlas.gallery.featurevisual.search.VisualVectorCodeSource by StoreVisualVectorSource(store, "e1", model) {
                override fun codePage(after: VisualVectorCursor?, limit: Int) =
                    StoreVisualVectorSource(store, "e1", model).codePage(after, limit).also { pages++ }
            }
            val text = FloatArray(dimension).also { it[1] = 1f }
            val result = VisualQueryEngine(source) { pages < 2 }
                .searchScene("man standing", Locale.ENGLISH, SceneTextEncoder { _, _ -> text })
            assertEquals(SceneSearchResult.Stopped("REVOKED"), result)
        }
    }
}
