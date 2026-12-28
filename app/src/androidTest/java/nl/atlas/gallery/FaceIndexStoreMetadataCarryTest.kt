package nl.atlas.gallery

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
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * #1765: a favourite, rename or move bumps the MediaStore generation and so the
 * opaque revision. Equal content signatures carry faces, People membership and
 * owner decisions over; a changed content field, a missing signature or a
 * pre-signature row never does. Synthetic keys and vectors only.
 */
@RunWith(AndroidJUnit4::class)
class FaceIndexStoreMetadataCarryTest {
    private val model = SFaceModel.EMBEDDER_VERSION
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)
    private val ana = PersonKey("person-ana")
    private fun media(n: Int, gen: Int = 1, sig: String? = "sig-$n") =
        IndexedMedia("content://synthetic/primary/image/$n#photo", "generation:$gen", sig)
    private fun vector(axis: Int) = FloatArray(SFaceModel.DIMENSION) { if (it == axis) 1f else 0f }

    private fun contextFor(file: File): Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        return object : ContextWrapper(base) {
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
    private inline fun withFile(test: (File) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(base.cacheDir, "pf1765-" + UUID.randomUUID())
        check(dir.mkdirs())
        try { test(File(dir, "face_fixture.db")) } finally { dir.deleteRecursively() }
    }
    private fun grant(store: FaceIndexStore, epoch: String, rows: List<IndexedMedia>) {
        store.beginSnapshot(epoch)
        store.stageBatch(epoch, rows)
        store.commitSnapshot(epoch, "detector-1", model)
    }
    private fun scanAll(store: FaceIndexStore, epoch: String) {
        var now = 1000L
        while (true) {
            val lease = store.claim(epoch, now++) ?: break
            assertTrue(store.completeEmbeddings(lease, listOf(box), listOf(vector(0)), model))
        }
        assertTrue(store.materializeClusters(epoch))
    }
    private fun count(store: FaceIndexStore, table: String, where: String = "1=1"): Int {
        require(table in listOf("people_confirmed", "embeddings", "faces", "catalog"))
        return store.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table WHERE $where", null)
            .use { check(it.moveToFirst()); it.getInt(0) }
    }
    private fun queued(store: FaceIndexStore) =
        count(store, "catalog", "state!='processed'")

    /** Photos 1..3 are one person (Ana, confirmed), scanned at generation 1. */
    private fun confirmedAna(store: FaceIndexStore, rows: List<IndexedMedia>) {
        grant(store, "epoch-1", rows)
        scanAll(store, "epoch-1")
        val stored = requireNotNull(store.peopleReview("epoch-1"))
        val cluster = stored.clusters.unknownClusters.first { it.members.size == rows.size }
        val state = PeopleClusterReviewState("epoch-1", stored.generation, stored.clusters, stored.names)
        val next = requireNotNull(reviewPeopleCluster(state,
            PeopleReviewAction.NameCluster(cluster.id, ana, "Ana")))
        assertNotNull(store.commitPeopleReview("epoch-1", stored.generation, next.clusters, next.names))
        assertEquals(rows.size, count(store, "people_confirmed"))
    }

    @Test fun favouriteKeepsFacesMembershipAndConfirmationsAndSurvivesRestart() = withFile { file ->
        val rows = (1..3).map { media(it) }
        FaceIndexStore(contextFor(file)).use { store ->
            confirmedAna(store, rows)
            // Photos 1 and 2 are favourited: generation moves, content fields do not.
            grant(store, "epoch-2", listOf(media(1, 2), media(2, 2), media(3, 1)))
            assertEquals(0, queued(store))
            assertEquals(3, count(store, "people_confirmed"))
            assertEquals(3, count(store, "embeddings"))
            assertEquals(3, count(store, "faces"))
            assertEquals(2, count(store, "catalog", "revision='generation:2'"))
            assertEquals(3, count(store, "embeddings", "source_revision IN ('generation:1','generation:2')"))
            assertEquals(2, count(store, "embeddings", "source_revision='generation:2'"))
            assertTrue(store.materializeClusters("epoch-2"))
            val review = requireNotNull(store.peopleReview("epoch-2"))
            assertEquals(3, review.clusters.reviews.confirmed.size)
        }
        FaceIndexStore(contextFor(file)).use { store ->
            // Unfavourite on a fresh process: still no rescan, still confirmed.
            grant(store, "epoch-3", (1..3).map { media(it, 3) })
            assertEquals(0, queued(store))
            assertEquals(3, count(store, "people_confirmed"))
            assertEquals(3, count(store, "catalog", "revision='generation:3'"))
            assertTrue(store.materializeClusters("epoch-3"))
            assertEquals(3, requireNotNull(store.peopleReview("epoch-3")).clusters.reviews.confirmed.size)
        }
    }

    @Test fun contentChangeStillInvalidatesOnlyThatPhoto() = withFile { file ->
        FaceIndexStore(contextFor(file)).use { store ->
            confirmedAna(store, (1..3).map { media(it) })
            // Photo 2 was edited: new generation AND a new content signature.
            grant(store, "epoch-2", listOf(media(1, 2), media(2, 2, "sig-2-edited"), media(3)))
            assertEquals(1, queued(store))
            assertEquals(2, count(store, "people_confirmed"))
            assertEquals(2, count(store, "faces"))
        }
    }

    @Test fun weakMetadataKeepsTheGenerationRule() = withFile { file ->
        FaceIndexStore(contextFor(file)).use { store ->
            confirmedAna(store, (1..3).map { media(it, 1, null) })
            grant(store, "epoch-2", listOf(media(1, 2, null), media(2, 1, null), media(3, 1, null)))
            assertEquals(1, queued(store))
            assertEquals(2, count(store, "people_confirmed"))
        }
    }

    @Test fun rowsFromBeforeSignaturesAreVerifiedByAnUnchangedRevisionBeforeTheyCarry() = withFile { file ->
        FaceIndexStore(contextFor(file)).use { store ->
            // An older build staged no signature at all.
            confirmedAna(store, (1..3).map { media(it, 1, null) })
            assertEquals(3, count(store, "catalog", "content_sig IS NULL"))
            // First grant of the new build: photo 1 was favourited before any
            // signature existed, so its change cannot be proved and it rescans.
            grant(store, "epoch-2", listOf(media(1, 2), media(2), media(3)))
            assertEquals(1, queued(store))
            assertEquals(2, count(store, "people_confirmed"))
            assertEquals(0, count(store, "catalog", "content_sig IS NULL"))
            // Unchanged photos 2 and 3 were verified; a later favourite now carries.
            grant(store, "epoch-3", listOf(media(1, 2), media(2, 2), media(3, 2)))
            assertEquals(1, queued(store))
            assertEquals(2, count(store, "people_confirmed"))
            assertEquals(2, count(store, "catalog", "state='processed' AND revision='generation:2'"))
        }
    }
}
