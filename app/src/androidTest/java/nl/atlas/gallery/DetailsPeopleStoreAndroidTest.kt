package nl.atlas.gallery

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * DETAILS-PEOPLE (#1802), real SQLite with synthetic faces and invented media
 * keys: a video's keyframe faces reach Details (one circle per person, not per
 * frame), a photo still never reads a video frame, and the scan state tells
 * "not checked yet" apart from "no one in it".
 */
@RunWith(AndroidJUnit4::class)
class DetailsPeopleStoreAndroidTest {
    private val person = PersonKey("details1802-person")
    private val box = IndexedFaceBox(.1f, .2f, .5f, .8f)
    private val model = SFaceModel.EMBEDDER_VERSION
    private fun item(n: Int, video: Boolean = false) =
        IndexedMedia("content://synthetic/details1802/$n#${if (video) "video" else "photo"}", "revision:1")
    private fun context(file: File): Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        return object : ContextWrapper(base) {
            override fun getDatabasePath(name: String): File = file
            override fun openOrCreateDatabase(name: String, mode: Int,
                factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
                SQLiteDatabase.openOrCreateDatabase(file, factory)
            override fun openOrCreateDatabase(name: String, mode: Int,
                factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
                SQLiteDatabase.openDatabase(file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        }
    }
    private inline fun withStore(block: (FaceIndexStore) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(base.cacheDir, "details1802-" + UUID.randomUUID())
        check(dir.mkdirs())
        try { FaceIndexStore(context(File(dir, "db"))).use(block) }
        finally { dir.deleteRecursively() }
    }

    /** Photos 1-3 and video 4 hold the same face; video 4 at two keyframes. Item 5 is left queued. */
    private fun scan(store: FaceIndexStore, epoch: String) {
        store.beginSnapshot(epoch)
        store.stageBatch(epoch, listOf(item(1), item(2), item(3), item(4, video = true), item(5)))
        store.commitSnapshot(epoch, "detector-1", model)
        var clock = 1000L
        while (true) {
            val lease = store.claim(epoch, clock++) ?: break
            val n = lease.media.key.substringAfterLast('/').substringBefore('#').toInt()
            if (n == 5) break
            val video = n == 4
            val frames = if (video) listOf(1000L, 3000L) else listOf<Long?>(null)
            assertTrue(store.completeEmbeddings(lease, frames.map { box },
                frames.map { FloatArray(SFaceModel.DIMENSION) { if (it == 0) 1f else 0f } },
                model, frameMs = frames,
                qualityScores = frames.map { FaceQuality(0.9f, belowSizeFloor = false) }))
        }
        assertTrue(store.materializeClusters(epoch))
        val current = requireNotNull(store.peopleReview(epoch))
        val cluster = current.clusters.unknownClusters.maxBy { it.members.size }
        val named = requireNotNull(reviewPeopleCluster(
            PeopleClusterReviewState(epoch, current.generation, current.clusters, current.names),
            PeopleReviewAction.NameCluster(cluster.id, person, "Synthetic Ada")))
        assertNotNull(store.commitPeopleReview(epoch, current.generation, named.clusters, named.names))
    }

    @Test fun videoKeyframeFacesShowInDetailsAsOnePerson() = withStore { store ->
        scan(store, "epoch-A")
        val video = item(4, video = true)
        assertTrue("a photo read never includes keyframe faces",
            store.photoFaces("epoch-A", video.key, video.revision).isEmpty())
        val frames = store.photoFaces("epoch-A", video.key, video.revision, includeVideoFrames = true)
        assertEquals(2, frames.size)
        val people = photoPeopleOf("epoch-A", frames)
        assertEquals(listOf("Synthetic Ada"), people.map { (it as PhotoPerson.Named).name })
        val photo = item(1)
        assertEquals(1, store.photoFaces("epoch-A", photo.key, photo.revision).size)
        assertEquals(1, store.photoFaces("epoch-A", photo.key, photo.revision,
            includeVideoFrames = true).size)
    }

    /**
     * #1802 Done (a)/(b): the person albums ("People and pets") and Details
     * read the same membership (people_confirmed + people_matched), so every
     * photo or video in a person's album shows that person in its Details.
     */
    @Test fun everyMediumInAPersonAlbumShowsThatPersonInDetails() = withStore { store ->
        scan(store, "epoch-A")
        val album = store.personMedia("epoch-A", person)
        assertTrue("the album holds the video too", album.any { it.key.endsWith("#video") })
        for (medium in album) {
            val faces = store.photoFaces("epoch-A", medium.key, medium.revision,
                includeVideoFrames = medium.key.endsWith("#video"))
            assertEquals(medium.key, listOf(person),
                photoPeopleOf("epoch-A", faces).filterIsInstance<PhotoPerson.Named>().map { it.person })
        }
    }

    @Test fun scanStateTellsNotCheckedYetFromNobodyInIt() = withStore { store ->
        scan(store, "epoch-A")
        assertEquals(true, store.mediaChecked("epoch-A", item(1).key, item(1).revision))
        assertEquals(true, store.mediaChecked("epoch-A", item(4, true).key, item(4, true).revision))
        assertEquals("queued or leased item is not checked yet",
            false, store.mediaChecked("epoch-A", item(5).key, item(5).revision))
        assertEquals("an item the catalogue never staged is not checked yet",
            false, store.mediaChecked("epoch-A", item(9).key, item(9).revision))
        assertEquals("another revision is not checked yet",
            false, store.mediaChecked("epoch-A", item(1).key, "revision:2"))
        assertNull("a stale epoch reads nothing",
            store.mediaChecked("epoch-old", item(1).key, item(1).revision))
    }
}
