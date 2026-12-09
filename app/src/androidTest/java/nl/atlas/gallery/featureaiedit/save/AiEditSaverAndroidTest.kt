package nl.atlas.gallery.featureaiedit.save

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Only synthetic 12x8 pixels; no owner media, network or credentials. */
@RunWith(AndroidJUnit4::class)
class AiEditSaverAndroidTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val created = ArrayList<Uri>()
    private val folder = "Pictures/ATLAS-AI-Synthetic-${UUID.randomUUID()}/"
    private val database = java.io.File(context.cacheDir, "ai-edit-test-${UUID.randomUUID()}.sqlite")
    private val store = AiEditLineageStore(context, database)

    @After fun cleanup() {
        for (uri in created.reversed()) runCatching { resolver.delete(uri, null, null) }
        android.database.sqlite.SQLiteDatabase.deleteDatabase(database)
    }

    private fun image(name: String, color: Int, withExif: Boolean = false,
                      fixtureFolder: String = folder): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, fixtureFolder)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        created += uri
        val bitmap = Bitmap.createBitmap(12, 8, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            resolver.openOutputStream(uri, "w")!!.use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it)) }
        } finally { bitmap.recycle() }
        if (withExif) {
            resolver.openFileDescriptor(uri, "rw")!!.use {
                val exif = ExifInterface(it.fileDescriptor)
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2020:01:02 03:04:05")
                exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE, "52/1,21/1,0/1")
                exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
                exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "4/1,54/1,0/1")
                exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
                exif.saveAttributes()
            }
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        return uri
    }

    private fun recipe(original: Uri, candidate: Uri, keepGps: Boolean = false,
                       format: AiEditImageFormat = AiEditImageFormat.JPEG) =
        AiEditCandidate(
            originalUri = original, candidateUri = candidate,
            originalRevision = "synthetic-r1",
            provider = "synthetic-provider", model = "pixel-only", modelVersion = "test-v1",
            prompt = "Make these synthetic pixels blue",
            settingsJson = "{\"temperature\":0}",
            format = format, keepGps = keepGps, createdAtMillis = 123456L
        )

    private fun bytes(uri: Uri): ByteArray = resolver.openInputStream(uri)!!.use { it.readBytes() }
    private fun exif(uri: Uri): ExifInterface =
        resolver.openInputStream(uri)!!.use { ExifInterface(it) }

    private fun value(uri: Uri, field: String): String = resolver.query(
        MediaStore.setIncludePending(uri), arrayOf(field), null, null, null
    )!!.use {
        assertTrue("MediaStore row must remain queryable after recovery: $uri", it.moveToFirst())
        it.getString(0)
    }

    @Test fun acceptedEditIsANewPublishedCopyWithLocalLineageAndNoGpsByDefault() = runBlocking {
        val original = image("source-" + UUID.randomUUID() + ".jpg", Color.RED, withExif = true)
        val candidate = image("candidate-" + UUID.randomUUID() + ".jpg", Color.BLUE, withExif = true)
        val before = bytes(original)
        var refreshed = 0
        var focused: Uri? = null
        val result = AiEditSaver(context, store).save(recipe(original, candidate),
            onRefresh = { refreshed++ }, onFocus = { focused = it })
        created += result.uri
        assertArrayEquals("Original MediaStore bytes must never change", before, bytes(original))
        assertNotEquals(original, result.uri)
        assertEquals(folder, value(result.uri, MediaStore.Images.Media.RELATIVE_PATH))
        assertTrue(value(result.uri, MediaStore.Images.Media.DISPLAY_NAME).endsWith("_AI_1.jpg"))
        assertEquals("0", value(result.uri, MediaStore.Images.Media.IS_PENDING))
        assertEquals("image/jpeg", value(result.uri, MediaStore.Images.Media.MIME_TYPE))
        val editedExif = exif(result.uri)
        assertEquals("2020:01:02 03:04:05",
            editedExif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertNull(editedExif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertEquals("ATLAS AI Edit", editedExif.getAttribute(ExifInterface.TAG_SOFTWARE))
        assertEquals("synthetic-provider/pixel-only",
            editedExif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION))
        assertEquals(1, refreshed)
        assertEquals(result.uri, focused)
        assertEquals(original.toString(), store.get(result.uri.toString())!!.originalUri)
    }

    /**
     * #458: every supported output MIME carries the IPTC Digital Source Type
     * XMP in its standard location, still decodes at full size, keeps the
     * EXIF allowlist, and leaves the original (which carries no label) intact.
     */
    @Test fun savedEditCarriesAiXmpForEverySupportedMimeAndOriginalStaysUnlabelled() = runBlocking {
        val original = image("label-source-" + UUID.randomUUID() + ".jpg", Color.RED, withExif = true)
        val before = bytes(original)
        assertNull("A non-AI photo carries no ATLAS AI label",
            AiEditXmp.read(before, AiEditImageFormat.JPEG))
        for (format in AiEditImageFormat.values()) {
            val candidate = image("label-candidate-" + UUID.randomUUID() + ".jpg", Color.BLUE)
            val result = AiEditSaver(context, store).save(
                recipe(original, candidate, format = format))
            created += result.uri
            assertEquals(format.mimeType, value(result.uri, MediaStore.Images.Media.MIME_TYPE))
            // Reopen from MediaStore after publish: this is what leaves the phone.
            val saved = bytes(result.uri)
            assertEquals("$format XMP readback", AiEditXmp.packet,
                AiEditXmp.read(saved, format))
            val decoded = BitmapFactory.decodeByteArray(saved, 0, saved.size)
            assertNotNull("$format must still decode after labelling", decoded)
            assertEquals(12, decoded.width); assertEquals(8, decoded.height)
            decoded.recycle()
            val savedExif = exif(result.uri)
            assertEquals("$format Software", "ATLAS AI Edit",
                savedExif.getAttribute(ExifInterface.TAG_SOFTWARE))
            assertEquals("2020:01:02 03:04:05",
                savedExif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            assertNull(savedExif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
            if (format == AiEditImageFormat.JPEG) {
                // The platform's own reader finds the standard APP1 XMP.
                val platformXmp = savedExif.getAttribute(ExifInterface.TAG_XMP)
                assertTrue("platform XMP: $platformXmp",
                    platformXmp?.contains(AiEditXmp.DIGITAL_SOURCE_TYPE) == true)
            }
            assertEquals(original.toString(), store.get(result.uri.toString())!!.originalUri)
        }
        assertArrayEquals("Original MediaStore bytes must never change", before, bytes(original))
    }

    @Test fun failedSaveRetainsRecordedPendingRowAndJournal() = runBlocking {
        val original = image("failure-" + UUID.randomUUID() + ".jpg", Color.RED)
        val candidate = image("candidate-" + UUID.randomUUID() + ".jpg", Color.BLUE)
        var inserted: Uri? = null
        val saver = AiEditSaver(context, store, afterInsert = {
            inserted = it
            throw IllegalStateException("synthetic post-insert failure")
        })
        try {
            saver.save(recipe(original, candidate))
            fail("Expected failure")
        } catch (expected: AiEditSaveUncertainException) {
            assertEquals("SAVE_OUTCOME_UNRESOLVED", expected.reason)
            assertEquals("synthetic post-insert failure", expected.cause?.message)
        }
        val uri = requireNotNull(inserted)
        created += uri
        assertEquals("1", value(uri, MediaStore.Images.Media.IS_PENDING))
        assertTrue(store.pending().any { it.insertedUri == uri.toString() })
        AiEditSaver(context, AiEditLineageStore(context, database)).recoverInterruptedSaves()
        assertEquals("1", value(uri, MediaStore.Images.Media.IS_PENDING))
        assertTrue(store.pending().any { it.insertedUri == uri.toString() })
        assertNull(store.get(uri.toString()))
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val collection = MediaStore.Images.Media.getContentUri(volume)
        val rowId = android.content.ContentUris.parseId(uri).toString()
        fun count(queryUri: Uri) = resolver.query(queryUri,
            arrayOf(MediaStore.Images.Media._ID), MediaStore.Images.Media._ID + " = ? AND " +
                MediaStore.Images.Media.RELATIVE_PATH + " = ?", arrayOf(rowId, folder), null)!!.use { it.count }
        assertEquals("Default collection filters pending row", 0, count(collection))
        assertEquals("Explicit pending observation retains exact row", 1,
            count(MediaStore.setIncludePending(collection)))
    }

    @Test fun interruptedSaveBeforeRecordInsertedRetainsTokenNamedRow() {
        val original = image("original-" + UUID.randomUUID() + ".jpg", Color.RED)
        val before = bytes(original)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val finalName = "interrupted-" + UUID.randomUUID() + "_AI_1.jpg"
        val token = UUID.randomUUID().toString()
        val temporaryName = AiEditNaming.pendingName(token, AiEditImageFormat.JPEG)
        store.registerIntent(token, volume, folder, temporaryName)
        val collection = MediaStore.Images.Media.getContentUri(volume)
        fun insertPending(name: String): Uri =
            requireNotNull(resolver.insert(collection, ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, folder)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            })).also { created += it }

        // An unrelated app-owned row occupies the desired *final* filename.
        // Crash after insert but before recordInserted: only the token name is
        // durable, not the inserted URI. Recovery must not mutate either row.
        val unrelated = insertPending(finalName)
        val interrupted = insertPending(temporaryName)
        AiEditSaver(context, store).recoverInterruptedSaves()

        assertEquals("1", value(interrupted, MediaStore.Images.Media.IS_PENDING))
        assertEquals("Unrelated app-owned pending image must survive", "1",
            resolver.query(MediaStore.setIncludePending(unrelated),
                arrayOf(MediaStore.Images.Media.IS_PENDING), null, null, null)!!.use {
                assertTrue(it.moveToFirst())
                it.getString(0)
            })
        assertArrayEquals(before, bytes(original))
        assertTrue(store.pending().any { it.token == token })
    }

    @Test fun preInsertCrashCannotDeleteLegacySameNamePendingImage() {
        val original = image("legacy-original-" + UUID.randomUUID() + ".jpg", Color.RED)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val filename = "unrelated-" + UUID.randomUUID() + "_AI_1.jpg"
        val token = UUID.randomUUID().toString()
        // A legacy intent records only an ordinary output name. No inserted
        // URI is durable, so there is no proof a same-name row belongs to it.
        store.registerIntent(token, volume, folder, filename)
        val unrelated = requireNotNull(resolver.insert(
            MediaStore.Images.Media.getContentUri(volume), ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, folder)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }))
        created += unrelated
        AiEditSaver(context, store).recoverInterruptedSaves()
        assertEquals("A name-only legacy journal must not delete unrelated media", "1",
            resolver.query(MediaStore.setIncludePending(unrelated),
                arrayOf(MediaStore.Images.Media.IS_PENDING), null, null, null)!!.use {
                assertTrue(it.moveToFirst())
                it.getString(0)
            })
        assertTrue(store.pending().any { it.token == token })
    }


    @Test fun legacyPublishedUriAfterRenameRetainsUnboundJournalAndLineage() {
        val original = image("published-original-" + UUID.randomUUID() + ".jpg", Color.RED)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val token = UUID.randomUUID().toString()
        val temporaryName = AiEditNaming.pendingName(token, AiEditImageFormat.JPEG)
        val finalName = "published-" + UUID.randomUUID() + "_AI_1.jpg"
        store.registerIntent(token, volume, folder, temporaryName)
        val published = requireNotNull(resolver.insert(
            MediaStore.Images.Media.getContentUri(volume), ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, temporaryName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, folder)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }))
        created += published
        store.recordInserted(token, published.toString())
        // A real save writes the encoded image before publishing. Android's
        // MediaProvider may discard a zero-byte image during publish, which
        // would test provider cleanup rather than interrupted-save recovery.
        val pixels = Bitmap.createBitmap(12, 8, Bitmap.Config.ARGB_8888)
        try {
            pixels.eraseColor(Color.GREEN)
            resolver.openOutputStream(published, "w")!!.use {
                assertTrue(pixels.compress(Bitmap.CompressFormat.JPEG, 100, it))
            }
        } finally { pixels.recycle() }
        store.put(AiEditLineage(
            editedUri = published.toString(), originalUri = original.toString(),
            originalRevision = "synthetic", provider = "synthetic",
            model = "synthetic", modelVersion = "test", prompt = "synthetic",
            settingsJson = "{}", createdAtMillis = 123L, candidateParentUri = null
        ))
        assertEquals(1, resolver.update(published, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, finalName)
            put(MediaStore.Images.Media.IS_PENDING, 0)
        }, null, null))
        // Prove the provider retained the published row before recovery.
        // Otherwise a missing row cannot be attributed to journal cleanup.
        assertEquals("0", value(published, MediaStore.Images.Media.IS_PENDING))
        AiEditSaver(context, store).recoverInterruptedSaves()
        assertEquals("0", value(published, MediaStore.Images.Media.IS_PENDING))
        assertEquals(finalName, value(published, MediaStore.Images.Media.DISPLAY_NAME))
        assertNotNull("Published lineage must survive final-name rename",
            store.get(published.toString()))
        assertTrue(store.pending().any { it.token == token })
    }

    @Test fun recoveryAfterExternalRowDeletionRetainsUnresolvedLineage() {
        val token = UUID.randomUUID().toString()
        val original = image("deleted-source-" + UUID.randomUUID() + ".jpg", Color.RED)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val filename = "deleted_AI_1.jpg"
        store.registerIntent(token, volume, folder, filename)
        val pending = requireNotNull(resolver.insert(MediaStore.Images.Media.getContentUri(volume),
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, folder)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }))
        created += pending
        store.recordInserted(token, pending.toString())
        store.put(AiEditLineage(
            editedUri = pending.toString(), originalUri = original.toString(),
            originalRevision = "synthetic", provider = "synthetic",
            model = "synthetic", modelVersion = "test", prompt = "synthetic",
            settingsJson = "{}", createdAtMillis = 123L, candidateParentUri = null
        ))
        assertEquals(1, resolver.delete(pending, null, null))
        AiEditSaver(context, store).recoverInterruptedSaves()
        assertNotNull("Absence does not prove journal ownership or deletion",
            store.get(pending.toString()))
        assertTrue(store.pending().any { it.token == token })
        AiEditSaver(context, AiEditLineageStore(context, database)).recoverInterruptedSaves()
        assertNotNull(store.get(pending.toString()))
        assertTrue(store.pending().any { it.token == token })
    }


    private fun folderCount(volume: String, fixtureFolder: String = folder): Int = resolver.query(
        MediaStore.setIncludePending(MediaStore.Images.Media.getContentUri(volume)),
        arrayOf(MediaStore.Images.Media._ID),
        MediaStore.Images.Media.RELATIVE_PATH + " = ?", arrayOf(fixtureFolder), null
    )!!.use { it.count }

    private suspend fun uncertainty(block: suspend () -> AiEditSaveResult): AiEditSaveUncertainException {
        try {
            val unexpected = block()
            created += unexpected.uri
            throw AssertionError("Expected unresolved save, but inserted a copy")
        } catch (expected: AiEditSaveUncertainException) {
            return expected
        }
    }

    @Test fun sameKeyRequiresFreshConfirmationButDifferentCandidateSaves() = runBlocking<Unit> {
        val original = image("retry-source.jpg", Color.RED)
        val candidate = image("retry-candidate.jpg", Color.BLUE)
        val different = image("different-candidate.jpg", Color.GREEN)
        val before = bytes(original)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val request = recipe(original, candidate)
        val failing = AiEditSaver(context, store, afterInsert = {
            created += it
            throw IllegalStateException("synthetic retry fault")
        })
        val initial = uncertainty { failing.save(request) }
        assertEquals("SAVE_OUTCOME_UNRESOLVED", initial.reason)
        assertEquals("synthetic retry fault", initial.cause?.message)
        val old = store.pending().single()
        assertTrue(old.bound)
        val saver = AiEditSaver(context, AiEditLineageStore(context, database))
        val count = folderCount(volume)
        val challenge = uncertainty { saver.save(request) }
        assertEquals("UNRESOLVED_PRIOR_SAVE", challenge.reason)
        assertEquals(setOf(old.token), challenge.challenge.journalIds)
        assertEquals(count, folderCount(volume))
        val unrelated = saver.save(recipe(original, different))
        created += unrelated.uri
        assertEquals(count + 1, folderCount(volume))
        val confirmed = saver.save(request, acknowledgement = challenge.challenge)
        created += confirmed.uri
        assertEquals(count + 2, folderCount(volume))
        assertEquals("ACKNOWLEDGEMENT_MISMATCH",
            uncertainty { saver.save(request, acknowledgement = challenge.challenge) }.reason)
        assertEquals(count + 2, folderCount(volume))
        assertEquals(old, store.pending().single())
        assertArrayEquals(before, bytes(original))
    }

    @Test fun legacyAcknowledgementIsExactTransactionalAndSurvivesReopen() = runBlocking<Unit> {
        val original = image("legacy-source.jpg", Color.RED)
        val other = image("legacy-other.jpg", Color.YELLOW)
        val candidate = image("legacy-candidate.jpg", Color.BLUE)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        // Construct the previous schema before the first store access.
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use { db ->
            db.execSQL("""CREATE TABLE pending_save(token TEXT PRIMARY KEY NOT NULL,
                volume TEXT NOT NULL, relative_path TEXT NOT NULL, display_name TEXT NOT NULL,
                inserted_uri TEXT)""")
            db.execSQL("INSERT INTO pending_save VALUES (?, ?, ?, ?, NULL)",
                arrayOf("legacy-a", volume, folder, "old-a.jpg"))
        }
        assertFalse(store.pending().single().legacyAcknowledged)
        val diagnostics = mutableListOf<String>()
        val saver = AiEditSaver(context, store, diagnosticObserver = { diagnostics += it })
        fun refusedDiagnostic(detail: String): String {
            val record = diagnostics.last { it.startsWith("SAVE_REFUSED_OR_FAILED correlation=") }
            java.util.UUID.fromString(record.substringBefore('\n').substringAfter("correlation="))
            assertTrue(record.contains(detail))
            assertTrue(record.contains("AiEditSaver"))
            return record
        }
        val request = recipe(original, candidate)
        val count = folderCount(volume)
        val stale = uncertainty { saver.save(request) }
        assertEquals("UNRESOLVED_PRIOR_SAVE", stale.reason)
        val firstDiagnostic = refusedDiagnostic("UNRESOLVED_PRIOR_SAVE")
        // A real unrelated original in a different isolated folder must not inherit this prompt.
        val outsideFolder = "Pictures/ATLAS-AI-Synthetic-${UUID.randomUUID()}/"
        val outside = image("outside-source.jpg", Color.MAGENTA, fixtureFolder = outsideFolder)
        val outsideBefore = bytes(outside)
        val outsideVolume = value(outside, MediaStore.Images.Media.VOLUME_NAME)
        val outsideCount = folderCount(outsideVolume, outsideFolder)
        val outsideCopy = saver.save(recipe(outside, candidate))
        created += outsideCopy.uri
        assertEquals(outsideCount + 1, folderCount(outsideVolume, outsideFolder))
        assertEquals(outsideFolder, value(outsideCopy.uri, MediaStore.Images.Media.RELATIVE_PATH))
        assertArrayEquals(outsideBefore, bytes(outside))
        assertFalse(store.pending().single().legacyAcknowledged)
        assertEquals(count, folderCount(volume))
        store.registerIntent("legacy-b", volume, folder, "old-b.jpg")
        val current = uncertainty { saver.save(request, acknowledgement = stale.challenge) }
        assertEquals("ACKNOWLEDGEMENT_MISMATCH", current.reason)
        val mismatchDiagnostic = refusedDiagnostic("ACKNOWLEDGEMENT_MISMATCH")
        assertNotEquals(firstDiagnostic.substringBefore('\n'), mismatchDiagnostic.substringBefore('\n'))
        assertEquals(setOf("legacy-a", "legacy-b"), current.challenge.legacyIds)
        assertTrue(store.pending().none { it.legacyAcknowledged })
        assertEquals(count, folderCount(volume))
        // Force the local transaction to abort; neither row may be acknowledged
        // and no provider insert may follow, irrespective of update ordering.
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use { db ->
            db.execSQL("""CREATE TRIGGER reject_legacy_ack BEFORE UPDATE OF legacy_acknowledged
                ON pending_save WHEN NEW.token = 'legacy-b'
                BEGIN SELECT RAISE(ABORT, 'synthetic legacy acknowledgement failure'); END""")
        }
        try {
            val unexpected = saver.save(request, acknowledgement = current.challenge)
            created += unexpected.uri
            fail("Acknowledgement transaction should fail")
        } catch (expected: android.database.sqlite.SQLiteException) {
            assertTrue(expected.message.orEmpty().contains("synthetic legacy acknowledgement failure"))
            refusedDiagnostic("synthetic legacy acknowledgement failure")
        }
        assertTrue(store.pending().none { it.legacyAcknowledged })
        assertEquals(count, folderCount(volume))
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use {
            it.execSQL("DROP TRIGGER reject_legacy_ack")
        }
        assertEquals("ACKNOWLEDGEMENT_MISMATCH",
            uncertainty { saver.save(request, acknowledgement = current.challenge) }.reason)
        val fresh = uncertainty { saver.save(request) }
        val published = saver.save(request, acknowledgement = fresh.challenge)
        created += published.uri
        assertEquals(count + 1, folderCount(volume))
        val reopened = AiEditLineageStore(context, database)
        assertEquals(setOf("legacy-a", "legacy-b"), reopened.pending().filter { it.legacyAcknowledged }.map { it.token }.toSet())
        val next = AiEditSaver(context, reopened).save(recipe(other, candidate))
        created += next.uri
        assertEquals(count + 2, folderCount(volume))
        reopened.registerIntent("legacy-c", volume, folder, "old-c.jpg")
        val newChallenge = uncertainty { AiEditSaver(context, reopened).save(request) }
        assertEquals(setOf("legacy-c"), newChallenge.challenge.legacyIds)
        assertEquals(count + 2, folderCount(volume))
        assertEquals(3, reopened.pending().size)
    }

    @Test fun registerAndRecordFailuresDoNotDiscardUnresolvedEvidence() = runBlocking<Unit> {
        val original = image("record-source.jpg", Color.RED)
        val candidate = image("record-candidate.jpg", Color.BLUE)
        val before = bytes(original)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val collection = MediaStore.Images.Media.getContentUri(volume)
        fun folderIds(): Set<Long> = resolver.query(
            MediaStore.setIncludePending(collection), arrayOf(MediaStore.Images.Media._ID),
            MediaStore.Images.Media.RELATIVE_PATH + " = ?", arrayOf(folder), null
        )!!.use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) }
        }
        fun sql(statement: String) {
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use {
                it.execSQL(statement)
            }
        }
        store.pending()
        val ids = folderIds()
        val request = recipe(original, candidate)
        val saver = AiEditSaver(context, store)
        sql("""CREATE TRIGGER reject_register BEFORE INSERT ON pending_save
            BEGIN SELECT RAISE(ABORT, 'synthetic register failure'); END""")
        try {
            val unexpected = saver.save(request)
            created += unexpected.uri
            fail("Register failure must prevent insert")
        } catch (expected: android.database.sqlite.SQLiteException) {
            assertTrue(expected.message.orEmpty().contains("synthetic register failure"))
        }
        assertEquals(ids, folderIds())
        assertTrue(store.pending().isEmpty())
        sql("DROP TRIGGER reject_register")
        sql("""CREATE TRIGGER reject_record BEFORE UPDATE OF inserted_uri ON pending_save
            BEGIN SELECT RAISE(ABORT, 'synthetic durable URI record failure'); END""")
        val failure = uncertainty { saver.save(request) }
        val newIds = folderIds() - ids
        // Collect only newly inserted rows in this test's UUID-specific folder.
        val newUris = newIds.map { android.content.ContentUris.withAppendedId(collection, it) }
        created.addAll(newUris)
        assertEquals(1, newUris.size)
        val orphan = newUris.single()
        assertEquals("SAVE_OUTCOME_UNRESOLVED", failure.reason)
        assertTrue(failure.cause?.message.orEmpty().contains("synthetic durable URI record failure"))
        val retained = store.pending().single()
        assertTrue(retained.bound)
        assertNull(retained.insertedUri)
        assertEquals("1", value(orphan, MediaStore.Images.Media.IS_PENDING))
        assertNull(store.get(orphan.toString()))
        sql("DROP TRIGGER reject_record")
        val reopened = AiEditLineageStore(context, database)
        val resumed = AiEditSaver(context, reopened)
        repeat(2) { resumed.recoverOnStartup() }
        assertEquals(retained, reopened.pending().single())
        assertEquals(ids + newIds, folderIds())
        assertEquals("1", value(orphan, MediaStore.Images.Media.IS_PENDING))
        assertEquals(setOf(retained.token), uncertainty { resumed.save(request) }.challenge.journalIds)
        assertEquals(ids + newIds, folderIds())
        assertArrayEquals(before, bytes(original))
    }

    @Test fun mixedKeyedAndLegacyChallengeRetainsHistoryAfterFailedConfirmedAttempt() = runBlocking<Unit> {
        val original = image("mixed-source.jpg", Color.RED)
        val candidate = image("mixed-candidate.jpg", Color.BLUE)
        val otherCandidate = image("mixed-other.jpg", Color.GREEN)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val request = recipe(original, candidate)
        val other = recipe(original, otherCandidate)
        val failing = AiEditSaver(context, store, afterInsert = {
            created += it
            throw IllegalStateException("synthetic mixed attempt failure")
        })
        uncertainty { failing.save(request) }
        val first = store.pending().single()
        store.registerIntent("legacy-mixed", volume, folder, "legacy-mixed.jpg")
        val saver = AiEditSaver(context, store)
        val count = folderCount(volume)
        val initial = uncertainty { saver.save(request) }
        assertEquals(setOf(first.token, "legacy-mixed"), initial.challenge.journalIds)
        assertEquals(setOf("legacy-mixed"), initial.challenge.legacyIds)
        // Leaving without a confirmation does not change the durable history.
        assertFalse(store.pending().single { it.token == "legacy-mixed" }.legacyAcknowledged)
        assertEquals("ACKNOWLEDGEMENT_MISMATCH",
            uncertainty { saver.save(other, acknowledgement = initial.challenge) }.reason)
        assertEquals(count, folderCount(volume))
        assertFalse(store.pending().single { it.token == "legacy-mixed" }.legacyAcknowledged)
        val fresh = uncertainty { saver.save(request) }
        val failedNew = uncertainty { failing.save(request, acknowledgement = fresh.challenge) }
        assertEquals("SAVE_OUTCOME_UNRESOLVED", failedNew.reason)
        assertEquals(count + 1, folderCount(volume))
        val reopened = AiEditLineageStore(context, database)
        val retained = reopened.pending()
        assertTrue(retained.single { it.token == "legacy-mixed" }.legacyAcknowledged)
        assertEquals(first, retained.single { it.token == first.token })
        val keyed = retained.filter { it.bound }
        assertEquals(2, keyed.size)
        assertTrue(keyed.none { it.legacyAcknowledged })
        val resumed = AiEditSaver(context, reopened)
        val next = uncertainty { resumed.save(request) }
        assertEquals(keyed.map { it.token }.toSet(), next.challenge.journalIds)
        assertTrue(next.challenge.legacyIds.isEmpty())
        assertEquals(count + 1, folderCount(volume))
        val healthy = resumed.save(other)
        created += healthy.uri
        assertEquals(count + 2, folderCount(volume))
        assertEquals(retained.toSet(), reopened.pending().toSet())
    }


    @Test fun lostInsertReplyRetainsUnrecordedUriAndNeverReinsertsAutomatically() = runBlocking<Unit> {
        val original = image("lost-reply-source.jpg", Color.RED)
        val candidate = image("lost-reply-candidate.jpg", Color.BLUE)
        val before = bytes(original)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val count = folderCount(volume)
        val fault = IllegalStateException("synthetic provider inserted but reply was lost")
        val saver = AiEditSaver(context, store, beforeInsertReply = {
            created += it
            throw fault
        })
        val failed = uncertainty { saver.save(recipe(original, candidate)) }
        assertEquals(fault.message, failed.cause?.message)
        val durable = store.pending().single()
        assertTrue(durable.bound)
        assertNull(durable.insertedUri)
        val orphan = created.last()
        assertEquals("1", value(orphan, MediaStore.Images.Media.IS_PENDING))
        assertEquals(count + 1, folderCount(volume))
        val reopened = AiEditLineageStore(context, database)
        val resumed = AiEditSaver(context, reopened)
        repeat(2) { resumed.recoverInterruptedSaves() }
        assertEquals(durable, reopened.pending().single())
        assertEquals("1", value(orphan, MediaStore.Images.Media.IS_PENDING))
        assertEquals(setOf(durable.token), uncertainty {
            resumed.save(recipe(original, candidate))
        }.challenge.journalIds)
        assertEquals(count + 1, folderCount(volume))
        assertArrayEquals(before, bytes(original))
    }

    @Test fun publishThenThrowReturnsSuccessOnlyWithDurableProof() = runBlocking<Unit> {
        val original = image("publish-reply-source.jpg", Color.RED)
        val candidate = image("publish-reply-candidate.jpg", Color.BLUE)
        val before = bytes(original)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val count = folderCount(volume)
        var refreshes = 0
        val fault = IllegalStateException("synthetic publication reply lost")
        val saved = AiEditSaver(context, store, afterPublish = {
            created += it
            throw fault
        }).save(recipe(original, candidate), onRefresh = { refreshes++ })
        assertEquals(1, refreshes)
        assertEquals("0", value(saved.uri, MediaStore.Images.Media.IS_PENDING))
        assertEquals(saved.lineage, store.get(saved.uri.toString()))
        assertTrue(store.pending().isEmpty())
        assertEquals(count + 1, folderCount(volume))
        // A different accepted candidate reaches publication, but its durable
        // lineage is absent: the same provider outcome must stay uncertain.
        val other = image("publish-missing-lineage.jpg", Color.GREEN)
        val countBeforeOther = folderCount(volume)
        val missing = uncertainty {
            AiEditSaver(context, store, afterPublish = { uri ->
                created += uri
                android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use { db ->
                    assertEquals(1, db.delete("edit_lineage", "edited_uri = ?", arrayOf(uri.toString())))
                }
                throw fault
            }).save(recipe(original, other), onRefresh = { refreshes++ })
        }
        assertEquals(fault.message, missing.cause?.message)
        val row = store.pending().single()
        val uri = Uri.parse(requireNotNull(row.insertedUri))
        assertNull(store.get(uri.toString()))
        assertEquals(1, refreshes)
        assertEquals("0", value(uri, MediaStore.Images.Media.IS_PENDING))
        val reopened = AiEditLineageStore(context, database)
        AiEditSaver(context, reopened).recoverInterruptedSaves()
        assertEquals(row, reopened.pending().single())
        assertEquals(countBeforeOther + 1, folderCount(volume))
        assertArrayEquals(before, bytes(original))
    }

    @Test fun recoveryQueryFaultModelsRetainPublishedJournalAndActualProviderRow() = runBlocking<Unit> {
        val original = image("query-fault-source.jpg", Color.RED)
        val candidate = image("query-fault-candidate.jpg", Color.BLUE)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val count = folderCount(volume)
        val fault = IllegalStateException("synthetic publication reply lost", IllegalArgumentException("synthetic nested cause"))
        fault.addSuppressed(IllegalStateException("synthetic suppressed detail"))
        val diagnostics = mutableListOf<String>()
        var refreshes = 0
        val failed = uncertainty {
            AiEditSaver(context, store, afterPublish = {
                created += it
                throw fault
            }, recoveryQuery = { _, _ -> null }, diagnosticObserver = { diagnostics += it }).save(recipe(original, candidate),
                onRefresh = { refreshes++ })
        }
        assertSame(fault, failed.cause)
        assertEquals(0, refreshes)
        val durable = store.pending().single()
        fun diagnostic(reason: String): String = diagnostics.single { it.startsWith("$reason correlation=${durable.token}\n") }
        val attempt = diagnostic("SAVE_ATTEMPT_FAILED")
        assertTrue(attempt.contains("synthetic publication reply lost"))
        assertTrue(attempt.contains("Caused by: java.lang.IllegalArgumentException: synthetic nested cause"))
        assertTrue(attempt.contains("Suppressed: java.lang.IllegalStateException: synthetic suppressed detail"))
        assertTrue(attempt.contains("AiEditSaverAndroidTest"))
        diagnostic("PROVIDER_NULL_CURSOR")
        diagnostic("SAVE_REFUSED_OR_FAILED")
        val uri = Uri.parse(requireNotNull(durable.insertedUri))
        val id = android.content.ContentUris.parseId(uri)
        val lineage = requireNotNull(store.get(uri.toString()))
        val name = value(uri, MediaStore.Images.Media.DISPLAY_NAME)
        val correct = arrayOf<Any?>(id, 0, context.packageName, folder)
        // Explicitly modeled cursor faults; real provider state is checked
        // independently after each recovery, not inferred from these models.
        val models = listOf(
            "zero" to emptyList<Array<Any?>>(),
            "multiple" to listOf(correct, correct),
            "id" to listOf(arrayOf<Any?>(id + 1, 0, context.packageName, folder)),
            "owner" to listOf(arrayOf<Any?>(id, 0, "synthetic.other.package", folder)),
            "path" to listOf(arrayOf<Any?>(id, 0, context.packageName, "Pictures/Elsewhere/")),
            "null state" to listOf(arrayOf<Any?>(id, null, context.packageName, folder)),
            "invalid state" to listOf(arrayOf<Any?>(id, 2, context.packageName, folder)),
            "pending" to listOf(arrayOf<Any?>(id, 1, context.packageName, folder))
        )
        fun retained(label: String) {
            val reopened = AiEditLineageStore(context, database)
            assertEquals(label, durable, reopened.pending().single())
            assertEquals(label, lineage, reopened.get(uri.toString()))
            assertEquals(label, "0", value(uri, MediaStore.Images.Media.IS_PENDING))
            assertEquals(label, name, value(uri, MediaStore.Images.Media.DISPLAY_NAME))
            assertEquals(label, count + 1, folderCount(volume))
        }
        retained("null cursor in catch")
        val reasons = listOf("PROVIDER_ZERO_ROWS", "PROVIDER_MULTIPLE_ROWS", "PROVIDER_ID_MISMATCH",
            "PROVIDER_OWNER_MISMATCH", "PROVIDER_PATH_MISMATCH", "PROVIDER_PENDING_STATE_UNKNOWN",
            "PROVIDER_PENDING_STATE_UNKNOWN", "PROVIDER_STILL_PENDING")
        for ((index, model) in models.withIndex()) {
            val (label, rows) = model
            diagnostics.clear()
            val reopened = AiEditLineageStore(context, database)
            AiEditSaver(context, reopened, recoveryQuery = { queried, columns ->
                assertEquals(MediaStore.setIncludePending(uri), queried)
                android.database.MatrixCursor(columns).apply { rows.forEach { addRow(it) } }
            }, diagnosticObserver = { diagnostics += it }).recoverInterruptedSaves()
            diagnostic(reasons[index])
            retained(label)
        }
        diagnostics.clear()
        AiEditSaver(context, store, recoveryQuery = { _, _ ->
            throw IllegalStateException("synthetic provider query failure")
        }, diagnosticObserver = { diagnostics += it }).recoverInterruptedSaves()
        assertTrue(diagnostic("RECOVERY_QUERY_OR_JOURNAL_FAILED").contains("synthetic provider query failure"))
        retained("query exception")
        diagnostics.clear()
        val cancellation = kotlinx.coroutines.CancellationException("synthetic recovery cancellation")
        try {
            AiEditSaver(context, store, recoveryQuery = { _, _ -> throw cancellation },
                diagnosticObserver = { diagnostics += it }).recoverOnStartup()
            fail("Cancellation must escape startup recovery")
        } catch (expected: kotlinx.coroutines.CancellationException) {
            assertEquals(cancellation.message, expected.message)
        }
        assertTrue("Cancellation must not become uncertainty", diagnostics.isEmpty())
        retained("startup cancellation")
        val reopened = AiEditLineageStore(context, database)
        // A published exact provider row cannot compensate for mismatched durable operation binding.
        val mismatched = lineage.copy(operationToken = UUID.randomUUID().toString())
        // put is deliberately insert-only; replace just this synthetic fixture row.
        assertTrue(reopened.remove(uri.toString()))
        reopened.put(mismatched)
        diagnostics.clear()
        AiEditSaver(context, reopened, diagnosticObserver = { diagnostics += it }).recoverInterruptedSaves()
        diagnostic("LINEAGE_BINDING_MISMATCH")
        assertEquals(durable, reopened.pending().single())
        assertEquals(mismatched, reopened.get(uri.toString()))
        assertEquals("0", value(uri, MediaStore.Images.Media.IS_PENDING))
        assertEquals(count + 1, folderCount(volume))
        assertTrue(reopened.remove(uri.toString()))
        reopened.put(lineage)
        AiEditSaver(context, reopened).recoverInterruptedSaves()
        assertTrue(reopened.pending().isEmpty())
        assertEquals(lineage, reopened.get(uri.toString()))
        assertEquals(name, value(uri, MediaStore.Images.Media.DISPLAY_NAME))
        assertEquals(count + 1, folderCount(volume))
    }


    @Test fun failedSaveRetainsOriginalAndSuppressedLocalRecoveryFailure() = runBlocking<Unit> {
        val original = image("cleanup-fault-source.jpg", Color.RED)
        val candidate = image("cleanup-fault-candidate.jpg", Color.BLUE)
        val before = bytes(original)
        val diagnostics = mutableListOf<String>()
        val primary = IllegalStateException("synthetic post-record fault")
        var durable: AiEditLineageStore.PendingSave? = null
        fun sql(statement: String) {
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use {
                it.execSQL(statement)
            }
        }
        var renamed = false
        try {
            val failure = uncertainty {
                AiEditSaver(context, store, diagnosticObserver = { diagnostics += it }, afterInsert = {
                    created += it
                    durable = store.pending().single()
                    // Isolated SQLite fixture: journal read fails while original row remains intact.
                    sql("ALTER TABLE pending_save RENAME COLUMN token TO synthetic_hidden_token")
                    renamed = true
                    throw primary
                }).save(recipe(original, candidate))
            }
            val recorded = requireNotNull(durable)
            assertSame(primary, failure.cause)
            val suppressed = primary.suppressed.single()
            assertTrue(suppressed is android.database.sqlite.SQLiteException)
            assertTrue(suppressed.message.orEmpty().contains("token"))
            assertEquals(setOf(recorded.token), failure.challenge.journalIds)
            val cleanup = diagnostics.single {
                it.startsWith("FAILED_SAVE_LOCAL_RECOVERY_FAILED correlation=${recorded.token}\n")
            }
            assertTrue(cleanup.contains(suppressed.message.orEmpty()))
            val outcome = diagnostics.single {
                it.startsWith("SAVE_REFUSED_OR_FAILED correlation=${recorded.token}\n")
            }
            assertTrue(outcome.contains("synthetic post-record fault"))
            assertTrue(outcome.contains("Suppressed:"))
            assertTrue(outcome.contains("token"))
            diagnostics.clear()
            try {
                AiEditSaver(context, store, diagnosticObserver = { diagnostics += it }).recoverOnStartup()
                fail("Startup journal read failure must propagate")
            } catch (expected: android.database.sqlite.SQLiteException) {
                val startup = diagnostics.single()
                assertTrue(startup.startsWith("STARTUP_RECOVERY_FAILED correlation="))
                assertFalse(startup.startsWith("STARTUP_RECOVERY_FAILED correlation=none"))
                assertTrue(startup.contains(expected.message.orEmpty()))
            }
        } finally {
            if (renamed) sql("ALTER TABLE pending_save RENAME COLUMN synthetic_hidden_token TO token")
        }
        val recorded = requireNotNull(durable)
        val reopened = AiEditLineageStore(context, database)
        AiEditSaver(context, reopened).recoverOnStartup()
        assertEquals(recorded, reopened.pending().single())
        val uri = Uri.parse(requireNotNull(recorded.insertedUri))
        assertEquals("1", value(uri, MediaStore.Images.Media.IS_PENDING))
        assertNull(reopened.get(uri.toString()))
        assertArrayEquals(before, bytes(original))
    }

    @Test fun movedPublishedRowAndWrongCollectionRemainUnresolvedUntilExactProof() = runBlocking<Unit> {
        val original = image("moved-source.jpg", Color.RED)
        val candidate = image("moved-candidate.jpg", Color.BLUE)
        val before = bytes(original)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        val failed = uncertainty {
            AiEditSaver(context, store, afterPublish = {
                created += it
                throw IllegalStateException("synthetic publish reply lost")
            }, recoveryQuery = { _, _ -> null }).save(recipe(original, candidate))
        }
        assertEquals("SAVE_OUTCOME_UNRESOLVED", failed.reason)
        val durable = store.pending().single()
        val uri = Uri.parse(requireNotNull(durable.insertedUri))
        val lineage = requireNotNull(store.get(uri.toString()))
        // A real provider move within this test's unique synthetic directory.
        val moved = folder + "Moved/"
        val renamed = "renamed-synthetic.jpg"
        assertEquals(1, resolver.update(uri, ContentValues().apply {
            put(MediaStore.Images.Media.RELATIVE_PATH, moved)
            put(MediaStore.Images.Media.DISPLAY_NAME, renamed)
        }, null, null))
        assertEquals(moved, value(uri, MediaStore.Images.Media.RELATIVE_PATH))
        assertEquals(renamed, value(uri, MediaStore.Images.Media.DISPLAY_NAME))
        val wrongToken = UUID.randomUUID().toString()
        val wrongCollection = android.content.ContentUris.withAppendedId(
            MediaStore.Files.getContentUri(volume), android.content.ContentUris.parseId(uri)).toString()
        store.registerIntent(wrongToken, volume, folder, durable.displayName,
            durable.originalUri, durable.originalRevision, durable.acceptanceKey)
        store.recordInserted(wrongToken, wrongCollection)
        val wrong = store.pending().single { it.token == wrongToken }
        val reopened = AiEditLineageStore(context, database)
        repeat(2) { AiEditSaver(context, reopened).recoverInterruptedSaves() }
        assertEquals(setOf(durable, wrong), reopened.pending().toSet())
        assertEquals(lineage, reopened.get(uri.toString()))
        assertEquals(moved, value(uri, MediaStore.Images.Media.RELATIVE_PATH))
        assertEquals(renamed, value(uri, MediaStore.Images.Media.DISPLAY_NAME))
        // Restore the original folder, but not the original temporary/final
        // name: exact durable URI binding, not a filename, proves publication.
        assertEquals(1, resolver.update(uri, ContentValues().apply {
            put(MediaStore.Images.Media.RELATIVE_PATH, folder)
        }, null, null))
        AiEditSaver(context, reopened).recoverInterruptedSaves()
        assertEquals(wrong, reopened.pending().single())
        assertEquals(lineage, reopened.get(uri.toString()))
        assertEquals("0", value(uri, MediaStore.Images.Media.IS_PENDING))
        assertEquals(renamed, value(uri, MediaStore.Images.Media.DISPLAY_NAME))
        assertArrayEquals(before, bytes(original))
    }

    @Test fun refusedAndAmbiguousUndoKeepJournalAndLineageAcrossReopen() = runBlocking<Unit> {
        val original = image("ambiguous-undo-source.jpg", Color.RED)
        val other = image("ambiguous-undo-other.jpg", Color.YELLOW)
        val candidate = image("ambiguous-undo-candidate.jpg", Color.BLUE)
        val before = bytes(original)
        val otherBefore = bytes(other)
        val volume = value(original, MediaStore.Images.Media.VOLUME_NAME)
        store.pending()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use { db ->
            db.execSQL("""CREATE TRIGGER reject_finish BEFORE DELETE ON pending_save
                BEGIN SELECT RAISE(ABORT, 'synthetic finish failure'); END""")
        }
        val saver = AiEditSaver(context, store)
        val saved = saver.save(recipe(original, candidate))
        created += saved.uri
        val durable = store.pending().single()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use {
            it.execSQL("DROP TRIGGER reject_finish")
        }
        val secondToken = UUID.randomUUID().toString()
        store.registerIntent(secondToken, volume, folder, durable.displayName,
            durable.originalUri, durable.originalRevision, durable.acceptanceKey)
        store.recordInserted(secondToken, saved.uri.toString())
        val history = store.pending().toSet()
        val lineage = requireNotNull(store.get(saved.uri.toString()))
        val count = folderCount(volume)
        assertEquals(AiEditUndoOutcome.FAILED, saver.undoPublished(saved.copy(originalUri = other)))
        assertEquals(history, store.pending().toSet())
        assertEquals(lineage, store.get(saved.uri.toString()))
        assertEquals(count, folderCount(volume))
        // Existing authorized Undo may remove the published copy; ambiguity
        // must prevent only the local journal/lineage finalization.
        assertEquals(AiEditUndoOutcome.REMOVED, saver.undoPublished(saved))
        assertEquals(count - 1, folderCount(volume))
        val reopened = AiEditLineageStore(context, database)
        assertEquals(history, reopened.pending().toSet())
        assertEquals(lineage, reopened.get(saved.uri.toString()))
        val resumed = AiEditSaver(context, reopened)
        resumed.recoverInterruptedSaves()
        assertEquals(AiEditUndoOutcome.REMOVED, resumed.undoPublished(saved))
        assertEquals(history, reopened.pending().toSet())
        assertEquals(lineage, reopened.get(saved.uri.toString()))
        assertEquals(count - 1, folderCount(volume))
        assertArrayEquals(before, bytes(original))
        assertArrayEquals(otherBefore, bytes(other))
    }

    @Test fun undoFinalizesExactLeftoverJournalAfterPublication() = runBlocking<Unit> {
        val original = image("undo-journal-source.jpg", Color.RED)
        val candidate = image("undo-journal-candidate.jpg", Color.BLUE)
        val before = bytes(original)
        val saver = AiEditSaver(context, store)
        // Simulate a failed journal finalization without changing the provider.
        store.pending()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use { db ->
            db.execSQL("""CREATE TRIGGER reject_finish BEFORE DELETE ON pending_save
                BEGIN SELECT RAISE(ABORT, 'synthetic finish failure'); END""")
        }
        val saved = saver.save(recipe(original, candidate))
        created += saved.uri
        assertEquals(saved.uri.toString(), store.pending().single().insertedUri)
        assertNotNull(store.get(saved.uri.toString()))
        // Local cleanup fails after successful provider Undo; both local rows survive.
        assertEquals(AiEditUndoOutcome.REMOVED, saver.undoPublished(saved))
        assertNotNull(store.get(saved.uri.toString()))
        assertEquals(1, store.pending().size)
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(database, null).use {
            it.execSQL("DROP TRIGGER reject_finish")
        }
        // The ALREADY_GONE path uses the exact Save result, not absence alone.
        val reopened = AiEditLineageStore(context, database)
        val resumed = AiEditSaver(context, reopened)
        assertEquals(AiEditUndoOutcome.REMOVED, resumed.undoPublished(saved))
        assertNull(reopened.get(saved.uri.toString()))
        assertTrue(reopened.pending().isEmpty())
        val next = resumed.save(recipe(original, candidate))
        created += next.uri
        assertArrayEquals(before, bytes(original))
    }

    @Test fun explicitKeepGpsCopiesOnlySourceCoordinates() = runBlocking {
        val original = image("gps-source-" + UUID.randomUUID() + ".jpg", Color.RED, withExif = true)
        val candidate = image("gps-candidate-" + UUID.randomUUID() + ".jpg", Color.BLUE)
        val saved = AiEditSaver(context, store).save(
            recipe(original, candidate, keepGps = true))
        created += saved.uri
        assertEquals(exif(original).getAttribute(ExifInterface.TAG_GPS_LATITUDE),
            exif(saved.uri).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertEquals("ATLAS AI Edit",
            exif(saved.uri).getAttribute(ExifInterface.TAG_SOFTWARE))
    }

    @Test fun uploadCopyRemovesPersonalMetadataBeforeNetworkAdaptersReceiveIt() {
        val original = image("upload-" + UUID.randomUUID() + ".jpg", Color.RED, withExif = true)
        val temporary = AiEditSaver(context, store).createSanitizedUploadCopy(original)
        try {
            assertTrue(temporary.length() > 0)
            val stripped = ExifInterface(temporary.absolutePath)
            assertNull(stripped.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
            assertNull(stripped.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        } finally {
            assertTrue(temporary.delete())
        }
    }

    /** AIE-21: session Undo deletes exactly the published copy; the original never changes. */
    @Test fun undoDeletesOnlyTheExactPublishedCopyAndForgetsItsLineage() = runBlocking {
        val original = image("undo-source-" + UUID.randomUUID() + ".jpg", Color.RED)
        val sibling = image("undo-sibling-" + UUID.randomUUID() + ".jpg", Color.GREEN)
        val candidate = image("undo-candidate-" + UUID.randomUUID() + ".jpg", Color.BLUE)
        val before = bytes(original)
        val saver = AiEditSaver(context, store)
        val result = saver.save(recipe(original, candidate))
        created += result.uri
        var refreshed = 0
        assertEquals(AiEditUndoOutcome.REMOVED, saver.undoPublished(result, onRefresh = { refreshed++ }))
        assertEquals(1, refreshed)
        resolver.query(MediaStore.setIncludePending(result.uri), arrayOf(MediaStore.Images.Media._ID),
            null, null, null)!!.use { assertFalse("Undone copy must be gone", it.moveToFirst()) }
        assertNull(store.get(result.uri.toString()))
        assertArrayEquals("Original MediaStore bytes must never change", before, bytes(original))
        assertEquals("0", value(sibling, MediaStore.Images.Media.IS_PENDING))
        // Undo again: the copy is already gone, nothing else is touched.
        assertEquals(AiEditUndoOutcome.REMOVED, saver.undoPublished(result))
        assertArrayEquals(before, bytes(original))
    }

    @Test fun undoRemainsRemovedWhenRefreshThrowsAfterConfirmedDeletion() = runBlocking {
        val original = image("undo-refresh-source-" + UUID.randomUUID() + ".jpg", Color.RED)
        val candidate = image("undo-refresh-candidate-" + UUID.randomUUID() + ".jpg", Color.BLUE)
        val before = bytes(original)
        val saver = AiEditSaver(context, store)
        val result = saver.save(recipe(original, candidate))
        created += result.uri
        assertEquals(AiEditUndoOutcome.REMOVED, saver.undoPublished(result) {
            throw IllegalStateException("synthetic post-delete refresh failure")
        })
        resolver.query(MediaStore.setIncludePending(result.uri), arrayOf(MediaStore.Images.Media._ID),
            null, null, null)!!.use { assertFalse(it.moveToFirst()) }
        assertArrayEquals(before, bytes(original))
        assertNull(store.get(result.uri.toString()))
    }

    @Test fun undoRefusesTheOriginalAndRowsWithoutMatchingLineage() = runBlocking {
        val original = image("undo-refuse-" + UUID.randomUUID() + ".jpg", Color.RED)
        val other = image("undo-other-" + UUID.randomUUID() + ".jpg", Color.YELLOW)
        val candidate = image("undo-refuse-candidate-" + UUID.randomUUID() + ".jpg", Color.BLUE)
        val before = bytes(original)
        val otherBefore = bytes(other)
        val saver = AiEditSaver(context, store)
        val result = saver.save(recipe(original, candidate))
        created += result.uri
        // Pointing Undo at the original, or at an app-owned row with no lineage, deletes nothing.
        assertEquals(AiEditUndoOutcome.FAILED, saver.undoPublished(result.copy(uri = original)))
        assertEquals(AiEditUndoOutcome.FAILED, saver.undoPublished(result.copy(uri = other)))
        // Lineage that names a different original is refused too.
        assertEquals(AiEditUndoOutcome.FAILED, saver.undoPublished(result.copy(originalUri = other)))
        assertArrayEquals(before, bytes(original))
        assertArrayEquals(otherBefore, bytes(other))
        assertEquals("0", value(result.uri, MediaStore.Images.Media.IS_PENDING))
        assertNotNull(store.get(result.uri.toString()))
    }
}
