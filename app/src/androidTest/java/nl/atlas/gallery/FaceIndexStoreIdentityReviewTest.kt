package nl.atlas.gallery

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.MixedGroup
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeople.identity.PeopleNumbers
import nl.atlas.gallery.featurepeople.identity.ReviewTally
import nl.atlas.gallery.featurepeople.identity.ReviewTap
import nl.atlas.gallery.featurepeople.identity.TapCount
import nl.atlas.gallery.featurepeopleui.reviewTally
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.featurepeopleui.needsSplitting
import nl.atlas.gallery.featurepeopleui.samePersonQueue
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featurepersistence.NativePeopleNamesBackupCodec
import nl.atlas.gallery.featurepersistence.PendingPeopleUndo
import nl.atlas.gallery.featurepersistence.PeopleUndoJournal
import nl.atlas.gallery.featurepersistence.PeopleReviewRecords
import nl.atlas.gallery.featurepersistence.StoredPeopleReview
import nl.atlas.gallery.featurepersistence.StoredPersonSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * D2-5c part 1 (#434): schema v3 durable identity review on a real SQLite
 * database. Invented media keys and axis-aligned synthetic vectors only; no
 * photos or real biometric data. Each test uses its own app-cache DB file.
 */
@RunWith(AndroidJUnit4::class)
class FaceIndexStoreIdentityReviewTest {
    private val model = SFaceModel.EMBEDDER_VERSION
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)
    private fun media(n: Int, rev: Int = 1) =
        IndexedMedia("content://synthetic/primary/image/$n#photo", "generation:$rev")
    private fun vector(axis: Int) = FloatArray(SFaceModel.DIMENSION) { if (it == axis) 1f else 0f }
    private val ana = PersonKey("person-ana")

    private fun dbFile(): File {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(base.cacheDir, "d25c-identity-" + UUID.randomUUID())
        check(dir.mkdirs())
        return File(dir, "face_fixture.db")
    }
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
        val file = dbFile()
        try { test(file) } finally { file.parentFile?.deleteRecursively() }
    }
    private inline fun withStore(test: (FaceIndexStore) -> Unit) = withFile { file ->
        FaceIndexStore(contextFor(file)).use(test)
    }

    private fun grant(store: FaceIndexStore, epoch: String, rows: List<IndexedMedia>,
                      embedder: String = model) {
        store.beginSnapshot(epoch)
        store.stageBatch(epoch, rows)
        store.commitSnapshot(epoch, "detector-1", embedder)
    }
    /** Scan every queued photo; photo n gets one face on axis [axisOf] (n). */
    private fun scanAll(store: FaceIndexStore, epoch: String, embedder: String = model,
                        axisOf: (String) -> Int) {
        var now = 1000L
        while (true) {
            val lease = store.claim(epoch, now++) ?: break
            assertTrue(store.completeEmbeddings(lease, listOf(box),
                listOf(vector(axisOf(lease.media.key))), embedder))
        }
        assertTrue(store.materializeClusters(epoch))
    }
    private fun count(store: FaceIndexStore, table: String): Int {
        require(table in listOf("people_names", "people_confirmed", "people_cannot_link",
            "people_rejected", "people_same_unknown", "cluster_members", "embeddings",
            "people_matched", "people_mixed_group"))
        return store.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use {
            check(it.moveToFirst()); it.getInt(0)
        }
    }
    /** #580: `people_matched` as stored, face uid to person key. */
    private fun storedMatches(store: FaceIndexStore): Map<String, String> =
        store.readableDatabase.rawQuery("SELECT face_uid,person_key FROM people_matched", null)
            .use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) } }
    private fun assertMatchesStored(store: FaceIndexStore, stored: StoredPeopleReview) =
        assertEquals("people_matched equals the published matches",
            PeopleReviewRecords.matchedRows(stored.clusters), storedMatches(store))

    private fun uiState(epoch: String, stored: StoredPeopleReview) =
        PeopleClusterReviewState(epoch, stored.generation, stored.clusters, stored.names)

    /** Photos 1..3 share axis 0 (one person), photo 4 is a stranger on axis 5. */
    private fun scannedLibrary(store: FaceIndexStore, epoch: String = "epoch-A"): StoredPeopleReview {
        grant(store, epoch, (1..4).map { media(it) })
        scanAll(store, epoch) { if (it.endsWith("/4#photo")) 5 else 0 }
        return requireNotNull(store.peopleReview(epoch))
    }
    private fun nameBiggest(epoch: String, stored: StoredPeopleReview,
                            person: PersonKey = ana, name: String = "Ana"): PeopleClusterReviewState {
        val cluster = stored.clusters.unknownClusters.first { it.members.size == 3 }
        return requireNotNull(reviewPeopleCluster(uiState(epoch, stored),
            PeopleReviewAction.NameCluster(cluster.id, person, name)))
    }
    private fun commit(store: FaceIndexStore, epoch: String, expected: String,
                       next: PeopleClusterReviewState): String? =
        store.commitPeopleReview(epoch, expected, next.clusters, next.names)

    @Test fun namedPersonSurvivesProcessRestartAndFreshGrant() = withFile { file ->
        var confirmedFaces = emptySet<NativeFaceObservationId>()
        var unknownAfterReview = emptyList<List<NativeFaceObservationId>>()
        FaceIndexStore(contextFor(file)).use { store ->
            val stored = scannedLibrary(store)
            val named = nameBiggest("epoch-A", stored)
            val generation = requireNotNull(commit(store, "epoch-A", stored.generation, named))
            assertNotEquals(stored.generation, generation)
            val reread = requireNotNull(store.peopleReview("epoch-A"))
            assertEquals(generation, reread.generation)
            assertEquals(mapOf(ana to "Ana"), reread.names)
            assertEquals(named.clusters.reviews, reread.clusters.reviews)
            assertEquals(named.clusters.unknownClusters, reread.clusters.unknownClusters)
            confirmedFaces = reread.clusters.reviews.confirmed.keys
            unknownAfterReview = reread.clusters.unknownClusters.map { it.members }
            assertEquals(3, confirmedFaces.size)
            assertEquals(3, count(store, "people_confirmed"))
            assertEquals(1, count(store, "cluster_members")) // only the stranger
        }
        // Process death: a reopened helper is no grant; a fresh epoch restores.
        FaceIndexStore(contextFor(file)).use { store ->
            assertNull(store.peopleReview("epoch-A"))
            grant(store, "epoch-B", (1..4).map { media(it) })
            assertTrue(store.materializeClusters("epoch-B"))
            val restored = requireNotNull(store.peopleReview("epoch-B"))
            assertEquals(mapOf(ana to "Ana"), restored.names)
            assertEquals(confirmedFaces, restored.clusters.reviews.confirmed.keys)
            assertTrue(restored.clusters.reviews.confirmed.values.all { it == ana })
            assertEquals(unknownAfterReview, restored.clusters.unknownClusters.map { it.members })
        }
    }

    /**
     * #580: review taps are counted in the commit's own transaction, per kind,
     * survive a restart and a fresh grant, and a refused commit counts nothing.
     * A file from before the table gets it on open.
     */
    @Test fun reviewTapsAreCountedWithTheCommitAndSurviveRestart() = withFile { file ->
        FaceIndexStore(contextFor(file)).use { store ->
            val stored = scannedLibrary(store)
            assertEquals(emptyMap<ReviewTap, TapCount>(), store.peopleReviewTally("epoch-A"))
            val before = uiState("epoch-A", stored)
            val group = stored.clusters.unknownClusters.first { it.members.size == 3 }
            val name = PeopleReviewAction.NameCluster(group.id, ana, "Ana")
            val named = requireNotNull(reviewPeopleCluster(before, name))
            val tally = requireNotNull(reviewTally(before, name))
            assertEquals(ReviewTally(ReviewTap.NAMED, 3), tally)
            val generation = requireNotNull(store.commitPeopleReview("epoch-A", stored.generation,
                named.clusters, named.names, tally = tally))
            // The same snapshot again is stale: refused, and not counted.
            assertNull(store.commitPeopleReview("epoch-A", stored.generation,
                named.clusters, named.names, tally = tally))
            val after = uiState("epoch-A", requireNotNull(store.peopleReview("epoch-A")))
            val out = PeopleReviewAction.SplitPerson(ana, setOf(group.members.last()))
            val split = requireNotNull(reviewPeopleCluster(after, out))
            assertNotNull(store.commitPeopleReview("epoch-A", generation, split.clusters,
                split.names, tally = reviewTally(after, out)))
            assertEquals(mapOf(ReviewTap.NAMED to TapCount(1, 3),
                ReviewTap.TAKEN_OUT to TapCount(1, 1)), store.peopleReviewTally("epoch-A"))
            // Only counts are stored: a kind and two numbers per row.
            store.readableDatabase.rawQuery("SELECT kind,taps,faces FROM people_review_tally", null)
                .use { c -> assertEquals(2, c.count); assertEquals(3, c.columnCount) }
            // Undo takes the undone tap off its kind again.
            val undo = requireNotNull(reviewTally(split, PeopleReviewAction.Undo))
            assertEquals(ReviewTally(ReviewTap.TAKEN_OUT, 1), undo.undoes)
            val undone = requireNotNull(reviewPeopleCluster(split, PeopleReviewAction.Undo))
            assertNotNull(store.commitPeopleReview("epoch-A",
                requireNotNull(store.peopleReviewGeneration("epoch-A")),
                undone.clusters, undone.names, tally = undo))
            assertEquals(mapOf(ReviewTap.NAMED to TapCount(1, 3),
                ReviewTap.TAKEN_OUT to TapCount(0, 0), ReviewTap.UNDONE to TapCount(1, 0)),
                store.peopleReviewTally("epoch-A"))
            store.writableDatabase.execSQL("DROP TABLE people_review_tally")
        }
        FaceIndexStore(contextFor(file)).use { store ->
            assertNull(store.peopleReviewTally("epoch-A"))
            grant(store, "epoch-B", (1..4).map { media(it) })
            assertTrue(store.materializeClusters("epoch-B"))
            assertEquals(emptyMap<ReviewTap, TapCount>(), store.peopleReviewTally("epoch-B"))
            val stored = requireNotNull(store.peopleReview("epoch-B"))
            val state = uiState("epoch-B", stored)
            val numbers = PeopleNumbers.of(stored.clusters, mapOf(ReviewTap.TAKEN_OUT to TapCount(1, 1)))
            assertEquals(1, numbers.namedPeople)
            assertEquals(3, numbers.namedFaces)
            assertEquals(1.0 / 4, numbers.wrongShare!!, 1e-9)
            assertFalse(numbers.line().contains("Ana"))
            assertEquals(mapOf(ana to "Ana"), state.names)
        }
    }

    /**
     * #580: a "yes" to "same person?" joins two unnamed groups, and the answer
     * outlives a restart and a regroup from the stored vectors; a "no" is
     * stored as "not the same person".
     */
    @Test fun samePersonAnswersAreStoredAndSurviveRestartAndRegroup() = withFile { file ->
        var joinedMembers = emptyList<NativeFaceObservationId>()
        FaceIndexStore(contextFor(file)).use { store ->
            val stored = scannedLibrary(store)
            val group = stored.clusters.unknownClusters.first { it.members.size == 3 }
            val stranger = stored.clusters.unknownClusters.single { it.members.size == 1 }
            val joined = requireNotNull(reviewPeopleCluster(uiState("epoch-A", stored),
                PeopleReviewAction.JoinUnknownClusters(group.id, stranger.id)))
            assertNotNull(commit(store, "epoch-A", stored.generation, joined))
            val reread = requireNotNull(store.peopleReview("epoch-A"))
            assertEquals(joined.clusters.reviews, reread.clusters.reviews)
            joinedMembers = reread.clusters.unknownClusters.single().members
            assertEquals(4, joinedMembers.size)
            assertEquals(1, count(store, "people_same_unknown"))
            assertEquals(0, count(store, "people_cannot_link"))
        }
        // Restart, then a regroup as after a rules change: every face placed again.
        FaceIndexStore(contextFor(file)).use { store ->
            grant(store, "epoch-B", (1..4).map { media(it) })
            assertEquals(joinedMembers,
                requireNotNull(store.peopleReview("epoch-B")).clusters.unknownClusters.single().members)
            store.writableDatabase.execSQL("UPDATE cluster_members SET anchor_uid=face_uid")
            store.writableDatabase.execSQL(
                "UPDATE cluster_policy SET fingerprint='older-rules' WHERE singleton=1")
        }
        FaceIndexStore(contextFor(file)).use { store ->
            grant(store, "epoch-C", (1..4).map { media(it) })
            assertTrue(store.regroupPending("epoch-C"))
            assertTrue(store.materializeClusters("epoch-C"))
            val regrouped = requireNotNull(store.peopleReview("epoch-C"))
            assertEquals(joinedMembers, regrouped.clusters.unknownClusters.single().members)
            // Taking a face out again works as for any group, and beats the earlier yes.
            val split = requireNotNull(reviewPeopleCluster(uiState("epoch-C", regrouped),
                PeopleReviewAction.SplitUnknownCluster(regrouped.clusters.unknownClusters.single().id,
                    setOf(joinedMembers.last()))))
            assertNotNull(commit(store, "epoch-C", regrouped.generation, split))
            val apart = requireNotNull(store.peopleReview("epoch-C"))
            assertTrue(apart.clusters.unknownClusters.none { it.members.size == 4 })
            assertEquals(3, count(store, "people_cannot_link"))
        }
    }

    /** HUB-1A (#210): [stored] plus a "not one person" fact for its 3-face group. */
    private fun withMixedFact(stored: StoredPeopleReview): Pair<MixedGroup, PeopleClusterReviewState> {
        val group = stored.clusters.unknownClusters.first { it.members.size == 3 }
        val fact = MixedGroup.of(group.members)
        val clusters = FaceClusterer.update(stored.clusters,
            reviews = stored.clusters.reviews.copy(mixedGroups = setOf(fact)))
        assertEquals(stored.clusters.unknownClusters, clusters.unknownClusters)
        return fact to PeopleClusterReviewState("epoch-A", stored.generation, clusters, stored.names)
    }

    /**
     * HUB-1A (#210): a mixed-group fact is written with the review commit,
     * read back, survives a restart and fresh grant, and later answers carry
     * it. A file from before the table gets it on open with no other row lost.
     */
    @Test fun mixedGroupFactIsStoredAndSurvivesRestartAndOlderFiles() = withFile { file ->
        var fact: MixedGroup? = null
        FaceIndexStore(contextFor(file)).use { store ->
            val stored = scannedLibrary(store)
            val (mixed, next) = withMixedFact(stored)
            fact = mixed
            val generation = requireNotNull(commit(store, "epoch-A", stored.generation, next))
            assertNotEquals(stored.generation, generation)
            val reread = requireNotNull(store.peopleReview("epoch-A"))
            assertEquals(setOf(mixed), reread.clusters.reviews.mixedGroups)
            assertEquals(next.clusters.reviews, reread.clusters.reviews)
            assertEquals(stored.clusters.unknownClusters, reread.clusters.unknownClusters)
            assertEquals(1, count(store, "people_mixed_group"))
            assertEquals(4, count(store, "cluster_members")) // nothing regrouped
            // Naming another group commits through the reducer and keeps the fact.
            val stranger = reread.clusters.unknownClusters.single { it.members.size == 1 }
            val named = requireNotNull(reviewPeopleCluster(uiState("epoch-A", reread),
                PeopleReviewAction.NameCluster(stranger.id, ana, "Ana")))
            assertNotNull(commit(store, "epoch-A", reread.generation, named))
            assertEquals(1, count(store, "people_mixed_group"))
        }
        FaceIndexStore(contextFor(file)).use { store ->
            grant(store, "epoch-B", (1..4).map { media(it) })
            assertTrue(store.materializeClusters("epoch-B"))
            val restored = requireNotNull(store.peopleReview("epoch-B"))
            assertEquals(setOf(fact), restored.clusters.reviews.mixedGroups)
            assertTrue(fact!!.matches(restored.clusters.unknownClusters.single().members))
            assertEquals(mapOf(ana to "Ana"), restored.names)
            // Simulate a file written before HUB-1A: no people_mixed_group table.
            store.writableDatabase.execSQL("DROP TABLE people_mixed_group")
        }
        FaceIndexStore(contextFor(file)).use { store ->
            assertEquals(FaceIndexStore.SCHEMA_VERSION, store.readableDatabase.version)
            grant(store, "epoch-C", (1..4).map { media(it) })
            assertTrue(store.materializeClusters("epoch-C"))
            val older = requireNotNull(store.peopleReview("epoch-C"))
            assertTrue(older.clusters.reviews.mixedGroups.isEmpty())
            assertEquals(0, count(store, "people_mixed_group"))
            assertEquals(mapOf(ana to "Ana"), older.names) // no other fact lost
            assertEquals(1, count(store, "people_confirmed"))
            assertEquals(3, count(store, "cluster_members"))
            // The re-created table accepts the fact again.
            val (again, next) = withMixedFact(older)
            assertNotNull(store.commitPeopleReview("epoch-C", older.generation,
                next.clusters, next.names))
            assertEquals(setOf(again), requireNotNull(store.peopleReview("epoch-C"))
                .clusters.reviews.mixedGroups)
        }
    }

    /** HUB-1A (#210): the table refuses malformed fingerprints and follows its anchor face. */
    @Test fun mixedGroupRowsAreStrictAndCascadeWithTheAnchorFace() = withStore { store ->
        val stored = scannedLibrary(store)
        val (fact, next) = withMixedFact(stored)
        assertNotNull(commit(store, "epoch-A", stored.generation, next))
        val db = store.writableDatabase
        for (bad in listOf(fact.fingerprint.uppercase(), fact.fingerprint.dropLast(1),
            fact.fingerprint.dropLast(1) + "g")) {
            try {
                db.execSQL("INSERT INTO people_mixed_group(anchor_uid,fingerprint) VALUES(?,?)",
                    arrayOf(fact.anchor.localHex, bad))
                fail("A malformed fingerprint was stored: $bad")
            } catch (_: android.database.sqlite.SQLiteConstraintException) { }
        }
        try {
            db.execSQL("INSERT INTO people_mixed_group(anchor_uid,fingerprint) VALUES(?,?)",
                arrayOf("f".repeat(32), fact.fingerprint))
            fail("A fact for an unknown face was stored")
        } catch (_: android.database.sqlite.SQLiteConstraintException) { }
        assertEquals(1, count(store, "people_mixed_group"))
        // A rescan drops the anchor's embedding, and the fact goes with it.
        db.execSQL("DELETE FROM embeddings WHERE face_uid=?", arrayOf(fact.anchor.localHex))
        assertEquals(0, count(store, "people_mixed_group"))
    }

    /**
     * HUB-1A (#210): People backup carries mixed-group facts. Export writes
     * version 3 only when there are some; import restores a fact whose anchor
     * is a current face, skips one whose anchor is unknown, and a fact-free
     * backup stays version 2.
     */
    @Test fun peopleBackupExportsAndImportsMixedGroupFacts() = withStore { store ->
        val stored = scannedLibrary(store)
        val plain = NativePeopleNamesBackupCodec.encode(
            requireNotNull(store.exportNativeNamesSnapshot("epoch-A")))
        assertEquals(2, java.nio.ByteBuffer.wrap(plain, 26, 4).int)
        val (fact, next) = withMixedFact(stored)
        assertNotNull(commit(store, "epoch-A", stored.generation, next))
        val bytes = NativePeopleNamesBackupCodec.encode(
            requireNotNull(store.exportNativeNamesSnapshot("epoch-A")))
        assertEquals(3, java.nio.ByteBuffer.wrap(bytes, 26, 4).int)
        val snapshot = NativePeopleNamesBackupCodec.decode(bytes)
        assertEquals(setOf(fact.anchor.localHex to fact.fingerprint), snapshot.mixedGroups)
        store.writableDatabase.execSQL("DELETE FROM people_mixed_group")
        assertTrue(requireNotNull(store.peopleReview("epoch-A")).clusters.reviews.mixedGroups.isEmpty())
        val unknownAnchor = "f".repeat(32) to fact.fingerprint
        val result = store.importNativeNamesSnapshot("epoch-A",
            snapshot.copy(mixedGroups = snapshot.mixedGroups + unknownAnchor))
        assertEquals(1, result.applied)
        assertEquals(1, result.skipped)
        val restored = requireNotNull(store.peopleReview("epoch-A"))
        assertEquals(setOf(fact), restored.clusters.reviews.mixedGroups)
        assertEquals(stored.clusters.unknownClusters, restored.clusters.unknownClusters)
        // Importing the same backup again adds no duplicate row.
        store.importNativeNamesSnapshot("epoch-A", snapshot)
        assertEquals(1, count(store, "people_mixed_group"))
    }

    /**
     * HUB-1B (#211): "Not one person" through the review reducer is one
     * commit; it survives a restart, a stale commit writes nothing, and a
     * commit that fails half way leaves no fact and no other row behind.
     */
    @Test fun mixedGroupMarkIsOneAtomicCommitAndSurvivesRestart() = withFile { file ->
        FaceIndexStore(contextFor(file)).use { store ->
            val stored = scannedLibrary(store)
            val group = stored.clusters.unknownClusters.first { it.members.size == 3 }
            val ui = uiState("epoch-A", stored)
            val marked = requireNotNull(reviewPeopleCluster(ui,
                PeopleReviewAction.MarkMixedGroups(setOf(group.id))))
            assertEquals(stored.clusters.unknownClusters, marked.clusters.unknownClusters)

            // A failure inside the transaction rolls back every row of it.
            val stranger = stored.clusters.unknownClusters.single { it.members.size == 1 }
            val both = requireNotNull(reviewPeopleCluster(marked,
                PeopleReviewAction.NameCluster(stranger.id, ana, "Ana")))
            val db = store.writableDatabase
            db.execSQL("""CREATE TEMP TRIGGER hub1b_fail BEFORE INSERT ON people_mixed_group
                BEGIN SELECT RAISE(ABORT, 'synthetic failure'); END""")
            try {
                store.commitPeopleReview("epoch-A", stored.generation, both.clusters, both.names)
                fail("The failing commit was accepted")
            } catch (_: android.database.SQLException) { }
            db.execSQL("DROP TRIGGER hub1b_fail")
            assertEquals(0, count(store, "people_mixed_group"))
            assertEquals(0, count(store, "people_confirmed"))
            assertEquals(stored.generation, requireNotNull(store.peopleReview("epoch-A")).generation)

            // The plain mark commits; the same mark from a stale snapshot is refused.
            assertNotNull(commit(store, "epoch-A", stored.generation, marked))
            assertNull(commit(store, "epoch-A", stored.generation, marked))
            assertEquals(1, count(store, "people_mixed_group"))
            assertEquals(4, count(store, "cluster_members")) // nothing regrouped
        }
        FaceIndexStore(contextFor(file)).use { store ->
            grant(store, "epoch-B", (1..4).map { media(it) })
            assertTrue(store.materializeClusters("epoch-B"))
            val restored = requireNotNull(store.peopleReview("epoch-B"))
            val ui = uiState("epoch-B", restored)
            assertEquals(listOf(3), needsSplitting(ui).map { it.faces })
            assertEquals(0, samePersonQueue(ui).open)
        }
    }

    /**
     * HUB-1B (#211): a publication carries the mark when the group barely
     * changes (one face joins three: Jaccard 0.75) and clears it after a
     * substantial change (two more join four: Jaccard 0.67), in the same
     * transaction as the membership.
     */
    @Test fun publicationCarriesOrClearsTheMixedMarkByJaccard() = withStore { store ->
        val stored = scannedLibrary(store)
        val group = stored.clusters.unknownClusters.first { it.members.size == 3 }
        val marked = requireNotNull(reviewPeopleCluster(uiState("epoch-A", stored),
            PeopleReviewAction.MarkMixedGroups(setOf(group.id))))
        assertNotNull(commit(store, "epoch-A", stored.generation, marked))
        val axisOf: (String) -> Int = { if (it.endsWith("/4#photo")) 5 else 0 }

        grant(store, "epoch-B", (1..5).map { media(it) })
        scanAll(store, "epoch-B", axisOf = axisOf)
        assertTrue(store.materializeClusters("epoch-B"))
        val grown = requireNotNull(store.peopleReview("epoch-B"))
        val four = grown.clusters.unknownClusters.single { it.members.size == 4 }
        assertEquals(setOf(MixedGroup.of(four.members)), grown.clusters.reviews.mixedGroups)
        assertEquals(listOf(four.id), needsSplitting(uiState("epoch-B", grown)).map { it.cluster })
        assertEquals(1, count(store, "people_mixed_group"))

        grant(store, "epoch-C", (1..7).map { media(it) })
        scanAll(store, "epoch-C", axisOf = axisOf)
        assertTrue(store.materializeClusters("epoch-C"))
        val big = requireNotNull(store.peopleReview("epoch-C"))
        assertEquals(6, big.clusters.unknownClusters.maxOf { it.members.size })
        assertTrue(big.clusters.reviews.mixedGroups.isEmpty())
        assertEquals(0, count(store, "people_mixed_group"))
    }

    /** #434 part 2: the host's cheap generation read and the person album keys. */
    @Test fun personAlbumKeysAndGenerationFollowTheLiveEpoch() = withFile { file ->
        FaceIndexStore(contextFor(file)).use { store ->
            val stored = scannedLibrary(store)
            assertEquals(stored.generation, store.peopleReviewGeneration("epoch-A"))
            assertTrue(store.personMedia("epoch-A", ana).isEmpty())
            // #553: before naming, photo 1's one face is in a published unknown group.
            val before = store.photoFaces("epoch-A", media(1).key, media(1).revision).single()
            val group = stored.clusters.unknownClusters.first { it.members.size == 3 }
            assertEquals(group.id.anchor.localHex, before.clusterAnchor)
            assertNull(before.person)
            assertEquals(box, before.box)
            val generation = requireNotNull(
                commit(store, "epoch-A", stored.generation, nameBiggest("epoch-A", stored)))
            assertEquals(generation, store.peopleReviewGeneration("epoch-A"))
            assertEquals((1..3).map { media(it) }, store.personMedia("epoch-A", ana))
            assertEquals(listOf(media(1)), store.personMedia("epoch-A", ana, limit = 1))
            assertTrue(store.personMedia("epoch-A", PersonKey("person-nobody")).isEmpty())
            // #553: the named face reads its person and name, the stranger stays unnamed.
            val named = store.photoFaces("epoch-A", media(2).key, media(2).revision).single()
            assertEquals(Triple("person-ana", "Ana", null as String?),
                Triple(named.person, named.name, named.clusterAnchor))
            val stranger = store.photoFaces("epoch-A", media(4).key, media(4).revision).single()
            assertNull(stranger.person)
            assertEquals(stranger.nativeFaceUid, stranger.clusterAnchor)
            assertTrue(store.photoFaces("epoch-A", media(2).key, "generation:9").isEmpty())
            assertTrue(store.photoFaces("epoch-old", media(2).key, media(2).revision).isEmpty())
            // A stale or revoked epoch reads nothing.
            assertNull(store.peopleReviewGeneration("epoch-old"))
            assertTrue(store.personMedia("epoch-old", ana).isEmpty())
            store.invalidatePermissionScope()
            assertNull(store.peopleReviewGeneration("epoch-A"))
            assertTrue(store.personMedia("epoch-A", ana).isEmpty())
        }
        FaceIndexStore(contextFor(file)).use { store ->
            // Photo 2 was edited (new revision): its face is no longer processed,
            // so the album keeps photos 1 and 3 until the photo is scanned again.
            grant(store, "epoch-B", listOf(media(1), media(2, rev = 2), media(3), media(4)))
            assertEquals(listOf(media(1), media(3)), store.personMedia("epoch-B", ana))
            assertTrue(store.photoFaces("epoch-B", media(2).key, "generation:2").isEmpty())
        }
    }

    /**
     * #580: a later face the rule is sure about shows under the named person
     * without becoming a confirmed example; the store keeps it as a row of its
     * own, so a fresh grant reads the same.
     */
    @Test fun laterScanAddsASureFaceOnItsOwnAndConfirmedFacesAreNotPending() = withStore { store ->
        val stored = scannedLibrary(store)
        val named = nameBiggest("epoch-A", stored)
        assertNotNull(commit(store, "epoch-A", stored.generation, named))
        grant(store, "epoch-B", (1..5).map { media(it) })
        // #543: a new grant that only adds a photo prunes nothing, so the
        // generation stays clean and People is readable at once.
        assertNotNull(store.peopleReview("epoch-B"))
        assertTrue(store.materializeClusters("epoch-B"))
        // Re-publishing a clean grant reads confirmed faces as seed, not pending.
        assertEquals(1, count(store, "cluster_members"))
        assertEquals(3, count(store, "people_confirmed"))
        scanAll(store, "epoch-B") { 0 } // photo 5: same direction as Ana
        val after = requireNotNull(store.peopleReview("epoch-B"))
        assertEquals(3, after.clusters.reviews.confirmed.size)
        val newcomer = after.clusters.matched.keys.single()
        assertTrue(newcomer !in stored.clusters)
        assertEquals(ana, after.clusters.matched.getValue(newcomer).person)
        assertTrue(after.clusters.unknownClusters.none { newcomer in it.members })
        assertEquals(1, after.clusters.unknownClusters.size) // the stranger
        assertEquals(2, count(store, "cluster_members"))
        assertEquals(3, count(store, "people_confirmed"))
        // #580: the match is stored, so no reader needs cluster state.
        assertEquals(mapOf(newcomer.localHex to ana.value), storedMatches(store))
        assertMatchesStored(store, after)
        // People home counts it; the cover stays a confirmed face.
        val home = store.peopleHome("epoch-B")!!.people.getValue(ana)
        assertEquals(4, home.faceCount)
        assertTrue(home.coverFaceUid != newcomer.localHex)
        // The viewer's People row names it, and the person album holds its photo.
        val shown = store.photoFaces("epoch-B", media(5).key, media(5).revision).single()
        assertEquals(newcomer.localHex, shown.nativeFaceUid)
        assertEquals(ana.value, shown.person)
        assertEquals("Ana", shown.name)
        assertNull(shown.clusterAnchor)
        assertEquals((1..3).map { media(it) } + media(5), store.personMedia("epoch-B", ana))
        // Taking it out is a stored "not this person": it stays an unnamed face.
        val before = uiState("epoch-B", after)
        val out = PeopleReviewAction.SplitPerson(ana, setOf(newcomer))
        assertEquals(ReviewTally(ReviewTap.AUTO_TAKEN_OUT, 1), reviewTally(before, out))
        val split = requireNotNull(reviewPeopleCluster(before, out))
        assertNotNull(store.commitPeopleReview("epoch-B", after.generation, split.clusters,
            split.names, tally = reviewTally(before, out)))
        assertEquals(1, count(store, "people_rejected"))
        assertEquals(3, count(store, "people_confirmed"))
        assertEquals(TapCount(1, 1), store.peopleReviewTally("epoch-B")!![ReviewTap.AUTO_TAKEN_OUT])
        assertEquals(0, count(store, "people_matched"))
        assertMatchesStored(store, requireNotNull(store.peopleReview("epoch-B")))
        val takenOut = store.photoFaces("epoch-B", media(5).key, media(5).revision).single()
        assertNull(takenOut.person)
        assertEquals((1..3).map { media(it) }, store.personMedia("epoch-B", ana))
        assertEquals(3, store.peopleHome("epoch-B")!!.people.getValue(ana).faceCount)
        // Undo puts the match back, and the stored rows follow.
        val undone = requireNotNull(reviewPeopleCluster(split, PeopleReviewAction.Undo))
        assertNotNull(store.commitPeopleReview("epoch-B",
            requireNotNull(store.peopleReviewGeneration("epoch-B")), undone.clusters, undone.names,
            tally = reviewTally(split, PeopleReviewAction.Undo)))
        val back = requireNotNull(store.peopleReview("epoch-B"))
        assertEquals(setOf(newcomer), back.clusters.matched.keys)
        assertMatchesStored(store, back)
        assertEquals(ana.value, store.photoFaces("epoch-B", media(5).key, media(5).revision)
            .single().person)
        assertEquals(4, store.peopleHome("epoch-B")!!.people.getValue(ana).faceCount)
        // Take it out again for the regroup below.
        val again = requireNotNull(reviewPeopleCluster(uiState("epoch-B", back), out))
        assertNotNull(store.commitPeopleReview("epoch-B", back.generation, again.clusters,
            again.names))
        assertMatchesStored(store, requireNotNull(store.peopleReview("epoch-B")))
        grant(store, "epoch-C", (1..5).map { media(it) })
        assertTrue(store.materializeClusters("epoch-C"))
        val later = requireNotNull(store.peopleReview("epoch-C"))
        assertTrue(later.clusters.matched.isEmpty())
        assertEquals(2, later.clusters.unknownClusters.size)
        assertMatchesStored(store, later)
    }

    /**
     * #580: a file from before `people_matched` (or one an older build wrote
     * to after) opens, waits for one publication from stored vectors, and
     * then holds exactly the published matches; a current file needs none.
     */
    @Test fun olderFileFillsStoredMatchesAtTheNextPublication() = withFile { file ->
        var newcomer = ""
        FaceIndexStore(contextFor(file)).use { store ->
            val stored = scannedLibrary(store)
            assertNotNull(commit(store, "epoch-A", stored.generation, nameBiggest("epoch-A", stored)))
            grant(store, "epoch-B", (1..5).map { media(it) })
            scanAll(store, "epoch-B") { if (it.endsWith("/4#photo")) 5 else 0 }
            newcomer = requireNotNull(store.peopleReview("epoch-B")).clusters.matched.keys
                .single().localHex
            // As a build from before the table left the file.
            store.writableDatabase.execSQL("DROP TABLE people_matched")
            store.writableDatabase.execSQL("DROP TABLE people_matched_generation")
        }
        FaceIndexStore(contextFor(file)).use { store ->
            assertEquals(0, count(store, "people_matched"))
            grant(store, "epoch-C", (1..5).map { media(it) })
            assertNull(store.peopleReview("epoch-C")) // waits for the fill
            // Before the fill: no wrong name, confirmed photos only, no stale count.
            assertNull(store.photoFaces("epoch-C", media(5).key, media(5).revision).single().person)
            assertEquals((1..3).map { media(it) }, store.personMedia("epoch-C", ana))
            assertNull(store.peopleHome("epoch-C"))
            assertTrue(store.regroupPending("epoch-C"))
            val members = count(store, "cluster_members")
            assertTrue(store.materializeClusters("epoch-C"))
            val filled = requireNotNull(store.peopleReview("epoch-C"))
            assertEquals(mapOf(newcomer to ana.value), storedMatches(store))
            assertMatchesStored(store, filled)
            assertEquals(members, count(store, "cluster_members")) // no face placed anew
            assertEquals(4, store.peopleHome("epoch-C")!!.people.getValue(ana).faceCount)
            // As an older build left it after a later commit: a wrong row, another revision.
            val stranger = store.photoFaces("epoch-C", media(4).key, media(4).revision)
                .single().nativeFaceUid
            store.writableDatabase.execSQL(
                "INSERT INTO people_matched(face_uid,person_key) VALUES(?,?)",
                arrayOf<Any>(stranger, ana.value))
            store.writableDatabase.execSQL(
                "UPDATE people_matched_generation SET revision=-1 WHERE singleton=1")
        }
        FaceIndexStore(contextFor(file)).use { store ->
            grant(store, "epoch-D", (1..5).map { media(it) })
            assertTrue(store.regroupPending("epoch-D"))
            assertTrue(store.materializeClusters("epoch-D"))
            assertEquals(mapOf(newcomer to ana.value), storedMatches(store))
            assertMatchesStored(store, requireNotNull(store.peopleReview("epoch-D")))
        }
        // Current rows: the next open publishes nothing and People reads at once.
        FaceIndexStore(contextFor(file)).use { store ->
            grant(store, "epoch-E", (1..5).map { media(it) })
            assertFalse(store.regroupPending("epoch-E"))
            assertNotNull(store.peopleReview("epoch-E"))
        }
    }

    private fun dirty(store: FaceIndexStore): Boolean =
        store.readableDatabase.rawQuery("SELECT dirty FROM cluster_generation WHERE singleton=1",
            null).use { check(it.moveToFirst()); it.getInt(0) == 1 }
    private fun photo(key: String): Int = Regex("/(\\d+)#").find(key)!!.groupValues[1].toInt()
    private fun faceOf(store: FaceIndexStore, epoch: String, n: Int) =
        NativeFaceObservationId(store.embeddingRecords(epoch, media(n).key).single().nativeFaceUid)

    /**
     * #178: real grant-scoped SQLite, not prefilled sort statistics. Two faces
     * of one video count once even across confirmed and matched identity rows;
     * dates, source revisions, and permission epochs constrain the result.
     */
    @Test fun peopleSortReadsDistinctCurrentMediaAndAppearanceDates() = withStore { store ->
        val rows = (1..6).map { n ->
            if (n == 2) IndexedMedia("content://synthetic/primary/video/2#video",
                "generation:1") else media(n)
        }
        val dates = longArrayOf(100L, 900L, 0L, 300L, 400L, 0L)
        store.beginSnapshot("sort-A")
        store.stageBatch("sort-A", rows, dates)
        store.commitSnapshot("sort-A", "detector-1", model)
        var now = 1_000L
        while (true) {
            val lease = store.claim("sort-A", now++) ?: break
            val n = photo(lease.media.key)
            val boxes = if (n == 2) listOf(box,
                IndexedFaceBox(0.55f, 0.2f, 0.9f, 0.8f)) else listOf(box)
            // The video has one confirmed-looking face (axis 0) and a
            // separate unknown face (axis 9), in different keyframes.
            val axes = when (n) {
                2 -> listOf(0, 9)
                1, 3 -> listOf(0)
                4, 5 -> listOf(5)
                else -> listOf(12)
            }
            assertTrue(store.completeEmbeddings(lease, boxes,
                axes.map(::vector), model,
                if (n == 2) listOf(100L, 200L) else emptyList()))
        }
        assertTrue(store.materializeClusters("sort-A"))
        val first = requireNotNull(store.peopleReview("sort-A"))
        val ada = PersonKey("sort-ada")
        val ben = PersonKey("sort-ben")
        val adaCluster = first.clusters.unknownClusters.first {
            faceOf(store, "sort-A", 1) in it.members
        }
        val namedAda = requireNotNull(reviewPeopleCluster(uiState("sort-A", first),
            PeopleReviewAction.NameCluster(adaCluster.id, ada, "Ada")))
        assertNotNull(commit(store, "sort-A", first.generation, namedAda))
        val next = requireNotNull(store.peopleReview("sort-A"))
        val benCluster = next.clusters.unknownClusters.first {
            faceOf(store, "sort-A", 4) in it.members
        }
        val namedBen = requireNotNull(reviewPeopleCluster(uiState("sort-A", next),
            PeopleReviewAction.NameCluster(benCluster.id, ben, "Ben")))
        assertNotNull(commit(store, "sort-A", next.generation, namedBen))

        // Synthetic confirmed+matched overlap: Ada owns frame 0 of video 2;
        // the other frame is still an unknown cluster member. Assign that
        // member as a match to Ada. UNION must count the video only once.
        val db = store.writableDatabase
        val secondVideoFace = db.rawQuery(
            "SELECT face_uid FROM faces WHERE media_key=? AND ordinal=1",
            arrayOf(rows[1].key)
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getString(0)
        }
        assertEquals(1, db.rawQuery(
            "SELECT COUNT(*) FROM cluster_members WHERE face_uid=?",
            arrayOf(secondVideoFace)
        ).use { cursor -> check(cursor.moveToFirst()); cursor.getInt(0) })
        db.execSQL("INSERT OR REPLACE INTO people_matched(face_uid,person_key) VALUES(?,?)",
            arrayOf(secondVideoFace, ada.value))
        // A matched-only photo must add one media item. Without this row an
        // aggregate that ignores people_matched would falsely pass the video
        // overlap assertion above.
        val matchedOnlyPhoto = faceOf(store, "sort-A", 6).localHex
        assertEquals(1, db.rawQuery(
            "SELECT COUNT(*) FROM cluster_members WHERE face_uid=?",
            arrayOf(matchedOnlyPhoto)
        ).use { cursor -> check(cursor.moveToFirst()); cursor.getInt(0) })
        db.execSQL("INSERT OR REPLACE INTO people_matched(face_uid,person_key) VALUES(?,?)",
            arrayOf(matchedOnlyPhoto, ada.value))
        assertTrue(count(store, "people_matched") >= 2)
        val home = requireNotNull(store.peopleHome("sort-A"))
        assertEquals(setOf(ada, ben), home.people.keys)
        assertEquals(4, home.people.getValue(ada).mediaCount)
        assertEquals(3, home.people.getValue(ada).photoCount)
        assertEquals(1, home.people.getValue(ada).videoCount)
        assertEquals(2, home.people.getValue(ben).mediaCount)
        assertEquals(2, home.people.getValue(ben).photoCount)
        assertEquals(0, home.people.getValue(ben).videoCount)
        for (summary in home.people.values) {
            assertEquals(summary.mediaCount, summary.photoCount + summary.videoCount)
        }
        assertEquals(100L, home.people.getValue(ada).firstAppearanceMs)
        assertEquals(900L, home.people.getValue(ada).mostRecentAppearanceMs)
        assertEquals(300L, home.people.getValue(ben).firstAppearanceMs)
        assertEquals(400L, home.people.getValue(ben).mostRecentAppearanceMs)
        assertTrue(home.people.getValue(ada).faceCount >= 3)

        fun order(key: nl.atlas.gallery.featurepeopleui.PeopleSortKey,
                  descending: Boolean): List<PersonKey> {
            val byIndex = home.people.keys.toList()
            val keyed = home.people.entries.mapIndexed { index, (_, summary) ->
                nl.atlas.gallery.featurepeopleui.PeopleSortEntry(index, summary.name,
                    nl.atlas.gallery.featurepeopleui.PeopleSortStats(summary.mediaCount,
                        summary.firstAppearanceMs, summary.mostRecentAppearanceMs))
            }
            return nl.atlas.gallery.featurepeopleui.orderPeopleEntries(keyed,
                nl.atlas.gallery.featurepeopleui.PeopleSortChoice(key, descending))
                .map { byIndex[it.id] }
        }
        val mediaCount = nl.atlas.gallery.featurepeopleui.PeopleSortKey.MEDIA_COUNT
        val name = nl.atlas.gallery.featurepeopleui.PeopleSortKey.NAME
        val recent = nl.atlas.gallery.featurepeopleui.PeopleSortKey.MOST_RECENT
        val firstDate = nl.atlas.gallery.featurepeopleui.PeopleSortKey.FIRST_APPEARANCE
        val random = nl.atlas.gallery.featurepeopleui.PeopleSortKey.RANDOM
        assertEquals(listOf(ada, ben), order(mediaCount, true))
        assertEquals(listOf(ben, ada), order(mediaCount, false))
        assertEquals(listOf(ada, ben), order(name, false))
        assertEquals(listOf(ben, ada), order(name, true))
        assertEquals(listOf(ada, ben), order(recent, true))
        assertEquals(listOf(ben, ada), order(recent, false))
        assertEquals(listOf(ben, ada), order(firstDate, true))
        assertEquals(listOf(ada, ben), order(firstDate, false))
        assertEquals(order(random, false).reversed(), order(random, true))

        // An entirely undated identity has no invented zero-epoch date.
        val unreviewed = requireNotNull(store.peopleReview("sort-A"))
        val cid = PersonKey("sort-cid")
        val cidCluster = unreviewed.clusters.unknownClusters.first {
            faceOf(store, "sort-A", 6) in it.members
        }
        val namedCid = requireNotNull(reviewPeopleCluster(uiState("sort-A", unreviewed),
            PeopleReviewAction.NameCluster(cidCluster.id, cid, "Cid")))
        assertNotNull(commit(store, "sort-A", unreviewed.generation, namedCid))
        val datedAndUndated = requireNotNull(store.peopleHome("sort-A"))
        assertEquals(1, datedAndUndated.people.getValue(cid).mediaCount)
        assertNull(datedAndUndated.people.getValue(cid).firstAppearanceMs)
        assertNull(datedAndUndated.people.getValue(cid).mostRecentAppearanceMs)
        val orderedPeople = datedAndUndated.people.entries.mapIndexed { index, (_, summary) ->
            nl.atlas.gallery.featurepeopleui.PeopleSortEntry(index, summary.name,
                nl.atlas.gallery.featurepeopleui.PeopleSortStats(summary.mediaCount,
                    summary.firstAppearanceMs, summary.mostRecentAppearanceMs))
        }
        val peopleKeys = datedAndUndated.people.keys.toList()
        for (sortKey in listOf(nl.atlas.gallery.featurepeopleui.PeopleSortKey.FIRST_APPEARANCE,
                nl.atlas.gallery.featurepeopleui.PeopleSortKey.MOST_RECENT)) {
            for (descending in listOf(false, true)) {
                val ordered = nl.atlas.gallery.featurepeopleui.orderPeopleEntries(
                    orderedPeople, nl.atlas.gallery.featurepeopleui.PeopleSortChoice(
                        sortKey, descending))
                assertEquals(cid, peopleKeys[ordered.last().id])
            }
        }

        // The previous epoch is not a permission to read. An edited source
        // removes its old observation while a fresh grant keeps others.
        store.beginSnapshot("sort-B")
        store.stageBatch("sort-B", rows.map {
            if (it.key == rows[1].key) it.copy(revision = "generation:2") else it
        }, dates)
        store.commitSnapshot("sort-B", "detector-1", model)
        assertNull(store.peopleHome("sort-A"))
        val refreshed = requireNotNull(store.peopleHome("sort-B"))
        assertEquals(2, refreshed.people.getValue(ada).mediaCount)
        assertEquals(2, refreshed.people.getValue(ada).photoCount)
        assertEquals(0, refreshed.people.getValue(ada).videoCount)
        store.invalidatePermissionScope()
        assertNull(store.peopleHome("sort-B"))
    }

    /**
     * #178 PERF: pre-seeded synthetic People-home rows isolate the 500-person
     * indexed statistics read path. Other tests exercise real identity commits.
     * No real-person data is present, and no UI/main-thread call occurs here.
     */
    @Test fun peopleHome500PersonStatisticsReadRemainsBounded() = withStore { store ->
        val epoch = "sort-perf"
        val first = scannedLibrary(store, epoch)
        val named = nameBiggest(epoch, first, PersonKey("perf-000"), "Perf 000")
        assertNotNull(commit(store, epoch, first.generation, named))
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            for (i in 1 until 500) {
                val key = "perf-" + i.toString().padStart(3, '0')
                db.execSQL("""INSERT INTO people_home(person_key,name,face_count,cover_uid)
                    VALUES(?,?,1,?)""", arrayOf(key, "Perf $i", "synthetic-cover"))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        // Both person-key lookup arms are indexed, so 500 independent people
        // must not force a full-catalog scan. Time cap is deliberately generous
        // for GitHub-hosted Android emulators (not a production benchmark).
        val indexes = db.rawQuery("""SELECT name FROM sqlite_master WHERE
            type='index' AND name IN ('people_confirmed_person','people_matched_person')""",
            null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
        assertEquals(setOf("people_confirmed_person", "people_matched_person"), indexes)
        val started = android.os.SystemClock.elapsedRealtime()
        val home = requireNotNull(store.peopleHome(epoch))
        val elapsed = android.os.SystemClock.elapsedRealtime() - started
        assertEquals(500, home.people.size)
        assertEquals(0, home.people.getValue(PersonKey("perf-499")).mediaCount)
        assertTrue("500 indexed People queries took ${elapsed}ms", elapsed < 45_000L)
    }

    /**
     * #39: while a scan adds faces (the generation is dirty until the next
     * publication), People keeps serving the last published people and
     * groups, and a review commits against that snapshot.
     */
    @Test fun lastPublishedPeopleStayServedAndReviewableWhileNewFacesWait() = withStore { store ->
        // Photos 1..3: one person, named Ana; photos 4..6: an unnamed group of three.
        grant(store, "epoch-A", (1..6).map { media(it) })
        scanAll(store, "epoch-A") { if (photo(it) <= 3) 0 else 5 }
        val stored = requireNotNull(store.peopleReview("epoch-A"))
        val anaGroup = stored.clusters.unknownClusters.single { faceOf(store, "epoch-A", 1) in it.members }
        val named = requireNotNull(reviewPeopleCluster(uiState("epoch-A", stored),
            PeopleReviewAction.NameCluster(anaGroup.id, ana, "Ana")))
        val published = requireNotNull(commit(store, "epoch-A", stored.generation, named))
        val group = requireNotNull(store.peopleHome("epoch-A")).unnamed.single()
        assertEquals(3, group.faceCount)

        // A later grant adds photo 7; the scan embeds its face, no publication yet.
        grant(store, "epoch-B", (1..7).map { media(it) })
        val lease = requireNotNull(store.claim("epoch-B", 5_000))
        assertEquals(media(7).key, lease.media.key)
        assertTrue(store.completeEmbeddings(lease, listOf(box), listOf(vector(9)), model))
        assertTrue("a new face leaves the generation dirty", dirty(store))
        val pending = faceOf(store, "epoch-B", 7)

        assertEquals(published, store.peopleReviewGeneration("epoch-B"))
        val home = requireNotNull(store.peopleHome("epoch-B")) { "People home is served during a scan" }
        assertEquals(published, home.generation)
        assertEquals(StoredPersonSummary("Ana", 3, home.people.getValue(ana).coverFaceUid,
            mediaCount = 3, firstAppearanceMs = null, mostRecentAppearanceMs = null),
            home.people.getValue(ana))
        assertEquals(listOf(group), home.unnamed)
        val review = requireNotNull(store.peopleReview("epoch-B")) {
            "the person page is served during a scan" }
        assertEquals(published, review.generation)
        assertFalse("a pending face is not in the published snapshot", pending in review.clusters)
        assertEquals(3, review.clusters.reviews.confirmed.size)
        assertEquals(mapOf(ana to "Ana"), review.names)
        assertNotNull(store.personMatchInputs("epoch-B"))

        // A review computed from that snapshot commits while the face waits.
        val bo = PersonKey("person-bo")
        val second = requireNotNull(reviewPeopleCluster(uiState("epoch-B", review),
            PeopleReviewAction.NameCluster(review.clusters.unknownClusters.single().id, bo, "Bo")))
        val reviewed = requireNotNull(commit(store, "epoch-B", review.generation, second)) {
            "reviews are allowed while new faces wait" }
        assertTrue("the commit publishes no pending face", dirty(store))
        assertNull(commit(store, "epoch-B", review.generation, second)) // stale replay
        val homeAfterReview = requireNotNull(store.peopleHome("epoch-B"))
        assertEquals(reviewed, homeAfterReview.generation)
        assertEquals(mapOf(ana to "Ana", bo to "Bo"),
            homeAfterReview.people.mapValues { it.value.name })
        assertTrue(homeAfterReview.unnamed.isEmpty())

        // The next publication places the new face and keeps both names.
        assertTrue(store.materializeClusters("epoch-B"))
        assertFalse(dirty(store))
        val after = requireNotNull(store.peopleReview("epoch-B"))
        assertNotEquals(reviewed, after.generation)
        assertTrue(pending in after.clusters)
        assertEquals(mapOf(ana to "Ana", bo to "Bo"), after.names)
        assertEquals(6, after.clusters.reviews.confirmed.size)
        assertMatchesStored(store, after)
    }

    @Test fun staleGenerationRevokedEpochAndDirtyClustersRefuseCommit() = withStore { store ->
        val stored = scannedLibrary(store)
        val named = nameBiggest("epoch-A", stored)
        assertNull(commit(store, "epoch-A", "people-review:999", named))
        assertNull(commit(store, "epoch-B", stored.generation, named))
        val committed = requireNotNull(commit(store, "epoch-A", stored.generation, named))
        // The same command replayed against its old snapshot is refused.
        assertNull(commit(store, "epoch-A", stored.generation, named))
        // A second review computed from the committed snapshot is accepted.
        val reread = requireNotNull(store.peopleReview("epoch-A"))
        val stranger = reread.clusters.unknownClusters.single()
        val second = requireNotNull(reviewPeopleCluster(uiState("epoch-A", reread),
            PeopleReviewAction.NameCluster(stranger.id, PersonKey("person-bo"), "Bo")))
        // A new grant that edits a photo removes its face (the stranger) and
        // makes clusters dirty. #39: People is still served without that face,
        // under a new generation, so the snapshot that held it cannot commit.
        grant(store, "epoch-B", (1..5).map { if (it == 4) media(4, rev = 2) else media(it) })
        assertTrue(dirty(store))
        val served = requireNotNull(store.peopleReview("epoch-B"))
        assertNotEquals(committed, served.generation)
        assertEquals(served.generation, store.peopleReviewGeneration("epoch-B"))
        assertTrue(served.clusters.unknownClusters.isEmpty())
        assertEquals(3, requireNotNull(store.peopleHome("epoch-B")).people.getValue(ana).faceCount)
        assertNull(commit(store, "epoch-B", committed, second))
        assertNull(commit(store, "epoch-A", committed, second)) // superseded epoch
        scanAll(store, "epoch-B") { 9 }
        val fresh = requireNotNull(store.peopleReview("epoch-B"))
        assertNotEquals(served.generation, fresh.generation) // publication advanced it
        assertNull(commit(store, "epoch-B", committed, second))
        assertTrue(fresh.names.keys == setOf(ana))
        // Revocation hides names and facts and refuses writes.
        store.invalidatePermissionScope()
        assertNull(store.peopleReview("epoch-B"))
        assertNull(store.clusterState("epoch-B"))
        assertNull(commit(store, "epoch-B", fresh.generation,
            uiState("epoch-B", fresh)))
        assertEquals(1, count(store, "people_names"))
    }

    @Test fun sourceChangeDropsFactsForOldObservationsAndModelBumpClearsNames() = withStore { store ->
        val stored = scannedLibrary(store)
        val named = nameBiggest("epoch-A", stored)
        // Split off photo 2's face, never photo 1's: members are sorted by random
        // observation UIDs, so members.first() picked photo 1 a third of the time,
        // and then the photo 1 edit below invalidated no confirmation at all.
        val split = faceOf(store, "epoch-A", 2)
        assertTrue(stored.clusters.unknownClusters.any { it.members.size == 3 && split in it.members })
        // Split-off barrier and a rejection, so every v3 table holds rows.
        val withBarrier = requireNotNull(reviewPeopleCluster(named,
            PeopleReviewAction.SplitPerson(ana, setOf(split))))
        assertNotNull(commit(store, "epoch-A", stored.generation, withBarrier))
        assertEquals(2, count(store, "people_confirmed"))
        assertEquals(2, count(store, "people_cannot_link"))
        assertEquals(1, count(store, "people_rejected"))

        val oldUid = store.embeddingRecords("epoch-A", media(1).key).single().nativeFaceUid
        val oldId = NativeFaceObservationId(oldUid)
        assertTrue(oldId in withBarrier.clusters.reviews.confirmed)
        // Photo 1 edited: its observation is rescanned under a new ID.
        val changed = listOf(media(1, rev = 2)) + (2..4).map { media(it) }
        grant(store, "epoch-B", changed)
        scanAll(store, "epoch-B") { if (it.endsWith("/4#photo")) 5 else 0 }
        val after = requireNotNull(store.peopleReview("epoch-B"))
        val facts = after.clusters.reviews
        // The edited photo 1 lost its confirmation; photo 3 remains the sole
        // source-matched, explicitly named face before any model migration.
        assertEquals(1, count(store, "people_confirmed"))
        assertEquals(mapOf(faceOf(store, "epoch-B", 3) to ana), facts.confirmed)
        assertFalse(oldId in after.clusters)
        assertFalse(oldId in facts.confirmed)
        assertTrue(facts.rejectedPeople.none { it.observation == oldId })
        assertTrue(facts.cannotLink.none { it.first == oldId || it.second == oldId })
        assertTrue(after.clusters.reviews.confirmed.keys.all { it in after.clusters })
        assertTrue(after.clusters.reviews.cannotLink.all {
            it.first in after.clusters && it.second in after.clusters })
        assertEquals(mapOf(ana to "Ana"), after.names) // other photos still name Ana

        // #48: a model change invalidates old vectors but never erases typed names.
        grant(store, "epoch-C", changed, embedder = "$model-vNext")
        assertEquals(0, count(store, "embeddings"))
        assertEquals(0, count(store, "people_confirmed"))
        assertEquals(0, count(store, "people_cannot_link"))
        assertEquals(0, count(store, "people_rejected"))
        assertEquals(1, count(store, "people_names"))
        scanAll(store, "epoch-C", embedder = "$model-vNext") { 0 }
        val bumped = requireNotNull(store.peopleReview("epoch-C"))
        assertEquals(mapOf(ana to "Ana"), bumped.names)
        // The earlier source edit invalidated one of the two confirmations.
        // Only the remaining source-matched face may survive the model bump.
        assertEquals(1, bumped.clusters.reviews.confirmed.size)
        // A new model must recover only photo 3's exact source/box match,
        // never the edited photo 1 or the explicitly split photo 2.
        assertEquals(mapOf(faceOf(store, "epoch-C", 3) to ana),
            bumped.clusters.reviews.confirmed)
        assertTrue(bumped.clusters.reviews.confirmed.keys.none { it == oldId })
        assertEquals(0, count(store, "people_cannot_link"))
        assertEquals(0, count(store, "people_rejected"))
    }

    /** #48: only exact source + detector + box continuity can restore a confirmation. */
    @Test fun modelBumpKeepsNamesButDoesNotCarryChangedFaceBox() = withStore { store ->
        val original = scannedLibrary(store)
        val named = nameBiggest("epoch-A", original)
        assertNotNull(commit(store, "epoch-A", original.generation, named))
        val oldConfirmed = store.peopleReview("epoch-A")!!.clusters.reviews.confirmed.keys
        assertEquals(3, oldConfirmed.size)

        grant(store, "epoch-B", (1..4).map { media(it) }, embedder = "$model-v2")
        // The untouched user names survive immediately; old vectors and facts do not.
        assertEquals(1, count(store, "people_names"))
        assertEquals(0, count(store, "embeddings"))
        assertEquals(0, count(store, "people_confirmed"))
        var now = 1000L
        while (true) {
            val lease = store.claim("epoch-B", now++) ?: break
            val isChanged = lease.media.key == media(1).key
            val nextBox = if (isChanged) IndexedFaceBox(0.15f, 0.2f, 0.5f, 0.8f) else box
            assertTrue(store.completeEmbeddings(lease, listOf(nextBox),
                listOf(vector(0)), "$model-v2"))
        }
        assertTrue(store.materializeClusters("epoch-B"))
        val restored = requireNotNull(store.peopleReview("epoch-B"))
        assertEquals(mapOf(ana to "Ana"), restored.names)
        assertEquals(2, restored.clusters.reviews.confirmed.size)
        assertTrue(restored.clusters.reviews.confirmed.keys.none { it in oldConfirmed })
    }

    @Test fun suppressedFactWriteRollsBackWholeReview() = withStore { store ->
        val stored = scannedLibrary(store)
        val named = nameBiggest("epoch-A", stored)
        store.writableDatabase.execSQL("""CREATE TRIGGER suppress_people_name
            BEFORE INSERT ON people_names BEGIN SELECT RAISE(IGNORE); END""")
        try {
            commit(store, "epoch-A", stored.generation, named)
            fail("A suppressed name write was reported as saved")
        } catch (_: IllegalStateException) { }
        store.writableDatabase.execSQL("DROP TRIGGER suppress_people_name")
        val unchanged = requireNotNull(store.peopleReview("epoch-A"))
        assertEquals(stored.generation, unchanged.generation)
        assertTrue(unchanged.clusters.reviews.confirmed.isEmpty())
        assertEquals(0, count(store, "people_confirmed"))
        assertEquals(4, count(store, "cluster_members"))
        assertNotNull(commit(store, "epoch-A", stored.generation, named))
    }

    @Test fun inconsistentCommandsAreRejectedBeforeAnyWrite() = withStore { store ->
        val stored = scannedLibrary(store)
        val named = nameBiggest("epoch-A", stored)
        for (badNames in listOf(emptyMap(), mapOf(ana to " Ana"), mapOf(ana to "A\u0000"))) {
            try {
                store.commitPeopleReview("epoch-A", stored.generation, named.clusters, badNames)
                fail("Inconsistent names were accepted: $badNames")
            } catch (_: IllegalArgumentException) { }
        }
        assertEquals(stored.generation, store.peopleReview("epoch-A")?.generation)
        assertEquals(0, count(store, "people_names"))
    }

    @Test fun realSqliteV2UpgradeKeepsVectorsAndMembershipAndAddsEmptyReview() = withFile { file ->
        val uid = "000000000000000000000000000000cd"
        val a = media(1)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            // The v2 schema as shipped before #434 (tables and columns only).
            old.execSQL("""CREATE TABLE control(
                singleton INTEGER PRIMARY KEY CHECK(singleton=1),
                active_epoch TEXT, staging_epoch TEXT, detector_version TEXT,
                embedder_version TEXT, staged_count INTEGER NOT NULL DEFAULT 0)""")
            old.execSQL("""INSERT INTO control(singleton,active_epoch,detector_version,embedder_version)
                VALUES(1,'epoch-v2','detector-1',?)""", arrayOf(model))
            old.execSQL("CREATE TABLE epoch_history(epoch TEXT PRIMARY KEY NOT NULL)")
            old.execSQL("INSERT INTO epoch_history(epoch) VALUES('epoch-v2')")
            old.execSQL("""CREATE TABLE catalog(
                media_key TEXT PRIMARY KEY NOT NULL,
                revision TEXT NOT NULL, detector_version TEXT NOT NULL,
                state TEXT NOT NULL CHECK(state IN ('queued','running','processed','failed')),
                attempts INTEGER NOT NULL DEFAULT 0,
                lease TEXT, lease_epoch TEXT, lease_deadline INTEGER)""")
            old.execSQL("""CREATE TABLE faces(
                media_key TEXT NOT NULL REFERENCES catalog(media_key) ON DELETE CASCADE,
                ordinal INTEGER NOT NULL, face_uid TEXT NOT NULL UNIQUE CHECK(length(face_uid)=32),
                l REAL NOT NULL, t REAL NOT NULL, r REAL NOT NULL, b REAL NOT NULL,
                PRIMARY KEY(media_key,ordinal))""")
            old.execSQL("""CREATE TABLE face_reviews(
                media_key TEXT NOT NULL, ordinal INTEGER NOT NULL,
                decision TEXT NOT NULL CHECK(decision IN ('LATER','NOT_A_FACE')),
                PRIMARY KEY(media_key,ordinal),
                FOREIGN KEY(media_key,ordinal) REFERENCES faces(media_key,ordinal)
                    ON DELETE CASCADE)""")
            old.execSQL("CREATE TABLE stage(media_key TEXT PRIMARY KEY NOT NULL, revision TEXT NOT NULL)")
            old.execSQL("""CREATE TABLE embeddings(
                face_uid TEXT PRIMARY KEY NOT NULL REFERENCES faces(face_uid) ON DELETE CASCADE,
                source_revision TEXT NOT NULL, model_version TEXT NOT NULL, vector BLOB NOT NULL)""")
            old.execSQL("""CREATE TABLE cluster_members(
                face_uid TEXT PRIMARY KEY NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
                anchor_uid TEXT NOT NULL)""")
            old.execSQL("""CREATE TABLE cluster_generation(
                singleton INTEGER PRIMARY KEY CHECK(singleton=1),
                dirty INTEGER NOT NULL CHECK(dirty IN (0,1)) DEFAULT 0,
                pending INTEGER NOT NULL DEFAULT 0,
                published INTEGER NOT NULL DEFAULT 0)""")
            old.execSQL("INSERT INTO cluster_generation(singleton,dirty,published) VALUES(1,0,1)")
            old.execSQL("""INSERT INTO catalog(media_key,revision,detector_version,state)
                VALUES(?,?,'detector-1','processed')""", arrayOf(a.key, a.revision))
            old.execSQL("""INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b)
                VALUES(?,0,?,0.1,0.2,0.5,0.8)""", arrayOf(a.key, uid))
            old.execSQL("""INSERT INTO face_reviews(media_key,ordinal,decision)
                VALUES(?,0,'LATER')""", arrayOf(a.key))
            old.execSQL("""INSERT INTO embeddings(face_uid,source_revision,model_version,vector)
                VALUES(?,?,?,?)""", arrayOf<Any>(uid, a.revision, model,
                nl.atlas.gallery.featurepersistence.FaceEmbeddingVectorCodec.encode(vector(0))))
            old.execSQL("INSERT INTO cluster_members(face_uid,anchor_uid) VALUES(?,?)",
                arrayOf(uid, uid))
            old.version = 2
        }
        FaceIndexStore(contextFor(file)).use { store ->
            assertEquals(FaceIndexStore.SCHEMA_VERSION, store.readableDatabase.version)
            assertNull(store.peopleReview("epoch-v2")) // reopen is never a grant
            grant(store, "epoch-v3", listOf(a))
            assertEquals(1, count(store, "embeddings"))
            assertTrue(store.materializeClusters("epoch-v3"))
            val upgraded = requireNotNull(store.peopleReview("epoch-v3"))
            assertEquals(listOf(NativeFaceObservationId(uid)),
                upgraded.clusters.unknownClusters.single().members)
            assertTrue(upgraded.names.isEmpty())
            assertTrue(upgraded.clusters.reviews.confirmed.isEmpty())
            assertEquals("LATER", store.reviewObservationState("epoch-v3", uid))
            // The upgraded store accepts a durable review straight away.
            val named = requireNotNull(reviewPeopleCluster(uiState("epoch-v3", upgraded),
                PeopleReviewAction.NameCluster(upgraded.clusters.unknownClusters.single().id,
                    ana, "Ana")))
            assertNotNull(commit(store, "epoch-v3", upgraded.generation, named))
            assertEquals(mapOf(ana to "Ana"), store.peopleReview("epoch-v3")?.names)
        }
    }
    /**
     * #1750: real SQLite journal survives cold review reads; an exact two-face
     * inverse restores all confirmed counts and its tally once. A later write
     * or duplicate token cannot apply an older inverse.
     */
    @Test fun durableUndoRestoresExactlyOneCommittedMutation() = withStore { store ->
        val epoch = "undo-epoch"
        val first = scannedLibrary(store, epoch)
        val named = nameBiggest(epoch, first)
        val namedGeneration = requireNotNull(store.commitPeopleReview(epoch, first.generation,
            named.clusters, named.names))
        val beforeStored = requireNotNull(store.peopleReview(epoch))
        val before = PeopleClusterReviewState(epoch, namedGeneration, beforeStored.clusters,
            beforeStored.names, hidden = beforeStored.hidden)
        val belonging = before.clusters.reviews.confirmed.keys.sortedBy { it.localHex }
        assertEquals(3, belonging.size)
        val action = PeopleReviewAction.SplitPerson(ana, belonging.take(2).toSet())
        val removed = requireNotNull(reviewPeopleCluster(before, action))
        val delta = requireNotNull(PeopleUndoJournal.capture(before, removed, action))
        val record = PendingPeopleUndo("undo-accepted-once", "SplitPerson", delta,
            reviewTally(before, action))
        val afterGeneration = requireNotNull(store.commitPeopleReview(epoch,
            namedGeneration, removed.clusters, removed.names, removed.hidden,
            record.tally, pendingUndo = record))
        assertEquals(1, count(store, "people_confirmed"))
        // Reload the state, not the reducer's in-memory undoHistory.
        val coldStored = requireNotNull(store.peopleReview(epoch))
        val cold = PeopleClusterReviewState(epoch, afterGeneration, coldStored.clusters,
            coldStored.names, hidden = coldStored.hidden)
        assertTrue(cold.undoHistory.isEmpty())
        val available = requireNotNull(store.peopleUndo(epoch))
        assertEquals(afterGeneration, available.token.generation)
        assertEquals("undo-accepted-once", available.token.id)
        assertEquals(delta, available.delta)
        val restored = requireNotNull(PeopleUndoJournal.restore(cold, available.delta))
        assertNull("wrong token cannot commit the inverse",
            store.commitPeopleReview(epoch, afterGeneration,
                restored.clusters, restored.names, restored.hidden,
                requiredUndoId = "not-our-token"))
        assertEquals(1, count(store, "people_confirmed"))
        val tally = ReviewTally(ReviewTap.UNDONE, 0, undoes = available.tally)
        val finalGeneration = requireNotNull(store.commitPeopleReview(epoch, afterGeneration,
            restored.clusters, restored.names, restored.hidden, tally,
            requiredUndoId = available.token.id))
        assertEquals(3, count(store, "people_confirmed"))
        assertEquals(before.clusters.reviews.confirmed,
            requireNotNull(store.peopleReview(epoch)).clusters.reviews.confirmed)
        assertNull(store.peopleUndo(epoch))
        assertNull("completed Undo must not run twice",
            store.commitPeopleReview(epoch, afterGeneration,
                restored.clusters, restored.names, restored.hidden,
                tally, requiredUndoId = available.token.id))
        assertEquals(3, count(store, "people_confirmed"))
        assertEquals(mapOf(ReviewTap.TAKEN_OUT to TapCount(0, 0),
            ReviewTap.UNDONE to TapCount(1, 0)), store.peopleReviewTally(epoch))
        assertNotEquals(afterGeneration, finalGeneration)

        // Subsequent rename generates a different token and makes the old one inert.
        val renameBeforeStored = requireNotNull(store.peopleReview(epoch))
        val renameBefore = PeopleClusterReviewState(epoch, finalGeneration,
            renameBeforeStored.clusters, renameBeforeStored.names, hidden = renameBeforeStored.hidden)
        val rename = PeopleReviewAction.RenamePerson(ana, "Ana Two")
        val renamed = requireNotNull(reviewPeopleCluster(renameBefore, rename))
        val newEntry = PendingPeopleUndo("later-rename", "RenamePerson",
            requireNotNull(PeopleUndoJournal.capture(renameBefore, renamed, rename)), null)
        val renameGeneration = requireNotNull(store.commitPeopleReview(epoch,
            finalGeneration, renamed.clusters, renamed.names, renamed.hidden,
            pendingUndo = newEntry))
        assertEquals("later-rename", requireNotNull(store.peopleUndo(epoch)).token.id)
        assertNull(store.commitPeopleReview(epoch, renameGeneration,
            renameBefore.clusters, renameBefore.names, renameBefore.hidden,
            requiredUndoId = available.token.id))
        assertEquals("Ana Two", requireNotNull(store.peopleReview(epoch)).names[ana])
    }

    /**
     * MERGE-2: one SQLite generation and journal for named+unnamed merge.
     * The old source manual cover row is pruned by the forward merge but its
     * exact geometry must return after cold reopen and a fenced inverse.
     */
    @Test fun batchMergeRestoresManualSourceCoverAfterColdReopen() = withFile { file ->
        val epoch = "batch-epoch"
        lateinit var beforeNames: Map<PersonKey, String>
        lateinit var beforeConfirmed: Map<NativeFaceObservationId, PersonKey>
        lateinit var token: nl.atlas.gallery.featurepersistence.PeopleUndoToken
        var sourceCover: String? = null
        FaceIndexStore(contextFor(file)).use { store ->
            grant(store, epoch, (1..4).map { media(it) })
            scanAll(store, epoch) { if (it.endsWith("/1#photo")) 0
                else if (it.endsWith("/2#photo")) 5 else if (it.endsWith("/3#photo")) 8 else 12 }
            var stored = requireNotNull(store.peopleReview(epoch))
            val people = listOf(ana, PersonKey("batch-bo"), PersonKey("batch-cy"))
            for ((n, person) in listOf(1, 2, 3).zip(people)) {
                val state = PeopleClusterReviewState(epoch, stored.generation,
                    stored.clusters, stored.names, hidden = stored.hidden)
                val cluster = state.clusters.unknownClusters.first {
                    it.members.any { face -> face in store.photoFaces(epoch,
                        media(n).key, media(n).revision).map { f ->
                            NativeFaceObservationId(f.nativeFaceUid)
                        } }
                }
                val named = requireNotNull(reviewPeopleCluster(state,
                    PeopleReviewAction.NameCluster(cluster.id, person, "Person $n")))
                requireNotNull(store.commitPeopleReview(epoch, stored.generation,
                    named.clusters, named.names, named.hidden))
                stored = requireNotNull(store.peopleReview(epoch))
            }
            val source = people[1]
            val uid = store.photoFaces(epoch, media(2).key, media(2).revision).single().nativeFaceUid
            assertTrue(store.setPersonCoverOverride(epoch, source, uid))
            sourceCover = store.personCoverOverride(epoch, source)
            assertEquals(uid, sourceCover)
            stored = requireNotNull(store.peopleReview(epoch))
            val before = PeopleClusterReviewState(epoch, stored.generation,
                stored.clusters, stored.names, hidden = stored.hidden)
            beforeNames = before.names
            beforeConfirmed = before.clusters.reviews.confirmed
            val unnamed = before.clusters.unknownClusters.single().id
            val action = PeopleReviewAction.MergeGroups(ana, setOf(
                nl.atlas.gallery.featurepeopleui.PersonPageTarget.Named(source),
                nl.atlas.gallery.featurepeopleui.PersonPageTarget.Named(people[2]),
                nl.atlas.gallery.featurepeopleui.PersonPageTarget.Unnamed(unnamed)), "Merged")
            val merged = requireNotNull(reviewPeopleCluster(before, action))
            val delta = requireNotNull(PeopleUndoJournal.capture(before, merged, action))
            val pending = PendingPeopleUndo("batch-inverse", "MergeGroups", delta,
                reviewTally(before, action))
            val nextGeneration = requireNotNull(store.commitPeopleReview(epoch,
                stored.generation, merged.clusters, merged.names, merged.hidden,
                pending.tally, pendingUndo = pending))
            token = requireNotNull(store.peopleUndo(epoch)).token
            assertEquals(nextGeneration, token.generation)
            assertNull(store.personCoverOverride(epoch, source))
            assertNull("an old generation cannot write", store.commitPeopleReview(epoch,
                stored.generation, before.clusters, before.names, before.hidden))
            assertEquals(token, requireNotNull(store.peopleUndo(epoch)).token)
        }
        // Opening a new SQLite helper must not itself grant photo access.
        FaceIndexStore(contextFor(file)).use { reopened ->
            assertNull(reopened.peopleUndo(epoch))
            assertEquals(epoch, reopened.reviveDormantEpoch())
            val saved = requireNotNull(reopened.peopleUndo(epoch))
            assertEquals(token, saved.token)
            val cold = requireNotNull(reopened.peopleReview(epoch))
            val current = PeopleClusterReviewState(epoch, cold.generation,
                cold.clusters, cold.names, hidden = cold.hidden)
            val restored = requireNotNull(PeopleUndoJournal.restore(current, saved.delta))
            assertNull(reopened.commitPeopleReview(epoch, cold.generation,
                restored.clusters, restored.names, restored.hidden,
                requiredUndoId = "wrong-token"))
            assertNotNull(reopened.peopleUndo(epoch))
            requireNotNull(reopened.commitPeopleReview(epoch, cold.generation,
                restored.clusters, restored.names, restored.hidden,
                ReviewTally(ReviewTap.UNDONE, 0, undoes = saved.tally),
                requiredUndoId = token.id))
            assertEquals(beforeNames, requireNotNull(reopened.peopleReview(epoch)).names)
            assertEquals(beforeConfirmed,
                requireNotNull(reopened.peopleReview(epoch)).clusters.reviews.confirmed)
            assertEquals(sourceCover, reopened.personCoverOverride(epoch, PersonKey("batch-bo")))
            assertNull(reopened.peopleUndo(epoch))
        }
    }


}
