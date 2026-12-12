package nl.atlas.gallery

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import nl.atlas.gallery.featureface.FaceAuthorizedMediaDirectory
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.toDurableFaceKey
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.social.CoOccurrenceGraph
import nl.atlas.gallery.featurepeople.social.CoOccurrenceResult
import nl.atlas.gallery.featurepeople.social.CoOccurrenceStoreAdapter
import nl.atlas.gallery.featurepeople.social.CoOccurrenceToken
import nl.atlas.gallery.featurepeople.social.CoOccurrenceProvenance
import nl.atlas.gallery.featurepersistence.CoOccurrenceStoreProjection
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PEOPLE-CO-2: synthetic store-to-directory integration. Every source is an
 * invented MediaStore row and every vector is a synthetic axis value; this
 * test reads no user media, person name, or real embedding.
 */
@RunWith(AndroidJUnit4::class)
class CoOccurrenceStoreAdapterAndroidTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(target.cacheDir, "co-occurrence-1299-" + UUID.randomUUID())
    private val epoch = "synthetic-co-occurrence-grant"
    private val model = SFaceModel.EMBEDDER_VERSION
    private lateinit var store: FaceIndexStore

    private fun visible(id: Long, video: Boolean = false, takenAt: Long = 1_700_000_000_000L) =
        FaceVisibleMedia(
            uri = "content://media/external_primary/${if (video) "video" else "images"}/media/$id",
            volumeName = "external_primary", isVideo = video, id = id,
            providerVersion = "synthetic-provider-1299", generationModified = 100 + id,
            sizeBytes = 1_000 + id, modifiedAtSeconds = 1_700_000_000L,
            editorRevision = 0, widthPixels = 480, heightPixels = 480,
            orientationDegrees = 0, durationMs = if (video) 60_000L else 0L,
            takenAtMillis = takenAt
        )

    private val photosAndVideo = listOf(
        visible(1, takenAt = 1_700_000_000_000L), // confirmed person-A
        visible(2, takenAt = 0L),                 // undated person-B
        visible(3, takenAt = 1_700_000_100_000L, video = true),
        visible(4), // hidden
        visible(5), // rejected suggestion
        visible(6), // NOT_A_FACE
        visible(7)  // currently published in SQLite, absent from the live grant directory
    )

    private fun contextFor(file: File): Context = object : ContextWrapper(target) {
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

    private data class FaceRef(val media: FaceVisibleMedia, val uid: String, val ordinal: Int)

    private fun seed(): Map<Long, List<FaceRef>> {
        directory.mkdirs()
        store = FaceIndexStore(contextFor(File(directory, "faces.db")))
        val indexed = photosAndVideo.associate { media ->
            media.id to media.toDurableFaceKey().let { IndexedMedia(it.canonicalMediaKey, it.sourceRevision) }
        }
        store.beginSnapshot(epoch)
        store.stageBatch(epoch, indexed.values.toList())
        store.commitSnapshot(epoch, "synthetic-detector-1299", model)

        val vector = FloatArray(SFaceModel.DIMENSION).also { it[0] = 1f }
        var attempt = 0L
        while (true) {
            val lease = store.claim(epoch, 10_000L + attempt++) ?: break
            val media = photosAndVideo.single { indexed.getValue(it.id).key == lease.media.key }
            val frames = if (media.isVideo) listOf(0L, 0L, 5_000L, 5_000L) else emptyList()
            val count = if (media.isVideo) 4 else 1
            val boxes = List(count) { IndexedFaceBox(0.1f, 0.2f, 0.6f, 0.8f) }
            val vectors = List(count) { vector }
            assertTrue("synthetic embedding completion", store.completeEmbeddings(
                lease, boxes, vectors, model, frameMs = frames))
        }
        assertTrue("synthetic membership publication", store.materializeClusters(epoch))

        val byKey = store.readableDatabase.rawQuery(
            "SELECT media_key,ordinal,face_uid FROM faces ORDER BY media_key,ordinal", null
        ).use { cursor ->
            buildMap<String, MutableList<Pair<Int, String>>> {
                while (cursor.moveToNext()) getOrPut(cursor.getString(0)) { mutableListOf() }
                    .add(cursor.getInt(1) to cursor.getString(2))
            }
        }
        val refs = photosAndVideo.associate { media ->
            val key = indexed.getValue(media.id).key
            media.id to byKey.getValue(key).map { (ordinal, uid) -> FaceRef(media, uid, ordinal) }
        }

        // Seed the durable names/assignments directly so this test isolates the
        // read-only adapter contract, not the unrelated UI review reducer.
        // Photo 1 is confirmed as A but also has a stale matched row for B:
        // confirmed must win and the B duplicate must not escape.
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("INSERT INTO people_names(person_key,name) VALUES(?,?)",
                arrayOf("person-A", "Synthetic Ada"))
            db.execSQL("INSERT INTO people_names(person_key,name) VALUES(?,?)",
                arrayOf("person-B", "Synthetic Bea"))
            db.execSQL("INSERT INTO people_names(person_key,name) VALUES(?,?)",
                arrayOf("person-hidden", "Synthetic Hidden"))
            fun matched(ref: FaceRef, person: String) {
                db.execSQL("INSERT INTO people_matched(face_uid,person_key) VALUES(?,?)",
                    arrayOf(ref.uid, person))
            }
            matched(refs.getValue(1).single(), "person-B")
            db.execSQL("INSERT INTO people_confirmed(face_uid,person_key) VALUES(?,?)",
                arrayOf(refs.getValue(1).single().uid, "person-A"))
            matched(refs.getValue(2).single(), "person-B")
            val videoFaces = refs.getValue(3).sortedBy { it.ordinal }
            assertEquals(4, videoFaces.size)
            matched(videoFaces[0], "person-A")
            matched(videoFaces[1], "person-B")
            matched(videoFaces[2], "person-A")
            matched(videoFaces[3], "person-B")
            matched(refs.getValue(4).single(), "person-hidden")
            db.execSQL("INSERT INTO people_hidden(person_key) VALUES(?)",
                arrayOf("person-hidden"))
            matched(refs.getValue(5).single(), "person-A")
            db.execSQL("INSERT INTO people_rejected(face_uid,person_key) VALUES(?,?)",
                arrayOf(refs.getValue(5).single().uid, "person-A"))
            matched(refs.getValue(6).single(), "person-A")
            val notFace = refs.getValue(6).single()
            db.execSQL("""INSERT INTO face_reviews(media_key,ordinal,decision)
                VALUES(?,?,'NOT_A_FACE')""",
                arrayOf<Any>(indexed.getValue(6).key, notFace.ordinal))
            matched(refs.getValue(7).single(), "person-A")

            // The assignment rows and their exact review generation are one
            // synthetic published state. Keep the matched generation current
            // so servable() admits the read.
            db.execSQL("UPDATE people_review_generation SET revision=1 WHERE singleton=1")
            db.execSQL("UPDATE people_matched_generation SET revision=1 WHERE singleton=1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return refs
    }

    private fun liveDirectory(
        includeOrphan: Boolean = false,
        currentEpoch: () -> String? = { epoch },
        providerCurrent: () -> Boolean = { true }
    ): FaceAuthorizedMediaDirectory<FaceVisibleMedia> {
        val sources = photosAndVideo.filter { includeOrphan || it.id != 7L }
        return FaceAuthorizedMediaDirectory.build(
            permissionEpoch = epoch,
            sourceRows = sources,
            projection = { it },
            activeEpoch = currentEpoch,
            providerSnapshotCurrent = providerCurrent
        )
    }

    private fun graph(result: CoOccurrenceResult<CoOccurrenceGraph>): CoOccurrenceGraph {
        assertTrue("expected current graph, got $result", result is CoOccurrenceResult.Available)
        return (result as CoOccurrenceResult.Available<CoOccurrenceGraph>).value
    }

    @After fun close() {
        if (::store.isInitialized) store.close()
        directory.deleteRecursively()
    }

    @Test fun currentPeopleProjectionPreservesConfirmedMatchedFramesAndExactRevisions() {
        val indexed = seed()
        val current = liveDirectory()
        assertTrue(current.isCurrent())
        val built = graph(CoOccurrenceStoreAdapter(store, epoch, current) { true }.build())
        val token = CoOccurrenceToken(epoch, model, "people-review:1")

        val pairs = built.pairs(token, "person-A")
        assertTrue(pairs is CoOccurrenceResult.Available)
        val pair = (pairs as CoOccurrenceResult.Available).value.single()
        assertEquals("person-B", pair.personKey)
        assertEquals(2, pair.directCount)
        assertEquals(2, pair.frameCount)
        assertEquals(0, pair.photoCount)

        val both = built.exact(token, setOf("person-A", "person-B"))
        assertTrue(both is CoOccurrenceResult.Available)
        val evidence = (both as CoOccurrenceResult.Available).value
        assertEquals(listOf(0L, 5_000L), evidence.map { it.key.frameMs })
        val videoKey = photosAndVideo.single { it.isVideo }.toDurableFaceKey()
        assertTrue(evidence.all { it.key.mediaKey == videoKey.canonicalMediaKey })
        assertTrue(evidence.all { it.revision == videoKey.sourceRevision })
        assertTrue(evidence.all {
            it.provenance["person-A"] == CoOccurrenceProvenance.MATCHED &&
                it.provenance["person-B"] == CoOccurrenceProvenance.MATCHED
        })

        val ada = built.exact(token, setOf("person-A"))
        assertTrue(ada is CoOccurrenceResult.Available)
        val adaEvidence = (ada as CoOccurrenceResult.Available).value
        val confirmedPhoto = indexed.getValue(1).single()
        val photoKey = confirmedPhoto.media.toDurableFaceKey()
        val confirmed = adaEvidence.single { it.key.mediaKey == photoKey.canonicalMediaKey }
        assertEquals(CoOccurrenceProvenance.CONFIRMED, confirmed.provenance["person-A"])
        assertEquals(photoKey.sourceRevision, confirmed.revision)

        // The zero/unknown capture time stays undated; the direct photo moment
        // still exists and remains queryable by its stable membership key.
        val bea = built.exact(token, setOf("person-B"))
        assertTrue(bea is CoOccurrenceResult.Available)
        val beaEvidence = (bea as CoOccurrenceResult.Available).value
        val undatedKey = photosAndVideo.single { it.id == 2L }.toDurableFaceKey()
        val undated = beaEvidence.single { it.key.mediaKey == undatedKey.canonicalMediaKey }
        assertNull(undated.effectiveMs)

        assertTrue(built.exact(token, setOf("person-hidden")).let {
            it is CoOccurrenceResult.Available && it.value.isEmpty()
        })
        assertEquals("only the current visible source rows are represented",
            3, adaEvidence.size) // confirmed photo plus two exact video frames
    }

    @Test fun staleSourceRowIsOmittedButCurrentSnapshotRemainsAvailable() {
        seed()
        val directory = liveDirectory(includeOrphan = false)
        val result = CoOccurrenceStoreAdapter(store, epoch, directory) { true }.build()
        val built = graph(result)
        val token = CoOccurrenceToken(epoch, model, "people-review:1")
        val evidence = built.exact(token, setOf("person-A"))
        assertTrue(evidence is CoOccurrenceResult.Available)
        val keys = (evidence as CoOccurrenceResult.Available).value.map { it.key.mediaKey }.toSet()
        val orphanKey = photosAndVideo.single { it.id == 7L }.toDurableFaceKey().canonicalMediaKey
        assertFalse(orphanKey in keys)
        assertEquals(2, keys.size)
    }

    @Test fun changedScopeDuringProjectionAndChangedReviewTokenRefuseWholeQuery() {
        seed()
        val current = liveDirectory()
        val calls = AtomicInteger()
        val scopeChanges = CoOccurrenceStoreAdapter(store, epoch, current) {
            calls.incrementAndGet() < 2
        }.build()
        assertTrue(scopeChanges is CoOccurrenceResult.Unavailable)
        assertEquals("SCOPE_PROVIDER_CHANGED",
            (scopeChanges as CoOccurrenceResult.Unavailable).failure.code)
        assertEquals("directory-projection", scopeChanges.failure.stage)

        val tokenCalls = AtomicInteger()
        val generationChanges = CoOccurrenceStoreAdapter(store, epoch, current) {
            if (tokenCalls.incrementAndGet() == 2) {
                store.writableDatabase.execSQL(
                    "UPDATE people_names SET name='Synthetic Ada Renamed' WHERE person_key='person-A'")
                store.writableDatabase.execSQL(
                    "UPDATE people_review_generation SET revision=2 WHERE singleton=1")
                store.writableDatabase.execSQL(
                    "UPDATE people_matched_generation SET revision=2 WHERE singleton=1")
            }
            true
        }.build()
        assertTrue(generationChanges is CoOccurrenceResult.Unavailable)
        assertEquals("REVIEW_GENERATION",
            (generationChanges as CoOccurrenceResult.Unavailable).failure.code)
        assertEquals("post-query-token", generationChanges.failure.stage)
    }

    @Test fun providerSnapshotChangeDuringProjectionRefusesWholeQuery() {
        seed()
        var providerCurrent = true
        val directory = liveDirectory(providerCurrent = { providerCurrent })
        val calls = AtomicInteger()
        val changed = CoOccurrenceStoreAdapter(store, epoch, directory) {
            if (calls.incrementAndGet() == 2) providerCurrent = false
            true
        }.build()
        assertTrue(changed is CoOccurrenceResult.Unavailable)
        assertEquals("SCOPE_PROVIDER_CHANGED",
            (changed as CoOccurrenceResult.Unavailable).failure.code)
        assertEquals("directory-projection", changed.failure.stage)
    }

    @Test fun revokedProviderAndModelChangeAreNeverReportedAsEmptySuccess() {
        seed()
        var activeEpoch: String? = epoch
        val revoked = liveDirectory(currentEpoch = { activeEpoch })
        activeEpoch = null
        val denied = CoOccurrenceStoreAdapter(store, epoch, revoked) { activeEpoch == epoch }.build()
        assertTrue(denied is CoOccurrenceResult.Unavailable)
        assertEquals("SCOPE_PROVIDER_CHANGED",
            (denied as CoOccurrenceResult.Unavailable).failure.code)

        val current = liveDirectory()
        val calls = AtomicInteger()
        val modelChanges = CoOccurrenceStoreAdapter(store, epoch, current) {
            if (calls.incrementAndGet() == 2) {
                store.writableDatabase.execSQL(
                    "UPDATE control SET embedder_version='synthetic-new-model' WHERE singleton=1")
            }
            true
        }.build()
        assertTrue(modelChanges is CoOccurrenceResult.Unavailable)
        assertEquals("MODEL_VERSION",
            (modelChanges as CoOccurrenceResult.Unavailable).failure.code)
        assertEquals("post-query-token", modelChanges.failure.stage)
    }

    @Test fun publicationHoldDuringQueryIsUnavailableNotEmptySuccess() {
        seed()
        val current = liveDirectory()
        val calls = AtomicInteger()
        val held = CoOccurrenceStoreAdapter(store, epoch, current) {
            if (calls.incrementAndGet() == 2) {
                store.writableDatabase.execSQL(
                    "UPDATE cluster_generation SET dirty=1,pending=1 WHERE singleton=1")
                store.writableDatabase.execSQL(
                    "UPDATE people_matched_generation SET revision=NULL WHERE singleton=1")
            }
            true
        }.build()
        assertTrue(held is CoOccurrenceResult.Unavailable)
        assertEquals("PUBLICATION_NOT_SERVABLE",
            (held as CoOccurrenceResult.Unavailable).failure.code)
        assertEquals("post-query-publication", held.failure.stage)
    }

    @Test fun reviewChangeDuringGraphConstructionRefusesTheBuiltSnapshot() {
        seed()
        val current = liveDirectory()
        val calls = AtomicInteger()
        val changed = CoOccurrenceStoreAdapter(store, epoch, current) {
            if (calls.incrementAndGet() == 11) {
                store.writableDatabase.execSQL(
                    "UPDATE people_names SET name='Synthetic Ada After Build' WHERE person_key='person-A'")
                store.writableDatabase.execSQL(
                    "UPDATE people_review_generation SET revision=2 WHERE singleton=1")
                store.writableDatabase.execSQL(
                    "UPDATE people_matched_generation SET revision=2 WHERE singleton=1")
            }
            true
        }.build()
        assertTrue(changed is CoOccurrenceResult.Unavailable)
        assertEquals("REVIEW_GENERATION",
            (changed as CoOccurrenceResult.Unavailable).failure.code)
        assertEquals("post-graph-token", changed.failure.stage)
    }

    @Test fun projectionCapsAcceptExactLimitAndRefuseCapPlusOneWithoutTruncation() {
        seed()
        val exact = store.coOccurrenceProjection(
            epoch, maxMoments = 5, maxMembershipRows = 7)
        assertTrue(exact is CoOccurrenceStoreProjection.Available)
        val momentPlusOne = store.coOccurrenceProjection(
            epoch, maxMoments = 4, maxMembershipRows = 7)
        assertTrue(momentPlusOne is CoOccurrenceStoreProjection.Unavailable)
        assertEquals("MOMENT_CAP",
            (momentPlusOne as CoOccurrenceStoreProjection.Unavailable).failure.code)
        assertEquals(5, momentPlusOne.failure.moments)

        val rowPlusOne = store.coOccurrenceProjection(
            epoch, maxMoments = 5, maxMembershipRows = 6)
        assertTrue(rowPlusOne is CoOccurrenceStoreProjection.Unavailable)
        assertEquals("MEMBERSHIP_ROW_CAP",
            (rowPlusOne as CoOccurrenceStoreProjection.Unavailable).failure.code)
        assertEquals(7, rowPlusOne.failure.membershipRows)
    }
}
