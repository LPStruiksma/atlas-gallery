package nl.atlas.gallery.featurepersistence

import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** #2380: what one new photo costs People once the library is grouped. Synthetic faces only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleNewPhotoCostTest {
    private val epoch = "live"
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)

    /** Photo n of [photos] shows [identityOf] n; the newest is scanned first. All of them are grouped. */
    private fun grouped(photos: Int, identityOf: (Int) -> Int?, block: (FaceIndexStore) -> Unit) =
        FaceIndexStore(RuntimeEnvironment.getApplication()).use { store ->
            store.beginSnapshot(epoch)
            store.stageBatch(epoch, List(photos) { IndexedMedia("photo-$it", "r1") },
                LongArray(photos) { 1_000L * (photos - it) })
            store.commitSnapshot(epoch, "detector")
            repeat(photos) { complete(store, identityOf(it)) }
            assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
            assertEquals(false to 0, store.clusterGenerationDiagnostics(epoch))
            block(store)
        }

    private fun complete(store: FaceIndexStore, identity: Int?) {
        val lease = checkNotNull(store.claim(epoch, 1_000L)) { "nothing left to scan" }
        val faces = listOfNotNull(identity)
        assertTrue(store.completeEmbeddings(lease, faces.map { box },
            faces.map { shown -> FloatArray(SFaceModel.DIMENSION).also { it[shown] = 1f } }, SFaceModel.EMBEDDER_VERSION))
    }

    /** One more photo in the library, not scanned yet. */
    private fun arrives(store: FaceIndexStore, key: String) = store.writableDatabase.execSQL(
        "INSERT INTO catalog(media_key,revision,detector_version,state,taken_ms) VALUES(?,'r1','detector','queued',1)",
        arrayOf(key))

    private fun scannedAgain(store: FaceIndexStore, key: String) = store.writableDatabase.execSQL(
        "UPDATE catalog SET state='queued' WHERE media_key=?", arrayOf(key))

    private fun reports() = ShadowLog.getLogsForTag("ATLAS_FACE").orEmpty().count { it.msg.startsWith("people_clusters ") }

    @Test fun aPhotoWithoutAFaceLeavesTheGroupsAsPublished() = grouped(6, { it % 2 }) { store ->
        val before = checkNotNull(store.peopleReview(epoch))
        arrives(store, "landscape")
        complete(store, null)
        assertEquals(false to 0, store.clusterGenerationDiagnostics(epoch))
        assertFalse(store.publishClustersIfDue(epoch, scanFinished = true))
        val work = checkNotNull(store.lastPublicationWork)
        assertEquals(0L, work.rowsRead)
        assertEquals(0L, work.rowsWritten)
        val after = checkNotNull(store.peopleReview(epoch))
        assertEquals("an open question about these groups still stands", before.generation, after.generation)
        assertEquals(before.clusters.unknownClusters, after.clusters.unknownClusters)
    }

    @Test fun aPhotoWithAFaceIsStillPublished() = grouped(6, { it % 2 }) { store ->
        arrives(store, "portrait")
        complete(store, 1)
        assertEquals(true to 1, store.clusterGenerationDiagnostics(epoch))
        assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
        assertEquals(listOf(4, 3), store.peopleReview(epoch)!!.clusters.unknownClusters.map { it.members.size })
    }

    @Test fun aPhotoThatLostItsFaceIsStillPublished() = grouped(6, { it % 2 }) { store ->
        val before = checkNotNull(store.peopleReview(epoch)).generation
        scannedAgain(store, "photo-0")
        complete(store, null)
        assertEquals(true to 1, store.clusterGenerationDiagnostics(epoch))
        assertNotEquals(before, store.peopleReview(epoch)!!.generation)
        assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
        assertEquals(listOf(3, 2), store.peopleReview(epoch)!!.clusters.unknownClusters.map { it.members.size })
    }

    @Test fun photosWithoutAFaceStillCountTowardsAPublicationThatIsDue() = grouped(4, { it }) { store ->
        arrives(store, "portrait")
        complete(store, 9)
        repeat(3) { arrives(store, "landscape-$it"); complete(store, null) }
        assertEquals(true to 4, store.clusterGenerationDiagnostics(epoch))
    }

    @Test fun aLibraryWithoutAnyFaceIsPublishedOnce() = grouped(3, { null }) { store ->
        assertEquals(0, store.peopleReview(epoch)!!.clusters.faceCount)
        arrives(store, "landscape")
        complete(store, null)
        assertFalse(store.publishClustersIfDue(epoch, scanFinished = true))
    }

    @Test fun aChosenCoverWhosePhotoHasNoFaceAnyMoreIsLetGo() = grouped(6, { 0 }) { store ->
        val sam = PersonKey("sam")
        val stored = checkNotNull(store.peopleReview(epoch))
        val state = PeopleClusterReviewState(epoch, stored.generation, stored.clusters, stored.names)
        val named = checkNotNull(reviewPeopleCluster(state,
            PeopleReviewAction.NameCluster(state.clusters.unknownClusters.single().id, sam, "Sam")))
        checkNotNull(store.commitPeopleReview(epoch, stored.generation, named.clusters, named.names))
        val face = store.readableDatabase.rawQuery("SELECT face_uid FROM faces WHERE media_key='photo-3'", null)
            .use { it.moveToFirst(); it.getString(0) }
        assertTrue(store.setPersonCoverOverride(epoch, sam, face))

        // Its photo waits for another look; the groups are published while it does.
        store.writableDatabase.execSQL("DELETE FROM faces WHERE media_key='photo-3'")
        scannedAgain(store, "photo-3")
        assertEquals(false to 0, store.clusterGenerationDiagnostics(epoch))
        fun choices() = store.readableDatabase.rawQuery("SELECT COUNT(*) FROM people_cover_override", null)
            .use { it.moveToFirst(); it.getInt(0) }
        assertEquals(1, choices())
        complete(store, null)
        assertTrue("the last photo that could bring the face back is read",
            store.publishClustersIfDue(epoch, scanFinished = true))
        assertEquals(0, choices())
        assertNull(store.personCoverOverride(epoch, sam))
    }

    @Test fun theReportInTheLogFollowsALibraryNotAPhoto() = grouped(40, { it % 4 }) { store ->
        assertEquals("the first scan is reported", 1, reports())
        arrives(store, "portrait")
        complete(store, 1)
        assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
        assertEquals("one photo is not", 1, reports())
        repeat(14) { arrives(store, "trip-$it"); complete(store, it % 4) }
        assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
        assertEquals("a quarter more is", 2, reports())
    }
}
