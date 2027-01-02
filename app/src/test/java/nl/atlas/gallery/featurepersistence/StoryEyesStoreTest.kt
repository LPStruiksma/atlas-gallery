package nl.atlas.gallery.featurepersistence

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import nl.atlas.gallery.featureface.FaceEyes
import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #2344: where the eyes are kept, what may write them, and what an index from before, or an app from before, makes of it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StoryEyesStoreTest {
    private var store = FaceIndexStore(RuntimeEnvironment.getApplication())
    private var epoch = ""
    private val mila = PersonKey("native-mila")
    private val daan = PersonKey("native-daan")
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)
    private val seen = FaceEyes(.2f, .4f, .4f, .4f)
    private val closer = FaceEyes(.21f, .38f, .39f, .44f)
    private val sharp = FaceQuality(0.75f, belowSizeFloor = false)

    @After fun close() = store.close()

    private fun photo(n: Int) = "content://synthetic/primary/image/$n#photo"

    /** Photos 1..6 show Mila, 7..9 Daan; [eyes] as a scan saw them. Only what is new or changed is scanned. */
    private fun library(next: String, photos: IntRange = 1..9, revision: (Int) -> String = { "generation:1" },
                        eyes: (Int) -> FaceEyes? = { seen }) {
        epoch = next
        store.beginSnapshot(epoch)
        store.stageBatch(epoch, photos.map { IndexedMedia(photo(it), revision(it)) })
        store.commitSnapshot(epoch, "detector-1")
        while (true) {
            val lease = store.claim(epoch) ?: break
            val n = photos.single { photo(it) == lease.media.key }
            assertTrue(store.completeEmbeddings(lease, listOf(box),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == (if (n <= 6) 0 else 1)) 1f else 0f }),
                SFaceModel.EMBEDDER_VERSION, qualityScores = listOf(sharp), eyes = listOf(eyes(n))))
        }
        assertTrue(store.materializeClusters(epoch))
    }

    private fun state() = checkNotNull(store.peopleReview(epoch)).let {
        PeopleClusterReviewState(epoch, it.generation, it.clusters, it.names, hidden = it.hidden, ignored = it.ignored, birthDates = it.birthDates)
    }

    /** Who is who, and how it came to be: what a screen of People shows and what the scan goes by. */
    private fun people() = state().let { now ->
        listOf(now.sourceGeneration, now.names, now.hidden, now.ignored,
            now.clusters.reviews.confirmed, now.clusters.unknownClusters.map { it.members.toSet() })
    }

    private fun act(action: PeopleReviewAction) {
        val before = state()
        val next = checkNotNull(reviewPeopleCluster(before, action)) { "refused: $action" }
        checkNotNull(store.commitPeopleReview(epoch, before.sourceGeneration, next.clusters, next.names, next.hidden))
    }

    private fun named() {
        library("first")
        for ((size, key, name) in listOf(Triple(6, mila, "Mila"), Triple(3, daan, "Daan")))
            act(PeopleReviewAction.NameCluster(state().clusters.unknownClusters.single { it.members.size == size }.id, key, name))
    }

    private fun faces(person: PersonKey = mila) = checkNotNull(store.servedPersonYears(epoch, person, uids = true)).faces
    private fun face(n: Int, person: PersonKey = mila) = faces(person).single { it.media.key == photo(n) }

    private fun assertEyes(expected: FaceEyes?, now: FaceEyes?) = assertEquals(expected?.packed(), now?.packed())

    @Test fun aScanKeepsTheEyesOfEveryNewFaceAndACloserLookReplacesThem() {
        named()
        assertTrue(faces().all { it.eyes?.packed() == seen.packed() && !it.eyesSettled && it.uid != null })
        assertNull("the page of a person does not need it", checkNotNull(store.servedPersonYears(epoch, mila)).faces.first().uid)
        val before = people()
        val face = face(2)
        assertTrue(store.storeStoryEyes(epoch, mila, face, closer, settled = true))
        val after = face(2)
        assertEyes(closer, after.eyes)
        assertEquals("nothing else of the face changes", face.copy(eyes = after.eyes, eyesSettled = true), after)
        assertEyes(seen, face(1).eyes)
        assertEquals("People is not read again for it", before, people())
    }

    @Test fun aLookThatFoundNothingKeepsWhatTheScanSawAndTriesAreCounted() {
        named()
        assertTrue(store.storeStoryEyes(epoch, mila, face(1), null, settled = true))
        assertEyes(seen, face(1).eyes)
        assertTrue(face(1).eyesSettled)
        repeat(FaceIndexStore.EYES_LOOKS) {
            assertFalse("try $it", face(2).eyesSettled)
            assertTrue(store.storeStoryEyes(epoch, mila, face(2), null, settled = false))
        }
        assertTrue("no try for ever", face(2).eyesSettled)
        assertEyes(seen, face(2).eyes)
    }

    @Test fun nothingIsWrittenOnceAnythingIsNoLongerWhatItWas() {
        named()
        val face = face(3)
        fun write(person: PersonKey = mila, at: String = epoch, which: StoredYearsFace = face) =
            store.storeStoryEyes(at, person, which, closer, settled = true)
        assertFalse("a face of somebody else", write(person = daan))
        assertFalse("nobody by that key", write(person = PersonKey("native-nobody")))
        assertFalse("another revision of the photo", write(which = face.copy(media = face.media.copy(revision = "generation:2"))))
        assertFalse("another photo", write(which = face.copy(media = IndexedMedia(photo(4), face.media.revision))))
        assertFalse("a face that is gone", write(which = face.copy(uid = "f".repeat(32))))
        assertNotNull(store.setPersonIgnored(epoch, mila, true))
        assertFalse("ignored", write())
        assertNotNull(store.setPersonIgnored(epoch, mila, false))
        act(PeopleReviewAction.SetPersonHidden(mila, true))
        assertFalse("hidden", write())
        act(PeopleReviewAction.SetPersonHidden(mila, false))
        assertFalse("a grant that was replaced", write(at = "another"))
        store.invalidatePermissionScope()
        assertFalse("a grant that was taken back", write())
        library("second")
        assertTrue("and all is as it was", faces().all { it.eyes?.packed() == seen.packed() && !it.eyesSettled })
        assertTrue(write())
    }

    @Test fun aPhotoThatWasEditedStartsAgainAndOneThatIsGoneLeavesNothing() {
        named()
        store.storeStoryEyes(epoch, mila, face(1), closer, settled = true)
        store.storeStoryEyes(epoch, mila, face(2), closer, settled = true)
        // 1 was edited, 2 was deleted.
        library("second", 3..9)
        store.readableDatabase.rawQuery("SELECT COUNT(*) FROM faces WHERE eyes_looks IS NOT NULL", null).use {
            it.moveToFirst(); assertEquals(0, it.getInt(0))
        }
        library("third", 1..9, revision = { if (it == 1) "generation:2" else "generation:1" }, eyes = { null })
        val edited = faces().singleOrNull { it.media.key == photo(1) }
        if (edited != null) { assertNull(edited.eyes); assertFalse(edited.eyesSettled) }
    }

    /** An index from before gets two empty columns and keeps the rest; an app from before reads and adds to this one. */
    @Test fun anIndexFromBeforeIsExtendedInPlaceAndAnAppFromBeforeStillWritesIt() {
        named()
        val before = people()
        val path = RuntimeEnvironment.getApplication().getDatabasePath(store.databaseName!!).path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("ALTER TABLE faces DROP COLUMN eyes")
            db.execSQL("ALTER TABLE faces DROP COLUMN eyes_looks")
            assertEquals("no schema step of its own", 3, db.version)
        }
        store = FaceIndexStore(RuntimeEnvironment.getApplication())
        library("second", eyes = { error("$it is scanned again") })
        assertEquals(before.drop(1), people().drop(1))
        assertEquals(6, faces().size)
        for (face in faces()) {
            assertNull(face.eyes)
            assertFalse(face.eyesSettled)
            assertEquals(sharp.score, face.quality!!, 0.0001f)
            assertEquals(box, face.box)
        }
        assertTrue(store.storeStoryEyes(epoch, mila, face(1), closer, settled = true))
        store.close()
        // An app without this unit names its own columns when it adds a face, and asks for no others.
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("""INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b,frame_ms,quality_score,quality_version,quality_below_size_floor)
                VALUES('${photo(9)}',1,'${"e".repeat(32)}',0.1,0.1,0.2,0.2,NULL,NULL,NULL,NULL)""")
            db.execSQL("DELETE FROM faces WHERE face_uid='${"e".repeat(32)}'")
            assertEquals(3, db.version)
        }
        store = FaceIndexStore(RuntimeEnvironment.getApplication())
        library("third")
        assertEyes(closer, face(1).eyes)
        assertTrue(face(1).eyesSettled)
    }
}
