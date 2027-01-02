package nl.atlas.gallery.featurepersistence

import android.content.Context
import android.content.ContextWrapper
import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featureface.FaceQualityScorer
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.FaceMetric
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.VectorShelf
import nl.atlas.gallery.featurepeople.identity.ReviewTally
import nl.atlas.gallery.featurepeople.identity.ReviewTap
import nl.atlas.gallery.featurepeople.splitcommit.SplitCommit
import nl.atlas.gallery.featurepeople.splitinput.SplitSubject
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceGroup
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.featurepeopleui.reviewTally
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.time.LocalDate
import java.util.Collections
import java.util.Random
import java.util.TreeMap
import kotlin.math.sqrt

/**
 * #2380: a few new faces are placed without reading the others. Whatever the library and the answers in it,
 * that leaves every table as grouping all faces again would. Synthetic faces only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleNewFacesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)

    /** The same store in a folder of its own. */
    private class Elsewhere(base: Context, private val folder: File) : ContextWrapper(base) {
        override fun getDatabasePath(name: String): File = File(folder, name)
        override fun getApplicationContext(): Context = this
    }

    /** People who look somewhat like each other, in crowded and in empty regions, and photos of them. */
    private class World(seed: Long) {
        val random = Random(seed)
        fun <T> List<T>.any(): T? = if (isEmpty()) null else this[random.nextInt(size)]
        private fun direction() = unit(FloatArray(SFaceModel.DIMENSION) { random.nextGaussian().toFloat() })
        private fun unit(v: FloatArray): FloatArray {
            var sq = 0.0
            for (x in v) sq += x.toDouble() * x
            return FloatArray(v.size) { (v[it] / sqrt(sq)).toFloat() }
        }
        fun near(v: FloatArray, noise: Double): FloatArray {
            val other = direction()
            return unit(FloatArray(v.size) { (v[it] + noise * other[it]).toFloat() })
        }
        val people: List<FloatArray> = ArrayList<FloatArray>().apply {
            repeat(12) {
                add(when {
                    size > 0 && random.nextInt(3) == 0 -> near(this[random.nextInt(size)], 1.0)
                    random.nextInt(4) == 0 -> List(200) { direction() }.maxBy { FaceMetric.SFACE.apply(it).crowd }
                    else -> direction()
                })
            }
        }
        /** Somebody known, from a clear to a hardly recognisable face, or a stranger. */
        fun face(): FloatArray = if (random.nextInt(6) == 0) direction()
            else near(people[minOf(random.nextInt(people.size), random.nextInt(people.size))], 0.5 + random.nextDouble())
    }

    private var photos = 0
    private fun arrives(store: FaceIndexStore, world: World, count: Int) = repeat(count) {
        val kind = if (world.random.nextInt(5) == 0) "video" else "photo"
        store.writableDatabase.execSQL("""INSERT INTO catalog(media_key,revision,detector_version,state,taken_ms)
            VALUES(?,'r1','detector','queued',?)""", arrayOf<Any>("$kind-${photos++}", 1_000L * world.random.nextInt(99)))
    }

    private fun scan(store: FaceIndexStore, epoch: String, world: World) {
        while (true) {
            val lease = store.claim(epoch, 1_000L) ?: return
            val faces = world.random.nextInt(4)
            assertTrue(store.completeEmbeddings(lease, List(faces) { box }, List(faces) { world.face() },
                SFaceModel.EMBEDDER_VERSION,
                frameMs = if (lease.media.key.startsWith("video")) List(faces) { 500L * (it / 2) } else emptyList(),
                qualityScores = List(faces) {
                    if (world.random.nextInt(4) == 0) null
                    else FaceQuality(world.random.nextInt(100) / 100f, FaceQualityScorer.VERSION, world.random.nextInt(8) == 0)
                }))
        }
    }

    private fun rows(store: FaceIndexStore, sql: String): List<String> =
        store.writableDatabase.rawQuery(sql, null).use { c ->
            buildList {
                while (c.moveToNext()) add((0 until c.columnCount).joinToString("|") {
                    if (c.getType(it) == android.database.Cursor.FIELD_TYPE_BLOB) c.getBlob(it).contentHashCode().toString()
                    else c.getString(it) ?: "null"
                })
            }
        }

    /** Every row of every table, but for who may read them at the moment and the copy, which [assertCopyHolds] is for. */
    private fun everything(store: FaceIndexStore): Map<String, List<String>> =
        rows(store, "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name")
            .filter { it !in setOf("control", "epoch_history", "android_metadata") && !it.startsWith("sqlite_") &&
                !it.startsWith("review_copy") }
            .associateWith { rows(store, "SELECT * FROM $it").sorted() }

    private fun assertHolds(
        moment: String, expected: Map<String, List<String>>, store: FaceIndexStore, besides: Set<String> = emptySet()
    ) {
        val actual = everything(store)
        assertEquals(moment, expected.keys, actual.keys)
        for ((table, rows) in expected - besides) assertEquals("$moment, $table (missing, too many)",
            emptyList<String>() to emptyList<String>(), rows - actual[table]!!.toSet() to actual[table]!! - rows.toSet())
    }

    /** Everything a review says, to be compared. */
    private fun told(state: FaceClusterState): Map<String, Any> = mapOf(
        "faces" to state.faces.values.associate { it.observation to listOf(it.unit.toList(), it.crowd, it.frame) },
        "groups" to state.unknownClusters, "matched" to state.matched, "answers" to state.reviews)

    /** The review as one query for all of it reads it, and [FaceClusterer.restore] makes it. */
    private fun readAtOnce(store: FaceIndexStore, reviews: ClusterReviewFacts): FaceClusterState {
        val faces = ArrayList<FaceEmbedding>()
        val groups = HashMap<String, MutableList<NativeFaceObservationId>>()
        store.writableDatabase.rawQuery("""SELECT e.face_uid,e.vector,m.anchor_uid,f.media_key,f.frame_ms FROM embeddings e
            JOIN faces f ON f.face_uid=e.face_uid JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                AND c.revision=e.source_revision
            LEFT JOIN cluster_members m ON m.face_uid=e.face_uid
            WHERE m.face_uid IS NOT NULL OR EXISTS(SELECT 1 FROM people_confirmed p WHERE p.face_uid=e.face_uid)
                OR NOT EXISTS(SELECT 1 FROM cluster_generation WHERE dirty=1) ORDER BY e.face_uid""", null).use { c ->
            while (c.moveToNext()) {
                val id = NativeFaceObservationId(c.getString(0))
                faces += ClusterPolicy.DEFAULT.embedding(id, SFaceModel.EMBEDDER_VERSION, FaceEmbeddingVectorCodec.decode(c.getBlob(1)),
                    ClusterFrameKey.of(c.getString(3), if (c.isNull(4)) null else c.getLong(4)))
                if (!c.isNull(2)) groups.getOrPut(c.getString(2)) { ArrayList() } += id
            }
        }
        return FaceClusterer.restore(SFaceModel.EMBEDDER_VERSION, ClusterPolicy.DEFAULT, faces, groups.values, reviews)
    }

    /** #2389: the parts of the packed copy that are there hold what the tables do now, and nothing else. */
    private fun assertCopyHolds(moment: String, store: FaceIndexStore) {
        for (kind in ReviewCopy.Kind.entries) {
            val now = TreeMap<Long, ArrayList<List<Any>>>()
            val sql = ReviewCopy.SELECT.getValue(kind)
            store.writableDatabase.rawQuery(sql, arrayOf("-1", "9223372036854775807") +
                if (kind == ReviewCopy.Kind.FACES) arrayOf(SFaceModel.EMBEDDER_VERSION) else emptyArray()).use { c ->
                while (c.moveToNext()) now.getOrPut(c.getLong(0) / COPIED) { ArrayList() } += if (kind != ReviewCopy.Kind.FACES)
                    listOf(c.getString(1), c.getString(2)) else ClusterPolicy.DEFAULT.embedding(NativeFaceObservationId(c.getString(1)),
                        SFaceModel.EMBEDDER_VERSION, FaceEmbeddingVectorCodec.decode(c.getBlob(4)),
                        ClusterFrameKey.of(c.getString(2), if (c.isNull(3)) null else c.getLong(3))).let {
                        listOf(c.getString(1), it.frame, it.crowd, it.unit.toList()) }
            }
            store.writableDatabase.rawQuery("SELECT part,rows FROM ${kind.table}", null).use { c ->
                while (c.moveToNext()) {
                    val part = ByteBuffer.wrap(c.getBlob(1))
                    val people = if (kind == ReviewCopy.Kind.MATCHES) ReviewCopy.people(part) else emptyList()
                    fun uid() = FaceRowNumbers.hex(part.long, part.long)
                    val held = ArrayList<List<Any>>()
                    while (part.hasRemaining()) held += when (kind) {
                        ReviewCopy.Kind.GROUPS -> listOf(uid(), uid())
                        ReviewCopy.Kind.MATCHES -> listOf(uid(), people[part.short.toInt()])
                        ReviewCopy.Kind.FACES -> {
                            val id = uid()
                            val frame = ClusterPolicy.DEFAULT.frameOf(part.long)
                            val crowd = part.float
                            val scale = part.float
                            listOf(id, frame, crowd, List(SFaceModel.DIMENSION) { part.get() * scale })
                        }
                    }
                    assertEquals("$moment, $kind ${c.getLong(0)}", now[c.getLong(0)].orEmpty(), held)
                }
            }
        }
    }

    private val filling = Random(41)
    private var copied = 0
    private var copiedWithGaps = 0

    /** Makes none, some or all of the parts that the packed copy lacks. */
    private fun keepsCopy(moment: String, store: FaceIndexStore, epoch: String,
                          steps: Int = when (filling.nextInt(3)) { 0 -> 0; 1 -> filling.nextInt(6); else -> 999 }) {
        assertCopyHolds(moment, store)
        var place: ReviewCopy.Place? = ReviewCopy.Place()
        repeat(steps) { place = place?.let { store.fillReviewCopy(epoch, it) } }
        assertCopyHolds("$moment, after $steps steps", store)
    }

    private fun gaps(store: FaceIndexStore): Boolean =
        rows(store, "SELECT (SELECT COUNT(*) FROM review_copy_face)<=(SELECT MAX(rowid)/$COPIED FROM embeddings)") == listOf("1")

    private var earlier: EarlierPeopleReview? = null
    /** The reviews that new faces, and nothing else, made the one of [now]. */
    private val followed = HashSet<String>()
    private var now: String? = null
    private var suggested = 0

    /** To be called after everything that may move the review; [placed]: that was a publication of a few new faces. */
    private fun moved(store: FaceIndexStore, epoch: String, placed: Boolean = false) {
        val generation = checkNotNull(store.peopleReviewGeneration(epoch))
        if (placed) followed += checkNotNull(now)
        else if (generation != now || rows(store, "SELECT revision FROM people_sum_generation") == listOf("null")) followed.clear()
        now = generation
    }

    /** #2389: the review is what one read of everything gives, also when it is made of an [earlier] one. True when it follows that. */
    private fun assertReviewHolds(moment: String, store: FaceIndexStore, epoch: String): Boolean {
        keepsCopy(moment, store, epoch)
        val read = checkNotNull(store.peopleReview(epoch)) { moment }
        if (store.libraryReadCopied) if (gaps(store)) copiedWithGaps++ else copied++
        val whole = told(readAtOnce(store, read.clusters.reviews))
        val follows = store.peopleReview(epoch, earlier)!!
        for ((way, review) in mapOf("read" to read, "after an earlier one" to follows)) for ((what, all) in told(review.clusters))
            assertEquals("$moment, review $way, $what", whole[what], all)
        assertEquals(read, follows.copy(clusters = read.clusters, followed = false))
        assertFalse(read.followed)
        assertEquals(moment, earlier?.generation in followed, follows.followed)
        if (read.clusters.unknownClusters.any { it.suggestion != null }) suggested++
        earlier = EarlierPeopleReview(follows.generation, follows.clusters)
        return follows.followed
    }

    private val madeOf = HashMap<String, Set<String>>()

    /** Every stored sum is made of faces that are in its group or of its person now, and of no other. */
    private fun assertNoneGone(moment: String, store: FaceIndexStore) {
        for ((owners, table, owner) in listOf(Triple("group", "cluster_members", "anchor_uid"),
            Triple("person", "people_confirmed", "person_key"))) {
            val now = rows(store, "SELECT $owner,face_uid FROM $table").map { it.split("|") }.groupBy({ it[0] }, { it[1] })
            for (sum in rows(store, "SELECT $owner,faces,vector FROM people_${owners}_sum")) {
                val members = now[sum.substringBefore("|")].orEmpty().toSet()
                val made = madeOf.getOrPut("$owners $sum") {
                    members.also { assertEquals("$moment, $owners", it.size.toString(), sum.split("|")[1]) }
                }
                assertEquals("$moment, faces in the sum of a $owners they left", emptySet<String>(), made - members)
            }
        }
    }

    /** [work] on a store of its own that holds what [store] does. */
    private fun <T> onACopy(
        store: FaceIndexStore, epoch: String, part: Int = FaceIndexStore.MAX_PUBLICATION_FACES, work: (FaceIndexStore) -> T
    ): T {
        val folder = File(app.cacheDir, "copy").apply { deleteRecursively(); mkdirs() }
        rows(store, "PRAGMA wal_checkpoint(TRUNCATE)")
        val name = "atlas_face_discovery.db"
        app.getDatabasePath(name).copyTo(File(folder, name))
        return FaceIndexStore(Elsewhere(app, folder), publicationFaceLimit = part, copyPartRows = COPIED, shelfMemory = SHELVES).use { other ->
            assertEquals(epoch, other.reviveDormantEpoch())
            work(other)
        }
    }

    /** What [store] would hold if all its faces were grouped again now. */
    private fun regrouped(
        store: FaceIndexStore, epoch: String, part: Int = FaceIndexStore.MAX_PUBLICATION_FACES
    ): Map<String, List<String>> = onACopy(store, epoch, part) { other ->
            for (table in listOf("people_group_sum", "people_person_sum")) other.writableDatabase.execSQL("DELETE FROM $table")
            other.writableDatabase.execSQL("UPDATE people_sum_generation SET revision=NULL")
            assertTrue(other.publishClustersIfDue(epoch, scanFinished = true))
            assertTrue(other.lastPublicationWay, other.lastPublicationWay!!.startsWith("all faces: "))
            everything(other)
        }

    /** #2392: an answer worked out for what it can change, and for every face. */
    private fun assertSameState(what: String, whole: FaceClusterState, quick: FaceClusterState) {
        // A sum, and so how alike a group is, depends in its last bits on the order it was made in.
        fun groups(of: FaceClusterState) = of.unknownClusters.map { it.id to it.members to it.suggestion?.person }
        assertEquals(what, groups(whole), groups(quick))
        assertEquals(what, whole.matched, quick.matched)
        assertEquals(what, whole.reviews, quick.reviews)
        for ((a, b) in whole.unknownClusters.zip(quick.unknownClusters))
            assertEquals(what, a.suggestion?.similarity ?: 0f, b.suggestion?.similarity ?: 0f, 1e-6f)
    }

    /** The review as the app keeps it from one answer to the next, and what its answers cost. */
    private var live: PeopleClusterReviewState? = null
    private var fewRows = 0
    private var allRows = 0

    /**
     * #2392: [commit] with the state the answer was given on writes what it writes without, which is every row
     * of the review compared with every row of the library.
     */
    private fun commitsAlike(
        what: String, store: FaceIndexStore, state: PeopleClusterReviewState, next: PeopleClusterReviewState,
        commit: FaceIndexStore.(FaceClusterState?) -> String?
    ): String? {
        val (generation, expected, all) = onACopy(store, state.permissionEpoch) { other ->
            Triple(other.commit(null), everything(other), other.lastReviewWork!!.rowsRead)
        }
        assertEquals(what, generation, store.commit(state.clusters))
        assertHolds(what, expected, store)
        if (generation == null) return null
        if (store.lastReviewWork!!.rowsRead < all) fewRows++ else allRows++
        live = next.copy(sourceGeneration = generation)
        return generation
    }

    /** Takes the last answer back, as the app does. */
    private fun undo(store: FaceIndexStore, epoch: String): Boolean {
        val saved = store.peopleUndo(epoch) ?: return false
        val state = checkNotNull(live)
        assertEquals(saved.token.generation, state.sourceGeneration)
        val restored = checkNotNull(PeopleUndoJournal.restore(state, saved.delta))
        checkNotNull(commitsAlike("undo ${saved.operation}", store, state, restored) { from ->
            commitPeopleReview(epoch, state.sourceGeneration, restored.clusters, restored.names, restored.hidden,
                ReviewTally(ReviewTap.UNDONE, 0, undoes = saved.tally), requiredUndoId = saved.token.id,
                restoredCovers = saved.delta.covers, from = from)
        })
        return true
    }

    private fun answer(store: FaceIndexStore, epoch: String, world: World, step: Int): String? = with(world) {
        val kept = live?.takeIf { it.permissionEpoch == epoch && it.sourceGeneration == store.peopleReviewGeneration(epoch) }
        val state = kept?.takeIf { random.nextInt(3) > 0 } ?: store.peopleReview(epoch)?.let {
            PeopleClusterReviewState(epoch, it.generation, it.clusters, it.names, hidden = it.hidden)
        } ?: return null
        val groups = state.clusters.unknownClusters
        val large = groups.filter { it.members.size > 1 }
        val named = state.names.keys.sortedBy { it.value }
        val theirs = (state.clusters.reviews.confirmed.keys + state.clusters.matched.keys).sortedBy { it.localHex }
        fun split(subject: SplitSubject, faces: List<NativeFaceObservationId>): PeopleReviewAction? {
            if (faces.size < 5) return null
            val cut = 2 + random.nextInt(faces.size - 4)
            val parts = listOf(faces.take(cut), faces.drop(cut + 1)).mapIndexed { i, part ->
                SplitAcceptanceGroup("part-$i", part, part.sortedBy { it.localHex }.take(2))
            }
            return PeopleReviewAction.AcceptSplit(subject, SplitCommit.approval(state.clusters, state.sourceGeneration,
                subject, parts, faces.subList(cut, cut + 1), true))
        }
        val action: PeopleReviewAction? = when (random.nextInt(16)) {
            0, 1, 2 -> (large.any() ?: groups.any())?.let {
                PeopleReviewAction.NameCluster(it.id, PersonKey("person-$step"), "Synthetic $step") }
            3 -> groups.any()?.let { g -> named.any()?.let { PeopleReviewAction.AssignCluster(g.id, it) } }
            4 -> named.any()?.let { a -> named.any()?.let { PeopleReviewAction.MergePeople(a, it) } }
            5 -> large.any()?.let { PeopleReviewAction.SplitUnknownCluster(it.id, setOf(it.members.any()!!)) }
            6 -> theirs.any()?.let { PeopleReviewAction.UnassignFace(it) }
            7 -> theirs.any()?.let { f -> named.any()?.let { PeopleReviewAction.ReassignFace(f, it) } }
            8 -> groups.any()?.let { a -> groups.any()?.let { PeopleReviewAction.JoinUnknownClusters(a.id, it.id) } }
            9 -> groups.any()?.let { a -> groups.any()?.let { PeopleReviewAction.SeparateUnknownClusters(a.id, it.id) } }
            10 -> groups.any()?.let { g -> named.any()?.let { PeopleReviewAction.SeparateClusterFromPerson(g.id, it) } }
            11 -> large.any()?.let { PeopleReviewAction.MarkMixedGroups(setOf(it.id)) }
            12 -> large.maxByOrNull { it.members.size }?.let { split(SplitSubject.Unnamed(it.id), it.members) }
            13 -> named.any()?.let { PeopleReviewAction.SetPersonHidden(it, it !in state.hidden) }
            14 -> named.any()?.let { PeopleReviewAction.RenamePerson(it, "Synthetic again $step") }
            else -> named.any()?.let { person ->
                split(SplitSubject.Named(person), theirs.filter {
                    state.clusters.reviews.confirmed[it] == person || state.clusters.matched[it]?.person == person })
            }
        }
        val next = action?.let { reviewPeopleCluster(state, it) } ?: return null
        val whole = with(state.clusters) {
            FaceClusterState(modelVersion, dimension, policy, faces, unknownClusters, reviews, this.matched, settled = false)
        }
        assertSameState("$action", reviewPeopleCluster(state.copy(clusters = whole), action)!!.clusters, next.clusters)
        val name = action::class.simpleName!!
        val tally = reviewTally(state, action)
        val undo = PeopleUndoJournal.capture(state, next, action)?.let { PendingPeopleUndo("undo-$step", name, it, tally) }
        commitsAlike("$name $step", store, state, next) { from ->
            commitPeopleReview(epoch, state.sourceGeneration, next.clusters, next.names, next.hidden, tally, undo, from = from)
        } ?: return null
        if (undo != null && random.nextInt(3) == 0 && undo(store, epoch)) "$name taken back" else name
    }

    /** What moves the review on without moving a face. */
    private fun edit(store: FaceIndexStore, epoch: String, world: World) = with(world) {
        val people = store.peopleHome(epoch)?.people.orEmpty().entries.sortedBy { it.key.value }
        val (person, summary) = people.any() ?: return
        when (random.nextInt(4)) {
            0 -> store.setPersonCoverOverride(epoch, person, summary.coverFaceUid)
            1 -> store.setPersonIgnored(epoch, person, random.nextBoolean())
            2 -> store.setPersonBirthDate(epoch, person, LocalDate.of(1990, 1, 1 + random.nextInt(28)))
            else -> store.reviewObservation(epoch, summary.coverFaceUid,
                if (random.nextInt(4) == 0) "UNREVIEWED" else "NOT_A_FACE")
        }
        Unit
    }

    @Test fun newFacesAreGroupedAsIfTheWholeLibraryWas() {
        var alone = 0
        var joined = 0
        var follows = 0
        val answers = HashMap<String, Int>()
        val ways = HashMap<String, Int>()
        for (seed in 1L..SEEDS) {
            app.deleteDatabase("atlas_face_discovery.db")
            madeOf.clear()
            earlier = null
            followed.clear()
            val world = World(seed)
            val epoch = "live-$seed"
            FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
                store.beginSnapshot(epoch)
                store.commitSnapshot(epoch, "detector")
                arrives(store, world, 60)
                scan(store, epoch, world)
                assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
                for (step in 1..STEPS) {
                    repeat(world.random.nextInt(3)) {
                        answer(store, epoch, world, 10 * step + it)?.let { done -> answers.merge(done, 1, Int::plus) }
                        moved(store, epoch)
                        assertNoneGone("seed $seed step $step, answered", store)
                        if (world.random.nextInt(4) == 0) assertReviewHolds("seed $seed step $step, answered", store, epoch)
                    }
                    if (world.random.nextInt(3) == 0) edit(store, epoch, world)
                    if (world.random.nextInt(9) == 0) { // A photo is gone.
                        store.writableDatabase.execSQL("""DELETE FROM catalog WHERE media_key=(SELECT media_key FROM faces
                            ORDER BY media_key LIMIT 1 OFFSET ?)""", arrayOf<Any>(world.random.nextInt(60)))
                        live = null
                    }
                    moved(store, epoch)
                    assertNoneGone("seed $seed step $step, a photo went", store)
                    if (world.random.nextInt(8) == 0) assertReviewHolds("seed $seed step $step, a photo went", store, epoch)
                    arrives(store, world, 1 + world.random.nextInt(if (world.random.nextInt(4) == 0) 20 else 3))
                    scan(store, epoch, world)
                    if (world.random.nextInt(8) == 0) assertReviewHolds("seed $seed step $step, faces wait", store, epoch)
                    // Asked about while the new faces wait: the published groups are answered for.
                    if (world.random.nextInt(4) == 0) answer(store, epoch, world, 10 * step + 9)
                    moved(store, epoch)
                    if (!store.clusterGenerationDiagnostics(epoch)!!.first) continue
                    val expected = regrouped(store, epoch)
                    val groups = rows(store, "SELECT anchor_uid FROM cluster_members GROUP BY 1 HAVING COUNT(*)>1").size
                    assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
                    val way = store.lastPublicationWay!!
                    val moment = "seed $seed step $step: $way"
                    assertHolds(moment, expected, store)
                    moved(store, epoch, placed = !way.startsWith("all faces"))
                    assertNoneGone(moment, store)
                    if (world.random.nextInt(2) == 0 && assertReviewHolds(moment, store, epoch)) follows++
                    if (!way.startsWith("all faces")) {
                        alone++
                        if (rows(store, "SELECT anchor_uid FROM cluster_members GROUP BY 1 HAVING COUNT(*)>1").size != groups) joined++
                    }
                    ways.merge(way.replace(Regex("[0-9]+"), "#"), 1, Int::plus)
                }
            }
        }
        assertTrue("alone=$alone joined=$joined $ways", alone > SEEDS * STEPS / 3 && joined > 0)
        assertTrue("$follows followed, $suggested with suggestions", follows > SEEDS * 2 && suggested > SEEDS)
        assertTrue("$answers", answers.size >= 14)
        assertTrue("$copied from the whole copy, $copiedWithGaps from a part of it", copied > SEEDS * 2 && copiedWithGaps > SEEDS)
        assertTrue("$fewRows answers read a few rows, $allRows all", fewRows > SEEDS * STEPS / 3 && allRows > 0)
    }

    /** A grouped library with so many photos of each of [faces] people, and nobody else. */
    private fun library(store: FaceIndexStore, world: World, vararg faces: Int): String {
        store.beginSnapshot(EPOCH)
        store.commitSnapshot(EPOCH, "detector")
        faces.forEachIndexed { person, count -> repeat(count) { photo(store, listOf(world.photoOf(person))) } }
        while (store.publishClustersIfDue(EPOCH, scanFinished = true)) Unit
        return EPOCH
    }

    /** People who do not look like each other. */
    private fun World.photoOf(person: Int) = near(FloatArray(SFaceModel.DIMENSION) { if (it % 8 == person) 0.25f else 0f }, 0.3)

    /** A photo with [faces] in it; [before] it is looked at, its row is there. */
    private fun photo(store: FaceIndexStore, faces: List<FloatArray>, before: (String) -> Unit = {}): String {
        val key = "photo-${photos++}"
        store.writableDatabase.execSQL("""INSERT INTO catalog(media_key,revision,detector_version,state,taken_ms)
            VALUES(?,'r1','detector','queued',1)""", arrayOf<Any>(key))
        before(key)
        assertTrue(store.completeEmbeddings(checkNotNull(store.claim(EPOCH, 1_000L)), List(faces.size) { box }, faces,
            SFaceModel.EMBEDDER_VERSION))
        return key
    }

    /** What [store] publishes now, which is what grouping all faces gives. */
    private fun publishes(store: FaceIndexStore): String {
        val expected = regrouped(store, EPOCH)
        assertTrue(store.publishClustersIfDue(EPOCH, scanFinished = true))
        return store.lastPublicationWay!!.also { assertHolds(it, expected, store) }
    }

    private fun sql(store: FaceIndexStore, change: String) = store.writableDatabase.execSQL(change)

    private fun answers(store: FaceIndexStore, action: (PeopleClusterReviewState) -> PeopleReviewAction) {
        val stored = checkNotNull(store.peopleReview(EPOCH))
        val state = PeopleClusterReviewState(EPOCH, stored.generation, stored.clusters, stored.names, hidden = stored.hidden)
        val next = checkNotNull(reviewPeopleCluster(state, action(state)))
        checkNotNull(commitsAlike("an answer", store, state, next) { from ->
            commitPeopleReview(EPOCH, state.sourceGeneration, next.clusters, next.names, next.hidden, from = from)
        })
    }

    private fun named(store: FaceIndexStore, person: String, faces: Int) = answers(store) { state ->
        PeopleReviewAction.NameCluster(state.clusters.unknownClusters.single { it.members.size == faces }.id,
            PersonKey(person), "Synthetic $person")
    }

    @Test fun onlyTheGroupsNearANewFaceAreRead() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        val world = World(3)
        library(store, world, 400, 12)
        photo(store, listOf(world.photoOf(1)))
        assertEquals("1 new faces, next to 1 groups", publishes(store))
        // A new face with the lowest number gives its whole group another anchor.
        val work = store.lastPublicationWork!!
        assertTrue("$work", work.rowsRead < 60 && work.rowsWritten < 30 && work.statements < 100)
        assertEquals(listOf("400", "13"), rows(store, "SELECT faces FROM people_group_sum ORDER BY faces DESC"))
    }

    /** #2392: an answer touches the faces it is about, however many others there are. */
    @Test fun anAnswerReadsAndWritesOnlyWhatItChanges() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        val world = World(9)
        library(store, world, 900, 700, 12, 11, 10, 9)
        fun group(state: PeopleClusterReviewState, faces: Int) =
            state.clusters.unknownClusters.single { it.members.size == faces }.id
        fun work(action: (PeopleClusterReviewState) -> PeopleReviewAction): FaceIndexStore.Work {
            answers(store, action)
            return store.lastReviewWork!!
        }
        val ann = PersonKey("ann")
        val costs = linkedMapOf(
            "name" to work { PeopleReviewAction.NameCluster(group(it, 12), ann, "Synthetic ann") },
            "add" to work { PeopleReviewAction.AssignCluster(group(it, 11), ann) },
            "not her" to work { PeopleReviewAction.SeparateClusterFromPerson(group(it, 10), ann) },
            "one group" to work { PeopleReviewAction.JoinUnknownClusters(group(it, 10), group(it, 9)) },
            "rename" to work { PeopleReviewAction.RenamePerson(ann, "Synthetic anna") },
            "hide" to work { PeopleReviewAction.SetPersonHidden(ann, true) },
            "take out" to work { state -> PeopleReviewAction.UnassignFace(state.clusters.reviews.confirmed.keys.first()) })
        for ((what, cost) in costs) assertTrue("$what: $cost", cost.rowsRead < 70 && cost.rowsWritten < 70)
        // More than one list in SQL holds, to one person and away from another.
        answers(store) { PeopleReviewAction.NameCluster(group(it, 700), PersonKey("bob"), "Synthetic bob") }
        answers(store) { PeopleReviewAction.MergePeople(ann, PersonKey("bob")) }
        answers(store) { state -> PeopleReviewAction.SplitUnknownCluster(group(state, 900),
            state.clusters.unknownClusters.single { it.members.size == 900 }.members.take(3).toSet()) }
        assertEquals("$fewRows of ${fewRows + allRows}", 10 to 0, fewRows to allRows)
    }

    /** #2392: only the state that the rows say is taken for them; after any other every row is compared. */
    @Test fun anAnswerOnAStateThatWasNotStoredIsComparedWithEveryRow() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        val world = World(10)
        library(store, world, 20, 12, 5)
        named(store, "ann", faces = 5)
        fun PeopleClusterReviewState.after(action: (PeopleClusterReviewState) -> PeopleReviewAction) =
            checkNotNull(reviewPeopleCluster(this, action(this)))
        fun PeopleClusterReviewState.of(faces: Int) = clusters.unknownClusters.single { it.members.size == faces }
        val stored = checkNotNull(live)
        val neverStored = stored.after { PeopleReviewAction.SplitUnknownCluster(it.of(20).id, it.of(20).members.take(3).toSet()) }
        val next = neverStored.after { PeopleReviewAction.NameCluster(it.of(12).id, PersonKey("bob"), "Synthetic bob") }
        commitsAlike("two answers at once", store, neverStored, next) { from ->
            commitPeopleReview(EPOCH, stored.sourceGeneration, next.clusters, next.names, from = from)
        }
        assertEquals(1 to 1, fewRows to allRows)
        // The state before the last answer is no longer what is stored.
        val late = next.after { PeopleReviewAction.UnassignFace(it.clusters.reviews.confirmed.keys.first()) }
        commitsAlike("on the state before", store, stored, late) { from ->
            commitPeopleReview(EPOCH, live!!.sourceGeneration, late.clusters, late.names, from = from)
        }
        assertEquals(1 to 2, fewRows to allRows)
    }

    /** #2392: after any other change the state of the last answer is not taken for what the rows say either. */
    @Test fun anAnswerAfterAnotherChangeIsComparedWithEveryRow() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        library(store, World(12), 30, 12, 9)
        named(store, "ann", faces = 12)
        named(store, "bob", faces = 9)
        val ann = PersonKey("ann")
        fun hides(what: String) {
            val state = checkNotNull(live)
            val next = state.copy(hidden = setOf(ann) - state.hidden)
            commitsAlike(what, store, state, next) { from -> commitPeopleReview(EPOCH, peopleReviewGeneration(EPOCH)!!,
                next.clusters, next.names, next.hidden, from = from) }
            assertEquals(what, "30", rows(store, "SELECT COUNT(*) FROM cluster_members").single())
        }
        assertEquals("30", rows(store, "SELECT COUNT(*) FROM cluster_members").single())
        hides("nothing else")
        assertEquals(3 to 0, fewRows to allRows)

        sql(store, "UPDATE people_home SET face_count=1")
        sql(store, "UPDATE people_home_generation SET revision=revision-1")
        hides("the first page is of an answer before")
        assertEquals(listOf("12", "9"), rows(store, "SELECT face_count FROM people_home ORDER BY person_key"))

        val lost = "DELETE FROM cluster_members WHERE face_uid=(SELECT MAX(face_uid) FROM cluster_members WHERE face_uid<>anchor_uid)"
        sql(store, lost)
        sql(store, "UPDATE people_review_generation SET revision=revision+1")
        for (of in listOf("sum", "matched", "home", "face")) sql(store, "UPDATE people_${of}_generation " +
            "SET revision=(SELECT revision FROM people_review_generation)")
        hides("a newer generation")

        sql(store, lost) // Which says so itself.
        assertEquals("null", rows(store, "SELECT revision FROM people_sum_generation").single())
        hides("a library that is not at rest")
        assertEquals(4 to 2, fewRows to allRows)
    }

    /** #2392: a row that SQLite leaves out takes the whole answer back, as when every row is read. */
    @Test fun anAnswerOfWhichARowIsNotStoredIsNotStoredAtAll() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        library(store, World(11), 40, 12, 9)
        named(store, "ann", faces = 12)
        val state = checkNotNull(live)
        val next = checkNotNull(reviewPeopleCluster(state, PeopleReviewAction.NameCluster(
            state.clusters.unknownClusters.single { it.members.size == 9 }.id, PersonKey("bob"), "Synthetic bob")))
        val before = everything(store)
        for ((change, message) in listOf("INSERT ON people_confirmed" to "Review facts were not persisted",
            "DELETE ON cluster_members" to "Review membership was not persisted")) {
            sql(store, "CREATE TRIGGER leave_out BEFORE $change BEGIN SELECT RAISE(IGNORE); END")
            val refused = assertThrows(change, IllegalStateException::class.java) {
                store.commitPeopleReview(EPOCH, state.sourceGeneration, next.clusters, next.names, from = state.clusters)
            }
            assertEquals(message, refused.message)
            sql(store, "DROP TRIGGER leave_out")
            assertEquals(change, before, everything(store))
        }
        named(store, "bob", faces = 9)
        assertEquals(2 to 0, fewRows to allRows)
    }

    @Test fun moreGroupsAndLargerGroupsThanOneReadHolds() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        val world = World(5)
        store.beginSnapshot(EPOCH)
        store.commitSnapshot(EPOCH, "detector")
        val strangers = List(2_100) { FloatArray(SFaceModel.DIMENSION) { world.random.nextGaussian().toFloat() } }
        strangers.chunked(30) { photo(store, it) }
        repeat(2_100) { photo(store, listOf(world.photoOf(0))) }
        assertTrue(store.publishClustersIfDue(EPOCH, scanFinished = true))
        val groups = rows(store, "SELECT COUNT(*) FROM people_group_sum").single().toInt()
        assertTrue("$groups groups", groups > 2_050)
        fun largest() = rows(store, "SELECT MAX(faces) FROM people_group_sum").single().toInt()
        val before = largest()
        val last = rows(store, "SELECT anchor_uid FROM people_group_sum ORDER BY rowid DESC LIMIT 1").single()
        val stranger = store.readableDatabase.rawQuery("SELECT vector FROM embeddings WHERE face_uid='$last'", null).use {
            it.moveToFirst(); FaceEmbeddingVectorCodec.decode(it.getBlob(0)) }
        photo(store, listOf(world.near(stranger, 0.3), world.photoOf(0)))
        assertTrue(publishes(store).startsWith("2 new faces, next to "))
        assertEquals("2", rows(store, """SELECT s.faces FROM people_group_sum s
            JOIN cluster_members m ON m.anchor_uid=s.anchor_uid WHERE m.face_uid='$last'""").single())
        assertEquals(before + 1, largest())

        // Near most of the library, so all of it is as well read at once.
        repeat(2_100) { photo(store, listOf(world.photoOf(1))) }
        assertTrue(store.publishClustersIfDue(EPOCH, scanFinished = true))
        photo(store, listOf(world.photoOf(0)))
        assertTrue(publishes(store).startsWith("1 new faces, next to "))
        photo(store, listOf(world.photoOf(0), world.photoOf(1)))
        assertTrue(publishes(store).startsWith("all faces: new ones come near more than 4096 of 63"))
    }

    /** Each way out with its reason; [publishes] holds what comes of it against all faces grouped again. */
    @Test fun anythingButAFewNewFacesGroupsAllOfThem() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        val world = World(4)
        library(store, world, 9, 5)
        named(store, "ann", faces = 5)
        fun way(change: () -> Unit): String {
            photo(store, listOf(world.photoOf(0)))
            change()
            return publishes(store)
        }
        val unrest = "all faces: faces went or were never summed"
        assertEquals("1 new faces, next to 1 groups", way {})
        assertEquals(unrest, way { sql(store, "DELETE FROM catalog WHERE media_key='photo-1'") })
        assertEquals("1 new faces, next to 1 groups", way {})
        // Rules of an older Atlas, which left a sum behind.
        assertEquals(unrest, way {
            sql(store, "UPDATE people_sum_generation SET rules='older'")
            sql(store, "INSERT INTO people_group_sum SELECT face_uid,1,0,zeroblob(512) FROM people_confirmed LIMIT 1")
        })
        // The review moved on, and who did that said nothing about its faces.
        assertEquals(unrest, way { sql(store, "UPDATE people_review_generation SET revision=revision+1") })
        assertEquals("all faces: matches are out of date", way { sql(store, "UPDATE people_matched_generation SET revision=NULL") })
        val faces = rows(store, "SELECT MAX(faces) FROM people_group_sum").single()
        assertEquals("all faces: a group summed over 2 faces has $faces",
            way { sql(store, "UPDATE people_group_sum SET faces=2 WHERE faces=$faces") })
        // A face known from the model before (#1805) is confirmed as it is found.
        assertEquals(unrest, way {
            photo(store, listOf(world.photoOf(1))) { sql(store, """INSERT INTO people_model_carry(
                media_key,revision,detector_version,ordinal,person_key,l,t,r,b) VALUES('$it','r1','detector',0,'ann',0.1,0.2,0.5,0.8)""") }
        })
        assertEquals(6, rows(store, "SELECT face_uid FROM people_confirmed").size)
        // As many as a trip brings: worth the full way.
        assertEquals("all faces: 7 of 29 are new", way { repeat(6) { photo(store, listOf(world.photoOf(2))) } })
        val limit = FaceClusterState.MAX_FACES
        assertEquals("all faces: ${limit + 7} are over the limit", // Six of those are named and one is new.
            way { sql(store, "UPDATE cluster_generation SET published=$limit") })
        assertEquals("1 new faces, next to 1 groups", way {})
    }

    /**
     * #2389: rows no publication leaves, but which an older Atlas or a photo being looked at again may. The
     * library still counts as at rest after some of them: only a face that comes or goes ends that by itself.
     */
    @Test fun aReviewIsRightWhateverTheRowsSay() {
        val groups = "SELECT anchor_uid FROM cluster_members GROUP BY 1 HAVING COUNT(*)"
        val changes = listOf(
            "UPDATE catalog SET state='queued' WHERE media_key IN (SELECT media_key FROM faces ORDER BY face_uid LIMIT 20)",
            "UPDATE catalog SET state='queued' WHERE media_key IN (SELECT media_key FROM faces JOIN people_confirmed USING(face_uid) ORDER BY face_uid LIMIT 4)",
            "UPDATE embeddings SET source_revision='r0' WHERE face_uid IN (SELECT face_uid FROM embeddings ORDER BY face_uid LIMIT 20)",
            "DELETE FROM embeddings WHERE face_uid IN (SELECT face_uid FROM embeddings ORDER BY face_uid LIMIT 20)",
            "DELETE FROM embeddings WHERE face_uid IN (SELECT face_uid FROM people_confirmed ORDER BY face_uid LIMIT 4)",
            // Matched in a group of more, to somebody else or to nobody; grouped and confirmed; and placed nowhere.
            "INSERT OR REPLACE INTO people_matched SELECT face_uid,(SELECT MIN(person_key) FROM people_names) FROM cluster_members WHERE anchor_uid IN ($groups>1)",
            "INSERT OR REPLACE INTO people_matched SELECT face_uid,(SELECT MIN(person_key) FROM people_names) FROM cluster_members WHERE anchor_uid IN ($groups=1)",
            "UPDATE people_matched SET person_key=(SELECT MAX(person_key) FROM people_names)",
            "INSERT INTO people_confirmed SELECT face_uid,(SELECT MIN(person_key) FROM people_names) FROM cluster_members ORDER BY 1 LIMIT 5",
            "DELETE FROM cluster_members WHERE face_uid IN (SELECT face_uid FROM cluster_members ORDER BY 1 LIMIT 9)",
            "INSERT OR REPLACE INTO people_split_placed SELECT face_uid,(SELECT MIN(person_key) FROM people_names) FROM cluster_members ORDER BY 1 LIMIT 9",
            // Two faces of one frame are two people; in another frame they may be one. Grouped before that was known.
            "UPDATE people_sum_generation SET revision=NULL; UPDATE faces SET frame_ms=5000 WHERE media_key IN (SELECT media_key FROM faces ORDER BY face_uid LIMIT 20)",
            "UPDATE people_matched_generation SET revision=NULL; DELETE FROM people_matched",
            "UPDATE people_sum_generation SET rules='older'",
        )
        for (seed in 101L..100L + SEEDS) {
            app.deleteDatabase("atlas_face_discovery.db")
            val world = World(seed)
            FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
                library(store, world)
                arrives(store, world, 90)
                scan(store, EPOCH, world)
                while (store.publishClustersIfDue(EPOCH, scanFinished = true)) Unit
                repeat(12) { answer(store, EPOCH, world, it) }
                if (rows(store, "SELECT 1 FROM people_names").isEmpty()) return@use
                assertEquals(1, rows(store, "SELECT revision FROM people_sum_generation WHERE revision IS NOT NULL").size)
                earlier = null
                assertFalse(assertReviewHolds("seed $seed", store, EPOCH))
                val before = checkNotNull(earlier)
                val db = store.writableDatabase
                keepsCopy("seed $seed", store, EPOCH, steps = 999)
                for (change in changes) {
                    db.beginTransaction()
                    try {
                        change.split(";").forEach(db::execSQL)
                        earlier = before
                        assertFalse(assertReviewHolds("seed $seed, $change", store, EPOCH))
                    } finally { db.endTransaction() }
                }
            }
        }
    }

    /** #2389: with nobody named, a whole regrouping started without the answers, and stored groups that defied them. */
    @Test fun anAnswerIsInTheGroupsAWholeRegroupingStores() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        val world = World(12)
        library(store, world, 3, 2)
        answers(store) { state ->
            val (one, other) = state.clusters.unknownClusters
            PeopleReviewAction.JoinUnknownClusters(one.id, other.id)
        }
        sql(store, "UPDATE cluster_policy SET fingerprint='older'")
        photo(store, listOf(world.photoOf(2)))
        assertEquals("all faces: faces went or were never summed", publishes(store))
        assertEquals(listOf("1", "5"), rows(store, "SELECT COUNT(*) FROM cluster_members GROUP BY anchor_uid ORDER BY 1"))
        assertFalse(assertReviewHolds("regrouped", store, EPOCH))
    }

    /** #2389: a photo that is looked at again takes a face out of Ann's likeness, and others are like her now. */
    @Test fun whatAPersonLooksLikeFollowsHerFaces() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        val world = World(11)
        fun mix(person: Int, share: Double, other: Int): FloatArray {
            val a = world.photoOf(person)
            val b = world.photoOf(other)
            return FloatArray(a.size) { (share * a[it] + sqrt(1 - share * share) * b[it]).toFloat() }
        }
        library(store, world, 3, 1)
        named(store, "ann", faces = 3)
        answers(store) { PeopleReviewAction.AssignCluster(it.clusters.unknownClusters.single().id, PersonKey("ann")) }
        repeat(5) { photo(store, listOf(mix(0, 0.50 + 0.03 * it, other = 2 + it))) }
        publishes(store)
        fun matched() = store.peopleReview(EPOCH)!!.clusters.matched.size
        val before = matched()
        sql(store, "UPDATE catalog SET state='queued' WHERE media_key='photo-3'")
        assertEquals(1, rows(store, "SELECT 1 FROM people_sum_generation WHERE revision IS NOT NULL").size)
        assertReviewHolds("her odd face is gone", store, EPOCH)
        assertTrue("$before to ${matched()}", matched() > before)
    }

    @Test fun aLibraryIsReadToItsEndInPagesOfAnySize() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        val world = World(10)
        library(store, world, 12, 5, 1)
        named(store, "ann", faces = 5)
        photo(store, listOf(world.photoOf(3)))
        val db = store.readableDatabase
        val confirmed = store.peopleReview(EPOCH)!!.clusters.reviews.confirmed.keys
        fun read(read: LibraryRead, all: Boolean, known: Collection<FaceEmbedding>?): List<Any> {
            val faces = read.read(db, SFaceModel.EMBEDDER_VERSION, all, confirmed, known)
            return listOf(faces.all.associate { it.observation to it.unit.toList() }, faces.plain,
                faces.groups.map { group -> group.map { it.observation }.toSet() }.toSet(), faces.matched.size)
        }
        fun read(all: Boolean, page: Int?, known: Collection<FaceEmbedding>?): List<Any> =
            read(if (page == null) LibraryRead({}, {}) else LibraryRead({}, {}, page, page, page, shelves = FaceShelves(2, SHELVES)), all, known)
        for (all in listOf(true, false)) {
            val whole = read(all, null, null)
            val faces = LibraryRead({}, {}).read(db, SFaceModel.EMBEDDER_VERSION, all, confirmed, null).all
            assertEquals(if (all) 19 else 18, faces.size)
            assertEquals("one waits to be placed", !all, whole[1])
            // One more than there are, as many, a whole number of times, and every rest.
            for (page in listOf(20, 19, 18, 9, 7, 5, 4, 3, 2, 1)) for (known in listOf(null, faces.take(3), faces.drop(1), faces))
                assertEquals("$all, pages of $page, ${known?.size} known", whole, read(all, page, known))
            // The same from the packed copy, without its first, last or other parts.
            keepsCopy("$all", store, EPOCH, steps = 999)
            assertEquals(listOf("7"), rows(store, "SELECT COUNT(*) FROM review_copy_face"))
            for (gone in listOf("part<0", "part=0", "part=6", "part=3", "part%2=0", "part>=0")) {
                store.writableDatabase.beginTransaction()
                try {
                    for (kind in ReviewCopy.Kind.entries) sql(store, "DELETE FROM ${kind.table} WHERE $gone")
                    for (page in listOf(20, 3, 2, 1)) for (known in listOf(null, faces.take(3), faces)) {
                        val copy = LibraryRead({}, {}, page, page, page, ReviewCopy({}, COPIED), FaceShelves(2, SHELVES))
                        assertEquals("$all, $gone, pages of $page, ${known?.size} known", whole, read(copy, all, known))
                        assertEquals(gone, gone !in listOf("part%2=0", "part>=0"), copy.copied)
                    }
                } finally { store.writableDatabase.endTransaction() }
            }
        }
    }

    /** #599: the vectors are on shelves, and a shelf that an erased face was on is not used any more. */
    @Test fun nothingOfAnErasedFaceStaysOnAShelf() = erased(copied = false)

    @Test fun nothingOfAnErasedFaceStaysOnAShelfThatCameFromTheCopy() = erased(copied = true)

    private fun erased(copied: Boolean) {
        FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
            val world = World(14)
            library(store, world, 8, 5)
            named(store, "ann", faces = 5)
            if (copied) keepsCopy("made", store, EPOCH, steps = 999)
            photo(store, listOf(world.photoOf(3)))
            fun review(before: StoredPeopleReview?) = store.peopleReview(EPOCH, before?.let { EarlierPeopleReview(it.generation, it.clusters) })!!
            fun shelves(review: StoredPeopleReview) = review.clusters.faces.values.map { it.vectors as VectorShelf }.toSet()
            fun VectorShelf.holds(face: FaceEmbedding) = (0 until size).any { steps(it).contentEquals(face.quantized) }
            val before = review(null)
            assertEquals(copied, store.libraryReadCopied)
            val told = told(before.clusters)
            // One waits to be placed: that is no reason to move.
            val again = review(before)
            assertEquals(told, told(again.clusters))
            assertEquals(shelves(before), shelves(again))
            for (kept in again.clusters.faces.values) assertSame(before.clusters.faces.getValue(kept.observation), kept)
            val gone = NativeFaceObservationId(rows(store, "SELECT face_uid FROM faces WHERE media_key='photo-3'").single())
            val face = before.clusters.faces.getValue(gone)
            assertTrue(shelves(again).any { it.holds(face) })
            sql(store, "DELETE FROM catalog WHERE media_key='photo-3'")
            val now = review(again)
            assertFalse(gone in now.clusters)
            assertEquals(before.clusters.faces.size - 1, now.clusters.faces.size)
            assertFalse(shelves(now).any { it.holds(face) })
            for (other in now.clusters.faces.values)
                assertArrayEquals(before.clusters.faces.getValue(other.observation).unit, other.unit, 0f)
            sql(store, "DELETE FROM catalog")
        }
    }

    /** #2389: vectors of another model or rounded in another way are no copy of these. */
    @Test fun aPackedCopyOfOtherRulesIsMadeAnew() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        val world = World(13)
        library(store, world, 8, 5)
        named(store, "ann", faces = 5)
        fun told() = told(store.peopleReview(EPOCH)!!.clusters)
        val expected = told()
        assertFalse("there is none yet", store.libraryReadCopied)
        keepsCopy("made", store, EPOCH, steps = 999)
        assertEquals(expected, told())
        assertTrue(store.libraryReadCopied)
        sql(store, "UPDATE review_copy SET rules='older'")
        for (kind in ReviewCopy.Kind.entries) sql(store, "UPDATE ${kind.table} SET rows=x'00'")
        assertEquals(expected, told())
        assertFalse(store.libraryReadCopied)
        assertNull("of somebody else's photos", store.fillReviewCopy("another epoch"))
        assertEquals(listOf("older"), rows(store, "SELECT rules FROM review_copy"))
        assertNotNull(store.fillReviewCopy(EPOCH))
        assertCopyHolds("the first step", store)
        keepsCopy("made anew", store, EPOCH, steps = 999)
        assertEquals(expected, told())
        assertTrue(store.libraryReadCopied)
        // Nothing of what a face looks like stays when its photo goes.
        val face = NativeFaceObservationId(rows(store, "SELECT face_uid FROM faces WHERE media_key='photo-3'").single())
        val looks = store.peopleReview(EPOCH)!!.clusters.faces.getValue(face).quantized.toList()
        fun held() = store.writableDatabase.rawQuery("SELECT rows FROM review_copy_face", null).use { c ->
            var held = 0
            while (c.moveToNext()) if (Collections.indexOfSubList(c.getBlob(0).toList(), looks) >= 0) held++
            held
        }
        assertEquals(1, held())
        sql(store, "DELETE FROM catalog WHERE media_key='photo-3'")
        assertEquals(0, held())
        assertEquals(listOf("4"), rows(store, "SELECT COUNT(*) FROM review_copy_face"))
        assertCopyHolds("a photo went", store)
    }

    @Test fun aReviewKeepsTheFacesOfTheOneBefore() = FaceIndexStore(app, copyPartRows = COPIED).use { store ->
        val world = World(9)
        library(store, world, 12, 5)
        named(store, "ann", faces = 5)
        fun review(before: StoredPeopleReview) =
            store.peopleReview(EPOCH, EarlierPeopleReview(before.generation, before.clusters))!!
        fun assertKept(before: StoredPeopleReview, now: StoredPeopleReview) {
            val both = now.clusters.faces.values.filter { it.observation in before.clusters }
            assertTrue("${both.size}", both.size >= 16)
            for (face in both) assertSame(before.clusters.faces[face.observation], face)
        }
        val first = store.peopleReview(EPOCH)!!
        assertFalse(first.followed)
        repeat(3) { photo(store, listOf(world.photoOf(0), world.photoOf(1), world.photoOf(2 + it))); publishes(store) }
        val second = review(first)
        assertTrue(second.followed)
        assertEquals(26, second.clusters.faceCount)
        assertKept(first, second)
        assertFalse("nobody has seen that one", store.peopleReview(EPOCH, EarlierPeopleReview("0", first.clusters))!!.followed)
        assertFalse("the same is asked for again", review(second).followed)
        answers(store) { state -> PeopleReviewAction.MarkMixedGroups(setOf(state.clusters.unknownClusters.first().id)) }
        val third = review(second)
        assertFalse("answered since", third.followed)
        assertKept(second, third)
        // The faces of the one that is given, also when it was read elsewhere.
        val elsewhere = FaceIndexStore(app, copyPartRows = COPIED).use {
            assertEquals(EPOCH, it.reviveDormantEpoch())
            it.peopleReview(EPOCH)!!
        }
        assertNotSame(third.clusters.faces.values.first(), elsewhere.clusters.faces[third.clusters.faces.keys.first()])
        assertKept(elsewhere, review(elsewhere))
        // A face that is gone is not in what follows either.
        photo(store, listOf(world.photoOf(0)))
        assertEquals("1 new faces, next to 1 groups", publishes(store))
        // The answer about a group goes with it to the larger one.
        val joined = review(third)
        assertTrue(joined.followed)
        assertNotEquals(third.clusters.reviews.mixedGroups, joined.clusters.reviews.mixedGroups)
        val read = store.peopleReview(EPOCH)!!
        assertEquals(told(read.clusters), told(joined.clusters))
        assertKept(joined, read)
        photo(store, listOf(world.photoOf(0)))
        assertEquals("1 new faces, next to 1 groups", publishes(store))
        sql(store, "DELETE FROM catalog WHERE media_key='photo-1'")
        val fourth = review(third)
        assertFalse(fourth.followed)
        assertEquals(third.clusters.faceCount + 1, fourth.clusters.faceCount)
        assertKept(third, fourth)
    }

    @Test fun moreNewFacesThanOnePartOfAPublicationGoTheFullWay() =
        FaceIndexStore(app, publicationFaceLimit = 2, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
            val world = World(6)
            library(store, world, 9, 6)
            photo(store, List(2) { world.photoOf(0) })
            assertEquals("2 new faces, next to 1 groups", publishes(store))
            photo(store, List(3) { world.photoOf(it % 2) })
            val expected = regrouped(store, EPOCH)
            assertTrue(store.publishClustersIfDue(EPOCH, scanFinished = true))
            assertEquals("all faces: over 2 new ones", store.lastPublicationWay)
            assertEquals("only half of it is published", listOf("null"), rows(store, "SELECT revision FROM people_sum_generation"))
            assertTrue(store.publishClustersIfDue(EPOCH, scanFinished = true))
            assertTrue(store.lastPublicationWay!!.startsWith("all faces: "))
            assertHolds("in parts", expected, store, besides = REVISED)
        }

    /**
     * #2383: a further part continues from the groups the one before it left in memory, unless anything was
     * written since. It reads its own faces and what was answered, and leaves the store as a part that reads
     * the whole library does.
     */
    @Test fun aFurtherPartReadsOnlyItsOwnFaces() {
        val answered = listOf("people_confirmed", "people_cannot_link", "people_rejected", "people_same_unknown",
            "people_mixed_group", "people_split_placed", "people_split_apart", "people_face", "people_matched",
            "people_names", "people_home")
        var further = 0
        var disturbed = 0
        for (seed in 1L..SEEDS) {
            app.deleteDatabase("atlas_face_discovery.db")
            val world = World(100 + seed)
            FaceIndexStore(app, publicationFaceLimit = 15, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
                store.beginSnapshot(EPOCH)
                store.commitSnapshot(EPOCH, "detector")
                arrives(store, world, 40)
                for (step in 1..4) {
                    scan(store, EPOCH, world)
                    var part = 0
                    var change: String? = "the step before"
                    do {
                        val moment = "seed $seed step $step part ${++part} after $change"
                        val expected = regrouped(store, EPOCH, part = 15)
                        assertTrue(moment, store.publishClustersIfDue(EPOCH, scanFinished = true))
                        val more = store.clusterPublicationContinues(EPOCH)
                        // Only the last part brings the sums up to date.
                        assertHolds(moment, expected, store, if (more) setOf("people_group_sum", "people_person_sum") else emptySet())
                        assertEquals(moment, change == null, store.lastPublicationWay == "all faces: a further part")
                        if (change != null) disturbed++ else {
                            further++
                            val known = answered.sumOf { rows(store, "SELECT COUNT(*) FROM $it").single().toInt() }
                            assertTrue("$moment, $known answers: ${store.lastPublicationWork}",
                                store.lastPublicationWork!!.rowsRead <= 48 + 4 * known)
                        }
                        change = if (!more) null else when (world.random.nextInt(8)) {
                            0 -> "a photo went".also { sql(store, """DELETE FROM catalog WHERE media_key=
                                (SELECT media_key FROM faces ORDER BY media_key LIMIT 1 OFFSET 20)"""); live = null }
                            1 -> "a photo came".also { arrives(store, world, 3); scan(store, EPOCH, world) }
                            2 -> answer(store, EPOCH, world, 10 * step + 5)
                            else -> null
                        }
                    } while (more)
                    repeat(3) { answer(store, EPOCH, world, 10 * step + it) }
                    if (step % 2 == 0) edit(store, EPOCH, world)
                    arrives(store, world, 30)
                }
            }
        }
        assertTrue("$further further, $disturbed disturbed", further > SEEDS * 4 && disturbed > SEEDS * 4)
    }

    /** A name, a cover or a note is no reason to group again, and a cover the owner refused goes at once. */
    @Test fun whatIsSaidOfAPersonLeavesTheGroupsAsTheyAre() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        val world = World(7)
        library(store, world, 8, 5)
        named(store, "ann", faces = 5)
        fun cover() = store.peopleHome(EPOCH)!!.people.getValue(PersonKey("ann")).coverFaceUid
        fun ordinal(face: String) = rows(store, "SELECT media_key,ordinal FROM faces WHERE face_uid='$face'").single().split("|")
        fun next() = publishes(store.also { photo(it, listOf(world.photoOf(0))) })
        assertEquals("1 new faces, next to 1 groups", next())
        assertEquals(true, store.setPersonCoverOverride(EPOCH, PersonKey("ann"), cover()))
        assertEquals("1 new faces, next to 1 groups", next())
        assertEquals(true, store.setPersonCoverOverride(EPOCH, PersonKey("ann"), null))
        store.setPersonBirthDate(EPOCH, PersonKey("ann"), LocalDate.of(1990, 1, 1))
        assertEquals("1 new faces, next to 1 groups", next())
        val first = cover()
        assertTrue(store.reviewObservation(EPOCH, first, "NOT_A_FACE"))
        val second = cover()
        assertTrue(second != first)
        assertEquals("1 new faces, next to 1 groups", next())
        val (media, face) = ordinal(second)
        assertTrue(store.review(EPOCH, media, face.toInt(), "NOT_A_FACE"))
        assertTrue(cover() !in setOf(first, second))
        assertEquals("1 new faces, next to 1 groups", next())
        // People home of before the last change of who is in it is made anew.
        sql(store, "UPDATE people_home_generation SET revision=NULL")
        sql(store, "DELETE FROM people_home")
        assertEquals("1 new faces, next to 1 groups", next())
        assertEquals(1, store.peopleHome(EPOCH)!!.people.size)
    }

    /** A sum is made of faces, so it goes when one of them leaves its group, whatever made that happen. */
    @Test fun noSumHoldsAFaceThatIsNotInItsGroup() = FaceIndexStore(app, copyPartRows = COPIED, shelfMemory = SHELVES).use { store ->
        val world = World(8)
        library(store, world, 9, 7, 5)
        named(store, "ann", faces = 5)
        fun sums(of: String) = rows(store, "SELECT faces FROM people_${of}_sum ORDER BY faces DESC")
        assertEquals(listOf("9", "7") to listOf("5"), sums("group") to sums("person"))
        sql(store, "UPDATE people_sum_generation SET revision=NULL") // Sums are not kept up after this.
        answers(store) { state -> state.clusters.unknownClusters.single { it.members.size == 9 }
            .let { PeopleReviewAction.SplitUnknownCluster(it.id, setOf(it.members[4])) } }
        assertEquals(listOf("7"), sums("group"))
        answers(store) { state -> PeopleReviewAction.UnassignFace(state.clusters.reviews.confirmed.keys.first()) }
        assertEquals(emptyList<String>(), sums("person"))
        sql(store, """DELETE FROM catalog WHERE media_key=(SELECT f.media_key FROM faces f JOIN cluster_members m
            ON m.face_uid=f.face_uid JOIN people_group_sum s ON s.anchor_uid=m.anchor_uid LIMIT 1)""")
        assertEquals(emptyList<String>(), sums("group"))
    }

    private companion object {
        val SEEDS = System.getenv("ATLAS_NEW_FACES_SEEDS")?.toLong() ?: 6L
        const val STEPS = 20
        const val EPOCH = "live"
        /** Rows in a part of the packed copy: so few that a small library has many. */
        const val COPIED = 3

        /** #599: as in the app, but for a single face too, and with memory that there is on a JVM. */
        val SHELVES: (Int) -> ByteBuffer? = ByteBuffer::allocateDirect
        /** Tables that count the publications. */
        val REVISED = setOf("people_review_generation", "people_matched_generation", "people_home_generation",
            "people_face_generation", "people_sum_generation")
    }
}
