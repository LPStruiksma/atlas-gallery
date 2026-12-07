package nl.atlas.gallery

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Random
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepersistence.FaceEmbeddingVectorCodec
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * #1546 PEOPLE-SCALE-1: the owner's library on a synthetic store, sized like
 * his S24+ (Atlas 0.15.0 speed test: 263,331 photos; People numbers line of
 * 2026-11-22: 263,556 faces, 68 named people). No photos, URIs, permissions,
 * identities or network: a throwaway database with invented keys and
 * gaussian identity vectors.
 *
 * What the phone does and this replays, with time and sampled managed-heap
 * peaks per step (ATLAS_SCALE lines):
 * 1. a cold catalogue restage of 270k photos;
 * 2. a regroup of every unconfirmed face from stored vectors, in parts;
 * 3. a "low-memory kill" after a few parts: the store is closed and opened
 *    again (its onOpen recovery), the dormant catalogue revived as the host
 *    does, and a restage of the grown library (+2,000 photos) staged behind it;
 * 4. the remaining parts, then the People reads the UI and Swap person use.
 *
 * A reader thread reads People home every 2 s throughout and records how long
 * each read took and whether People was served. Asserted: People is served
 * after the first part and during the restage, a read never waits more than
 * 5 s for a writer (API 35+), and the sampled heap peak stays under 75 % of
 * the heap limit.
 *
 * Opt-in only (`-e atlasPeopleScale true`): it takes tens of minutes and runs
 * on the standalone benchmark emulator, never in the PR shards.
 */
@RunWith(AndroidJUnit4::class)
class PeopleLibraryScaleAndroidTest {
    private val args = InstrumentationRegistry.getArguments()
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val version = SFaceModel.EMBEDDER_VERSION
    private val detector = "synthetic-detector-v1"
    private val photos = args.getString("atlasPeopleScalePhotos")?.toIntOrNull() ?: 270_000
    private val faces = args.getString("atlasPeopleScaleFaces")?.toIntOrNull() ?: 263_000
    private val named = 68
    private val killAfterParts = 4
    private val runtime = Runtime.getRuntime()

    private fun used(): Long = runtime.totalMemory() - runtime.freeMemory()
    private fun log(vararg fields: Pair<String, Any?>) {
        val line = fields.joinToString(" ") { (k, v) -> "$k=$v" }
        Log.i("ATLAS_SCALE", line)
        println("ATLAS_SCALE $line")
    }

    private fun key(i: Int) = IndexedMedia("content://synthetic/primary/image/$i#photo", "generation:1")
    private fun uid(i: Int) = (i + 1).toString(16).padStart(32, '0')

    private fun contextFor(file: File): Context = object : ContextWrapper(target) {
        override fun getDatabasePath(name: String): File = file
        override fun openOrCreateDatabase(
            name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?
        ): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, factory)
        override fun openOrCreateDatabase(
            name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
            errorHandler: DatabaseErrorHandler?
        ): SQLiteDatabase = SQLiteDatabase.openDatabase(
            file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
    }

    /** Sampled managed-heap peak of one step (a 20 ms sampler; a lower bound). */
    private inner class Step(val name: String) {
        private val peak = AtomicLong(used())
        private val sampler = Executors.newSingleThreadScheduledExecutor()
        private val started = SystemClock.elapsedRealtime()
        init {
            sampler.scheduleWithFixedDelay({ peak.accumulateAndGet(used(), ::maxOf) },
                0, 20, TimeUnit.MILLISECONDS)
        }
        fun end(vararg extra: Pair<String, Any?>): Long {
            sampler.shutdownNow()
            sampler.awaitTermination(5, TimeUnit.SECONDS)
            peak.accumulateAndGet(used(), ::maxOf)
            val ms = SystemClock.elapsedRealtime() - started
            log("phase" to "step", "step" to name, "wall_ms" to ms,
                "heap_peak_bytes" to peak.get(), "heap_limit_bytes" to runtime.maxMemory(),
                *extra)
            stepPeak.accumulateAndGet(peak.get(), ::maxOf)
            return ms
        }
    }
    private val stepPeak = AtomicLong(0)

