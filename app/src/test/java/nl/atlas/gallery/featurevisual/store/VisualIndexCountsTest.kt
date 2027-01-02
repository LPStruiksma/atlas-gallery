package nl.atlas.gallery.featurevisual.store

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.random.Random
import nl.atlas.gallery.featureface.CatalogueDeltaResult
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
 * #1218: People status and every scan batch ask the visual index for its
 * counts. The store counts once and then moves the counts along with its own
 * writes. These pin that a served count always equals a full count of the file
 * made on another connection, with the joins the store used before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VisualIndexCountsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val dimension = 8
    private val vector = FloatArray(dimension) { it + 1f }

    private fun photo(i: Int, revision: Int = 1) = VisualMedia("m-%04d".format(i), "r$revision")
    private fun isVideo(media: VisualMedia) = media.key.last() == '7'

    /** The four counts as the store made them before #1218, from the committed file. */
    private fun counted(store: VisualIndexStore, epoch: String): VisualIndexProgress? {
        store.readableDatabase // the file exists
        return SQLiteDatabase.openDatabase(app.getDatabasePath("atlas_visual_index.db").path, null,
            SQLiteDatabase.OPEN_READWRITE).use { db ->
            fun count(sql: String, vararg args: String) =
                db.rawQuery(sql, args).use { it.moveToFirst(); it.getInt(0) }
            val model = db.rawQuery("SELECT model_version FROM control WHERE active_epoch=?", arrayOf(epoch))
                .use { if (it.moveToFirst()) it.getString(0) else null } ?: return@use null
            VisualIndexProgress(
                count("SELECT COUNT(*) FROM catalog WHERE state='queued'"),
                count("SELECT COUNT(*) FROM catalog WHERE state='running'"),
                count("""SELECT COUNT(*) FROM catalog c JOIN vectors v
                    ON c.media_key=v.media_key AND c.frame_ms=v.frame_ms
                    WHERE c.state='processed' AND v.revision=c.revision
                    AND v.model_version=? AND v.dimension=$dimension""", model) +
                    count("""SELECT COUNT(*) FROM catalog c WHERE c.state='processed'
                        AND c.frame_ms=-1 AND EXISTS (SELECT 1 FROM moments m
                            WHERE m.media_key=c.media_key AND m.revision=c.revision
                            AND m.model_version=? AND m.dimension=$dimension)""", model),
                count("""SELECT COUNT(*) FROM catalog c JOIN skips k
                    ON c.media_key=k.media_key AND c.frame_ms=k.frame_ms
                    WHERE c.state='processed' AND k.revision=c.revision
                    AND k.model_version=?""", model))
        }
    }

    private fun publish(store: VisualIndexStore, epoch: String, model: String, media: List<VisualMedia>,
                        behind: Boolean = false) {
        store.beginSnapshot(epoch, keepActiveReadable = behind)
        media.chunked(100).forEach { store.stageBatch(epoch, it) }
        store.commitSnapshot(epoch, model, dimension)
    }

    private fun complete(store: VisualIndexStore, leases: List<VisualIndexLease>, skip: (Int) -> Boolean): Boolean {
        val (skipped, read) = leases.withIndex().partition { skip(it.index) }
        val (videos, photos) = read.map { it.value }.partition { isVideo(it.media) }
        return store.completeBatch(photos.map { VisualVectorWrite(it, vector) }, skipped.map { it.value },
            videos.map { VisualMomentsWrite(it, listOf(VisualMoment(0, vector), VisualMoment(900, vector))) })
    }

    @Test fun everyWriteLeavesTheCountsAFullCountGives() {
        repeat(12) { seed ->
            app.deleteDatabase("atlas_visual_index.db")
            VisualIndexStore(app).use { walk(it, Random(seed), "seed $seed") }
        }
    }

    private fun walk(store: VisualIndexStore, random: Random, name: String) {
        var model = "model-a"
        var epoch = "e0"
        var next = 0
        val media = (0 until 60).associateTo(LinkedHashMap()) { photo(it).key to photo(it) }
        publish(store, epoch, model, media.values.toList())
        val held = ArrayList<VisualIndexLease>()
        val done = ArrayList<String>()
        fun check(what: String) {
            done += what
            // Twice: the first read may count, the second is served from memory.
            repeat(2) { assertEquals("$name after ${done.takeLast(6)}", counted(store, epoch), store.progress(epoch)) }
            assertNull(store.progress("another"))
        }
        check("publish")
        repeat(60) {
            val before = store.countsMade
            var kept = true
            when (random.nextInt(12)) {
                0, 1, 2 -> {
                    held += store.claimAuthorized(epoch, model, media.values.shuffled(random).take(9), 5)
                    check("claim")
                }
                3, 4, 5 -> {
                    val some = held.shuffled(random).take(random.nextInt(1, 6))
                    val ok = complete(store, some) { i -> i % 3 == 2 }
                    if (ok) held -= some.toSet()
                    check("complete ${some.size} $ok")
                }
                6 -> {
                    val some = held.shuffled(random).take(2)
                    store.releaseBatch(some)
                    held -= some.toSet()
                    check("release ${some.size}")
                }
                7 -> {
                    held.randomOrNull(random)?.let(store::recordFailure)
                    // A lease another call already used: nothing may move.
                    held.firstOrNull()?.let {
                        store.releaseBatch(listOf(it)); store.releaseBatch(listOf(it))
                        assertEquals(false, complete(store, listOf(it)) { false })
                        held -= it
                    }
                    check("failure and stale lease")
                }
                8, 9 -> {
                    val gone = media.keys.shuffled(random).take(2)
                    val edited = (media.keys - gone.toSet()).shuffled(random).take(2)
                        .map { VisualMedia(it, "r${++next + 1}") }
                    val new = photo(1000 + ++next)
                    media -= gone.toSet()
                    (edited + new).forEach { media[it.key] = it }
                    val to = "e${++next}"
                    assertEquals(CatalogueDeltaResult.Committed, store.commitChanges(epoch, to, model, dimension,
                        edited + new, gone, media.size))
                    assertNull(store.progress(epoch))
                    epoch = to
                    held.clear()
                    kept = false
                    check("changed rows")
                }
                10 -> {
                    val to = "e${++next}"
                    if (random.nextInt(3) == 0) model = "model-$next"
                    media -= media.keys.shuffled(random).take(3).toSet()
                    val behind = random.nextBoolean()
                    store.beginSnapshot(to, keepActiveReadable = behind)
                    assertEquals("$name staging", counted(store, epoch), store.progress(epoch))
                    store.stageBatch(to, media.values.toList())
                    store.commitSnapshot(to, model, dimension)
                    assertNull(store.progress(epoch))
                    epoch = to
                    held.clear()
                    kept = false
                    check("whole catalogue")
                }
                11 -> {
                    store.close() // the next call opens the file again: nothing is authorised yet
                    assertNull(store.progress(epoch))
                    assertEquals(epoch, store.reviveDormantEpoch(model, dimension))
                    held.clear()
                    kept = false
                    check("reopened")
                }
            }
            if (kept) assertEquals("$name counted again after ${done.last()}", before, store.countsMade)
        }
        store.invalidatePermissionScope()
        assertNull(store.progress(epoch))
    }

    @Test fun revokedDeletedAndRefusedWritesAreNeverServedFromMemory() {
        VisualIndexStore(app).use { store ->
            publish(store, "e1", "m", List(20) { photo(it) })
            assertEquals(20, store.progress("e1")!!.queued)
            store.invalidateSnapshotIfCurrent("e1")
            assertNull(store.progress("e1"))
            publish(store, "e2", "m", List(20) { photo(it) })
            assertNotNull(store.progress("e2"))
            // A refused delta rolls back; the readable catalogue and its counts stand.
            assertTrue(store.commitChanges("e2", "e3", "m", dimension, listOf(photo(99)), emptyList(), 20)
                is CatalogueDeltaResult.Refused)
            assertEquals(counted(store, "e2"), store.progress("e2"))
            // A staging inventory that contradicts itself clears every epoch.
            store.beginSnapshot("e4", keepActiveReadable = true)
            assertEquals(20, store.progress("e2")!!.queued)
            runCatching { store.stageBatch("e4", listOf(photo(1), photo(1, revision = 2))) }
            assertNull(store.progress("e2"))
            publish(store, "e5", "m", List(20) { photo(it) })
            assertEquals(20, store.progress("e5")!!.total)
            store.deleteIndex()
            assertNull(store.progress("e5"))
        }
    }

    /**
     * A status read beside the indexer sees some committed state, never keeps a passing one and never
     * goes back. Every chunk makes the readers count again beside its writes: that is where a count of
     * the file met a write whose kept counts had not moved yet (7 of 100 rounds before the repair).
     */
    @Test fun readsBesideTheIndexerAlwaysAddUp() = repeat(5) {
        app.deleteDatabase("atlas_visual_index.db")
        VisualIndexStore(app).use { store ->
            val media = List(300) { photo(it) }
            publish(store, "e1", "m", media)
            val stop = AtomicBoolean()
            val wrong = AtomicReference<String>()
            val readers = List(6) {
                thread {
                    var done = 0
                    while (!stop.get()) {
                        val read = try { store.progress("e1") } catch (e: RuntimeException) { wrong.set("$e"); break }
                        if (read == null || read.total != media.size || read.done < done)
                            wrong.compareAndSet(null, "$read after $done done")
                        done = read?.done ?: 0
                    }
                }
            }
            val random = Random(5)
            for (chunk in media.chunked(3)) {
                val leases = store.claimAuthorized("e1", "m", chunk, 3)
                store.beginSnapshot("s${chunk[0].key}", keepActiveReadable = true)
                assertTrue(complete(store, leases) { random.nextInt(9) == 0 })
            }
            stop.set(true)
            readers.forEach { it.join() }
            assertNull(wrong.get(), wrong.get())
            assertEquals(counted(store, "e1"), store.progress("e1"))
            assertEquals(300, store.progress("e1")!!.done)
        }
    }

    /** The next window starts where the cursor is, in the order the scan walks. */
    @Test fun queuedWindowsFollowEachOther() {
        VisualIndexStore(app).use { store ->
            val media = List(150) { photo(it) }
            publish(store, "e1", "m", media)
            val walked = ArrayList<VisualMedia>()
            while (true) {
                val window = store.queuedCandidates("e1", 64, walked.lastOrNull())!!
                if (window.isEmpty()) break
                walked += window
            }
            assertEquals(media, walked)
        }
    }
}
