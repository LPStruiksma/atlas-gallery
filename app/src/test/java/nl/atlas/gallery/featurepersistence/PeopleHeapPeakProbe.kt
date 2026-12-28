package nl.atlas.gallery.featurepersistence

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.sqrt
import kotlin.random.Random
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.SamePersonQuestion
import nl.atlas.gallery.featurepeopleui.buildNativePeopleCollectionProjection
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.featurepeopleui.samePersonAnswer
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #2349: what People holds in memory at the owner's library size (338,624 faces, 35,801 groups) when it
 * places new faces, reads the review, does both at once, groups everything again in parts (#2383), or gets
 * answers in a row and makes the People page's strips after each. Synthetic vectors in a throwaway database,
 * through the real [FaceIndexStore]. Every sample is a class histogram of live objects only, so garbage does
 * not count. JVM numbers: close to, not the same as, a phone's.
 *
 *     ATLAS_HEAP_PEAK=publish,review,both,regroup,answers,strips \
 *         gradle :app:testDebugUnitTest --tests '*PeopleHeapPeakProbe'
 *
 * ATLAS_HEAP_PEAK_FACES overrides the library size.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PeopleHeapPeakProbe {
    private val dim = SFaceModel.DIMENSION
    private val epoch = "live"

    private class Sample(val bytes: Long, val top: String)

    private fun histogram(): Sample {
        // By reflection: the Android compile classpath has no java.management.
        val objectName = Class.forName("javax.management.ObjectName")
        val server = Class.forName("java.lang.management.ManagementFactory")
            .getMethod("getPlatformMBeanServer").invoke(null)
        val text = Class.forName("javax.management.MBeanServer").getMethod("invoke", objectName,
            String::class.java, Array<Any>::class.java, Array<String>::class.java).invoke(server,
            objectName.getConstructor(String::class.java)
                .newInstance("com.sun.management:type=DiagnosticCommand"),
            "gcClassHistogram", arrayOf<Any?>(null), arrayOf(Array<String>::class.java.name)) as String
        val rows = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val total = rows.last { it.startsWith("Total") }.split(Regex("\\s+"))[2].toLong()
        return Sample(total, rows.filter { it[0].isDigit() }.take(16).joinToString("\n"))
    }

    private fun measure(name: String, work: () -> Any?) {
        System.gc()
        val before = histogram()
        val stop = AtomicBoolean()
        var peak = before
        val sampler = thread(isDaemon = true) {
            while (!stop.get()) {
                val began = System.nanoTime()
                // The histogram skips its own collection while SQLite pins an array, this one waits.
                System.gc()
                histogram().let { if (it.bytes > peak.bytes) peak = it }
                // Leaves the work four fifths of the time.
                Thread.sleep((System.nanoTime() - began) / 250_000)
            }
        }
        val at = System.nanoTime()
        val kept = work()
        val ms = (System.nanoTime() - at) / 1_000_000
        stop.set(true); sampler.join()
        System.gc()
        val after = histogram()
        println("HEAP_PEAK $name peak_mb=${(peak.bytes - before.bytes) shr 20} " +
            "retained_mb=${(after.bytes - before.bytes) shr 20} base_mb=${before.bytes shr 20} sampled_ms=$ms " +
            "kept=${kept != null}\n${peak.top}")
    }

    private fun context(file: File): Context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getApplicationContext(): Context = this
        override fun getDatabasePath(name: String) = file
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
            SQLiteDatabase.openOrCreateDatabase(file, factory)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                                          errorHandler: DatabaseErrorHandler?) =
            SQLiteDatabase.openDatabase(file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
    }

    private fun uid(n: Int) = "%032x".format(n + 1)
    private fun Random.gaussian() = (sqrt(-2.0 * kotlin.math.ln(nextDouble().coerceAtLeast(1e-12))) *
        kotlin.math.cos(2 * Math.PI * nextDouble())).toFloat()

    /** Named people hold a quarter of the faces, most of them without a confirmation, like the owner's. */
    private fun seed(file: File, faces: Int, pending: Int) {
        val rng = Random(2349)
        val groups = ArrayList<Int>()
        val named = faces / 4
        // Half of the unnamed groups are one face, the others are a few large and many small ones.
        val target = (faces * 35_761L / 338_624).toInt()
        val single = target / 2
        val large = target - single
        val shares = DoubleArray(large) { 1.0 / (it + 20) }
        val spare = faces - named - single - 2 * large
        for (share in shares) groups += 2 + (spare * share / shares.sum()).toInt()
        groups[0] += faces - named - single - groups.sum()
        repeat(single) { groups += 1 }
        FaceIndexStore(context(file)).use { store ->
            store.beginSnapshot(epoch)
            val total = faces + pending
            // One face to a photo, until that would be more photos than the index takes. Then a photo's
            // faces lie far apart in the seeding order: two of one person in a photo are kept apart.
            val perPhoto = (total - 1) / 500_000 + 1
            val photos = (total - 1) / perPhoto + 1
            for (from in 0 until photos step 1024)
                store.stageBatch(epoch, (from until minOf(from + 1024, photos)).map { IndexedMedia("content://media/external_primary/images/media/$it#photo", "generation:1") })
            store.commitSnapshot(epoch, "detector", SFaceModel.EMBEDDER_VERSION)
            val db = store.writableDatabase
            db.beginTransaction()
            db.execSQL("UPDATE catalog SET state='processed'")
            val face = db.compileStatement("INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b) VALUES(?,?,?,0,0,1,1)")
            val vector = db.compileStatement("INSERT INTO embeddings VALUES(?,'generation:1',?,?)")
            val member = db.compileStatement("INSERT INTO cluster_members VALUES(?,?)")
            val confirmed = db.compileStatement("INSERT INTO people_confirmed VALUES(?,?)")
            val matched = db.compileStatement("INSERT INTO people_matched VALUES(?,?)")
            // Ids in a random order, as real ones are.
            val ids = (0 until total).shuffled(rng)
            var at = 0
            fun add(center: FloatArray): String {
                val id = uid(ids[at])
                face.bindString(1, "content://media/external_primary/images/media/${at % photos}#photo")
                face.bindLong(2, (at / photos).toLong()); face.bindString(3, id)
                face.executeInsert()
                vector.bindString(1, id); vector.bindString(2, SFaceModel.EMBEDDER_VERSION)
                vector.bindBlob(3, FaceEmbeddingVectorCodec.encode(FloatArray(dim) { center[it] + 0.04f * rng.gaussian() }))
                vector.executeInsert()
                at++
                return id
            }
            fun center(): FloatArray {
                val c = FloatArray(dim) { rng.gaussian() }
                val n = sqrt(c.sumOf { it.toDouble() * it }).toFloat()
                return FloatArray(dim) { c[it] / n }
            }
            for (p in 0 until 40) {
                db.execSQL("INSERT INTO people_names VALUES(?,?)", arrayOf("person-$p", "Synthetic $p"))
                val c = center()
                for (k in 0 until named / 40) {
                    val id = add(c)
                    if (k % 16 == 0) { confirmed.bindString(1, id); confirmed.bindString(2, "person-$p"); confirmed.executeInsert() }
                    else {
                        member.bindString(1, id); member.bindString(2, id); member.executeInsert()
                        matched.bindString(1, id); matched.bindString(2, "person-$p"); matched.executeInsert()
                    }
                }
            }
            for (g in groups) {
                val c = center()
                val members = List(g) { add(c) }
                val anchor = members.min()
                for (m in members) { member.bindString(1, m); member.bindString(2, anchor); member.executeInsert() }
            }
            while (at < total) add(center())
            db.execSQL("INSERT OR REPLACE INTO cluster_policy VALUES(1,?)", arrayOf(ClusterPolicy.DEFAULT.fingerprint))
            db.execSQL("UPDATE cluster_generation SET dirty=1,pending=$pending,published=${faces}")
            // As after a publication: the last one stays readable while new faces wait.
            db.execSQL("UPDATE people_matched_generation SET revision=(SELECT revision FROM people_review_generation)")
            db.setTransactionSuccessful()
            db.endTransaction()
        }
    }

    /** Small, so it always runs: the second read finds the first one's faces instead of decoding all of them again. */
    @Test fun twoReadsAtOnceShareTheirFaces() {
        val file = File.createTempFile("atlas-two-reads", ".db").apply { delete() }
        try {
            seed(file, 4_000, pending = 0)
            FaceIndexStore(context(file)).use { store ->
                check(store.reviveDormantEpoch() == epoch)
                val together = CyclicBarrier(2)
                val reviews = List(2) { FutureTask { together.await(); checkNotNull(store.peopleReview(epoch)) } }
                    .onEach { thread { it.run() } }.map { it.get() }
                val (first, second) = reviews.map { it.clusters }
                assertEquals(4_000, first.faceCount)
                assertEquals(first.faces.keys, second.faces.keys)
                assertEquals("faces decoded twice", 0, first.faces.count { (id, face) -> second.faces[id] !== face })
            }
        } finally {
            for (suffix in listOf("", "-wal", "-shm")) File(file.path + suffix).delete()
        }
    }

    @Test fun peak() {
        val scenarios = System.getenv("ATLAS_HEAP_PEAK")
        assumeTrue(scenarios != null)
        val faces = System.getenv("ATLAS_HEAP_PEAK_FACES")?.toInt() ?: 338_624
        val dir = File(System.getProperty("java.io.tmpdir"), "atlas-heap-peak-$faces").apply { mkdirs() }
        val seeded = File(dir, "seed.db")
        if (!seeded.isFile) {
            val part = File(dir, "part.db").apply { delete() }
            seed(part, faces, pending = 200)
            part.renameTo(seeded)
        }
        for (scenario in scenarios!!.split(',')) {
            val file = File(dir, "$scenario.db")
            for (suffix in listOf("", "-wal", "-shm")) File(file.path + suffix).delete()
            seeded.copyTo(file, overwrite = true)
            FaceIndexStore(context(file)).use { store ->
                check(store.reviveDormantEpoch() == epoch)
                when (scenario) {
                    "publish" -> measure(scenario) { store.materializeClusters(epoch) }
                    "review" -> measure(scenario) { store.peopleReview(epoch) }
                    // Yes and No to twelve "Same person?" questions in a row: what is still held after each four.
                    "answers" -> {
                        val held = checkNotNull(store.peopleReview(epoch))
                        var state = PeopleClusterReviewState(epoch, held.generation, held.clusters, held.names)
                        val asked = held.clusters.unknownClusters.subList(200, 212)
                        val person = PersonPageTarget.Named(held.names.keys.first())
                        for (four in 0 until 12 step 4) measure("$scenario ${four + 4}") {
                            for (n in four until four + 4) state = checkNotNull(reviewPeopleCluster(state,
                                samePersonAnswer(person, SamePersonQuestion(asked[n].id, asked[n].members.size,
                                    asked[n].id.anchor), same = n % 2 == 0)))
                            state
                        }
                    }
                    // The strips of the People page, made again after every answer, for a library of 272,055 photos.
                    "strips" -> {
                        val library = List(272_055) { n -> MediaRecord(1_000_000L + n,
                            "content://media/external_primary/images/media/${1_000_000L + n}", "synthetic_$n.jpg",
                            "DCIM/", 200, n * 1000L, false) }
                        val roster = PeopleHomeSummary(epoch, "generation",
                            (1..40).associate { PersonKey("person-$it") to PeopleHomePerson("Synthetic $it", 1, "cover") })
                        measure(scenario) {
                            buildNativePeopleCollectionProjection(library, roster, "grant", emptySet(),
                                authorizedUris = { Thread.sleep(200); setOf(library[5].uri) })
                        }
                    }
                    // An answer on a review the store does not know as its own compares every row (0.42.3 crashed there).
                    "answer" -> {
                        val held = checkNotNull(store.peopleReview(epoch))
                        val names = held.names + (held.names.keys.first() to "Synthetic renamed")
                        measure(scenario) {
                            checkNotNull(store.commitPeopleReview(epoch, held.generation, held.clusters, names))
                        }
                    }
                    // The page's read starts while the worker places the new faces.
                    "both" -> measure(scenario) {
                        var review: StoredPeopleReview? = null
                        val page = thread { review = store.peopleReview(epoch) }
                        store.materializeClusters(epoch)
                        page.join()
                        checkNotNull(review)
                    }
                    // #2389: the page holds a review and gets the next one, when all is read again (a photo went).
                    "again" -> {
                        val held = store.peopleReview(epoch)!!
                        store.writableDatabase.execSQL("DELETE FROM catalog WHERE media_key=(SELECT media_key FROM faces LIMIT 1)")
                        measure(scenario) { store.peopleReview(epoch, EarlierPeopleReview(held.generation, held.clusters)) }
                        check(held.clusters.faceCount > 0)
                    }
                    "regroup" -> {
                        store.writableDatabase.execSQL("DELETE FROM people_matched")
                        store.writableDatabase.execSQL("DELETE FROM cluster_members")
                        store.writableDatabase.execSQL("""UPDATE cluster_generation SET
                            pending=${FaceIndexStore.PUBLICATION_CONTINUES},published=0""")
                        measure(scenario) {
                            do {
                                val at = System.nanoTime()
                                check(store.materializeClusters(epoch))
                                println("HEAP_PEAK part ms=${(System.nanoTime() - at) / 1_000_000} ${store.lastPublicationWork}")
                            } while (store.clusterPublicationContinues(epoch))
                        }
                    }
                }
                store.publishedPeopleCounts(epoch).let { println("HEAP_PEAK $scenario counts=$it") }
                // Equal digests: the same faces in the same groups, whatever changed in between.
                val groups = java.security.MessageDigest.getInstance("SHA-256")
                store.readableDatabase.rawQuery("SELECT face_uid,anchor_uid FROM cluster_members ORDER BY face_uid", null)
                    .use { while (it.moveToNext()) groups.update((it.getString(0) + it.getString(1)).toByteArray()) }
                println("HEAP_PEAK $scenario groups=" + groups.digest().joinToString("") { "%02x".format(it) })
            }
            file.delete()
        }
    }
}
