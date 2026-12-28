package nl.atlas.gallery.featurepersistence

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import nl.atlas.gallery.featureface.onnx.SFaceModel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Only synthetic rows in Robolectric's private database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FaceIndexReadCostTest {
    private val one = IndexedMedia("synthetic-one", "r1")
    private val two = IndexedMedia("synthetic-two", "r1")
    private val box = IndexedFaceBox(0f, 0f, 1f, 1f)

    private fun fixture(block: (FaceIndexStore) -> Unit) {
        FaceIndexStore(RuntimeEnvironment.getApplication()).use { store ->
            store.beginSnapshot("live")
            store.stageBatch("live", listOf(one, two))
            store.commitSnapshot("live", "detector")
            block(store)
        }
    }

    @Test fun repeatedStageKeysKeepTheFirstDateAndConflictsNeverReplaceALiveCatalogue() = fixture { store ->
        store.beginSnapshot("next", keepActiveReadable = true)
        store.stageBatch("next", listOf(two, one, two), longArrayOf(123L, 456L, 999L))
        store.stageBatch("next", listOf(one, IndexedMedia("undated", "r1")))
        store.commitSnapshot("next", "detector")
        val dates = store.readableDatabase.rawQuery("SELECT taken_ms FROM catalog ORDER BY taken_ms DESC",
            null).use { c ->
            buildList { while (c.moveToNext()) add(if (c.isNull(0)) null else c.getLong(0)) }
        }
        assertEquals(listOf(456L, 123L, null), dates)
        store.beginSnapshot("conflict", keepActiveReadable = true)
        store.stageBatch("conflict", listOf(one))
        assertThrows(IllegalArgumentException::class.java) {
            store.stageBatch("conflict", listOf(two, IndexedMedia(one.key, "new-revision")))
        }
        assertThrows(IllegalArgumentException::class.java) { store.commitSnapshot("conflict", "detector") }
        assertEquals("next", store.activeEpoch())
        assertEquals(3, store.progress("next")?.pending)
    }

    @Test fun searchCountMatchesOnlyLiveModelRevisionAndEpoch() = fixture { store ->
        val lease = requireNotNull(store.claim("live", 1000))
        val media = lease.media
        val vectors = List(3) { axis -> FloatArray(SFaceModel.DIMENSION) { if (it == axis) 1f else 0f } }
        assertTrue(store.completeEmbeddings(lease, List(3) { box }, vectors, SFaceModel.EMBEDDER_VERSION))
        assertEquals(3, store.embeddingCount("live", media.key, media.revision))
        assertEquals(0, store.embeddingCount("stale", media.key, media.revision))
        assertEquals(0, store.embeddingCount("live", media.key, "r2"))
        val db = store.writableDatabase
        db.execSQL("UPDATE embeddings SET model_version='other' WHERE rowid=1")
        db.execSQL("UPDATE embeddings SET source_revision='other' WHERE rowid=2")
        // A count must succeed without trying to decode even one vector.
        db.execSQL("UPDATE embeddings SET vector=X'01'")
        assertEquals(1, store.embeddingCount("live", media.key, media.revision))
        store.invalidatePermissionScope()
        assertEquals(0, store.embeddingCount("live", media.key, media.revision))
    }

    @Test fun anExactPageBoundaryAndTheNextFaceSurviveSplitPublicationAndRestore() {
        FaceIndexStore(RuntimeEnvironment.getApplication(), publicationFaceLimit = 512).use { store ->
            val rows = List(513) { IndexedMedia("media-$it", "original") }
            store.beginSnapshot("live")
            store.stageBatch("live", rows)
            store.commitSnapshot("live", "detector")
            val db = store.writableDatabase
            val bytes = FaceEmbeddingVectorCodec.encode(FloatArray(SFaceModel.DIMENSION) {
                if (it == 0) 1f else 0f
            })
            db.beginTransaction()
            try {
                db.execSQL("UPDATE catalog SET state='processed'")
                // Reverse insertion order so rowid cannot accidentally stand in for face_uid.
                db.execSQL("""INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b)
                    SELECT media_key,0,printf('%032x',rowid),0,0,1,1 FROM catalog ORDER BY rowid DESC""")
                db.execSQL("""INSERT INTO embeddings SELECT face_uid,'original',?,? FROM faces""",
                    arrayOf<Any>(SFaceModel.EMBEDDER_VERSION, bytes))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            assertTrue(store.materializeClusters("live"))
            assertTrue(store.clusterPublicationContinues("live"))
            val first = requireNotNull(store.peopleReview("live")).clusters
            assertEquals(512, first.faceCount)
            assertEquals("200".padStart(32, '0'), first.faces.keys.maxOf { it.localHex })
            assertEquals(512, store.publishedPeopleCounts("live")?.faces)
            assertTrue(store.materializeClusters("live"))
            assertFalse(store.clusterPublicationContinues("live"))
            val all = requireNotNull(store.peopleReview("live")).clusters
            assertEquals(513, all.faceCount)
            assertEquals("201".padStart(32, '0'), all.faces.keys.maxOf { it.localHex })
            assertEquals(PublishedPeopleCounts(513, all.unknownClusters.size, 0),
                store.publishedPeopleCounts("live"))
        }
    }

    @Test fun countsRespectPublicationAndDoNotCountMatchedFacesAsUnknownSingletons() = fixture { store ->
        val db = store.writableDatabase
        assertNull(store.publishedPeopleCounts("live"))
        db.execSQL("UPDATE catalog SET state='processed'")
        for (i in 1..7) {
            val uid = i.toString().padStart(32, '0')
            db.execSQL("""INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b)
                VALUES(?,?,?,0,0,1,1)""", arrayOf<Any>(one.key, i, uid))
            db.execSQL("INSERT INTO embeddings VALUES(?,?,?,X'01')",
                arrayOf(uid, one.revision, SFaceModel.EMBEDDER_VERSION))
            when (i) {
                1, 2 -> db.execSQL("INSERT INTO people_confirmed VALUES(?,'a')", arrayOf(uid))
                3 -> {
                    db.execSQL("INSERT INTO cluster_members VALUES(?,?)", arrayOf(uid, uid))
                    db.execSQL("INSERT INTO people_matched VALUES(?,'a')", arrayOf(uid))
                }
                4, 5, 6 -> db.execSQL("INSERT INTO cluster_members VALUES(?,?)",
                    arrayOf(uid, (if (i == 6) "6" else "4").padStart(32, '0')))
                // Face 7 is pending and outside the last committed publication.
            }
        }
        db.execSQL("UPDATE people_matched_generation SET revision=0")
        assertEquals(PublishedPeopleCounts(6, 3, 3), store.publishedPeopleCounts("live"))
        assertNull(store.publishedPeopleCounts("stale"))
        db.execSQL("UPDATE people_matched_generation SET revision=-1")
        assertNull(store.publishedPeopleCounts("live"))
        db.execSQL("UPDATE cluster_generation SET dirty=0")
        store.invalidatePermissionScope()
        assertNull(store.publishedPeopleCounts("live"))
    }

    private fun reference(db: SQLiteDatabase) = db.rawQuery("""SELECT COUNT(*),
        COUNT(CASE WHEN r.decision IS NULL THEN 1 END),
        COUNT(CASE WHEN r.decision='LATER' THEN 1 END),
        COUNT(CASE WHEN r.decision='NOT_A_FACE' THEN 1 END)
        FROM faces f JOIN catalog m ON m.media_key=f.media_key AND m.state='processed'
        LEFT JOIN face_reviews r ON r.media_key=f.media_key AND r.ordinal=f.ordinal""", null).use {
        check(it.moveToFirst())
        IndexedFaceReviewCounts(it.getInt(0), it.getInt(1), it.getInt(2), it.getInt(3))
    }

    @Test fun fastReviewCountsMatchTheJoinAcrossStateChangesAndCascades() = fixture { store ->
        val db = store.writableDatabase
        fun verify() {
            assertEquals(reference(db), store.reviewCounts("live"))
            assertNull(store.reviewCounts("stale"))
        }
        verify()
        repeat(2) {
            assertTrue(store.complete(requireNotNull(store.claim("live", 1000)), List(3) { box }))
            verify()
        }
        val ids = store.pendingFaceReviewPage("live", limit = 6).map { it.observation.nativeFaceUid }
        for ((i, action) in listOf("LATER", "NOT_A_FACE", "LATER", "NOT_A_FACE").withIndex()) {
            assertTrue(store.reviewObservation("live", ids[i], action))
            verify()
        }
        assertTrue(store.reviewObservation("live", ids.first(), "UNREVIEWED"))
        verify()
        for (state in listOf("queued", "running", "failed", "processed")) {
            db.execSQL("UPDATE catalog SET state=? WHERE media_key=?", arrayOf(state, one.key))
            verify()
        }
        db.execSQL("DELETE FROM catalog WHERE media_key=?", arrayOf(one.key))
        verify()
        store.invalidatePermissionScope()
        assertNull(store.reviewCounts("live"))
    }
}
