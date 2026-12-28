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
            hidden.intersect(next.names.keys)) != null
    }

    @Test fun countedAndLiveAreTheSamePageWhateverHappens() {
        var compared = 0
        var people = 0
        var afterRemoval = 0
        // The store gives every face a new random id, so the same seed meets other people each time (900 to 1,829 in 25 runs
        // of ten seeds). A walk that met too few goes on with the next seeds.
        for (seed in 1L..40L) {
            if (seed > 10 && people > 1_000 && afterRemoval > 60) break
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
                        }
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
