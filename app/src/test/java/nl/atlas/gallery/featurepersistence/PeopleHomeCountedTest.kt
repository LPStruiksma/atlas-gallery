package nl.atlas.gallery.featurepersistence

import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featureface.FaceQualityScorer
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.random.Random

/**
 * #1805: People home counts from one small row per face of a person. Whatever
 * happened to the library, the scan and the names, that is the same page as
 * counting every face in the source tables, and it reads far less.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleHomeCountedTest {
    private val context = RuntimeEnvironment.getApplication()
    private val detector = "detector-1"
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)

    private class Item(val key: String, var edit: Int, var taken: Long)

    private fun FaceIndexStore.long(sql: String): Long? = readableDatabase.rawQuery(sql, null)
        .use { check(it.moveToFirst()); if (it.isNull(0)) null else it.getLong(0) }

    private fun FaceIndexStore.counted(): Boolean =
        long("SELECT revision FROM people_face_generation") == long("SELECT revision FROM people_review_generation")

    /** The page as the source tables say it is, without the counted rows. */
    private fun live(store: FaceIndexStore, epoch: String, hidden: Set<String>): StoredPeopleHome? {
        val revision = store.long("SELECT revision FROM people_face_generation")
        store.writableDatabase.execSQL("UPDATE people_face_generation SET revision=NULL")
        try {
            return store.peopleHome(epoch, hidden)
        } finally {
            store.writableDatabase.execSQL("UPDATE people_face_generation SET revision=?",
                arrayOf<Any?>(revision))
        }
    }

    /**
     * After a removal the counted page keeps a cover that is still that person's, also when a
     * better face has come back with a rescan since; counting live looks at every face again.
     */
    private fun StoredPeopleHome.keepingCoversOf(page: StoredPeopleHome?, store: FaceIndexStore): StoredPeopleHome {
        if (page == null || store.long("SELECT revision FROM people_home_generation") ==
            store.long("SELECT revision FROM people_review_generation")) return this
        val kept = store.faceRows("""SELECT h.person_key,h.cover_uid FROM people_home h
            JOIN people_face f ON f.face_uid=h.cover_uid AND f.person_key=h.person_key""")
            .associate { (person, cover) -> PersonKey(checkNotNull(person)) to checkNotNull(cover) }
        return copy(people = people.mapValues { (person, summary) ->
            page.people[person]?.coverFaceUid?.takeIf { it == kept[person] }
                ?.let { summary.copy(coverFaceUid = it) } ?: summary
        })
    }

    private fun stage(store: FaceIndexStore, epoch: String, items: List<Item>, detector: String = this.detector) {
        store.beginSnapshot(epoch, keepActiveReadable = true)
        items.chunked(7).forEach { part ->
            store.stageBatch(epoch, part.map { IndexedMedia(it.key, "edit:${it.edit}") },
                LongArray(part.size) { part[it].taken })
        }
        store.commitSnapshot(epoch, detector)
    }

    private fun scan(store: FaceIndexStore, epoch: String, random: Random, photos: Int) {
        repeat(photos) {
            val lease = store.claim(epoch, 1_000L) ?: return
            val faces = random.nextInt(4)
            val video = lease.media.key.endsWith("#video")
            assertTrue(store.completeEmbeddings(lease, List(faces) { box },
                List(faces) { FloatArray(SFaceModel.DIMENSION).also { it[random.nextInt(4)] = 1f } },
                SFaceModel.EMBEDDER_VERSION,
                frameMs = if (video) List(faces) { 1_000L + it } else emptyList(),
                qualityScores = List(faces) {
                    if (random.nextInt(4) == 0) null
                    else FaceQuality(random.nextInt(100) / 100f, FaceQualityScorer.VERSION, random.nextInt(8) == 0)
                }))
        }
    }

    private fun review(store: FaceIndexStore, epoch: String, hide: PersonKey? = null,
                       action: (PeopleClusterReviewState) -> PeopleReviewAction?): Boolean {
        val stored = store.peopleReview(epoch) ?: return false
        val state = PeopleClusterReviewState(epoch, stored.generation, stored.clusters, stored.names,
            hidden = stored.hidden)
        val next = action(state)?.let { reviewPeopleCluster(state, it) } ?: state
        val hidden = when (hide) {
            null -> stored.hidden
            in stored.hidden -> stored.hidden - hide
            else -> stored.hidden + hide
        }
        return store.commitPeopleReview(epoch, stored.generation, next.clusters, next.names,
            hidden.intersect(next.names.keys), from = if (++reviews % 3 == 0) null else stored.clusters) != null
    }
    /** Most answers are compared with the review they were given on, as in the app, and some with every row. */
    private var reviews = 0

    @Test fun countedAndLiveAreTheSamePageWhateverHappens() {
        var compared = 0
        var people = 0
        var afterRemoval = 0
        var shared = 0
        val left = intArrayOf(0, 0)
        val kept = intArrayOf(0, 0)
        // The store gives every face a new random id, so the same seed meets other people each time (900 to 1,829 in 25 runs
        // of ten seeds). A walk that met too few goes on with the next seeds.
        for (seed in 1L..40L) {
            if (seed > 10 && compared > 600 && people > 1_000 && afterRemoval > 60 && shared > 500 &&
                left[0] > 1_000 && left[1] > 100 && kept[0] > 1_000 && kept[1] > 1_000) break
            val random = Random(seed)
            context.deleteDatabase("atlas_face_discovery.db")
            var next = 0
            fun item() = Item("content://synthetic/${next++}" + if (next % 5 == 0) "#video" else "#photo",
                0, if (random.nextInt(6) == 0) 0L else 1_700_000_000_000L + random.nextInt(9) * 1_000L)
            val items = MutableList(30) { item() }
            var store = FaceIndexStore(context)
            try {
                var epoch = "face-$seed-0"
                stage(store, epoch, items)
                var older = false
                for (step in 1..80) {
                    var stale = false
                    when (random.nextInt(16)) {
                        0, 1 -> { scan(store, epoch, random, 12); store.materializeClusters(epoch) }
                        2 -> scan(store, epoch, random, 3)
                        3 -> review(store, epoch) { state ->
                            state.clusters.unknownClusters.randomOrNull(random)?.let {
                                PeopleReviewAction.NameCluster(it.id, PersonKey("person-$step"), "Synthetic $step")
                            }
                        }
                        4 -> store.peopleReview(epoch)?.let { now ->
                            now.names.keys.sortedBy { it.value }.randomOrNull(random)?.let { person ->
                                if (random.nextBoolean()) review(store, epoch, hide = person) { null }
                                else store.setPersonIgnored(epoch, person, person !in now.ignored)
                            }
                        }
                        5 -> store.peopleHome(epoch)?.people?.entries?.randomOrNull(random)?.let { (person, summary) ->
                            store.setPersonCoverOverride(epoch, person,
                                if (random.nextBoolean()) summary.coverFaceUid else null)
                        }
                        6 -> store.peopleHome(epoch)?.people?.values?.randomOrNull(random)?.let {
                            store.reviewObservation(epoch, it.coverFaceUid, "NOT_A_FACE")
                        }
                        7 -> { // Another process.
                            store.close()
                            store = FaceIndexStore(context)
                            epoch = requireNotNull(store.reviveDormantEpoch())
                        }
                        8, 9 -> review(store, epoch) { state ->
                            val named = state.names.keys.sortedBy { it.value }
                            val theirs = (state.clusters.reviews.confirmed.keys + state.clusters.matched.keys)
                                .sortedBy { it.localHex }.randomOrNull(random)
                            val other = named.randomOrNull(random)
                            when {
                                theirs == null || other == null -> null
                                random.nextInt(4) == 0 -> PeopleReviewAction.MergePeople(named.random(random), other)
                                random.nextBoolean() -> PeopleReviewAction.UnassignFace(theirs)
                                else -> PeopleReviewAction.ReassignFace(theirs, other)
                            }
                        }
                        10 -> { olderApp(store, random); older = true }
                        11 -> store.fillPeopleFaces(epoch, 1 + random.nextInt(5))
                        12 -> store.peopleReview(epoch)?.let { before -> // "Yes, that is them", and Undo.
                            val sure = review(store, epoch) { state ->
                                state.clusters.matched.entries.minByOrNull { it.key.localHex }
                                    ?.let { PeopleReviewAction.ReassignFace(it.key, it.value.person) }
                            }
                            if (sure) assertNotNull(store.commitPeopleReview(epoch, requireNotNull(
                                store.peopleReview(epoch)).generation, before.clusters, before.names, before.hidden))
                        }
                        else -> {
                            // The photos on the covers are the likeliest to go.
                            val covers = store.peopleHome(epoch)?.people?.values.orEmpty()
                                .map { it.coverFaceUid }.let { store.faceMedia(epoch, it).values.map { m -> m.key } }
                            repeat(random.nextInt(4)) {
                                val at = items.indexOfFirst { it.key == covers.randomOrNull(random) }
                                    .takeIf { it >= 0 && random.nextBoolean() } ?: random.nextInt(items.size)
                                when (random.nextInt(4)) {
                                    0 -> { items.removeAt(at); items += item() }
                                    1 -> items[at].edit++
                                    2 -> items[at].taken += 1_500L
                                    else -> items += item()
                                }
                            }
                            epoch = "face-$seed-$step"
                            val before = store.long("SELECT revision FROM people_review_generation")
                            stage(store, epoch, items, if (random.nextInt(25) == 0) "detector-$step" else detector)
                            stale = before != store.long("SELECT revision FROM people_review_generation")
                        }
                    }
                    val hiddenItems = items.shuffled(random).take(random.nextInt(4)).mapTo(HashSet()) { it.key }
                    for (hidden in listOf(emptySet(), hiddenItems)) {
                        val page = store.peopleHome(epoch, hidden)
                        assertEquals("seed $seed step $step", live(store, epoch, hidden)?.keepingCoversOf(page, store), page)
                        if (page == null) continue
                        if (store.counted()) {
                            older = false
                            assertRowsAreExact("seed $seed step $step", store)
                            shared += assertTogetherIsExact("seed $seed step $step", store, epoch, page = 1 + random.nextInt(5))
                        }
                        assertCountsAreExact("seed $seed step $step", store, kept)
                        assertPhotoFacesAreExact("seed $seed step $step", store, epoch, left)
                        assertTrue("seed $seed step $step was not counted", older || store.counted())
                        compared++
                        people += page.people.size
                        if (stale) afterRemoval++
                    }
                }
            } finally {
                store.close()
            }
        }
        assertTrue("compared=$compared people=$people afterRemoval=$afterRemoval",
            compared > 600 && people > 1_000 && afterRemoval > 60)
        assertTrue("$shared photos and videos with two people", shared > 500)
        assertTrue("${left[0]} faces on photos, ${left[1]} left out", left[0] > 1_000 && left[1] > 100)
        assertTrue("${kept[0]} people counted before, ${kept[1]} with a cover", kept[0] > 1_000 && kept[1] > 1_000)
    }

    /** Every face of a person: from the source tables, and as counted. */
    private fun FaceIndexStore.faceRows(sql: String): List<List<String?>> = readableDatabase.rawQuery(sql, null).use { c ->
        buildList { while (c.moveToNext()) add(List(c.columnCount) { c.getString(it) }) }
    }
    private fun assertRowsAreExact(moment: String, store: FaceIndexStore) = assertEquals(moment,
        store.faceRows("""SELECT p.person_key,c.media_key,p.face_uid,c.taken_ms,f.frame_ms IS NOT NULL,p.confirmed
            FROM (SELECT face_uid,person_key,1 AS confirmed FROM people_confirmed
                UNION ALL SELECT face_uid,person_key,0 FROM people_matched) p
            JOIN embeddings e ON e.face_uid=p.face_uid JOIN faces f ON f.face_uid=p.face_uid
            JOIN catalog c ON c.media_key=f.media_key AND c.state='processed' AND c.revision=e.source_revision
            ORDER BY p.face_uid"""),
        store.faceRows("""SELECT person_key,media_key,face_uid,taken_ms,is_video,confirmed
            FROM people_face ORDER BY face_uid"""))

    /** #2548: who is on a picture with whom, read from the rows in small pages, is what the source tables say. */
    private fun assertTogetherIsExact(moment: String, store: FaceIndexStore, epoch: String, page: Int): Int {
        val taken = store.faceRows("SELECT media_key,taken_ms FROM catalog").associate { it[0] to it[1]?.toLong()?.takeIf { ms -> ms > 0 } }
        val members = (store.coOccurrenceProjection(epoch) as CoOccurrenceStoreProjection.Available).members
        assertEquals(moment, members.sortedWith(compareBy({ it.mediaKey }, { it.frameMs }, { it.personKey })), members)
        val expected = members.groupBy { it.mediaKey }.mapValues { (_, on) -> on.mapTo(HashSet()) { it.personKey } }
            .filterValues { it.size > 1 }.mapValues { (key, on) -> taken[key] to on }
        val small = PeopleTogether({}, {}, page).read(store.readableDatabase)
        for (read in listOf(small, requireNotNull(store.peopleTogether(epoch))))
            assertEquals(moment, expected, read.associate { it.mediaKey to (it.takenMs to it.people) })
        return expected.size
    }

    /** #2695: what Swap person asks of many faces at once is what it asked face by face. */
    private fun assertPhotoFacesAreExact(moment: String, store: FaceIndexStore, epoch: String, seen: IntArray) {
        val faces = store.faceRows("SELECT face_uid FROM faces").map { checkNotNull(it[0]) }
        val one = faces.mapNotNull { uid -> store.faceLocation(epoch, uid)
            ?.takeIf { it.frameMs == null && store.reviewObservationState(epoch, uid) != "NOT_A_FACE" }?.let { uid to it } }.toMap()
        assertEquals(moment, one, store.photoFaceLocations(epoch, faces + "0".repeat(32)))
        seen[0] += one.size
        seen[1] += faces.size - one.size
    }

    /** #2392: whoever has a row is counted in it as from `people_face`, and its cover is what all their faces give. */
    private fun assertCountsAreExact(moment: String, store: FaceIndexStore, kept: IntArray) {
        val rows = store.faceRows("""SELECT person_key,faces,confirmed_uid,media,first_ms,last_ms,photos,videos
            FROM people_count""")
        val counted = store.faceRows("""SELECT person_key,COUNT(*),MIN(CASE WHEN confirmed=1 THEN face_uid END),
                COUNT(DISTINCT media_key),MIN(NULLIF(taken_ms,0)),MAX(NULLIF(taken_ms,0)),
                COUNT(DISTINCT CASE WHEN is_video=0 THEN media_key END),
                COUNT(DISTINCT CASE WHEN is_video=1 THEN media_key END)
            FROM people_face GROUP BY person_key""").associateBy { it[0] }
        for (row in rows) assertEquals(moment, counted[row[0]], row)
        val chosen = store.faceRows("""SELECT k.person_key,k.cover_uid,a.face_uid FROM people_count k
            LEFT JOIN people_auto_cover a ON a.person_key=k.person_key WHERE k.cover_uid IS NOT NULL""")
        for ((person, cover, stored) in chosen) {
            assertEquals(moment, cover, stored)
            val theirs = store.faceRows("""SELECT f.face_uid,f.quality_score,f.quality_version,
                    f.quality_below_size_floor,f.frame_ms FROM people_face p JOIN faces f ON f.face_uid=p.face_uid
                WHERE p.person_key='$person' AND NOT EXISTS(SELECT 1 FROM face_reviews r WHERE r.media_key=f.media_key
                    AND r.ordinal=f.ordinal AND r.decision='NOT_A_FACE')""")
                .map { (uid, score, version, small, frame) -> BestShotCandidate(checkNotNull(uid), score?.toFloat(),
                    version?.toInt(), small?.let { it == "1" }, frame?.toLong()) }
            assertEquals(moment, cover, BestShotSelector.choose(theirs, cover)?.faceUid)
        }
        kept[0] += rows.size
        kept[1] += chosen.size
    }

    /**
     * #2548: Android reads an answer in pieces of 2 MB and runs the query again for each. One that sorts has then to
     * go through the whole library every time; one that follows the order of its table goes on where it was.
     */
    @Test fun whoIsTogetherIsReadWithoutSortingTheLibrary() {
        FaceIndexStore(context).use { store ->
            val reads = mapOf(PeopleTogether.SELECT to arrayOf("", "", "", "9"),
                FaceIndexStore.coOccurrencePage("people_confirmed") to arrayOf("v", "0", "9"),
                FaceIndexStore.coOccurrencePage("people_matched") to arrayOf("v", "0", "9"))
            for ((sql, args) in reads) {
                val plan = store.readableDatabase.rawQuery("EXPLAIN QUERY PLAN $sql", args).use { c ->
                    buildList { while (c.moveToNext()) add(c.getString(c.columnCount - 1)) }
                }
                assertTrue("$plan", plan.isNotEmpty() && plan.none { "TEMP B-TREE" in it })
            }
        }
    }

    /** As a version from before the rows leaves the file: other times, another answer, the rows not touched. */
    private fun olderApp(store: FaceIndexStore, random: Random) = store.writableDatabase.run {
        execSQL("UPDATE people_face SET taken_ms=?", arrayOf<Any>(random.nextInt(9)))
        if (random.nextBoolean()) execSQL("UPDATE people_face SET confirmed=1-confirmed")
        execSQL("UPDATE people_review_generation SET revision=revision+?", arrayOf<Any>(1 + random.nextInt(3)))
        execSQL("UPDATE people_matched_generation SET revision=(SELECT revision FROM people_review_generation)")
    }

    /** A library with one named person of [faces] photos and nothing left to group. */
    private fun named(store: FaceIndexStore, epoch: String, faces: Int): Pair<List<Item>, PersonKey> {
        val items = List(faces) { Item("content://synthetic/$it#photo", 0, 1_700_000_000_000L + it) }
        stage(store, epoch, items)
        while (true) {
            val lease = store.claim(epoch, 1_000L) ?: break
            assertTrue(store.completeEmbeddings(lease, listOf(box),
                listOf(FloatArray(SFaceModel.DIMENSION).also { it[0] = 1f }), SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        val person = PersonKey("ada")
        assertTrue(review(store, epoch) { state ->
            PeopleReviewAction.NameCluster(state.clusters.unknownClusters.single().id, person, "Ada")
        })
        return items to person
    }

    @Test fun aLibraryFromAnOlderVersionIsCountedLiveOnceAndThenFromItsRows() {
        FaceIndexStore(context).use { store ->
            val (_, person) = named(store, "a", 6)
            val page = requireNotNull(store.peopleHome("a"))
            assertEquals(6, page.people.getValue(person).mediaCount)
            // A file an older version made, or wrote to: no rows, no revision.
            store.writableDatabase.execSQL("DELETE FROM people_face")
            store.writableDatabase.execSQL("UPDATE people_face_generation SET revision=NULL")
            assertEquals(page, store.peopleHome("a"))
            assertFalse(store.fillPeopleFaces("not this catalogue"))
            assertFalse(store.counted())
            assertTrue(store.fillPeopleFaces("a"))
            assertTrue(store.counted())
            assertEquals(6L, store.long("SELECT COUNT(*) FROM people_face"))
            assertEquals(page, store.peopleHome("a"))
            assertFalse("filled once", store.fillPeopleFaces("a"))
        }
    }

    @Test fun aPhotoRemovedBeforeTheRowsWereEverWrittenIsStillCounted() {
        FaceIndexStore(context).use { store ->
            val (items, person) = named(store, "a", 6)
            store.writableDatabase.execSQL("DELETE FROM people_face")
            store.writableDatabase.execSQL("UPDATE people_face_generation SET revision=NULL")
            stage(store, "b", items.drop(1))
            assertFalse("rows that were never written count as current", store.counted())
            assertEquals(5, requireNotNull(store.peopleHome("b")).people.getValue(person).mediaCount)
            assertTrue(store.fillPeopleFaces("b"))
            assertEquals(5, requireNotNull(store.peopleHome("b")).people.getValue(person).mediaCount)
        }
    }

    @Test fun aConfirmedFaceThatComesBackWithARescanIsCountedAtOnce() {
        FaceIndexStore(context).use { store ->
            val (items, person) = named(store, "a", 6)
            // A new detector: every photo is scanned again, and a confirmed face in the same place is still Ada.
            stage(store, "b", items, "detector-2")
            fun scanSome(photos: Int) = repeat(photos) {
                assertTrue(store.completeEmbeddings(requireNotNull(store.claim("b", 1_000L)), listOf(box),
                    listOf(FloatArray(SFaceModel.DIMENSION).also { it[0] = 1f }), SFaceModel.EMBEDDER_VERSION))
            }
            scanSome(2)
            assertTrue(store.materializeClusters("b"))
            assertEquals(2, requireNotNull(store.peopleHome("b")).people.getValue(person).mediaCount)
            scanSome(3)
            assertTrue(store.counted())
            val page = requireNotNull(store.peopleHome("b"))
            assertEquals(5, page.people.getValue(person).mediaCount)
            assertEquals(live(store, "b", emptySet()), page)
        }
    }

    /** Ben was merged into Ada while his photos waited for a new detector: they must not come back as nobody's. */
    @Test fun aPersonMergedDuringARescanDoesNotComeBackWithoutAName() {
        FaceIndexStore(context).use { store ->
            val ada = PersonKey("ada")
            val ben = PersonKey("ben")
            // Newest first, so Ada's photos are scanned before Ben's.
            val items = List(6) { Item("content://synthetic/$it#photo", 0, 1_700_000_000_000L - it) }
            fun scan(epoch: String, photos: Int) = repeat(photos) {
                val lease = requireNotNull(store.claim(epoch, 1_000L))
                val axis = if (lease.media.key < "content://synthetic/3") 0 else 1
                assertTrue(store.completeEmbeddings(lease, listOf(box),
                    listOf(FloatArray(SFaceModel.DIMENSION).also { it[axis] = 1f }), SFaceModel.EMBEDDER_VERSION))
            }
            stage(store, "a", items)
            scan("a", 6)
            assertTrue(store.materializeClusters("a"))
            for ((person, name, key) in listOf(Triple(ada, "Ada", items[0].key), Triple(ben, "Ben", items[5].key)))
                assertTrue(review(store, "a") { state ->
                    val group = state.clusters.unknownClusters.single { group ->
                        store.faceMedia("a", group.members.map { it.localHex }).values.any { it.key == key }
                    }
                    PeopleReviewAction.NameCluster(group.id, person, name)
                })
            stage(store, "b", items, "detector-2")
            scan("b", 3)
            assertTrue(store.materializeClusters("b"))
            assertTrue(review(store, "b") { PeopleReviewAction.MergePeople(ben, ada) })
            scan("b", 3)
            assertTrue(store.materializeClusters("b"))
            assertEquals(0L, store.long("SELECT COUNT(*) FROM people_confirmed WHERE person_key='ben'"))
            assertTrue("an answer is still saved", review(store, "b") { state ->
                PeopleReviewAction.NameCluster(state.clusters.unknownClusters.single().id, PersonKey("cas"), "Cas")
            })
        }
    }

    @Test fun rowsAnOlderVersionDidNotKeepUpAreWrittenAgain() {
        for (heal in listOf<(FaceIndexStore) -> Unit>(
            { assertTrue(it.fillPeopleFaces("a", 2)) },
            { assertTrue(it.setPersonCoverOverride("a", PersonKey("ada"), null)) })) {
            context.deleteDatabase("atlas_face_discovery.db")
            FaceIndexStore(context).use { store ->
                val (_, person) = named(store, "a", 5)
                val page = requireNotNull(store.peopleHome("a")).people.getValue(person)
                olderApp(store, Random(1))
                assertTrue(store.peopleFacesPending("a"))
                assertEquals("counted live", page, requireNotNull(store.peopleHome("a")).people.getValue(person))
                heal(store)
                assertTrue(store.counted())
                assertFalse(store.peopleFacesPending("a"))
                assertEquals(page, requireNotNull(store.peopleHome("a")).people.getValue(person))
            }
        }
    }

    @Test fun aPersonWithoutAConfirmedFaceIsNotOnThePage() {
        FaceIndexStore(context).use { store ->
            val (items, person) = named(store, "a", 3)
            val more = List(3) { Item("content://synthetic/${10 + it}#photo", 0, 1_700_000_100_000L + it) }
            stage(store, "b", items + more)
            repeat(3) {
                assertTrue(store.completeEmbeddings(requireNotNull(store.claim("b", 1_000L)), listOf(box),
                    listOf(FloatArray(SFaceModel.DIMENSION).also { it[0] = 1f }), SFaceModel.EMBEDDER_VERSION))
            }
            assertTrue(store.materializeClusters("b"))
            assertEquals(3L, store.long("SELECT COUNT(*) FROM people_matched"))
            assertEquals(6, requireNotNull(store.peopleHome("b")).people.getValue(person).mediaCount)
            // Every photo the user said it about is gone; what Atlas matched on its own is left.
            stage(store, "c", more)
            assertTrue(store.counted())
            val page = requireNotNull(store.peopleHome("c"))
            assertEquals(live(store, "c", emptySet()), page)
            assertFalse(person in page.people)
        }
    }

    @Test fun anAnswerThatMovesNoFaceWritesNoCountedRow() {
        FaceIndexStore(context).use { store ->
            named(store, "a", 40)
            store.writableDatabase.execSQL("CREATE TABLE touched(face TEXT)")
            for ((change, row) in listOf("INSERT" to "NEW", "DELETE" to "OLD", "UPDATE" to "NEW"))
                store.writableDatabase.execSQL("""CREATE TRIGGER touched_$change AFTER $change ON people_face
                    BEGIN INSERT INTO touched VALUES($row.face_uid); END""")
            assertTrue(store.setPersonCoverOverride("a", PersonKey("ada"), null))
            assertTrue(store.counted())
            assertEquals(0L, store.long("SELECT COUNT(*) FROM touched"))
            // One face taken away from Ada is one row.
            assertTrue(review(store, "a") { state ->
                PeopleReviewAction.UnassignFace(state.clusters.reviews.confirmed.keys.minBy { it.localHex })
            })
            assertTrue(store.counted())
            assertEquals(1L, store.long("SELECT COUNT(*) FROM touched"))
        }
    }

    /** #2392: after an answer the page and the cover are not worked out from every face of everybody again. */
    @Test fun thePageAfterAnAnswerReadsARowPerPerson() {
        FaceIndexStore(context).use { store ->
            named(store, "a", 90)
            fun answer(action: (PeopleClusterReviewState) -> PeopleReviewAction): Long {
                reviews = 0
                assertTrue(review(store, "a", action = action))
                val answered = store.lastReviewWork!!.rowsRead
                val page = requireNotNull(store.peopleHome("a"))
                assertEquals(live(store, "a", emptySet()), page)
                return answered
            }
            val ada = PersonKey("ada")
            // Without the face on her cover all others are looked at for another one.
            val cover = requireNotNull(store.peopleHome("a")).people.getValue(ada).coverFaceUid
            val first = answer { state ->
                PeopleReviewAction.UnassignFace(state.clusters.reviews.confirmed.keys.first { it.localHex != cover })
            }
            val again = answer { state ->
                PeopleReviewAction.AssignCluster(state.clusters.unknownClusters.first().id, ada)
            }
            val renamed = answer { PeopleReviewAction.RenamePerson(ada, "Ada again") }
            assertTrue("$first, $again and $renamed rows", maxOf(first, again, renamed) < 40)
            // Whatever is in the other faces' rows, it is not looked at for the page.
            val page = requireNotNull(store.peopleHome("a"))
            store.writableDatabase.execSQL("UPDATE people_home_generation SET revision=NULL")
            store.writableDatabase.execSQL("DROP TRIGGER people_count_left")
            store.writableDatabase.execSQL("DELETE FROM people_face WHERE face_uid<>'" +
                page.people.getValue(ada).coverFaceUid + "'")
            assertEquals(page, store.peopleHome("a"))
        }
    }

    @Test fun peopleAnOlderVersionLeftUncountedAreCountedOnceWithTheFaces() {
        FaceIndexStore(context).use { store ->
            named(store, "a", 5)
            val page = requireNotNull(store.peopleHome("a"))
            store.writableDatabase.execSQL("DELETE FROM people_count")
            assertEquals(page, store.peopleHome("a"))
            assertTrue(store.peopleFacesPending("a"))
            assertFalse("the faces themselves are there", store.fillPeopleFaces("a"))
            assertFalse(store.peopleFacesPending("a"))
            assertEquals(1L, store.long("SELECT COUNT(*) FROM people_count"))
            assertEquals(page, store.peopleHome("a"))
        }
    }

    @Test fun aRemovedPhotoLeavesTheOtherFacesUnread() {
        FaceIndexStore(context).use { store ->
            val (items, person) = named(store, "a", 40)
            val cover = requireNotNull(store.peopleHome("a")).people.getValue(person).coverFaceUid
            val coverKey = store.faceMedia("a", listOf(cover)).getValue(cover).key
            // The newest photo goes, not the one on the cover.
            val gone = items.last { it.key != coverKey }
            stage(store, "b", items - gone)
            assertTrue(store.counted())
            // Nothing of the other faces is needed any more: their source rows may even be wrong.
            store.writableDatabase.execSQL("UPDATE faces SET frame_ms=7")
            val after = requireNotNull(store.peopleHome("b")).people.getValue(person)
            assertEquals(StoredPersonSummary("Ada", 39, cover, 39,
                items.filter { it != gone }.minOf { it.taken }, items.filter { it != gone }.maxOf { it.taken }, 39, 0), after)
            // Now the cover goes: that person looks for another.
            stage(store, "c", items.filter { it != gone && it.key != coverKey })
            val next = requireNotNull(store.peopleHome("c")).people.getValue(person)
            assertEquals(38, next.mediaCount)
            assertNotEquals(cover, next.coverFaceUid)
            assertNotNull(store.faceMedia("c", listOf(next.coverFaceUid))[next.coverFaceUid])
            assertNull("the old catalogue is closed", store.peopleHome("a"))
        }
    }
}
