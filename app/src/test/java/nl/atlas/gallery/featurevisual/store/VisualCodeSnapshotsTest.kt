package nl.atlas.gallery.featurevisual.store

import android.app.Application
import java.util.Locale
import kotlin.random.Random
import nl.atlas.gallery.featureface.CatalogueDeltaResult
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneSearchResult
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.search.SceneObservedCounts
import nl.atlas.gallery.featurevisual.search.StoreVisualVectorSource
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #2322 slice 2: a scene query scans a resident, file-mapped copy of the
 * processed rows instead of paging through SQLite. These pin that it returns
 * exactly what the paged scan of the same store returns, after every kind of
 * write the indexer and the library make while the copy is kept, and that only
 * a write that may change any row builds a new copy.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VisualCodeSnapshotsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val model = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
    private val dimension = 768
    private val random = Random(3)

    private fun vector() = FloatArray(dimension) { random.nextFloat() - 0.5f }
    private fun unit(): FloatArray {
        val v = vector()
        val n = kotlin.math.sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(dimension) { v[it] / n }
    }

    private fun photo(i: Int, revision: String = "r1") = VisualMedia("photo-%05d".format(i), revision)
    private fun video(i: Int) = VisualMedia("photo-%05dx".format(i), "r1")

    /** [photos] photos and videos every 50; every third item stays queued. */
    private fun fill(store: VisualIndexStore, epoch: String, photos: Int): List<VisualMedia> {
        val media = (0 until photos).map { photo(it) } + (0 until photos step 50).map { video(it) }
        store.beginSnapshot(epoch)
        media.chunked(VisualIndexStore.MAX_BATCH).forEach { store.stageBatch(epoch, it) }
        store.commitSnapshot(epoch, model, dimension)
        index(store, epoch, media.filterIndexed { i, _ -> i % 3 != 2 })
        return media
    }

    private fun index(store: VisualIndexStore, epoch: String, items: List<VisualMedia>) {
        for (chunk in items.chunked(256)) {
            val leases = store.claimAuthorized(epoch, model, chunk, chunk.size)
            assertEquals(chunk.size, leases.size)
            val (videos, photos) = leases.partition { it.media.key.endsWith("x") }
            assertTrue(store.completeBatch(photos.map { VisualVectorWrite(it, unit()) }, emptyList(),
                videos.map { lease -> VisualMomentsWrite(lease, listOf(0L, 1_500L, 3_000L).map { VisualMoment(it, unit()) }) }))
        }
    }

    private fun search(source: VisualVectorSource, text: FloatArray, excluded: Set<String>,
                       allowed: Set<String>? = null, query: String = "man standing") =
        VisualQueryEngine(source, { excluded }).searchScene(query, Locale.ENGLISH, SceneTextEncoder { _, _ -> text },
            observedCounts = { SceneObservedCounts() }, allowedMediaKeys = allowed)

    /** The resident scan and the paged scan of the same store give the same result. */
    private fun assertSame(store: VisualIndexStore, epoch: String, excluded: Set<String> = emptySet(),
                           allowed: Set<String>? = null): SceneSearchResult.Ranked {
        val resident = StoreVisualVectorSource(store, epoch, model)
        val paged = object : VisualVectorSource by resident {}
        val text = unit()
        val fast = search(resident, text, excluded, allowed)
        assertTrue("$fast", fast is SceneSearchResult.Ranked)
        assertEquals(search(paged, text, excluded, allowed), fast)
        return fast as SceneSearchResult.Ranked
    }

    private val builds get() = VisualCodeSnapshots.stats.builds

    @Test fun residentScanEqualsThePagedScanWithFiltersOfEverySize() {
        VisualIndexStore(app).use { store ->
            val media = fill(store, "e1", 900)
            val before = builds
            val first = assertSame(store, "e1")
            assertEquals(before + 1, builds)
            assertTrue(first.scanned > 600)
            // Few excluded keys (binary search) and many (one pass), allowed sets of both sizes.
            assertSame(store, "e1", excluded = setOf(photo(4).key, video(100).key))
            assertSame(store, "e1", excluded = media.filterIndexed { i, _ -> i % 2 == 0 }.map { it.key }.toSet())
            assertSame(store, "e1", allowed = setOf(photo(1).key, photo(7).key, video(50).key))
            assertSame(store, "e1", excluded = setOf(photo(10).key),
                allowed = media.filterIndexed { i, _ -> i % 4 != 0 }.map { it.key }.toSet())
            // Every query after the first used the same copy.
            assertEquals(before + 1, builds)
        }
    }

    @Test fun indexingAndLibraryChangesAreReadAgainWithoutANewCopy() {
        VisualIndexStore(app).use { store ->
            val media = fill(store, "e1", 600)
            assertSame(store, "e1")
            val before = builds
            // Leases taken and given back change no processed row.
            val queued = media.filterIndexed { i, _ -> i % 3 == 2 }
            val leases = store.claimAuthorized("e1", model, queued.take(20), 20)
            assertEquals(20, store.releaseBatch(leases))
            assertSame(store, "e1")
            // The indexer adds photos and replaces a video's moments.
            index(store, "e1", queued.take(40))
            assertSame(store, "e1")
            // A library change: one photo gone, one at a new revision, one new; a new epoch.
            val gone = photo(0)
            val changed = listOf(photo(1, "r2"), VisualMedia("photo-99999", "r1"))
            val rows = media.size - 1 + 1
            assertEquals(CatalogueDeltaResult.Committed,
                store.commitChanges("e1", "e2", model, dimension, changed, listOf(gone.key), rows))
            val after = assertSame(store, "e2")
            assertTrue(after.hits.none { it.media.key == gone.key || it.media.key == "photo-00001" })
            assertEquals(before, builds)
            // The old epoch is no longer served at all.
            assertNull(store.codeSnapshots.resident("e1", model) { true })
        }
    }

    @Test fun aWholeCatalogueWriteBuildsANewCopy() {
        VisualIndexStore(app).use { store ->
            val media = fill(store, "e1", 300)
            assertSame(store, "e1")
            val before = builds
            store.beginSnapshot("e2")
            store.stageBatch("e2", media.drop(10))
            store.commitSnapshot("e2", model, dimension)
            assertSame(store, "e2")
            assertEquals(before + 1, builds)
            store.deleteIndex()
            assertNull(store.codeSnapshots.resident("e2", model) { true })
        }
    }

    @Test fun moreChangedKeysThanTheLimitBuildANewCopy() {
        VisualIndexStore(app).use { store ->
            fill(store, "e1", 30)
            val stamp = store.rowStamp()
            val extra = (0 until 10).map { VisualMedia("z-%02d".format(it), "r1") }
            val rows = 30 + 1 + extra.size
            assertEquals(CatalogueDeltaResult.Committed,
                store.commitChanges("e1", "e2", model, dimension, extra, emptyList(), rows))
            assertNull(store.changedSince(stamp, "e2", model, maxKeys = 5))
            val delta = store.changedSince(stamp, "e2", model, maxKeys = 50)
            assertNotNull(delta)
            assertEquals(extra.map { it.key }.toSet(), delta!!.keys)
            // Queued rows have no vector yet.
            assertTrue(delta.rows.isEmpty())
        }
    }

    @Test fun aGrantLostWhileBuildingServesNothing() {
        VisualIndexStore(app).use { store ->
            fill(store, "e1", 1_200)
            var pages = 0
            assertNull(store.codeSnapshots.resident("e1", model) { pages++ < 1 })
            // The next query builds it whole.
            assertSame(store, "e1")
        }
    }
}
