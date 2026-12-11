package nl.atlas.gallery.splitcommit

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceGroup
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptancePlanner
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceSnapshot
import nl.atlas.gallery.featurepeople.splitplan.SplitFactCounts
import nl.atlas.gallery.featurepeople.splitplan.SplitPlanResult
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Real SQLite transaction, with invented media keys and synthetic vectors only. */
@RunWith(AndroidJUnit4::class)
class SplitCommitPersistenceTest {
    private val person = PersonKey("synthetic-split-person")
    private val model = SFaceModel.EMBEDDER_VERSION
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)
    private fun media(n: Int) = IndexedMedia(
        "content://synthetic/primary/image/$n#photo", "generation:1")
    private fun databaseFile(): File {
        val root = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(root.cacheDir, "split-commit-" + UUID.randomUUID())
        check(directory.mkdirs())
        return File(directory, "faces.db")
    }
    private fun contextFor(file: File): Context {
        val root = InstrumentationRegistry.getInstrumentation().targetContext
        return object : ContextWrapper(root) {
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
    }
    private fun grant(store: FaceIndexStore, epoch: String) {
        store.beginSnapshot(epoch)
        store.stageBatch(epoch, (1..6).map(::media))
        store.commitSnapshot(epoch, "detector-1", model)
    }
    private fun scan(store: FaceIndexStore, epoch: String) {
        var clock = 1000L
        while (true) {
            val lease = store.claim(epoch, clock++) ?: break
            assertTrue(store.completeEmbeddings(lease, listOf(box),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == 0) 1f else 0f }), model))
        }
        assertTrue(store.materializeClusters(epoch))
    }
    private fun count(store: FaceIndexStore, table: String): Int =
        store.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use {
            check(it.moveToFirst())
            it.getInt(0)
        }
    private data class Fixture(
        val expectedGeneration: String,
        val state: PeopleClusterReviewState,
        val accepted: PeopleClusterReviewState
    )
    private fun fixture(store: FaceIndexStore, epoch: String): Fixture {
        grant(store, epoch)
        scan(store, epoch)
        val initial = requireNotNull(store.peopleReview(epoch))
        val first = PeopleClusterReviewState(epoch, initial.generation,
            initial.clusters, initial.names)
        val group = first.clusters.unknownClusters.single()
        val named = requireNotNull(reviewPeopleCluster(first,
            PeopleReviewAction.NameCluster(group.id, person, "Synthetic")))
        val namedGeneration = requireNotNull(store.commitPeopleReview(
            epoch, initial.generation, named.clusters, named.names))
        val stored = requireNotNull(store.peopleReview(epoch))
        val before = PeopleClusterReviewState(epoch, "$epoch|$namedGeneration",
            stored.clusters, stored.names)
        val faces = stored.clusters.reviews.confirmed.keys.sortedBy { it.localHex }
        assertEquals(6, faces.size)
        val facts = stored.clusters.reviews
        val planned = SplitAcceptancePlanner.plan(SplitAcceptanceSnapshot(
            before.sourceGeneration, person,
            listOf(
                SplitAcceptanceGroup("kept", faces.take(4), listOf(faces.first())),
                SplitAcceptanceGroup("released", faces.drop(4), listOf(faces[4]))
            ),
            emptyList(), facts.confirmed, facts.cannotLink, facts.sameUnknown,
            facts.rejectedPeople,
            SplitFactCounts(facts.confirmed.size.toLong(),
                facts.cannotLink.size.toLong(), facts.rejectedPeople.size.toLong(),
                facts.sameUnknown.size.toLong(), facts.mixedGroups.size.toLong()),
            explicitlyApproved = true, existingMixedGroups = facts.mixedGroups
        ))
        val action = PeopleReviewAction.AcceptSplit(
            (planned as SplitPlanResult.Ready).plan, faces.toSet())
        return Fixture(namedGeneration, before,
            requireNotNull(reviewPeopleCluster(before, action)))
    }

    @Test fun splitCommitRollsBackOnInjectedSqliteFailureThenPersistsOnRetry() {
        val file = databaseFile()
        try {
            FaceIndexStore(contextFor(file)).use { store ->
                val fixture = fixture(store, "epoch-A")
                val db = store.writableDatabase
                val initialFacts = fixture.state.clusters.reviews
                val initialNames = fixture.state.names
                // The review writes released confirmations, cannot-links and
                // rejections in a single SQLite transaction.
                db.execSQL("""CREATE TEMP TRIGGER split_fail BEFORE INSERT ON people_cannot_link
                    BEGIN SELECT RAISE(ABORT, 'synthetic split failure'); END""")
                try {
                    store.commitPeopleReview("epoch-A", fixture.expectedGeneration,
                        fixture.accepted.clusters, fixture.accepted.names)
                    fail("The injected SQLite failure must roll back")
                } catch (_: android.database.SQLException) { }
                db.execSQL("DROP TRIGGER split_fail")
                val afterFailure = requireNotNull(store.peopleReview("epoch-A"))
                assertEquals(fixture.expectedGeneration, afterFailure.generation)
                assertEquals(initialFacts, afterFailure.clusters.reviews)
                assertEquals(initialNames, afterFailure.names)
                assertEquals(0, count(store, "people_cannot_link"))
                assertEquals(0, count(store, "people_rejected"))
                val committed = requireNotNull(store.commitPeopleReview(
                    "epoch-A", fixture.expectedGeneration,
                    fixture.accepted.clusters, fixture.accepted.names))
                assertNull(store.commitPeopleReview("epoch-A", fixture.expectedGeneration,
                    fixture.accepted.clusters, fixture.accepted.names))
                assertEquals(committed, requireNotNull(store.peopleReview("epoch-A")).generation)
                assertEquals(4, count(store, "people_confirmed"))
                assertTrue(count(store, "people_cannot_link") > 0)
                assertEquals(2, count(store, "people_rejected"))
            }
            FaceIndexStore(contextFor(file)).use { store ->
                grant(store, "epoch-B")
                assertTrue(store.materializeClusters("epoch-B"))
                val restored = requireNotNull(store.peopleReview("epoch-B"))
                assertEquals(4, restored.clusters.reviews.confirmed.size)
                assertEquals(2, restored.clusters.reviews.rejectedPeople.size)
                assertTrue(restored.clusters.reviews.cannotLink.isNotEmpty())
                assertEquals("Synthetic", restored.names[person])
            }
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

    @Test fun undoSplitRestoresPriorNamesAndReviewFactsInOneSqliteCommit() {
        val file = databaseFile()
        try {
            FaceIndexStore(contextFor(file)).use { store ->
                val fixture = fixture(store, "epoch-A")
                val acceptedGeneration = requireNotNull(store.commitPeopleReview(
                    "epoch-A", fixture.expectedGeneration,
                    fixture.accepted.clusters, fixture.accepted.names))
                val undo = requireNotNull(reviewPeopleCluster(
                    fixture.accepted, PeopleReviewAction.Undo))
                val undoGeneration = requireNotNull(store.commitPeopleReview(
                    "epoch-A", acceptedGeneration, undo.clusters, undo.names))
                assertNotNull(undoGeneration)
                val restored = requireNotNull(store.peopleReview("epoch-A"))
                assertEquals(fixture.state.clusters.reviews, restored.clusters.reviews)
                assertEquals(fixture.state.names, restored.names)
                assertEquals(6, count(store, "people_confirmed"))
                assertEquals(0, count(store, "people_cannot_link"))
                assertEquals(0, count(store, "people_rejected"))
            }
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }
}
