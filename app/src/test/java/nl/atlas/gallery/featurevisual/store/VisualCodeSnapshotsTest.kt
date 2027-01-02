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
import nl.atlas.gallery.featurevisual.search.VisualQuery
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.search.VisualQueryStatus
import nl.atlas.gallery.featurevisual.search.VisualReference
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
 * write the indexer and the library make while the copy is kept, also over a
 * restart of the app, and that only a write that may change any row reads the
 * whole index again.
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
    private val ahead get() = VisualCodeSnapshots.stats.ahead
    private val renewals get() = VisualCodeSnapshots.stats.renewals
    private val reopened get() = VisualCodeSnapshots.stats.reopened
    private val files get() = java.io.File(app.noBackupFilesDir, "visual-scan-snapshot").listFiles().orEmpty()

    /** The app starts again: nothing of [this] store's memory is left, and the grant is proven anew. */
    private fun VisualIndexStore.restarted(epoch: String): VisualIndexStore {
        codeSnapshots.awaitKept()
        close()
        return VisualIndexStore(app).also { assertEquals(epoch, it.reviveDormantEpoch(model, dimension)) }
    }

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

    /** Find similar answers the same from the copy as from the pages, at every edge of its bands. */
    @Test fun findSimilarReadsTheSameCopy() {
        VisualIndexStore(app).use { store ->
            val probe = unit()
            // A unit vector at this cosine to the probe; the rest of it in a random direction.
            fun near(cosine: Double): FloatArray {
                val other = unit()
                var along = 0.0
                for (i in other.indices) along += other[i].toDouble() * probe[i]
                val rest = DoubleArray(dimension) { other[it] - along * probe[it] }
                val norm = kotlin.math.sqrt(rest.sumOf { it * it })
                val left = kotlin.math.sqrt(1 - cosine * cosine)
                return FloatArray(dimension) { (cosine * probe[it] + left * rest[it] / norm).toFloat() }
            }
            val media = (0 until 700).map { photo(it) } + (0 until 700 step 20).map { video(it) }
            store.beginSnapshot("e1")
            store.stageBatch("e1", media)
            store.commitSnapshot("e1", model, dimension)
            fun index(items: List<VisualMedia>) = items.chunked(200).forEach { chunk ->
                val (videos, photos) = store.claimAuthorized("e1", model, chunk, 200).partition { it.media.key.endsWith("x") }
                fun vector() = near(when (random.nextInt(4)) {
                    0 -> 0.74 + (random.nextDouble() - 0.5) * 0.004
                    1 -> 0.95 + (random.nextDouble() - 0.5) * 0.004
                    2 -> random.nextDouble() * 0.7
                    else -> 0.74 + random.nextDouble() * 0.21
                })
                assertTrue(store.completeBatch(photos.map { VisualVectorWrite(it, vector()) }, emptyList(), videos.map { lease ->
                    VisualMomentsWrite(lease, listOf(0L, 1_500L, 3_000L, 4_500L, 6_000L).map { VisualMoment(it, vector()) }) }))
            }
            index(media.filterIndexed { i, _ -> i % 5 != 0 })
            val reference = photo(1)
            fun same(allowed: Set<String>? = null, limit: Int = 500) {
                val resident = StoreVisualVectorSource(store, "e1", model)
                val paged = object : VisualVectorSource by resident {}
                for (from in listOf(VisualReference(embed = { probe }), VisualReference(reference))) {
                    val expected = VisualQueryEngine(paged).search(VisualQuery(model, from, limit), allowed)
                    val fast = VisualQueryEngine(resident).search(VisualQuery(model, from, limit), allowed)
                    assertEquals(VisualQueryStatus.OK, fast.status)
                    assertEquals(expected, fast)
                }
                assertTrue(VisualQueryEngine(resident).search(VisualQuery(model, VisualReference(embed = { probe }), limit),
                    allowed).hits.isNotEmpty())
            }
            same()
            same(limit = 7)
            // Rows that changed since the copy was made, and one screen's photos only.
            index(media.filterIndexed { i, _ -> i % 5 == 0 })
            same()
            same(allowed = media.filterIndexed { i, _ -> i % 3 == 0 }.mapTo(HashSet()) { it.key })
            same(allowed = media.take(40).mapTo(HashSet()) { it.key }, limit = 5)
            // The grant goes halfway.
            var asked = 0
            val source = StoreVisualVectorSource(store, "e1", model)
            assertEquals(VisualQueryStatus.REVOKED, VisualQueryEngine(source) { ++asked < 3 }
                .search(VisualQuery(model, VisualReference(embed = { probe }))).status)
            assertEquals(VisualQueryStatus.MODEL_MISMATCH, VisualQueryEngine(source)
                .search(VisualQuery(model, VisualReference(embed = { FloatArray(4) { 1f } }))).status)
        }
    }

    @Test fun theFirstSearchAfterARestartReadsTheCopyThatWasThere() {
        var store = VisualIndexStore(app)
        try {
            val media = fill(store, "e1", 600)
            assertSame(store, "e1")
            val built = builds
            val queued = media.filterIndexed { i, _ -> i % 3 == 2 }
            store = store.restarted("e1")
            assertSame(store, "e1")
            // Changed after the restart, and once more before the next.
            index(store, "e1", queued.take(40))
            assertSame(store, "e1")
            val rows = media.size - 1
            assertEquals(CatalogueDeltaResult.Committed, store.commitChanges("e1", "e2", model, dimension,
                listOf(photo(1, "r2")), listOf(photo(0).key), rows))
            // Nobody searches before the app stops: the next process still hears of it.
            store = store.restarted("e2")
            val after = assertSame(store, "e2")
            assertTrue(after.hits.none { it.media.key == photo(0).key || it.media.key == photo(1).key })
            index(store, "e2", listOf(photo(1, "r2")))
            assertSame(store, "e2")
            assertEquals(built, builds)
            assertEquals(2, files.size)
        } finally { store.close() }
    }

    @Test fun theScanRenewsTheCopyFromTheOldOneAndTheChangedRows() {
        var store = VisualIndexStore(app)
        try {
            var media = fill(store, "e0", 700)
            // A small index without a copy: a search reads it itself in no time.
            store.codeSnapshots.keepUp("e0", model) { true }
            assertEquals(0, files.size)
            assertSame(store, "e0")
            val built = builds
            val renewed = renewals
            var next = 5_000
            for (round in 1..12) {
                store.codeSnapshots.renewAt = 30
                val epoch = "e$round"
                // Some gone (first, last and in between), some at another revision, some new.
                val shuffled = media.shuffled(random)
                val gone = shuffled.take(4) + if (round % 3 == 0) listOf(media.minBy { it.key }, media.maxBy { it.key }) else emptyList()
                val changed = shuffled.filter { it !in gone }.drop(4).take(5).map { it.copy(revision = "r-$round") }
                val new = List(6) { if (it == 5) video(next++) else photo(next++) }
                val left = media.filter { m -> m !in gone && changed.none { it.key == m.key } }
                media = left + changed + new
                assertEquals(CatalogueDeltaResult.Committed, store.commitChanges("e${round - 1}", epoch, model,
                    dimension, changed + new, gone.map { it.key }.distinct(), media.size))
                index(store, epoch, new + changed.take(3) +
                    if (round % 4 == 0) store.queuedOf(epoch, media).take(40) else emptyList())
                store.codeSnapshots.keepUp(epoch, model) { true }
                assertSame(store, epoch)
                if (round % 5 == 0) { store = store.restarted(epoch); assertSame(store, epoch) }
            }
            assertEquals(built, builds)
            assertTrue("${renewals - renewed}", renewals - renewed in 4..12)
            store.codeSnapshots.awaitKept()
            assertEquals(2, files.size)
        } finally { store.close() }
    }

    /** #2726: whatever left the index without a usable copy, the scan makes one and no search reads the database. */
    @Test fun theScanMakesTheCopyBeforeAnybodySearches() {
        var store = VisualIndexStore(app)
        try {
            val media = fill(store, "e1", 600)
            val built = builds
            var made = ahead
            fun scanned(epoch: String) {
                store.codeSnapshots.renewAt = 300
                store.codeSnapshots.keepUp(epoch, model) { true }
                store.codeSnapshots.keepUp(epoch, model) { true }
            }
            fun madeOnceFor(epoch: String) {
                scanned(epoch)
                assertEquals(++made, ahead)
                assertSame(store, epoch)
                assertEquals(built, builds)
            }
            // Nobody ever searched.
            madeOnceFor("e1")
            // Another process finds it.
            store = store.restarted("e1")
            scanned("e1")
            assertSame(store, "e1")
            assertEquals(made, ahead)
            // A whole new catalogue, in the process that holds the old copy and with nothing left to index.
            store.beginSnapshot("e2")
            store.stageBatch("e2", media.drop(10))
            store.commitSnapshot("e2", model, dimension)
            madeOnceFor("e2")
            // A file that is not whole.
            store.codeSnapshots.awaitKept()
            files.first { it.name.endsWith(".codes") }.let { file ->
                java.io.RandomAccessFile(file, "rw").use { it.setLength(file.length() - 1) }
            }
            store = store.restarted("e2")
            madeOnceFor("e2")
            // More changes than the list holds.
            var rows = media.size - 10
            for (round in 0..1) {
                val more = (0 until 10_000).map { VisualMedia("z-$round-%05d".format(it), "r1") }
                rows += more.size
                assertEquals(CatalogueDeltaResult.Committed,
                    store.commitChanges("e${2 + round}", "e${3 + round}", model, dimension, more, emptyList(), rows))
            }
            madeOnceFor("e4")
            store.codeSnapshots.awaitKept()
            assertEquals(2, files.size)
        } finally { store.close() }
    }

    @Test fun theScanStopsMakingACopyAtOnceAndLeavesNothingBehind() {
        VisualIndexStore(app).use { store ->
            fill(store, "e1", 1_200)
            store.codeSnapshots.renewAt = 300
            val (built, made) = builds to ahead
            // Atlas is used after the first page.
            var asked = 0
            store.codeSnapshots.keepUp("e1", model) { asked++ < 2 }
            assertEquals(3, asked)
            assertEquals(0, files.size)
            // The index is deleted after the first page: what was read of it goes too.
            asked = 0
            store.codeSnapshots.keepUp("e1", model) { if (asked++ == 2) store.deleteIndex(); true }
            assertTrue("$asked", asked > 2)
            assertEquals(0, files.size)
            assertNull(store.keptCopy())
            fill(store, "e2", 1_200)
            // A search comes after the first page and makes its own: that one stays.
            asked = 0
            store.codeSnapshots.keepUp("e2", model) { if (asked++ == 2) assertSame(store, "e2"); true }
            assertEquals(built + 1, builds)
            assertSame(store, "e2")
            assertEquals(built + 1, builds)
            store.codeSnapshots.awaitKept()
            assertEquals(2, files.size)
            assertEquals(files.map { it.name.substringBefore('.') }.toSet(), setOf(store.keptCopy()!!.name))
            assertTrue("${ahead - made}", ahead - made in 1..2)
        }
    }

    @Test fun aCopyThatCannotBeWrittenIsNotTriedAfterEveryBatch() {
        VisualIndexStore(app).use { store ->
            fill(store, "e1", 600)
            store.codeSnapshots.renewAt = 300
            // Something stands where the files should go.
            val place = java.io.File(app.noBackupFilesDir, "visual-scan-snapshot")
            place.deleteRecursively()
            place.writeText("x")
            val made = ahead
            store.codeSnapshots.keepUp("e1", model) { true }
            val failure = VisualCodeSnapshots.stats.lastFailure
            assertTrue("$failure", failure!!.startsWith("ahead: java.io.IOException: "))
            var asked = 0
            store.codeSnapshots.keepUp("e1", model) { asked++; true }
            assertEquals(0, asked)
            assertEquals(made, ahead)
            // There is room again: a search makes the copy, and the scan keeps it up from then on.
            assertTrue(place.delete())
            assertSame(store, "e1")
            store.beginSnapshot("e2")
            store.stageBatch("e2", (0 until 500).map { photo(it) })
            store.commitSnapshot("e2", model, dimension)
            store.codeSnapshots.keepUp("e2", model) { true }
            assertEquals(made + 1, ahead)
        }
    }

    /** What the indexer may still claim of [media]. */
    private fun VisualIndexStore.queuedOf(epoch: String, media: List<VisualMedia>): List<VisualMedia> =
        media.chunked(256).flatMap { chunk ->
            val leases = claimAuthorized(epoch, model, chunk, chunk.size)
            releaseBatch(leases)
            leases.map { it.media }
        }

    @Test fun aQueryRenewsACopyThatFellBehindAndIsStoppedWithoutLosingIt() {
        VisualIndexStore(app).use { store ->
            val media = fill(store, "e1", 600)
            assertSame(store, "e1")
            store.codeSnapshots.maxChanged = 20
            index(store, "e1", media.filterIndexed { i, _ -> i % 3 == 2 }.take(50))
            val (built, renewed) = builds to renewals
            // The grant went while it was being renewed.
            var asked = 0
            assertNull(store.codeSnapshots.resident("e1", model) { asked++ < 3 })
            assertEquals(built to renewed, builds to renewals)
            assertSame(store, "e1")
            assertEquals(built to renewed + 1, builds to renewals)
            assertSame(store, "e1")
            assertEquals(built to renewed + 1, builds to renewals)
        }
    }

    @Test fun theStatsSayWhereTheCopyOfASearchCameFrom() {
        var store = VisualIndexStore(app)
        try {
            fill(store, "e1", 200)
            fun came(): String {
                val before = VisualCodeSnapshots.stats
                assertSame(store, "e1")
                return VisualCodeSnapshots.stats.since(before).replace(Regex("\\d+"), "#")
            }
            assertEquals("resident copy of # rows built from the database in # ms", came())
            assertEquals("resident copy of # rows was open", came())
            store = store.restarted("e1")
            assertEquals("resident copy of # rows opened again from its files", came())
        } finally { store.close() }
        assertEquals("resident copy of 9 rows made ahead by the scan in 5012 ms",
            VisualCodeSnapshots.Stats(rows = 9, ahead = 1, lastAheadMs = 5012).since(VisualCodeSnapshots.Stats()))
        assertEquals("9 rows, 70 bytes · made ahead by the scan 1x (last 5012 ms) · made while a search waited 0x · " +
            "renewed 2x (last 12 ms) · opened again 0x · last failure: keep: full",
            VisualCodeSnapshots.Stats(rows = 9, mappedBytes = 70, ahead = 1, lastAheadMs = 5012, renewals = 2,
                lastRenewalMs = 12, lastFailure = "keep: full").line())
        assertEquals("resident copy of 0 rows not used", VisualCodeSnapshots.Stats().since(VisualCodeSnapshots.Stats()))
        assertEquals("resident copy of 7 rows renewed in 12 ms, failure: keep: full",
            VisualCodeSnapshots.Stats(rows = 7, renewals = 1, lastRenewalMs = 12, lastFailure = "keep: full")
                .since(VisualCodeSnapshots.Stats()))
    }

    @Test fun nothingOfADeletedIndexStaysOnThePhone() {
        VisualIndexStore(app).use { store ->
            fill(store, "e1", 200)
            assertSame(store, "e1")
            store.codeSnapshots.awaitKept()
            assertEquals(2, files.size)
            assertNotNull(store.keptCopy())
            assertTrue(VisualCodeSnapshots.stats.rows > 0)
            store.deleteIndex()
            assertEquals(0, files.size)
            assertNull(store.keptCopy())
            assertEquals(0 to 0L, VisualCodeSnapshots.stats.let { it.rows to it.mappedBytes })
        }
    }

    @Test fun aCopyThatCannotBeTrustedIsBuiltAgain() {
        var store = VisualIndexStore(app)
        try {
            val media = fill(store, "e1", 200)
            assertSame(store, "e1")
            var built = builds
            // A file that is not whole.
            store.codeSnapshots.awaitKept()
            files.first { it.name.endsWith(".codes") }.let { file ->
                java.io.RandomAccessFile(file, "rw").use { it.setLength(file.length() - 1) }
            }
            store = store.restarted("e1")
            assertSame(store, "e1")
            assertEquals(++built, builds)
            assertTrue("${VisualCodeSnapshots.stats.lastFailure}", VisualCodeSnapshots.stats.lastFailure!!.startsWith("reopen: "))
            // A whole new catalogue, after which nobody searched before the app stopped.
            store.beginSnapshot("e2")
            store.stageBatch("e2", media.drop(10))
            store.commitSnapshot("e2", model, dimension)
            store = store.restarted("e2")
            assertSame(store, "e2")
            assertEquals(++built, builds)
            // Files that no database line names, such as those of an older version.
            java.io.File(app.noBackupFilesDir, "visual-scan-snapshot/snap-old.codes").writeText("old")
            store = store.restarted("e2")
            assertSame(store, "e2")
            assertEquals(built, builds)
            assertEquals(2, files.size)
        } finally { store.close() }
    }

    @Test fun moreChangesThanTheListHoldsReadTheWholeIndexAgain() {
        VisualIndexStore(app).use { store ->
            fill(store, "e1", 30)
            val start = store.rowStamp()
            val all = store.codeSnapshots
            assertSame(store, "e1")
            val built = builds
            var rows = 31
            fun add(epoch: String, before: String, from: Int, count: Int) {
                val more = (from until from + count).map { VisualMedia("z-%06d".format(it), "r1") }
                rows += count
                assertEquals(CatalogueDeltaResult.Committed,
                    store.commitChanges(before, epoch, model, dimension, more, emptyList(), rows))
            }
            add("e2", "e1", 0, 10_000)
            assertNotNull(store.changedSince(start, "e2", model, VisualIndexStore.MAX_JOURNAL))
            add("e3", "e2", 10_000, 10_000)
            assertNull(store.changedSince(start, "e3", model, VisualIndexStore.MAX_JOURNAL))
            assertSame(store, "e3")
            assertEquals(built + 1, builds)
            // More at once than the list can hold: no copy is trusted, and nothing is listed.
            val stamp = store.rowStamp()
            add("e4", "e3", 20_000, VisualIndexStore.MAX_JOURNAL + 1)
            assertNull(store.changedSince(stamp, "e4", model, Int.MAX_VALUE - 1))
            assertNull(store.keptCopy())
            assertSame(store, "e4")
            assertEquals(built + 2, builds)
            all.awaitKept()
        }
    }
}