    /** Reads People home every 2 s; latency and served state per read. */
    private inner class Reader(@Volatile var epoch: String, private val store: () -> FaceIndexStore) {
        val reads = AtomicInteger()
        val served = AtomicInteger()
        val maxWaitMs = AtomicLong()
        val lastServed = AtomicBoolean(false)
        private val stop = java.util.concurrent.CountDownLatch(1)
        private val thread = Thread {
            while (stop.count > 0L) {
                val t = SystemClock.elapsedRealtime()
                val home = runCatching { store().peopleHome(epoch) }.getOrNull()
                val waited = SystemClock.elapsedRealtime() - t
                reads.incrementAndGet()
                maxWaitMs.accumulateAndGet(waited, ::maxOf)
                lastServed.set(home != null)
                if (home != null) served.incrementAndGet()
                if (waited > 1_000) log("phase" to "read", "wait_ms" to waited,
                    "served" to (home != null))
                // Pacing, not a wait for a condition: the next read in 2 s or at stop.
                try { stop.await(2, TimeUnit.SECONDS) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true; start() }
        fun stop() { stop.countDown(); thread.join(30_000) }
    }

    private fun stage(store: FaceIndexStore, epoch: String, count: Int, readable: Boolean) {
        store.beginSnapshot(epoch, keepActiveReadable = readable)
        val taken = LongArray(1024)
        for (offset in 0 until count step 1024) {
            val end = minOf(offset + 1024, count)
            for (i in offset until end) taken[i - offset] = 1_700_000_000_000L - i * 60_000L
            store.stageBatch(epoch, (offset until end).map(::key), taken.copyOf(end - offset))
        }
        store.commitSnapshot(epoch, detector, version)
    }

    /** Gallery-like identities: 68 large named people, then a long tail. */
    private fun seedFaces(store: FaceIndexStore) {
        val rnd = Random(1546)
        val dim = SFaceModel.DIMENSION
        val db = store.writableDatabase
        var face = 0
        var person = 0
        var confirmed = 0
        while (face < faces) {
            val size = if (person < named) (4_400.0 / (1 + person * 0.15)).toInt().coerceAtLeast(400)
                else (1 + Math.pow(1.0 - rnd.nextDouble(), -1.3)).toInt().coerceAtMost(300)
            val id = FloatArray(dim) { rnd.nextGaussian().toFloat() }
            val norm = Math.sqrt(id.sumOf { (it * it).toDouble() }).toFloat()
            val end = minOf(face + size, faces)
            db.beginTransaction()
            try {
                if (person < named) db.execSQL(
                    "INSERT INTO people_names(person_key,name) VALUES(?,?)",
                    arrayOf("synthetic-person-$person", "Person $person"))
                for (i in face until end) {
                    val media = key(i)
                    db.execSQL("UPDATE catalog SET state='processed' WHERE media_key=?",
                        arrayOf(media.key))
                    db.execSQL("""INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b)
                        VALUES(?,0,?,0.1,0.2,0.5,0.8)""", arrayOf<Any>(media.key, uid(i)))
                    val v = FloatArray(dim) { d ->
                        id[d] / norm + (rnd.nextGaussian() * 0.075).toFloat()
                    }
                    db.execSQL("""INSERT INTO embeddings(face_uid,source_revision,model_version,vector)
                        VALUES(?,?,?,?)""", arrayOf<Any>(uid(i), media.revision, version,
                        FaceEmbeddingVectorCodec.encode(v)))
                    if (person < named && (i - face) % 2 == 0) {
                        db.execSQL("INSERT INTO people_confirmed(face_uid,person_key) VALUES(?,?)",
                            arrayOf(uid(i), "synthetic-person-$person"))
                        confirmed++
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            face = end
            person++
        }
        // Every face waits for placement in parts, as after a regroup's first
        // part dropped the old membership (or a whole-library scan finished).
        db.execSQL("UPDATE cluster_generation SET dirty=1,pending=? WHERE singleton=1",
            arrayOf<Any>(FaceIndexStore.PUBLICATION_CONTINUES))
        log("phase" to "seed", "faces" to faces, "identities" to person, "named" to named,
            "confirmed" to confirmed)
    }

    private fun parts(store: FaceIndexStore, epoch: String, label: String, max: Int): Int {
        var n = 0
        do {
            val step = Step("$label-part-$n")
            assertTrue(store.materializeClusters(epoch))
            val work = store.lastPublicationWork
            step.end("rows_read" to work?.rowsRead, "rows_written" to work?.rowsWritten)
            n++
        } while (n < max && store.clusterPublicationContinues(epoch))
        return n
    }

    @Test fun ownersLibraryReachesServedPeopleAcrossAKillAndStaysBounded() {
        assumeTrue("Opt-in: -e atlasPeopleScale true", args.getString("atlasPeopleScale") == "true")
        val dir = File(target.cacheDir, "people-scale-" + UUID.randomUUID()).apply { check(mkdirs()) }
        val file = File(dir, "faces.db")
        log("phase" to "start", "photos" to photos, "faces" to faces, "api" to Build.VERSION.SDK_INT,
            "heap_limit_bytes" to runtime.maxMemory())
        var store = FaceIndexStore(contextFor(file))
        try {
            val first = "atlas-face-" + UUID.randomUUID()
            var step = Step("restage-cold")
            stage(store, first, photos, readable = false)
            step.end("items" to photos)

            step = Step("seed-faces-setup")
            seedFaces(store)
            step.end()

            val reader = Reader(first) { store }
            try {
                assertTrue(store.regroupPending(first))
                assertTrue(store.clusterPublicationContinues(first))
                val before = parts(store, first, "regroup", killAfterParts)
                assertNotNull("People is served between parts", store.peopleHome(first))
                log("phase" to "kill", "after_parts" to before,
                    "continues" to store.clusterPublicationContinues(first))

                // Low-memory kill: every connection closed; the next process opens the
                // file again (onOpen keeps the catalogue dormant) and revives it.
                store.close()
                step = Step("reopen")
                store = FaceIndexStore(contextFor(file))
                assertEquals(first, store.reviveDormantEpoch())
                step.end()
                assertNotNull("served again right after the restart", store.peopleHome(first))

                // The grown library restages behind the served catalogue.
                val next = "atlas-face-" + UUID.randomUUID()
                step = Step("restage-behind")
                stage(store, next, photos + 2_000, readable = true)
                step.end("items" to photos + 2_000)
                assertTrue("served during the restage", reader.served.get() > 0)
                reader.epoch = next
                assertNotNull("served right after the commit", store.peopleHome(next))

                val rest = parts(store, next, "regroup-resumed", 64)
                assertTrue(!store.clusterPublicationContinues(next))
                log("phase" to "regroup-done", "parts" to before + rest)

                step = Step("people-review")
                val review = requireNotNull(store.peopleReview(next))
                step.end("faces" to review.clusters.faceCount,
                    "unnamed" to review.clusters.unknownClusters.size,
                    "matched" to review.clusters.matched.size)
                assertEquals(faces, review.clusters.faceCount)

                step = Step("people-home")
                val home = requireNotNull(store.peopleHome(next))
                step.end("named" to home.people.size, "unnamed" to home.unnamed.size)
                assertEquals(named, home.people.size)

                step = Step("embedding-records")
                val records = store.embeddingRecords(next, key(0).key)
                step.end("records" to records.size)
            } finally {
                reader.stop()
                log("phase" to "reader", "reads" to reader.reads.get(),
                    "served" to reader.served.get(), "max_wait_ms" to reader.maxWaitMs.get())
            }
            val dbBytes = listOf(file, File(file.path + "-wal"), File(file.path + "-shm"))
                .filter { it.exists() }.sumOf { it.length() }
            log("phase" to "done", "db_bytes" to dbBytes, "heap_peak_bytes" to stepPeak.get(),
                "heap_limit_bytes" to runtime.maxMemory(), "reader_max_wait_ms" to reader.maxWaitMs.get())
            if (Build.VERSION.SDK_INT >= 35) assertTrue(
                "a People read waited ${reader.maxWaitMs.get()} ms", reader.maxWaitMs.get() < 5_000)
            assertTrue("heap peak ${stepPeak.get()} of ${runtime.maxMemory()}",
                stepPeak.get() < runtime.maxMemory() * 3 / 4)
        } finally {
            runCatching { store.close() }
            dir.deleteRecursively()
        }
    }
}
