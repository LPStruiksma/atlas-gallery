package nl.atlas.gallery.featurepersistence

import android.database.sqlite.SQLiteDatabase
import kotlin.random.Random
import nl.atlas.gallery.featureface.CatalogueDeltaResult
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #2343: a group without a name that was ignored, in the real People database. Synthetic faces only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IgnoredFacesStoreTest {
    private var store = open()
    private var epoch = "none"
    private var epochs = 0
    private val mila = PersonKey("native-mila")
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)
    private val beside = IndexedFaceBox(0.6f, 0.2f, 0.9f, 0.8f)

    private fun open(part: Int = FaceIndexStore.MAX_PUBLICATION_FACES) =
        FaceIndexStore(RuntimeEnvironment.getApplication(), publicationFaceLimit = part)

    @After fun close() = store.close()

    private fun photo(n: Int) = "content://synthetic/primary/image/${1000 + n}#photo"
    private fun vector(person: Int) = FloatArray(SFaceModel.DIMENSION) { if (it == person) 1f else 0f }

    /** Who is where on a photo. */
    private class Shown(val person: Int, val box: IndexedFaceBox)

    /** The library holds [photos]; whatever is new in it is scanned and grouped. [every]: also after each photo. */
    private fun library(
        photos: Iterable<Int>, detector: String = "detector-1", model: String = SFaceModel.EMBEDDER_VERSION,
        revision: (Int) -> String = { "generation:1" }, every: Boolean = false, who: (Int) -> List<Shown>
    ) {
        epoch = "epoch-${++epochs}"
        store.beginSnapshot(epoch)
        store.stageBatch(epoch, photos.map { IndexedMedia(photo(it), revision(it)) })
        store.commitSnapshot(epoch, detector, model)
        while (true) {
            val lease = store.claim(epoch) ?: break
            val faces = who(photos.first { photo(it) == lease.media.key })
            assertTrue(store.completeEmbeddings(lease, faces.map { it.box }, faces.map { vector(it.person) }, model))
            if (every) store.materializeClusters(epoch)
        }
        // In parts, until none is left.
        do assertTrue(store.materializeClusters(epoch)) while (store.clusterGenerationDiagnostics(epoch)!!.first)
    }

    private fun one(person: Int) = listOf(Shown(person, box))

    private fun state(): PeopleClusterReviewState = checkNotNull(store.peopleReview(epoch)).let {
        PeopleClusterReviewState(epoch, it.generation, it.clusters, it.names, ignoredFaces = it.ignoredFaces)
    }

    private fun act(before: PeopleClusterReviewState = state(), action: (PeopleClusterReviewState) -> PeopleReviewAction):
        PeopleClusterReviewState {
        val next = checkNotNull(reviewPeopleCluster(before, action(before))) { "refused" }
        val again = (next.ignoredFaces - before.ignoredFaces).mapTo(HashSet()) { it.localHex }
        val generation = checkNotNull(store.commitPeopleReview(epoch, before.sourceGeneration, next.clusters, next.names,
            restoredIgnored = again))
        assertEquals("what the page shows is what is stored", next.ignoredFaces, state().ignoredFaces)
        return next.copy(sourceGeneration = generation)
    }

    private fun rows() = store.readableDatabase.rawQuery(
        "SELECT media_key FROM people_ignored_face ORDER BY media_key", null).use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }

    private fun photosOf(group: UnknownFaceCluster) =
        store.faceMedia(epoch, group.members.map { it.localHex }).values.map { it.key }.sorted()

    private fun groupOf(n: Int) = state().clusters.unknownClusters.single { photo(n) in photosOf(it) }

    private fun ignore(n: Int, on: Boolean = true) = store.setFacesIgnored(epoch, groupOf(n).members, on)

    /** The photos of each group that People shows, the largest first; everything that reads them agrees. */
    private fun shown(): List<List<String>> {
        val state = state()
        val anchors = state.shownGroups.filter { it.members.size >= FaceIndexStore.PEOPLE_HOME_MIN_GROUP }
        assertEquals("the People page and the groups themselves",
            anchors.map { StoredUnnamedGroup(it.id.anchor.localHex, it.members.size) }.toSet(),
            checkNotNull(store.peopleHome(epoch)).unnamed.toSet())
        val asked = store.pendingFaceReviewPage(epoch, limit = 128).map { NativeFaceObservationId(it.observation.nativeFaceUid) }
        val left = state.clusters.unknownClusters.filter { it.id in state.ignoredGroups }.flatMap { it.members }.toSet()
        assertEquals("no question about an ignored face", emptySet<NativeFaceObservationId>(), asked.toSet() intersect left)
        assertEquals("every other face is asked about", state.clusters.faceCount - left.size, asked.size)
        assertEquals("and the number beside it", asked.size, store.reviewCounts(epoch)!!.awaitingReview)
        return state.shownGroups.map(::photosOf)
    }

    private fun photos(range: IntRange) = range.map(::photo)

    /** Photos 1..4 show a stranger, 5..9 somebody else. */
    private fun two() {
        library(1..9) { one(if (it <= 4) 0 else 1) }
        assertEquals(listOf(photos(5..9), photos(1..4)), shown())
    }

    @Test fun anIgnoredGroupLeavesPeopleAndOneTapBringsItBack() {
        two()
        val before = store.peopleReviewGeneration(epoch)
        val edit = checkNotNull(ignore(1))
        assertEquals(before, edit.edit.previous)
        assertEquals("whoever holds the review reads it again", edit.edit.generation, store.peopleReviewGeneration(epoch))
        assertEquals(4, edit.faces.size)
        assertEquals(listOf(photos(5..9)), shown())
        assertEquals("the faces themselves stay", 9, state().clusters.faceCount)
        assertNull("nothing is left to ignore", ignore(1))

        assertNotNull(store.setFacesIgnored(epoch, edit.faces, false))
        assertEquals(listOf(photos(5..9), photos(1..4)), shown())
        assertEquals(emptyList<String>(), rows())
        assertNull(store.setFacesIgnored("gone", edit.faces, true))
    }

    @Test fun whatIsStoredSaysNothingOfTheFaceItself() {
        two()
        ignore(1)
        val columns = store.readableDatabase.rawQuery("SELECT * FROM people_ignored_face", null).use { it.columnNames.toList() }
        assertEquals(listOf("media_key", "revision", "ordinal", "l", "t", "r", "b", "frame_ms"), columns)
    }

    @Test fun newPhotosOfTheStrangerStayAwayHoweverManyAtOnce() {
        library(1..6) { one(if (it == 1) 0 else 1) }
        ignore(1)
        library(1..7) { one(0) }
        assertEquals(listOf(photos(2..6)), shown())
        library(1..30) { one(0) }
        assertEquals(listOf(photos(2..6)), shown())
        assertEquals("the new faces are ignored too", 25, rows().size)
        assertEquals(1, state().ignoredGroups.size)
    }

    /** Undo, when a scan brought more photos of them while its message stood there. */
    @Test fun backInPeopleIsTheWholeGroupWithWhatCameToItSince() {
        library(1..6) { one(if (it == 1) 0 else 1) }
        val edit = checkNotNull(ignore(1))
        library(1..9) { one(0) }
        assertEquals(4, rows().size)
        assertEquals(4, store.setFacesIgnored(epoch, edit.faces, false)!!.faces.size)
        assertEquals(emptyList<String>(), rows())
        assertEquals(listOf(photos(2..6), listOf(photo(1)) + photos(7..9)), shown())
    }

    @Test fun thePhotosAndVideosOfAnIgnoredGroupAreCounted() {
        two()
        store.writableDatabase.execSQL("UPDATE faces SET frame_ms=1000 WHERE media_key=?", arrayOf(photo(4)))
        assertEquals("nobody is ignored", emptyMap<String, IgnoredGroupMedia>(), store.ignoredGroupMedia(epoch))
        ignore(1)
        val anchor = groupOf(1).id.anchor.localHex
        assertEquals(mapOf(anchor to IgnoredGroupMedia(3, 1)), store.ignoredGroupMedia(epoch))
        assertEquals("what is hidden does not count", mapOf(anchor to IgnoredGroupMedia(1, 1)),
            store.ignoredGroupMedia(epoch, setOf(photo(1), photo(2), photo(9))))
        assertNull(store.ignoredGroupMedia("gone"))
    }

    @Test fun somebodyNewIsShown() {
        two()
        ignore(1)
        library(1..12) { one(2) }
        assertEquals(listOf(photos(5..9), photos(10..12)), shown())
    }

    @Test fun aRestartAndAFullScanKeepItAway() {
        two()
        ignore(1)
        store.close()
        store = open()
        library(1..9) { error("scanned again: $it") }
        assertEquals(listOf(photos(5..9)), shown())
        // Every face is found anew and has another id.
        store.writableDatabase.execSQL("UPDATE catalog SET state='queued'")
        library(1..9) { one(if (it <= 4) 0 else 1) }
        assertEquals(listOf(photos(5..9)), shown())
        assertEquals(photos(1..4), rows())
    }

    @Test fun anotherModelFindsTheSameFacesAgain() {
        two()
        ignore(1)
        library(1..9, model = "model-2") { one(if (it <= 4) 3 else 4) }
        assertEquals(listOf(photos(5..9)), shown())
        // And it goes on as before.
        library(1..11, model = "model-2") { one(3) }
        assertEquals(listOf(photos(5..9)), shown())
    }

    /** To the other model the stranger is somebody who was shown: that person does not go along, in whatever order. */
    @Test fun anotherModelNeverIgnoresSomebodyWhoWasShown() {
        for ((strangers, part) in listOf(1..3 to 1, 7..9 to 1, 1..3 to 9, 7..9 to 9)) for (every in listOf(false, true)) {
            store.close()
            RuntimeEnvironment.getApplication().deleteDatabase("atlas_face_discovery.db")
            store = open(part)
            library(1..9) { one(if (it in strangers) 0 else 1) }
            ignore(strangers.first)
            library(1..9, model = "model-2", every = every) { one(2) }
            assertEquals("$strangers in parts of $part, $every", listOf(photos(1..9)), shown())
            assertEquals(photos(strangers), rows())
        }
    }

    @Test fun aDetectorThatDrawsOtherBoxesFindsTheSameFacesAgain() {
        val both = listOf(Shown(0, box), Shown(1, beside))
        library(1..3) { both }
        ignored(box)
        assertEquals(1, shown().size)
        // The other way around, and a little to the side.
        library(1..3, detector = "detector-2") {
            listOf(Shown(1, IndexedFaceBox(0.62f, 0.22f, 0.9f, 0.8f)), Shown(0, IndexedFaceBox(0.1f, 0.25f, 0.48f, 0.8f)))
        }
        assertEquals(3, rows().size)
        val away = state().run { clusters.unknownClusters.single { it.id in ignoredGroups } }
        assertEquals(setOf(0.1f), away.members.map { store.faceLocation(epoch, it.localHex)!!.box.left }.toSet())
        // Somebody else stands there now.
        library(1..3, detector = "detector-3") { listOf(Shown(1, beside)) }
        assertEquals(emptyList<String>(), rows())
        assertEquals(1, shown().size)
    }

    private fun ignored(at: IndexedFaceBox) {
        val group = state().clusters.unknownClusters.single {
            store.faceLocation(epoch, it.id.anchor.localHex)!!.box == at
        }
        assertNotNull(store.setFacesIgnored(epoch, group.members, true))
    }

    @Test fun aNameEndsItAndItsUndoBringsItBack() {
        two()
        ignore(1)
        val named = act { PeopleReviewAction.NameCluster(groupOf(1).id, mila, "Mila") }
        assertEquals(emptyList<String>(), rows())
        assertEquals(setOf(mila), store.peopleHome(epoch)!!.people.keys)
        act(named) { PeopleReviewAction.Undo }
        assertEquals(photos(1..4), rows())
        assertEquals(listOf(photos(5..9)), shown())
    }

    @Test fun goingToSomebodyWithANameEndsIt() {
        two()
        act { PeopleReviewAction.NameCluster(groupOf(5).id, mila, "Mila") }
        ignore(1)
        act { PeopleReviewAction.AssignCluster(groupOf(1).id, mila) }
        assertEquals(emptyList<String>(), rows())
        // Nothing that is somebody's can be ignored as a face without a name.
        assertNull(store.setFacesIgnored(epoch, state().clusters.reviews.confirmed.keys, true))
    }

    /** More than half ignored: it stays away, but takes nobody along. At half it is shown. */
    @Test fun whenTwoGroupsJoinTheLargerOneDecides() {
        library(1..9) { one(if (it <= 6) 0 else 1) }
        ignore(1)
        act { join(1, 7) }
        assertEquals(emptyList<List<String>>(), shown())
        library(1..11) { one(0) }
        assertEquals(emptyList<List<String>>(), shown())
        assertEquals("six of eleven, and the new ones are not added", photos(1..6), rows())
        library(1..12) { one(0) }
        assertEquals(listOf(photos(1..12)), shown())
    }

    @Test fun anIgnoredGroupThatJoinsALargerOneIsShown() {
        two()
        ignore(1)
        act { join(1, 5) }
        assertEquals(listOf(photos(1..9)), shown())
    }

    private fun join(a: Int, b: Int) = PeopleReviewAction.JoinUnknownClusters(groupOf(a).id, groupOf(b).id)

    @Test fun aDeletedPhotoTakesItsRowAlongAndAnEditedOneComesBackWithTheGroup() {
        two()
        ignore(1)
        library(2..9) { error("scanned again: $it") }
        assertEquals(photos(2..4), rows())
        library(2..9, revision = { if (it == 2) "generation:2" else "generation:1" }) { one(0) }
        assertEquals(listOf(photos(5..9)), shown())
        assertEquals(photos(2..4), rows())

        val next = "epoch-changes"
        assertEquals(CatalogueDeltaResult.Committed, store.commitChanges(epoch, next, "detector-1",
            emptyList(), LongArray(0), photos(2..4), 5))
        epoch = next
        store.materializeClusters(epoch)
        assertEquals(emptyList<String>(), rows())
        assertEquals(emptySet<FaceClusterId>(), state().ignoredGroups)
        assertEquals(listOf(photos(5..9)), shown())
    }

    @Test fun theBackupTakesItAlong() {
        two()
        ignore(1)
        val saved = NativePeopleNamesBackupCodec.decode(
            NativePeopleNamesBackupCodec.encode(checkNotNull(store.exportNativeNamesSnapshot(epoch))))
        assertEquals(state().ignoredFaces.map { it.localHex }.toSet(), saved.ignoredFaces)
        store.setFacesIgnored(epoch, state().ignoredFaces, false)
        assertEquals(0, store.importNativeNamesSnapshot(epoch, saved).skipped)
        assertEquals(listOf(photos(5..9)), shown())

        // Somebody who has a name here by now keeps it.
        store.setFacesIgnored(epoch, state().ignoredFaces, false)
        act { PeopleReviewAction.NameCluster(groupOf(1).id, mila, "Mila") }
        assertEquals(4, store.importNativeNamesSnapshot(epoch, saved).skipped)
        assertEquals(emptyList<String>(), rows())
    }

    @Test fun aDatabaseFromBeforeOpensAndCanIgnore() {
        two()
        val path = RuntimeEnvironment.getApplication().getDatabasePath("atlas_face_discovery.db").path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("DROP TABLE people_ignored_face")
            db.execSQL("DROP TABLE people_ignored_anew")
            assertEquals("no schema step of its own, so an older app opens the file too", 3, db.version)
        }
        store = open()
        library(1..9) { error("scanned again: $it") }
        assertEquals(listOf(photos(5..9), photos(1..4)), shown())
        ignore(1)
        assertEquals(listOf(photos(5..9)), shown())
    }

    /** Whatever happens, every part of People leaves out the same groups: [shown] compares them. */
    @Test fun everyPartOfPeopleLeavesOutTheSameGroups() {
        val random = Random(2343)
        val who = HashMap<Int, Int>()
        // Two halves that were split are not joined again, and that is right.
        fun attempt(action: PeopleReviewAction) { if (reviewPeopleCluster(state(), action) != null) act { action } }
        fun scan(size: Int) = library(1..size) { one(who.getOrPut(it) { random.nextInt(5) }) }
        scan(12)
        var away = 0
        repeat(60) { step ->
            val groups = state().clusters.unknownClusters
            val group = groups.randomOrNull(random)
            when {
                group == null || step % 4 == 0 -> scan(who.size + 1 + random.nextInt(3))
                step % 4 == 1 -> store.setFacesIgnored(epoch, group.members.filter { random.nextInt(4) > 0 }, random.nextInt(3) > 0)
                step % 4 == 2 && groups.size > 1 -> {
                    val other = groups.filter { it !== group }.random(random)
                    attempt(PeopleReviewAction.JoinUnknownClusters(group.id, other.id))
                }
                group.members.size > 1 -> attempt(
                    PeopleReviewAction.SplitUnknownCluster(group.id, group.members.take(group.members.size / 2).toSet()))
            }
            shown()
            away += state().ignoredGroups.size
        }
        assertTrue("$away ignored groups seen", away > 30)
    }

    /** What is asked with one new photo starts from the ignored faces; no statement goes through all faces. */
    @Test fun noStatementGoesThroughAllFaces() {
        for (sql in listOf("SELECT f.face_uid FROM ${IgnoredFaces.FACES}", "SELECT m.anchor_uid FROM ${IgnoredFaces.MEMBERS}",
            IgnoredFaces.GROUPS, IgnoredFaces.LEFT_OUT, IgnoredFaces.LEAVE_NAMED, IgnoredFaces.MEDIA)) {
            val plan = store.readableDatabase.rawQuery("EXPLAIN QUERY PLAN $sql", null).use { c ->
                buildList { while (c.moveToNext()) add(c.getString(c.columnCount - 1)) }
            }
            assertTrue("$plan", plan.any { it.startsWith("SCAN") })
            assertEquals("$plan", emptyList<String>(), plan.filter {
                it.startsWith("SCAN") && it.split(' ')[1] !in listOf("i", "people_ignored_face") })
        }
    }

    /** 300,000 faces in groups of 100, one of them ignored, and one new photo of it. */
    @Test fun oneNewPhotoInALargeLibraryReadsTheIgnoredGroupOnly() {
        val db = store.writableDatabase
        db.setForeignKeyConstraintsEnabled(false)
        fun uid(n: String) = "printf('%032x',$n)"
        val numbers = "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i+1 FROM n WHERE i<299999)"
        db.beginTransaction()
        db.execSQL("""INSERT INTO catalog(media_key,revision,detector_version,state)
            $numbers SELECT 'photo-'||i,'r1','detector','processed' FROM n""")
        db.execSQL("""INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b)
            $numbers SELECT 'photo-'||i,0,${uid("i")},0.1,0.2,0.5,0.8 FROM n""")
        db.execSQL("INSERT INTO cluster_members $numbers SELECT ${uid("i")},${uid("i-i%100")} FROM n")
        db.setTransactionSuccessful()
        db.endTransaction()

        var statements = 0
        var rows = 0
        val marks = IgnoredFaces({ statements++ }, { rows++ })
        val newest = "%032x".format(4_299)
        marks.set(db, (4_200..4_298).map { "%032x".format(it) }, true)
        statements = 0
        marks.settle(db, 1, last = true) { it == newest }
        assertTrue("the new photo is ignored too", newest in marks.faces(db))
        assertEquals(1, marks.groups(db).size)
        assertTrue("$rows rows", rows < 500)
        assertTrue("$statements statements", statements < 15)
    }
}
