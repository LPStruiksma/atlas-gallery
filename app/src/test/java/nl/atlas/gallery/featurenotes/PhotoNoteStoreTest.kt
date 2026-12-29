package nl.atlas.gallery.featurenotes

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaDateSource
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.CollectionLedger
import nl.atlas.gallery.featurecollections.CollectionsFixtures.FULL
import nl.atlas.gallery.featurecollections.CollectionsFixtures.PRIMARY
import nl.atlas.gallery.featurecollections.CollectionsFixtures.VERSION_A
import nl.atlas.gallery.featurecollections.CollectionsFixtures.VERSION_B
import nl.atlas.gallery.featurecollections.CollectionsFixtures.fingerprint
import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import nl.atlas.gallery.featurecollections.MediaByteView
import nl.atlas.gallery.featurecollections.MediaCatalogueScope
import nl.atlas.gallery.featurecollections.MediaPathHint
import nl.atlas.gallery.featurecollections.MediaRefDrift
import nl.atlas.gallery.featurecollections.MediaRefEvidence
import nl.atlas.gallery.featurecollections.MediaRefReason
import nl.atlas.gallery.featurecollections.MediaRefState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.Executors

/**
 * NOTE-1A (#2443): proves that PhotoNoteStore keeps typed memories on the right
 * photo using MediaRefResolver, never guesses, survives loss/return of access,
 * recovers from a damaged database file, reads one photo without scanning others
 * off the main thread, and never leaks memory text into logs, exceptions or diagnostics.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhotoNoteStoreTest {
    private lateinit var store: PhotoNoteStore

    @Before
    fun open() {
        ShadowLog.clear()
        store = PhotoNoteStore(RuntimeEnvironment.getApplication(), dbName = null)
    }

    @After
    fun close() {
        store.close()
    }

    @Test
    fun writeChangeClearAndUndoPreserveTimestampsAndRef() {
        val p = photo(1)
        val fp = fingerprint(101, p.sizeBytes)
        val written = store.write(p, "First morning by the lake.\nCoffee on the pier.", nowMillis = 1_000L, fingerprint = fp)
        assertEquals("First morning by the lake.\nCoffee on the pier.", written.text)
        assertEquals(1_000L, written.createdAtMillis)
        assertEquals(1_000L, written.updatedAtMillis)
        assertEquals(MediaRefState.LIVE, written.state)
        assertEquals(fp, written.ref.fingerprint)
        assertNotNull(written.ref.binding)

        val changed = store.change(written.id, "First morning by the lake, before the fog lifted.", nowMillis = 2_500L)
        assertNotNull(changed)
        assertEquals("First morning by the lake, before the fog lifted.", changed!!.text)
        assertEquals(1_000L, changed.createdAtMillis)
        assertEquals(2_500L, changed.updatedAtMillis)
        assertEquals(written.uid, changed.uid)
        assertEquals(written.ref, changed.ref)

        val cleared = store.clear(written.id)
        assertNotNull(cleared)
        assertNull(store.note(written.id))
        assertNull(store.readForPhoto(p, FULL))
        assertEquals(0, store.counts().total)

        val restored = store.undoClear(cleared!!)
        assertEquals(changed.uid, restored.uid)
        assertEquals(changed.text, restored.text)
        assertEquals(1_000L, restored.createdAtMillis)
        assertEquals(2_500L, restored.updatedAtMillis)
        assertEquals(changed.ref, restored.ref)
        assertEquals(1, store.counts().total)

        // Calling undoClear a second time for the same cleared snapshot is idempotent.
        val again = store.undoClear(cleared)
        assertEquals(restored.id, again.id)
        assertEquals(1, store.counts().total)
    }

    @Test
    fun renameFollowsPhotoOnSameRowAndAcrossRescan() {
        val original = photo(10, name = "IMG_0010.jpg")
        val fp = fingerprint(10, original.sizeBytes)
        val saved = store.write(original, "Aunt Mia's birthday cake", nowMillis = 100L, fingerprint = fp)

        // Rename on same row
        val renamedSameRow = original.copy(name = "Birthday_cake.jpg")
        val sameRow = store.resolveAll(
            listOf(renamedSameRow),
            FULL,
            fingerprintOf = { rec, view -> if (rec.id == 10L) fingerprint(10, rec.sizeBytes, view) else null }
        ).single()
        assertEquals(PhotoNoteLinkState.ATTACHED, sameRow.linkState)
        assertEquals(10L, sameRow.record?.id)
        assertTrue(MediaRefDrift.RENAMED in sameRow.drift)
        assertEquals("Birthday_cake.jpg", store.note(saved.id)!!.ref.path.displayName)
        assertEquals(100L, store.note(saved.id)!!.updatedAtMillis)

        // Rename plus provider rescan (new row id and new provider version)
        val renamedNewRow = photo(
            id = 910,
            name = "Cake_1998.jpg",
            size = original.sizeBytes,
            taken = original.takenAtMillis,
            version = VERSION_B
        )
        val afterRescan = store.resolveAll(
            listOf(renamedNewRow),
            FULL,
            fingerprintOf = { rec, view -> if (rec.id == 910L) fingerprint(10, rec.sizeBytes, view) else null }
        ).single()
        assertEquals(PhotoNoteLinkState.ATTACHED, afterRescan.linkState)
        assertEquals(MediaRefEvidence.FINGERPRINT, afterRescan.evidence)
        assertEquals(910L, afterRescan.record?.id)
        assertEquals("Aunt Mia's birthday cake", store.readForPhoto(renamedNewRow, FULL)!!.note.text)
    }

    @Test
    fun moveToAnotherFolderAndAnotherCardFollowsPhotoAndSurvivesCardEject() {
        val sdCard = "sd_card_1"
        val bothMounted = MediaCatalogueScope(setOf(PRIMARY, sdCard), fullAccess = true)
        val original = photo(20, folder = "DCIM/Camera/")
        val fp = fingerprint(20, original.sizeBytes)
        val saved = store.write(original, "Train window through the Alps", nowMillis = 50L, fingerprint = fp)

        // Move to another folder on the same volume (same row)
        val movedFolder = original.copy(relativePath = "Pictures/Trips/Alps/")
        val res1 = store.resolveAll(
            listOf(movedFolder),
            bothMounted,
            fingerprintOf = { rec, view -> if (rec.id == 20L) fingerprint(20, rec.sizeBytes, view) else null }
        ).single()
        assertEquals(PhotoNoteLinkState.ATTACHED, res1.linkState)
        assertTrue(MediaRefDrift.MOVED in res1.drift)
        assertEquals(MediaPathHint("Pictures/Trips/Alps/", original.name), store.note(saved.id)!!.ref.path)

        // Move to another card (different volume and new row id)
        val onSdCard = photo(
            id = 500,
            name = "Alps_moved.jpg",
            folder = "DCIM/CardArchive/",
            size = original.sizeBytes,
            taken = original.takenAtMillis,
            volume = sdCard,
            version = VERSION_B
        )
        val res2 = store.resolveAll(
            listOf(onSdCard),
            bothMounted,
            fingerprintOf = { rec, view -> if (rec.id == 500L && rec.volumeName == sdCard) fingerprint(20, rec.sizeBytes, view) else null }
        ).single()
        assertEquals(PhotoNoteLinkState.ATTACHED, res2.linkState)
        assertEquals(MediaRefEvidence.FINGERPRINT, res2.evidence)
        assertEquals(sdCard, store.note(saved.id)!!.ref.row.volumeName)
        assertEquals(500L, store.note(saved.id)!!.ref.row.mediaId)

        // Eject SD card: memory is kept as inaccessible, not lost
        val cardOut = store.resolveAll(emptyList(), FULL).single()
        assertEquals(PhotoNoteLinkState.PHOTO_INACCESSIBLE, cardOut.linkState)
        assertEquals(MediaRefReason.VOLUME_NOT_MOUNTED, cardOut.reason)
        assertNull(cardOut.record)
        assertEquals("Train window through the Alps", store.note(saved.id)!!.text)
        assertEquals(1, store.counts().inaccessible)

        // Reinsert SD card: memory returns with the photo
        val cardBack = store.resolveAll(
            listOf(onSdCard),
            bothMounted,
            fingerprintOf = { rec, view -> if (rec.id == 500L && rec.volumeName == sdCard) fingerprint(20, rec.sizeBytes, view) else null }
        ).single()
        assertEquals(PhotoNoteLinkState.ATTACHED, cardBack.linkState)
        assertEquals(onSdCard, cardBack.record)
        assertEquals("Train window through the Alps", store.readForPhoto(onSdCard, bothMounted)!!.note.text)
    }

    @Test
    fun sameNameAndSizeTwiceRefusesToGuessWithoutFingerprintAndDisambiguatesWithFingerprint() {
        val original = photo(30, name = "DUP.jpg", size = 500_000L)
        val savedNoFp = store.write(original, "The real sunset", nowMillis = 10L, fingerprint = null)

        // After provider reset, two files share the exact same name, size and capture time
        val copyA = photo(301, name = "DUP.jpg", folder = "DCIM/A/", size = 500_000L, taken = original.takenAtMillis, version = VERSION_B)
        val copyB = photo(302, name = "DUP.jpg", folder = "DCIM/B/", size = 500_000L, taken = original.takenAtMillis, version = VERSION_B)

        val unknown = store.resolveAll(listOf(copyA, copyB), FULL).single()
        assertEquals(PhotoNoteLinkState.PHOTO_UNKNOWN, unknown.linkState)
        assertTrue(unknown.isPhotoUnknown)
        assertEquals(MediaRefReason.SEVERAL_LOOKALIKES, unknown.reason)
        assertNull(unknown.record)
        assertEquals(listOf(301L, 302L), unknown.candidates.map { it.id })
        assertNull(store.readForPhoto(copyA, FULL))
        assertNull(store.readForPhoto(copyB, FULL))
        assertEquals(1, store.unknownNotes().size)
        assertEquals(savedNoFp.id, store.unknownNotes().single().id)

        // Now test with a fingerprint: same name, size and date twice, but only copyB has the right bytes.
        val fpOriginal = photo(31, name = "DUP2.jpg", size = 600_000L)
        val savedWithFp = store.write(fpOriginal, "Only the matching bytes", nowMillis = 20L, fingerprint = fingerprint(77, 600_000L))
        val impostor = photo(401, name = "DUP2.jpg", folder = "DCIM/A/", size = 600_000L, taken = fpOriginal.takenAtMillis, version = VERSION_B)
        val genuine = photo(402, name = "DUP2.jpg", folder = "DCIM/B/", size = 600_000L, taken = fpOriginal.takenAtMillis, version = VERSION_B)

        val resolved = store.resolveAll(
            listOf(copyA, copyB, impostor, genuine),
            FULL,
            fingerprintOf = { rec, view ->
                when (rec.id) {
                    401L -> fingerprint(88, rec.sizeBytes, view)
                    402L -> fingerprint(77, rec.sizeBytes, view)
                    else -> null
                }
            }
        ).first { it.note.id == savedWithFp.id }
        assertEquals(PhotoNoteLinkState.ATTACHED, resolved.linkState)
        assertEquals(MediaRefEvidence.FINGERPRINT, resolved.evidence)
        assertEquals(402L, resolved.record?.id)
        assertNull(store.readForPhoto(impostor, FULL))
        assertEquals("Only the matching bytes", store.readForPhoto(genuine, FULL)!!.note.text)
    }

    @Test
    fun singlePhotoReadCannotProveARecycledRowIsTheOnlyLookalike() {
        val original = photo(30, name = "DUP.jpg")
        store.write(original, "The real sunset", nowMillis = 10L)
        val copy = original.copy(relativePath = "Pictures/Copy/", providerVersion = VERSION_B)
        val rescanned = photo(31, name = original.name, size = original.sizeBytes,
            taken = original.takenAtMillis, version = VERSION_B)

        assertNull(store.readForPhoto(copy, FULL))
        assertTrue(store.readAllForPhoto(copy, FULL).isEmpty())

        val unknown = store.resolveAll(listOf(copy, rescanned), FULL).single()
        assertEquals(PhotoNoteLinkState.PHOTO_UNKNOWN, unknown.linkState)
        assertEquals(MediaRefReason.SEVERAL_LOOKALIKES, unknown.reason)
        assertNull(store.readForPhoto(copy, FULL))
    }

    @Test
    fun assignmentDuringResolutionWinsOverTheOlderCatalogueResult() {
        val original = photo(70)
        val saved = store.write(original, "The canal", nowMillis = 700L)
        val chosen = photo(71)
        val other = photo(72)
        val unaffected = store.write(other, "The bridge", nowMillis = 701L)
        var assigned = false
        val results = store.resolveAll(listOf(chosen, other), FULL, checkActive = {
            if (!assigned) {
                assertNotNull(store.assignToPhoto(saved.id, chosen))
                assigned = true
            }
        })

        assertEquals(saved.uid, store.readForPhoto(chosen, FULL)?.note?.uid)
        assertEquals(unaffected.uid, results.single().note.uid)
    }

    @Test
    fun recycledRowIdNeverAttachesMemoryToReplacementPhoto() {
        val original = photo(40, name = "old.jpg", size = 800_000L, version = VERSION_A).copy(generationModified = 40)
        val fp = fingerprint(40, original.sizeBytes)
        val saved = store.write(original, "Memory belonging only to old.jpg", nowMillis = 10L, fingerprint = fp)

        // Delete & recreate: Android reuses row id 40 under the SAME provider version for a different photo
        val recycledDifferentPath = photo(40, name = "stranger.jpg", folder = "Pictures/Other/", size = 900_000L, version = VERSION_A)
            .copy(generationModified = 55)
        // Even BEFORE resolveAll runs, direct single-photo read must refuse the recycled row!
        assertNull(store.readForPhoto(recycledDifferentPath, FULL))

        val afterDifferentPath = store.resolveAll(listOf(recycledDifferentPath), FULL).single()
        assertEquals(PhotoNoteLinkState.PHOTO_MISSING, afterDifferentPath.linkState)
        assertEquals(MediaRefReason.ROW_NOW_DIFFERENT, afterDifferentPath.reason)
        assertNull(afterDifferentPath.record)
        assertEquals(fp, store.note(saved.id)!!.ref.fingerprint)
        assertEquals("Memory belonging only to old.jpg", store.note(saved.id)!!.text)

        // Same path recreated with different bytes on the same row id: photo unknown, never attached
        val replacedSamePath = original.copy(generationModified = 60)
        val afterSamePath = store.resolveAll(
            listOf(replacedSamePath),
            FULL,
            fingerprintOf = { rec, view -> fingerprint(999, rec.sizeBytes, view) }
        ).single()
        assertEquals(PhotoNoteLinkState.PHOTO_UNKNOWN, afterSamePath.linkState)
        assertEquals(MediaRefReason.REPLACED_AT_PATH, afterSamePath.reason)
        assertNull(afterSamePath.record)
        assertEquals(fp, store.note(saved.id)!!.ref.fingerprint)
    }

    @Test
    fun deletedAndAccessRevokedPhotosKeepMemoryAndReturnWithPhoto() {
        val p1 = photo(50, source = MediaDateSource.MODIFIED)
        val fp1 = fingerprint(50, p1.sizeBytes)
        val p2 = photo(51, source = MediaDateSource.TAKEN)
        val n1 = store.write(p1, "From the ferry deck", nowMillis = 1L, fingerprint = fp1)
        val n2 = store.write(p2, "Second photo with camera date", nowMillis = 2L, fingerprint = null)

        // 1. Deleted (empty catalogue under full access) -> missing, kept
        val whileDeleted = store.resolveAll(emptyList(), FULL)
        assertEquals(listOf(PhotoNoteLinkState.PHOTO_MISSING, PhotoNoteLinkState.PHOTO_MISSING), whileDeleted.map { it.linkState })
        assertEquals(2, store.counts().missing)
        assertEquals("From the ferry deck", store.note(n1.id)!!.text)

        // Restored from Trash -> both return
        val restoredFromTrash = store.resolveAll(
            listOf(p1, p2),
            FULL,
            fingerprintOf = { rec, view -> if (rec.id == 50L) fingerprint(50, rec.sizeBytes, view) else null }
        )
        assertEquals(listOf(PhotoNoteLinkState.ATTACHED, PhotoNoteLinkState.ATTACHED), restoredFromTrash.map { it.linkState })
        assertEquals("From the ferry deck", store.readForPhoto(p1, FULL)!!.note.text)
        assertEquals("Second photo with camera date", store.readForPhoto(p2, FULL)!!.note.text)

        // 2. Access taken away (limited/revoked access, photos not shared) -> inaccessible, kept
        val limited = MediaCatalogueScope(setOf(PRIMARY), fullAccess = false)
        val revoked = store.resolveAll(emptyList(), limited)
        assertEquals(listOf(PhotoNoteLinkState.PHOTO_INACCESSIBLE, PhotoNoteLinkState.PHOTO_INACCESSIBLE), revoked.map { it.linkState })
        assertEquals(listOf(MediaRefReason.ACCESS_LIMITED, MediaRefReason.ACCESS_LIMITED), revoked.map { it.reason })
        assertEquals(2, store.counts().inaccessible)
        assertNull(store.note(n1.id)!!.ref.binding)
        assertNull(store.note(n2.id)!!.ref.binding)

        // Access given back -> both memories return with their photos
        val grantedAgain = store.resolveAll(
            listOf(p1, p2),
            FULL,
            fingerprintOf = { rec, view -> if (rec.id == 50L) fingerprint(50, rec.sizeBytes, view) else null }
        )
        assertEquals(listOf(PhotoNoteLinkState.ATTACHED, PhotoNoteLinkState.ATTACHED), grantedAgain.map { it.linkState })
        assertEquals(2, store.counts().live)
        assertEquals("From the ferry deck", store.readForPhoto(p1, FULL)!!.note.text)
        assertEquals("Second photo with camera date", store.readForPhoto(p2, FULL)!!.note.text)
    }

    @Test
    fun anotherInstallationStripsLocalBindingAndRequiresIndependentProof() {
        val context = RuntimeEnvironment.getApplication()
        val name = "notes-install-${CollectionLedger.newUid()}.db"
        val weakPhoto = photo(60, source = MediaDateSource.MODIFIED)
        val provenPhoto = photo(61, source = MediaDateSource.MODIFIED)
        val provenFp = fingerprint(61, provenPhoto.sizeBytes)
        try {
            PhotoNoteStore(context, name).use { local ->
                local.write(weakPhoto, "Weak metadata only", nowMillis = 10L, fingerprint = null)
                local.write(provenPhoto, "Backed by bytes", nowMillis = 20L, fingerprint = provenFp)
            }
            // Same installation reopen keeps bindings
            PhotoNoteStore(context, name).use { same ->
                assertEquals(2, same.counts().live)
                assertNotNull(same.readForPhoto(weakPhoto, FULL))
                // Simulate database copied from another installation
                same.writableDatabase.execSQL("UPDATE photo_notes SET installation='other-installation-uuid'")
            }
            // Reopening on this installation strips foreign row authority immediately
            PhotoNoteStore(context, name).use { foreign ->
                assertEquals(0, foreign.counts().live)
                assertEquals(2, foreign.counts().missing)
                assertNull(foreign.readForPhoto(weakPhoto, FULL))
                assertNull(foreign.readForPhoto(provenPhoto, FULL))

                val resolved = foreign.resolveAll(
                    listOf(weakPhoto, provenPhoto),
                    FULL,
                    fingerprintOf = { rec, view -> if (rec.id == 61L) fingerprint(61, rec.sizeBytes, view) else null }
                ).associateBy { it.note.text }

                // Weak photo cannot attach on foreign row id/provider version alone -> photo unknown
                assertEquals(PhotoNoteLinkState.PHOTO_UNKNOWN, resolved.getValue("Weak metadata only").linkState)
                assertNull(resolved.getValue("Weak metadata only").record)

                // Proven photo reattaches by byte fingerprint and preserves its text and timestamps
                assertEquals(PhotoNoteLinkState.ATTACHED, resolved.getValue("Backed by bytes").linkState)
                assertEquals(MediaRefEvidence.FINGERPRINT, resolved.getValue("Backed by bytes").evidence)
                assertEquals(20L, resolved.getValue("Backed by bytes").note.createdAtMillis)
            }
        } finally {
            deleteDatabaseAndSidecars(context.getDatabasePath(name))
        }
    }

    @Test
    fun photoUnknownCanBeAssignedToChosenPhotoAndStaysAttached() {
        val original = photo(70, name = "IMG_70.jpg", size = 400_000L)
        val saved = store.write(original, "The dog jumped into the canal", nowMillis = 700L, fingerprint = null)

        val candidateA = photo(701, name = "IMG_70.jpg", folder = "DCIM/A/", size = 400_000L, taken = original.takenAtMillis, version = VERSION_B)
        val candidateB = photo(702, name = "IMG_70.jpg", folder = "DCIM/B/", size = 400_000L, taken = original.takenAtMillis, version = VERSION_B)
        val unknown = store.resolveAll(listOf(candidateA, candidateB), FULL).single()
        assertEquals(PhotoNoteLinkState.PHOTO_UNKNOWN, unknown.linkState)
        assertEquals(2, unknown.candidates.size)

        // Person chooses candidateB
        val fpB = fingerprint(702, candidateB.sizeBytes)
        val assigned = store.assignToPhoto(saved.id, candidateB, fingerprint = fpB)
        assertNotNull(assigned)
        assertEquals(saved.uid, assigned!!.uid)
        assertEquals("The dog jumped into the canal", assigned.text)
        assertEquals(700L, assigned.createdAtMillis)
        assertEquals(700L, assigned.updatedAtMillis)
        assertEquals(MediaRefState.LIVE, assigned.state)
        assertEquals(702L, assigned.ref.row.mediaId)

        val afterAssign = store.resolveAll(
            listOf(candidateA, candidateB),
            FULL,
            fingerprintOf = { rec, view -> if (rec.id == 702L) fingerprint(702, rec.sizeBytes, view) else null }
        ).single()
        assertEquals(PhotoNoteLinkState.ATTACHED, afterAssign.linkState)
        assertEquals(702L, afterAssign.record?.id)
        assertEquals(0, store.unknownNotes().size)
        assertNull(store.readForPhoto(candidateA, FULL))
        assertEquals("The dog jumped into the canal", store.readForPhoto(candidateB, FULL)!!.note.text)
    }

    @Test
    fun singlePhotoReadUsesIndexWithoutScanningOtherMemoriesAndRunsOffMainThread() {
        val target = photo(1_234)
        for (i in 1L..2_000L) {
            store.write(photo(i), "Synthetic memory #$i", nowMillis = i)
        }
        // Verify SQLite query plan uses the partial index on (volume, media_id), not a table scan.
        val plan = buildList {
            store.readableDatabase.rawQuery(
                "EXPLAIN QUERY PLAN SELECT id FROM photo_notes WHERE volume=? AND media_id=? AND state='LIVE'",
                arrayOf(target.volumeName, target.id.toString())
            ).use { c ->
                while (c.moveToNext()) add(c.getString(3))
            }
        }.joinToString(" | ")
        assertTrue("Expected index lookup via photo_notes_live_row, got: $plan",
            plan.contains("photo_notes_live_row") && !plan.contains("SCAN"))

        // Verify PhotoNotes dispatches single-photo read and write onto its background dispatcher (off calling thread).
        val callerThread = Thread.currentThread()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "photo-notes-io-test")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        try {
            val workerThread = ioExecutor.submit<Thread> { Thread.currentThread() }.get()
            assertNotEquals(callerThread, workerThread)

            val facade = PhotoNotes(store, ioDispatcher)
            val result = runBlocking {
                facade.readForPhoto(target, FULL)
            }
            assertNotNull(result)
            assertEquals("Synthetic memory #1234", result!!.note.text)

            // Confirm via fingerprintOf during a renamed single-photo read that readForPhoto runs on the IO thread.
            val fpTarget = photo(8_888)
            val fp = fingerprint(8_888, fpTarget.sizeBytes)
            store.write(fpTarget, "Read off main thread", nowMillis = 8_888L, fingerprint = fp)
            var readThread: Thread? = null
            val renamed = fpTarget.copy(name = "renamed_8888.jpg")
            val readResolved = runBlocking {
                facade.readForPhoto(
                    renamed,
                    FULL,
                    fingerprintOf = { rec, view ->
                        readThread = Thread.currentThread()
                        fingerprint(8_888, rec.sizeBytes, view)
                    }
                )
            }
            assertNotNull(readResolved)
            assertEquals("Read off main thread", readResolved!!.note.text)
            assertEquals(workerThread, readThread)
            assertNotEquals(callerThread, readThread)

            // Confirm via sampleNewRef hook during facade.write that DB writes also execute off the calling thread.
            var writeThread: Thread? = null
            store.sampleNewRef = { _ -> writeThread = Thread.currentThread(); null }
            runBlocking {
                facade.write(photo(9_999), "Off main thread write", nowMillis = 9_999L)
            }
            assertEquals(workerThread, writeThread)
            assertNotEquals(callerThread, writeThread)
        } finally {
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun damagedDatabaseHeaderAndMiddlePageAreQuarantinedLoggedRawAndAllowNewWritesWithoutLeakingText() {
        val context = RuntimeEnvironment.getApplication()
        val canary = "CANARY_SECRET_MEMORY_982341_BACK_OF_PHOTO"
        val name = "notes-corrupt-${CollectionLedger.newUid()}.db"
        val dbFile = context.getDatabasePath(name)
        try {
            // Case 1: garbage file replacing the database (SQLITE_NOTADB)
            PhotoNoteStore(context, name, clockMillis = { 111_000L }).use { s ->
                s.write(photo(1), canary, nowMillis = 10L)
            }
            assertTrue(dbFile.exists())
            dbFile.writeBytes("THIS IS NOT A SQLITE DATABASE FILE AT ALL!".toByteArray())
            ShadowLog.clear()

            PhotoNoteStore(context, name, clockMillis = { 222_000L }).use { recovered ->
                assertEquals(0, recovered.counts().total)
                val fresh = recovered.write(photo(2), "Fresh memory after recovery", nowMillis = 20L)
                assertEquals("Fresh memory after recovery", recovered.readForPhoto(photo(2), FULL)!!.note.text)
                assertEquals(fresh.id, recovered.note(fresh.id)!!.id)

                val diag = recovered.diagnostics()
                assertEquals(1, diag.corruptRecoveries)
                assertNotNull(diag.lastQuarantinedFile)
                assertNotNull(diag.lastCorruptError)
                assertFalse(diag.lastCorruptError!!.contains(canary))

                val quarantined = File(dbFile.parentFile, diag.lastQuarantinedFile!!)
                assertTrue("Quarantined file must exist under another name", quarantined.exists())
                assertEquals("THIS IS NOT A SQLITE DATABASE FILE AT ALL!", quarantined.readText())
            }

            val logs = ShadowLog.getLogsForTag(PhotoNoteStore.LOG_TAG)
            assertTrue("Expected raw corruption error logged under ${PhotoNoteStore.LOG_TAG}", logs.isNotEmpty())
            assertTrue(
                "Expected raw SQLite error in log, got: ${logs.map { it.msg }}",
                logs.any { it.msg.contains("damaged") && it.throwable != null }
            )
            assertNoTextInLogsOrDiagnostics(canary)

            // Case 2: valid SQLite header, corrupted interior B-tree pages (SQLITE_CORRUPT on query)
            PhotoNoteStore(context, name, clockMillis = { 333_000L }).use { s ->
                for (i in 10L..60L) {
                    s.write(photo(i), "$canary entry $i " + "x".repeat(200), nowMillis = i)
                }
                // Flush WAL frames into the main DB file so queries read the corrupted pages on disk.
                s.writableDatabase.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
            assertTrue(dbFile.length() > 8192L)
            RandomAccessFile(dbFile, "rw").use { raf ->
                // Leave page 1 header/schema intact; corrupt every interior/leaf page after page 1.
                val tailLen = (raf.length() - 4096L).toInt()
                raf.seek(4096L)
                raf.write(ByteArray(tailLen) { 0x5A.toByte() })
            }
            ShadowLog.clear()

            PhotoNoteStore(context, name, clockMillis = { 444_000L }).use { recovered ->
                // Reading triggers corruption, quarantines the damaged DB, and Atlas continues cleanly.
                assertEquals(emptyList<StoredPhotoNote>(), recovered.notes())
                assertEquals(1, recovered.diagnostics().corruptRecoveries)
                val writtenAfter = recovered.write(photo(99), "Recovered cleanly", nowMillis = 99L)
                assertEquals("Recovered cleanly", recovered.readForPhoto(photo(99), FULL)!!.note.text)
                assertEquals(writtenAfter.uid, recovered.note(writtenAfter.id)!!.uid)
                val quarantined = File(dbFile.parentFile, recovered.diagnostics().lastQuarantinedFile!!)
                assertTrue(quarantined.exists())
            }
            assertTrue(ShadowLog.getLogsForTag(PhotoNoteStore.LOG_TAG).any { it.throwable != null })
            assertNoTextInLogsOrDiagnostics(canary)
        } finally {
            deleteDatabaseAndSidecars(dbFile)
        }
    }

    @Test
    fun unsupportedFutureSchemaIsRefusedNotQuarantined() {
        val context = RuntimeEnvironment.getApplication()
        val name = "notes-future-${CollectionLedger.newUid()}.db"
        val dbFile = context.getDatabasePath(name)
        try {
            PhotoNoteStore(context, name).use { s ->
                s.write(photo(1), "Keep me", nowMillis = 1L)
                s.writableDatabase.execSQL("PRAGMA user_version = 99")
            }
            PhotoNoteStore(context, name).use { future ->
                val ex = assertThrows(android.database.sqlite.SQLiteException::class.java) {
                    future.notes()
                }
                assertTrue(ex.message.orEmpty().contains("Unsupported photo notes downgrade"))
                assertFalse(ex.message.orEmpty().contains("Keep me"))
            }
            // Original DB file was kept in place, no corrupt quarantine file created.
            assertTrue(dbFile.exists())
            val corruptCopies = dbFile.parentFile!!.listFiles { _, fileName ->
                fileName.startsWith("${dbFile.name}.corrupt-")
            }.orEmpty()
            assertEquals(0, corruptCopies.size)
        } finally {
            deleteDatabaseAndSidecars(dbFile)
        }
    }

    @Test
    fun memoryTextNeverAppearsInLogsExceptionsToStringOrDiagnostics() {
        val canary = "PRIVATE_MEMORY_CANARY_DO_NOT_LOG_417293"
        val p = photo(80)
        val saved = store.write(p, canary, nowMillis = 10L)
        val changed = store.change(saved.id, "$canary updated", nowMillis = 20L)!!
        val resolved = store.resolveAll(listOf(p), FULL).single()
        val cleared = store.clear(saved.id)!!
        store.undoClear(cleared)

        val blankErr = assertThrows(IllegalArgumentException::class.java) {
            store.write(p, "   \n\t  ", nowMillis = 30L)
        }
        val blankChangeErr = assertThrows(IllegalArgumentException::class.java) {
            store.change(saved.id, "   ", nowMillis = 31L)
        }

        val representations = listOf(
            saved.toString(),
            changed.toString(),
            resolved.toString(),
            cleared.toString(),
            store.diagnostics().toString(),
            blankErr.toString(),
            blankChangeErr.toString()
        )
        for (repr in representations) {
            assertFalse("Memory text leaked into string representation: $repr", repr.contains(canary))
        }
        assertNoTextInLogsOrDiagnostics(canary)
    }

    private fun assertNoTextInLogsOrDiagnostics(secret: String) {
        for (entry in ShadowLog.getLogs()) {
            assertFalse("Memory text leaked into log msg (${entry.tag})", entry.msg.orEmpty().contains(secret))
            val thrown = entry.throwable?.let { "${it.javaClass.name}: ${it.message}\n${it.stackTraceToString()}" }.orEmpty()
            assertFalse("Memory text leaked into logged throwable (${entry.tag})", thrown.contains(secret))
        }
        for (line in nl.atlas.gallery.AtlasDiagnosticsRing.logs()) {
            assertFalse("Memory text leaked into AtlasDiagnosticsRing", line.contains(secret))
        }
    }

    private fun deleteDatabaseAndSidecars(dbFile: File) {
        val parent = dbFile.parentFile ?: return
        parent.listFiles { _, fileName -> fileName.startsWith(dbFile.name) }?.forEach { it.delete() }
    }
}
