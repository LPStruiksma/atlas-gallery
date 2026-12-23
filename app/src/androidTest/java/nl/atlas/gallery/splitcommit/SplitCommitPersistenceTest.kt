package nl.atlas.gallery.splitcommit

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.splitcommit.SplitCommit
import nl.atlas.gallery.featurepeople.splitinput.SplitSubject
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceGroup
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.featurepeopleui.reviewTally
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featurepersistence.PendingPeopleUndo
import nl.atlas.gallery.featurepersistence.PeopleUndoDelta
import nl.atlas.gallery.featurepersistence.PeopleUndoJournal
import nl.atlas.gallery.featurepersistence.PeopleUndoMapDelta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * SPLIT-2A (#233): one accepted split on the device's own SQLite. Invented
 * media keys; every face has the same made-up direction, so only the stored
 * decision keeps the groups apart. The host and refusals are proved in
 * SplitCommitHostTest.
 */
@RunWith(AndroidJUnit4::class)
class SplitCommitPersistenceTest {
    private val ada = PersonKey("synthetic-split-person")
    private val model = SFaceModel.EMBEDDER_VERSION
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)

    private fun media(n: Int) = IndexedMedia("content://synthetic/primary/image/$n#photo", "generation:1")

    private fun withFile(test: (File) -> Unit) {
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "split-commit-" + UUID.randomUUID())
        check(directory.mkdirs())
        try { test(File(directory, "faces.db")) } finally { directory.deleteRecursively() }
    }
    private fun open(file: File): FaceIndexStore {
        val root: Context = InstrumentationRegistry.getInstrumentation().targetContext
        return FaceIndexStore(object : ContextWrapper(root) {
            override fun getDatabasePath(name: String): File = file
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?
            ): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, factory)
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                errorHandler: DatabaseErrorHandler?
            ): SQLiteDatabase = SQLiteDatabase.openDatabase(
                file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        })
    }

    private fun scan(store: FaceIndexStore, epoch: String, photos: Int) {
        store.beginSnapshot(epoch)
        store.stageBatch(epoch, (1..photos).map(::media))
        store.commitSnapshot(epoch, "detector-1", model)
        var clock = 1000L
        while (true) {
            val lease = store.claim(epoch, clock++) ?: break
            assertTrue(store.completeEmbeddings(lease, listOf(box),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == 0) 1f else 0f }), model))
        }
        assertTrue(store.materializeClusters(epoch))
    }

    /** As the host reads it: no history, the review number inside the source generation. */
    private fun state(store: FaceIndexStore, epoch: String): PeopleClusterReviewState {
        val stored = requireNotNull(store.peopleReview(epoch))
        return PeopleClusterReviewState(epoch, "$epoch|${stored.generation}", stored.clusters,
            stored.names, hidden = stored.hidden)
    }
    private fun commit(store: FaceIndexStore, before: PeopleClusterReviewState,
                       action: PeopleReviewAction, undo: PendingPeopleUndo? = null): String? {
        val next = requireNotNull(reviewPeopleCluster(before, action))
        return store.commitPeopleReview(before.permissionEpoch, before.sourceGeneration.substringAfter('|'),
            next.clusters, next.names, next.hidden, reviewTally(before, action), pendingUndo = undo)
    }

    private fun people(store: FaceIndexStore): Map<String, List<String>> = mapOf(
        "people_names" to "person_key,name", "people_confirmed" to "face_uid,person_key",
        "people_cannot_link" to "face_a,face_b", "people_rejected" to "face_uid,person_key",
        "people_same_unknown" to "face_a,face_b", "people_mixed_group" to "anchor_uid,fingerprint",
        "people_split_placed" to "face_uid,person_key", "people_split_apart" to "face_a,face_b",
        "cluster_members" to "face_uid,anchor_uid",
        "people_matched" to "face_uid,person_key", "people_cover_override" to "person_key,face_uid",
        "faces" to "face_uid,media_key", "catalog" to "media_key,revision"
    ).mapValues { (table, columns) ->
        store.readableDatabase.rawQuery("SELECT $columns FROM $table ORDER BY 1,2", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) + "|" + c.getString(1)) }
        }
    }

    /** Ada with six confirmed faces, two the app added, and a "not one person" mark. */
    private fun seed(store: FaceIndexStore): PeopleClusterReviewState {
        scan(store, "epoch-A", 6)
        val first = state(store, "epoch-A")
        requireNotNull(commit(store, first, PeopleReviewAction.NameCluster(
            first.clusters.unknownClusters.single().id, ada, "Synthetic")))
        scan(store, "epoch-B", 8)
        val named = state(store, "epoch-B")
        assertEquals(2, named.clusters.matched.size)
        requireNotNull(commit(store, named,
            PeopleReviewAction.MarkMixedSides(setOf(PersonPageTarget.Named(ada)))))
        return state(store, "epoch-B")
    }
    /** Four confirmed faces keep the name; one confirmed and one added face leave as two people. */
    private fun split(state: PeopleClusterReviewState): PeopleReviewAction.AcceptSplit {
        val confirmed = state.clusters.reviews.confirmed.keys.sortedBy { it.localHex }
        val added = state.clusters.matched.keys.sortedBy { it.localHex }
        val subject = SplitSubject.Named(ada)
        fun group(key: String, faces: List<NativeFaceObservationId>) =
            SplitAcceptanceGroup(key, faces, faces.take(2))
        return PeopleReviewAction.AcceptSplit(subject, SplitCommit.approval(state.clusters,
            state.sourceGeneration, subject, listOf(group("kept", confirmed.take(4)),
                group("second", listOf(confirmed[4])), group("third", listOf(added[0]))),
            listOf(confirmed[5], added[1]), explicitlyApproved = true))
    }
    private fun undoOf(before: PeopleClusterReviewState, action: PeopleReviewAction) =
        PendingPeopleUndo("split-once", "AcceptSplit", requireNotNull(PeopleUndoJournal.capture(before,
            requireNotNull(reviewPeopleCluster(before, action)), action)), reviewTally(before, action))

    @Test fun aSplitIsStoredWholeOrNotAtAllAndSurvivesAReopenWithItsUndo() = withFile { file ->
        val before: Map<String, List<String>>
        val after: Map<String, List<String>>
        val stored: PeopleUndoDelta
        open(file).use { store ->
            val state = seed(store)
            val action = split(state)
            val undo = undoOf(state, action)
            before = people(store)
            for (step in listOf("DELETE ON people_confirmed", "INSERT ON people_cannot_link",
                "INSERT ON people_split_placed", "INSERT ON people_split_apart",
                "INSERT ON people_undo_journal")) {
                store.writableDatabase.execSQL("CREATE TEMP TRIGGER split_fail BEFORE $step " +
                    "BEGIN SELECT RAISE(ABORT, 'synthetic split failure'); END")
                try {
                    commit(store, state, action, undo)
                    fail("The injected failure at $step must roll back")
                } catch (error: SQLException) {
                    assertTrue("$error", error.toString().contains("synthetic split failure"))
                }
                store.writableDatabase.execSQL("DROP TRIGGER split_fail")
                assertEquals("$step left a part of the split", before, people(store))
                assertNull(store.peopleUndo("epoch-B"))
            }
            val generation = requireNotNull(commit(store, state, action, undo))
            assertNull("the same split cannot be stored twice", commit(store, state, action, undo))
            after = people(store)
            assertEquals(5, after.getValue("people_confirmed").size)
            assertEquals("2 x 1, 2 x 1 and 1 x 1", 5, after.getValue("people_cannot_link").size)
            assertEquals(2, after.getValue("people_rejected").size)
            assertEquals(3, after.getValue("people_split_placed").size)
            assertEquals(after.getValue("people_cannot_link"), after.getValue("people_split_apart"))
            assertEquals(0, after.getValue("people_mixed_group").size)
            assertEquals(listOf(1, 1), state(store, "epoch-B").clusters.unknownClusters.map { it.members.size })
            val token = requireNotNull(store.peopleUndo("epoch-B"))
            assertEquals(generation, token.token.generation)
            stored = token.delta
        }
        open(file).use { store ->
            assertEquals("epoch-B", store.reviveDormantEpoch())
            assertEquals(after, people(store))
            val reopened = state(store, "epoch-B")
            assertEquals(5, reopened.clusters.reviews.confirmed.size)
            assertEquals(2, reopened.clusters.unknownClusters.size)
            val undo = requireNotNull(store.peopleUndo("epoch-B"))
            assertEquals(stored, undo.delta)
            val restored = requireNotNull(PeopleUndoJournal.restore(reopened, undo.delta))
            fun undoOnce() = store.commitPeopleReview("epoch-B", undo.token.generation, restored.clusters,
                restored.names, restored.hidden, requiredUndoId = undo.token.id,
                restoredCovers = undo.delta.covers)
            requireNotNull(undoOnce())
            assertEquals("everything as before the split", before, people(store))
            assertNull("one split has one Undo", undoOnce())
            assertNull(store.peopleUndo("epoch-B"))
            assertEquals(before, people(store))
        }
    }

    @Test fun newPhotosKeepTheGroupsApart() = withFile { file ->
        open(file).use { store ->
            val state = seed(store)
            val action = split(state)
            requireNotNull(commit(store, state, action, undoOf(state, action)))
            scan(store, "epoch-C", 14)
            val later = state(store, "epoch-C").clusters
            val left = action.approval.groups.drop(1).map { it.members.single() }
            assertEquals(14, later.faceCount)
            assertTrue(left.none { it in later.matched || it in later.reviews.confirmed })
            assertEquals(2, left.map { later.clusterOf(it) }.toSet().size)
            assertTrue(SplitCommit.sourceFaces(later, SplitSubject.Named(ada))
                .containsAll(action.approval.groups[0].members + action.approval.unsure))
        }
    }

    @Test fun aFileFromBeforeSplitsOpensWithItsPeople() = withFile { file ->
        val before = open(file).use { store ->
            seed(store)
            people(store).also {
                store.writableDatabase.execSQL("DROP TABLE people_split_placed")
                store.writableDatabase.execSQL("DROP TABLE people_split_apart")
            }
        }
        open(file).use { store ->
            assertEquals("epoch-B", store.reviveDormantEpoch())
            assertEquals(before, people(store))
            val state = state(store, "epoch-B")
            val action = split(state)
            requireNotNull(commit(store, state, action, undoOf(state, action)))
            assertEquals(3, people(store).getValue("people_split_placed").size)
        }
    }

    @Test fun anUndoLargerThanOneCursorRowIsReadBack() = withFile { file ->
        open(file).use { store ->
            val state = seed(store)
            val action = split(state)
            val many = (1..40_000).associate { n ->
                n.toString(16).padStart(32, '0') to (n + 1).toString(16).padStart(32, 'f') }
            val undo = undoOf(state, action).let { it.copy(delta = it.delta.copy(
                groups = PeopleUndoMapDelta(many, many.mapValues { null }))) }
            requireNotNull(commit(store, state, action, undo))
            assertTrue(PeopleUndoJournal.encode(undo.delta).size > 2 * 1024 * 1024)
            assertEquals(undo.delta, requireNotNull(store.peopleUndo("epoch-B")).delta)
        }
    }
}
