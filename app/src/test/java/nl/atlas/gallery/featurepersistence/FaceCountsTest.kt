package nl.atlas.gallery.featurepersistence

import kotlin.random.Random
import nl.atlas.gallery.featureface.CatalogueDeltaResult
import nl.atlas.gallery.featureface.onnx.SFaceModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #1218: the kept counts are what counting every row says, whatever happens to the library, the scan and the answers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FaceCountsTest {
    private val context = RuntimeEnvironment.getApplication()

    private class Photo(val key: String, var edit: Int = 0) {
        val media get() = IndexedMedia(key, "edit:$edit")
    }

    private fun numbers(store: FaceIndexStore, sql: String) = store.readableDatabase.rawQuery(sql, null).use { c ->
        c.moveToFirst()
        List(c.columnCount, c::getInt)
    }

    private fun kept(store: FaceIndexStore) =
        numbers(store, "SELECT queued,running,processed,failed,faces,shown,later,rejected FROM face_count")

    private fun assertExact(moment: String, store: FaceIndexStore, epoch: String?): List<Int> {
        val counted = numbers(store, "SELECT ${FaceCounts.COUNTED}")
        assertEquals(moment, counted, kept(store))
        if (epoch != null) {
            val (queued, running, processed, failed, faces) = counted
            val (shown, later, rejected) = counted.drop(5)
            assertEquals(moment, IndexedFaceProgress(queued, running, processed, failed, faces), store.progress(epoch))
            assertEquals(moment, IndexedFaceReviewCounts(shown, shown - later - rejected, later, rejected), store.reviewCounts(epoch))
        }
        return counted
    }

    private fun publish(store: FaceIndexStore, epoch: String, library: List<Photo>, detector: String) {
        store.beginSnapshot(epoch, keepActiveReadable = true)
        library.chunked(11).forEach { part -> store.stageBatch(epoch, part.map(Photo::media), LongArray(part.size) { 1_000L + it }) }
        store.commitSnapshot(epoch, detector)
    }

    private fun faces(store: FaceIndexStore) =
        store.readableDatabase.rawQuery("SELECT media_key,ordinal,face_uid FROM faces ORDER BY media_key,ordinal", null).use { c ->
            buildList { while (c.moveToNext()) add(Triple(c.getString(0), c.getInt(1), c.getString(2))) }
        }

    @Test fun theyAreWhatCountingSaysWhateverHappens() {
        val most = IntArray(8)
        for (seed in 1L..12L) {
            val random = Random(seed)
            context.deleteDatabase("atlas_face_discovery.db")
            var next = 0
            var epochs = 0
            var detector = "detector-1"
            val library = MutableList(25) { Photo("content://synthetic/${next++}#photo") }
            var store = FaceIndexStore(context)
            try {
                var epoch = "counts-$seed-${epochs++}"
                publish(store, epoch, library, detector)
                for (step in 1..90) {
                    val what = random.nextInt(14)
                    when (what) {
                        in 0..3 -> repeat(1 + random.nextInt(5)) {
                            val lease = store.claim(epoch, 1_000L) ?: return@repeat
                            when (random.nextInt(8)) {
                                0 -> store.fail(lease)
                                1 -> store.skip(lease, "UNREADABLE")
                                2 -> store.release(lease)
                                3 -> Unit // still running
                                else -> {
                                    val found = random.nextInt(4)
                                    assertTrue(store.completeEmbeddings(lease, List(found) { IndexedFaceBox(0f, 0f, 1f, 1f) },
                                        List(found) { FloatArray(SFaceModel.DIMENSION).also { v -> v[random.nextInt(4)] = 1f } },
                                        SFaceModel.EMBEDDER_VERSION))
                                }
                            }
                        }
                        4 -> store.recoverInterrupted()
                        5, 6 -> faces(store).randomOrNull(random)?.let { (key, ordinal, uid) ->
                            val answer = listOf("LATER", "NOT_A_FACE", "UNREVIEWED").random(random)
                            if (random.nextBoolean()) store.reviewObservation(epoch, uid, answer) else store.review(epoch, key, ordinal, answer)
                        }
                        7, 8 -> {
                            // The whole catalogue anew: photos that came, went and changed, now and then another detector.
                            repeat(random.nextInt(4)) { library.removeAt(random.nextInt(library.size)) }
                            repeat(random.nextInt(4)) { library += Photo("content://synthetic/${next++}#photo") }
                            repeat(random.nextInt(3)) { library.random(random).edit++ }
                            if (random.nextInt(6) == 0) detector = "detector-$step"
                            epoch = "counts-$seed-${epochs++}"
                            publish(store, epoch, library, detector)
                        }
                        9, 10 -> {
                            val gone = List(random.nextInt(3)) { library.removeAt(random.nextInt(library.size)) }
                            val changed = List(random.nextInt(3)) { library.random(random) }.distinct().onEach { it.edit++ } +
                                List(random.nextInt(3)) { Photo("content://synthetic/${next++}#photo").also(library::add) }
                            val before = epoch
                            epoch = "counts-$seed-${epochs++}"
                            assertEquals(CatalogueDeltaResult.Committed, store.commitChanges(before, epoch, detector,
                                changed.map(Photo::media), LongArray(changed.size) { 2_000L + step }, gone.map(Photo::key), library.size))
                        }
                        11 -> {
                            store.close()
                            store = FaceIndexStore(context)
                            assertExact("seed $seed step $step: opened again", store, null)
                            epoch = checkNotNull(store.reviveDormantEpoch())
                        }
                        12 -> store.materializeClusters(epoch)
                        else -> {
                            // By other ways than the store's own, as a cascade or a repair would.
                            val db = store.writableDatabase
                            when (random.nextInt(4)) {
                                0 -> db.execSQL("UPDATE face_reviews SET decision=CASE decision WHEN 'LATER' THEN 'NOT_A_FACE' ELSE 'LATER' END")
                                1 -> faces(store).randomOrNull(random)?.let { db.delete("faces", "face_uid=?", arrayOf(it.third)) }
                                2 -> db.execSQL("UPDATE catalog SET state='queued' WHERE media_key=?", arrayOf(library.random(random).key))
                                else -> {
                                    db.beginTransaction()
                                    db.execSQL("DELETE FROM catalog")
                                    db.endTransaction()
                                }
                            }
                        }
                    }
                    assertExact("seed $seed step $step: $what", store, epoch).forEachIndexed { i, n -> most[i] = maxOf(most[i], n) }
                }
            } finally {
                store.close()
            }
        }
        assertTrue("every number was more than nothing: ${most.toList()}", most.all { it > 0 })
    }

    @Test fun aDatabaseWithoutThemIsCountedOnceWhenItOpens() {
        val library = List(6) { Photo("content://synthetic/$it#photo") }
        FaceIndexStore(context).use { store ->
            publish(store, "old", library, "detector-1")
            repeat(4) {
                assertTrue(store.completeEmbeddings(checkNotNull(store.claim("old", 1L)), List(2) { IndexedFaceBox(0f, 0f, 1f, 1f) },
                    List(2) { FloatArray(SFaceModel.DIMENSION).also { v -> v[0] = 1f } }, SFaceModel.EMBEDDER_VERSION))
            }
            assertTrue(store.reviewObservation("old", faces(store).first().third, "LATER"))
            // As an older Atlas leaves it.
            val db = store.writableDatabase
            val triggers = db.rawQuery("SELECT name FROM sqlite_master WHERE type='trigger' AND name LIKE 'face_count_%'", null)
                .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
            assertEquals(9, triggers.size)
            triggers.forEach { db.execSQL("DROP TRIGGER $it") }
            db.execSQL("DROP TABLE face_count")
        }
        FaceIndexStore(context).use { store ->
            assertEquals(listOf(2, 0, 4, 0, 8, 8, 1, 0), assertExact("counted", store, null))
            val epoch = checkNotNull(store.reviveDormantEpoch())
            assertTrue(store.completeEmbeddings(checkNotNull(store.claim(epoch, 1L)), emptyList(), emptyList(), SFaceModel.EMBEDDER_VERSION))
            assertExact("and moved along from there", store, epoch)
        }
    }

    /** What the status asks for is one row, however large the library is; counting would read every photo and face. */
    @Test fun aReadGoesThroughNoTableAndAnotherEpochGetsNothing() = FaceIndexStore(context).use { store ->
        publish(store, "now", List(5) { Photo("content://synthetic/$it#photo") }, "detector-1")
        assertNotNull(store.progress("now"))
        assertNull(store.progress("before"))
        assertNull(store.reviewCounts("before"))
        val plan = store.readableDatabase.rawQuery("""EXPLAIN QUERY PLAN SELECT queued FROM control c JOIN face_count USING(singleton)
            WHERE c.singleton=1 AND c.active_epoch='now'""", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(3)) } }
        assertTrue(plan.toString(), plan.size == 2 && plan.all { it.startsWith("SEARCH") && "INTEGER PRIMARY KEY" in it })
        store.invalidatePermissionScope()
        assertNull(store.progress("now"))
        assertThrows(IllegalArgumentException::class.java) { store.progress("") }
        Unit
    }
}
