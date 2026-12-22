package nl.atlas.gallery

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureidentity.profile.PeopleFacesRead
import nl.atlas.gallery.featureidentity.profile.PeopleReferenceSource
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurevisual.store.VisualIndexStore
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PeopleReadLatencyTest {
    @Test fun readersSeeCommittedRowsBeforeWritersRelease() {
        val context = RuntimeEnvironment.getApplication()
        val faces = FaceIndexStore(context)
        val visual = VisualIndexStore(context)
        val executor = Executors.newSingleThreadExecutor()
        val host = PeopleDiscoveryHost(
            store = faces, visualStore = visual, photoGrantCurrent = { true },
            inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
            readerFor = { error("No scan") }, power = { PeoplePowerState(true, true, true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            }
        )
        try {
            val uri = "content://media/external_primary/images/media/1"
            host.start("grant", listOf(FaceVisibleMedia(
                uri = uri, volumeName = "external_primary", isVideo = false, id = 1L,
                providerVersion = "synthetic", generationModified = 11L, sizeBytes = 1001L,
                modifiedAtSeconds = 1_700_000_001L, editorRevision = 0,
                widthPixels = 480, heightPixels = 480, orientationDegrees = 0
            )))
            host.setVisualIndex(true)
            val db = faces.writableDatabase
            db.execSQL("UPDATE catalog SET state='processed'")
            db.execSQL("UPDATE cluster_generation SET dirty=0")
            val uid = "a".repeat(32)
            // The first UID is ineligible. A limit applied before review filtering
            // would incorrectly return no face.
            listOf(uid, "0".repeat(32)).forEachIndexed { ordinal, face ->
                db.execSQL("""INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b)
                    SELECT media_key,?,?,0,0,1,1 FROM catalog""", arrayOf<Any>(ordinal, face))
                db.execSQL("""INSERT INTO embeddings(face_uid,source_revision,model_version,vector)
                    SELECT ?,revision,embedder_version,X'01' FROM catalog CROSS JOIN control""", arrayOf(face))
                db.execSQL("INSERT INTO people_confirmed(face_uid,person_key) VALUES(?,'p')", arrayOf(face))
            }
            db.execSQL("INSERT INTO face_reviews SELECT media_key,1,'NOT_A_FACE' FROM catalog")
            val references = PeopleReferenceSource(requireNotNull(host.identityPeopleReads("grant")))
            val visualDb = visual.writableDatabase
            // Hold both transactions (and the visual worker's monitor) until the
            // reads finish. The timeout is a deadlock guard, not a phone budget.
            synchronized(visual) {
                db.beginTransaction()
                visualDb.beginTransaction()
                try {
                    db.execSQL("UPDATE control SET active_epoch=NULL")
                    visualDb.execSQL("UPDATE control SET active_epoch=NULL")
                    executor.submit {
                        val result = references.faces("p", 1) as PeopleFacesRead.Faces
                        assertEquals(uid, result.faces.single().faceUid)
                        assertEquals(setOf(uri), host.personAlbumUris("grant", PersonKey("p")))
                        val status = host.status("grant")
                        assertEquals(1, status.ui.processed)
                        assertEquals(1, status.ui.unknownObservations)
                        assertEquals(1, status.visual?.total)
                    }.get(5, TimeUnit.SECONDS)
                } finally {
                    visualDb.endTransaction()
                    db.endTransaction()
                }
            }
            host.revoke()
            assertEquals(PeopleFacesRead.Unavailable, references.faces("p"))
        } finally {
            PeopleScanWorkRuntime.clear()
            executor.shutdownNow()
            executor.awaitTermination(5, TimeUnit.SECONDS)
            visual.close()
            faces.close()
        }
    }
}
