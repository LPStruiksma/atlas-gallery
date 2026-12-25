package nl.atlas.gallery.featurepersistence

import android.content.Context
import android.content.ContextWrapper
import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featureface.FaceQualityScorer
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.FaceMetric
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.splitcommit.SplitCommit
import nl.atlas.gallery.featurepeople.splitinput.SplitSubject
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceGroup
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.util.Random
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

    /** Every row of every table, but for who may read them at the moment. */
    private fun everything(store: FaceIndexStore): Map<String, List<String>> =
        rows(store, "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name")
            .filter { it !in setOf("control", "epoch_history", "android_metadata") && !it.startsWith("sqlite_") }
            .associateWith { rows(store, "SELECT * FROM $it").sorted() }

    private fun assertHolds(
        moment: String, expected: Map<String, List<String>>, store: FaceIndexStore, besides: Set<String> = emptySet()
    ) {
        val actual = everything(store)
        assertEquals(moment, expected.keys, actual.keys)
        for ((table, rows) in expected - besides) assertEquals("$moment, $table (missing, too many)",
            emptyList<String>() to emptyList<String>(), rows - actual[table]!!.toSet() to actual[table]!! - rows.toSet())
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

    /** What [store] would hold if all its faces were grouped again now. */
    private fun regrouped(
        store: FaceIndexStore, epoch: String, part: Int = FaceIndexStore.MAX_PUBLICATION_FACES
    ): Map<String, List<String>> {
        val folder = File(app.cacheDir, "regrouped").apply { deleteRecursively(); mkdirs() }
        rows(store, "PRAGMA wal_checkpoint(TRUNCATE)")
        val name = "atlas_face_discovery.db"
        app.getDatabasePath(name).copyTo(File(folder, name))
        return FaceIndexStore(Elsewhere(app, folder), publicationFaceLimit = part).use { other ->
            assertEquals(epoch, other.reviveDormantEpoch())
            for (table in listOf("people_group_sum", "people_person_sum")) other.writableDatabase.execSQL("DELETE FROM $table")
            other.writableDatabase.execSQL("UPDATE people_sum_generation SET revision=NULL")
            assertTrue(other.publishClustersIfDue(epoch, scanFinished = true))
            assertTrue(other.lastPublicationWay, other.lastPublicationWay!!.startsWith("all faces: "))
            everything(other)
        }
    }

    private fun answer(store: FaceIndexStore, epoch: String, world: World, step: Int): String? = with(world) {
        val stored = store.peopleReview(epoch) ?: return null
        val state = PeopleClusterReviewState(epoch, stored.generation, stored.clusters, stored.names, hidden = stored.hidden)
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
            return PeopleReviewAction.AcceptSplit(subject, SplitCommit.approval(state.clusters, stored.generation,
                subject, parts, faces.subList(cut, cut + 1), true))
        }
        val action: PeopleReviewAction? = when (random.nextInt(14)) {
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
            else -> named.any()?.let { person ->
                split(SplitSubject.Named(person), theirs.filter {
                    state.clusters.reviews.confirmed[it] == person || state.clusters.matched[it]?.person == person })
            }
        }
        val next = action?.let { reviewPeopleCluster(state, it) } ?: return null
        store.commitPeopleReview(epoch, stored.generation, next.clusters, next.names, next.hidden)
            ?.let { action::class.simpleName }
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
        val answers = HashMap<String, Int>()
        val ways = HashMap<String, Int>()
        for (seed in 1L..SEEDS) {
            app.deleteDatabase("atlas_face_discovery.db")
            madeOf.clear()
            val world = World(seed)
            val epoch = "live-$seed"
            FaceIndexStore(app).use { store ->
                store.beginSnapshot(epoch)
                store.commitSnapshot(epoch, "detector")
                arrives(store, world, 60)
                scan(store, epoch, world)
                assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
                for (step in 1..STEPS) {
                    repeat(world.random.nextInt(3)) {
                        answer(store, epoch, world, 10 * step + it)?.let { done -> answers.merge(done, 1, Int::plus) }
                        assertNoneGone("seed $seed step $step, answered", store)
                    }
                    if (world.random.nextInt(3) == 0) edit(store, epoch, world)
                    if (world.random.nextInt(9) == 0) store.writableDatabase.execSQL( // A photo is gone.
                        """DELETE FROM catalog WHERE media_key=(SELECT media_key FROM faces
                            ORDER BY media_key LIMIT 1 OFFSET ?)""", arrayOf<Any>(world.random.nextInt(60)))
                    assertNoneGone("seed $seed step $step, a photo went", store)
                    arrives(store, world, 1 + world.random.nextInt(if (world.random.nextInt(4) == 0) 20 else 3))
                    scan(store, epoch, world)
                    // Asked about while the new faces wait: the published groups are answered for.
                    if (world.random.nextInt(4) == 0) answer(store, epoch, world, 10 * step + 9)
                    if (!store.clusterGenerationDiagnostics(epoch)!!.first) continue
                    val expected = regrouped(store, epoch)
                    val groups = rows(store, "SELECT anchor_uid FROM cluster_members GROUP BY 1 HAVING COUNT(*)>1").size
                    assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
                    val way = store.lastPublicationWay!!
                    val moment = "seed $seed step $step: $way"
                    assertHolds(moment, expected, store)
                    assertNoneGone(moment, store)
                    if (!way.startsWith("all faces")) {
                        alone++
                        if (rows(store, "SELECT anchor_uid FROM cluster_members GROUP BY 1 HAVING COUNT(*)>1").size != groups) joined++
                    }
                    ways.merge(way.replace(Regex("[0-9]+"), "#"), 1, Int::plus)
                }
            }
        }
        assertTrue("alone=$alone joined=$joined $ways", alone > SEEDS * STEPS / 3 && joined > 0)
        assertTrue("$answers", answers.size >= 10)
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
        checkNotNull(store.commitPeopleReview(EPOCH, stored.generation, next.clusters, next.names, next.hidden))
    }

    private fun named(store: FaceIndexStore, person: String, faces: Int) = answers(store) { state ->
        PeopleReviewAction.NameCluster(state.clusters.unknownClusters.single { it.members.size == faces }.id,
            PersonKey(person), "Synthetic $person")
    }

    @Test fun onlyTheGroupsNearANewFaceAreRead() = FaceIndexStore(app).use { store ->
        val world = World(3)
        library(store, world, 400, 12)
        photo(store, listOf(world.photoOf(1)))
        assertEquals("1 new faces, next to 1 groups", publishes(store))
        // A new face with the lowest number gives its whole group another anchor.
        val work = store.lastPublicationWork!!
        assertTrue("$work", work.rowsRead < 60 && work.rowsWritten < 30 && work.statements < 100)
        assertEquals(listOf("400", "13"), rows(store, "SELECT faces FROM people_group_sum ORDER BY faces DESC"))
    }

    @Test fun moreGroupsAndLargerGroupsThanOneReadHolds() = FaceIndexStore(app).use { store ->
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
        val last = rows(store, "SELECT rowid FROM people_group_sum ORDER BY rowid DESC LIMIT 1").single()
        val stranger = store.readableDatabase.rawQuery("""SELECT vector FROM embeddings
            WHERE face_uid=(SELECT anchor_uid FROM people_group_sum WHERE rowid=$last)""", null).use {
            it.moveToFirst(); FaceEmbeddingVectorCodec.decode(it.getBlob(0)) }
        photo(store, listOf(world.near(stranger, 0.3), world.photoOf(0)))
        assertTrue(publishes(store).startsWith("2 new faces, next to "))
        assertEquals("2", rows(store, "SELECT faces FROM people_group_sum WHERE rowid=$last OR faces=2 LIMIT 1").single())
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
    @Test fun anythingButAFewNewFacesGroupsAllOfThem() = FaceIndexStore(app).use { store ->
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
        assertEquals("all faces: 400007 are over the limit", // Six of those are named and one is new.
            way { sql(store, "UPDATE cluster_generation SET published=400000") })
        assertEquals("1 new faces, next to 1 groups", way {})
    }

    @Test fun moreNewFacesThanOnePartOfAPublicationGoTheFullWay() =
        FaceIndexStore(app, publicationFaceLimit = 2).use { store ->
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
            FaceIndexStore(app, publicationFaceLimit = 15).use { store ->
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
                                (SELECT media_key FROM faces ORDER BY media_key LIMIT 1 OFFSET 20)""") }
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
    @Test fun whatIsSaidOfAPersonLeavesTheGroupsAsTheyAre() = FaceIndexStore(app).use { store ->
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
    @Test fun noSumHoldsAFaceThatIsNotInItsGroup() = FaceIndexStore(app).use { store ->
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
        /** Tables that count the publications. */
        val REVISED = setOf("people_review_generation", "people_matched_generation", "people_home_generation",
            "people_face_generation", "people_sum_generation")
    }
}
