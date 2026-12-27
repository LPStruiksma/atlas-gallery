package nl.atlas.gallery.featurepersistence

import android.database.Cursor
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Random
import kotlin.math.sqrt

/** #2360: a library above the face limit keeps the groups it has, and the limits on the same path follow the grouping one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleFaceLimitTest {
    private val app = RuntimeEnvironment.getApplication()
    private val epoch = "live"
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)
    private val random = Random(2360)
    private var photos = 0

    private fun photo(store: FaceIndexStore) {
        store.writableDatabase.execSQL("""INSERT INTO catalog(media_key,revision,detector_version,state,taken_ms)
            VALUES(?,'r1','detector','queued',1)""", arrayOf<Any>("photo-${photos++}"))
        val v = FloatArray(SFaceModel.DIMENSION) { random.nextGaussian().toFloat() }
        val norm = sqrt(v.sumOf { it.toDouble() * it }).toFloat()
        assertTrue(store.completeEmbeddings(checkNotNull(store.claim(epoch, 1_000L)), listOf(box),
            listOf(FloatArray(v.size) { v[it] / norm }), SFaceModel.EMBEDDER_VERSION))
    }

    private fun rows(store: FaceIndexStore, sql: String): List<String> =
        store.writableDatabase.rawQuery(sql, null).use { c ->
            buildList {
                while (c.moveToNext()) add((0 until c.columnCount).joinToString("|") {
                    if (c.getType(it) == Cursor.FIELD_TYPE_BLOB) c.getBlob(it).contentHashCode().toString()
                    else c.getString(it) ?: "null"
                })
            }
        }

    @Test fun aLibraryAboveTheLimitPlacesNothingNewAndSaysSo() = FaceIndexStore(app, faceLimit = 10).use { store ->
        store.beginSnapshot(epoch)
        store.commitSnapshot(epoch, "detector")
        repeat(8) { photo(store) }
        assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
        val members = rows(store, "SELECT face_uid,anchor_uid FROM cluster_members ORDER BY face_uid")
        assertEquals(8, members.size)
        val groups = rows(store, "SELECT * FROM people_group_sum ORDER BY 1")

        repeat(5) { photo(store) }
        // Neither a throw nor a lost group; the same on the next try.
        repeat(2) {
            assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
            val way = checkNotNull(store.lastPublicationWay)
            assertTrue(way, "13 faces" in way && "limit of 10" in way)
            assertEquals(members, rows(store, "SELECT face_uid,anchor_uid FROM cluster_members ORDER BY face_uid"))
            assertEquals(groups, rows(store, "SELECT * FROM people_group_sum ORDER BY 1"))
            assertEquals(listOf("1|8"), rows(store, "SELECT dirty,published FROM cluster_generation"))
        }
    }

    @Test fun aLibraryAtTheLimitIsGroupedAsBefore() = FaceIndexStore(app, faceLimit = 10).use { store ->
        store.beginSnapshot(epoch)
        store.commitSnapshot(epoch, "detector")
        repeat(10) { photo(store) }
        assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
        assertTrue(checkNotNull(store.lastPublicationWay), store.lastPublicationWay!!.startsWith("all faces: "))
        assertEquals(10, rows(store, "SELECT face_uid FROM cluster_members").size)
    }

    /** A host runs a publication that continues again at once: one that cannot go on must not say it does. */
    @Test fun aPublicationInPartsStopsAtTheLimit(): Unit =
        FaceIndexStore(app, publicationFaceLimit = 4, faceLimit = 10).use { store ->
            store.beginSnapshot(epoch)
            store.commitSnapshot(epoch, "detector")
            repeat(13) { photo(store) }
            var parts = 0
            do {
                assertTrue("still going on after $parts parts", parts++ < 5)
                assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
            } while (store.clusterPublicationContinues(epoch))
            assertEquals("no new faces placed: 13 faces, over the limit of 10", store.lastPublicationWay)
            assertEquals(8, rows(store, "SELECT face_uid FROM cluster_members").size)
            assertNotNull(store.peopleReview(epoch))
        }

    @Test fun groupsAboveTheLimitCanStillBeRead(): Unit = FaceIndexStore(app, faceLimit = 10).use { store ->
        store.beginSnapshot(epoch)
        store.commitSnapshot(epoch, "detector")
        repeat(8) { photo(store) }
        assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
        val members = rows(store, "SELECT face_uid,anchor_uid FROM cluster_members ORDER BY face_uid")
        repeat(5) { photo(store) }
        // As an update that changes what is stored about matches leaves it: nothing is shown until it is written again.
        store.writableDatabase.execSQL("UPDATE people_matched_generation SET revision=NULL")
        assertNull(store.peopleReview(epoch))
        assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
        assertEquals("no new faces placed: 13 faces, over the limit of 10", store.lastPublicationWay)
        assertEquals(members, rows(store, "SELECT face_uid,anchor_uid FROM cluster_members ORDER BY face_uid"))
        assertNotNull(store.peopleReview(epoch))
    }

    @Test fun photosThatWentMakeRoom(): Unit = FaceIndexStore(app, faceLimit = 10).use { store ->
        store.beginSnapshot(epoch)
        store.commitSnapshot(epoch, "detector")
        repeat(10) { photo(store) }
        assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
        repeat(5) { store.writableDatabase.execSQL("DELETE FROM catalog WHERE media_key='photo-$it'") }
        repeat(3) { photo(store) }
        assertTrue(store.publishClustersIfDue(epoch, scanFinished = true))
        assertTrue(store.lastPublicationWay, store.lastPublicationWay!!.startsWith("all faces: "))
        assertEquals(8, rows(store, "SELECT face_uid FROM cluster_members").size)
    }

    @Test fun aPersonPageTakesAsManyFacesAsGroupingDoes(): Unit = FaceIndexStore(app).use { store ->
        val faces = List(FaceClusterState.MAX_FACES) { "%032x".format(it + 1) }
        // Not readable (nothing is served), but not too many either.
        assertNull(store.servedFaceMedia(epoch, faces))
        assertThrows(IllegalArgumentException::class.java) { store.servedFaceMedia(epoch, faces + "f".repeat(32)) }
    }
}
