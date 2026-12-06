package nl.atlas.gallery.featureaiedit.save

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.atlas.gallery.GalleryViewModel
import nl.atlas.gallery.clearViewerMetadataCache
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.security.MessageDigest
import java.nio.ByteBuffer

/**
 * Save ONLY an accepted candidate, always as a new MediaStore image. Never opens
 * the original for writing, requests storage permissions or makes a network call.
 *
 * The remote/UI adapter owns temporary candidate cleanup. Call from a coroutine;
 * publishing, EXIF and journal IO run on IO; callbacks run on Main.
 */
internal class AiEditSaver(
    private val context: Context,
    private val lineageStore: AiEditLineageStore = AiEditLineageStore(context),
    // Test-only fault seams; defaults use the real provider and no callbacks.
    private val beforeInsertReply: (Uri) -> Unit = {},
    private val afterPublish: (Uri) -> Unit = {},
    private val recoveryQuery: ((Uri, Array<String>) -> Cursor?)? = null,
    // Observe exactly the local diagnostic text in synthetic instrumentation.
    private val diagnosticObserver: (String) -> Unit = {},
    /** Deterministic fault injection for instrumented tests, after journaling. */
    private val afterInsert: (Uri) -> Unit = {}
) {
    private val resolver: ContentResolver = context.contentResolver

    private data class SourceFacts(
        val name: String, val relativePath: String, val volume: String,
        val dateTaken: Long?
    )

    private fun sourceFacts(uri: Uri): SourceFacts {
        check(uri.scheme == "content" && uri.authority == "media")
        val columns = arrayOf(
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.VOLUME_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.MIME_TYPE
        )
        return resolver.query(uri, columns, null, null, null)?.use { cursor ->
            check(cursor.moveToFirst()) { "Selected original is no longer available" }
            val mime = cursor.getString(4)
            check(mime?.startsWith("image/") == true) { "AI Edit source must be an image" }
            val path = cursor.getString(1)
            val volume = cursor.getString(2)
            check(!path.isNullOrBlank() && !volume.isNullOrBlank())
            check(volume in MediaStore.getExternalVolumeNames(context)) {
                "Original media volume is no longer mounted"
            }
            SourceFacts(
                name = cursor.getString(0) ?: error("Original has no name"),
                relativePath = path,
                volume = volume,
                dateTaken = if (cursor.isNull(3)) null else cursor.getLong(3)
            )
        } ?: error("Cannot inspect original MediaStore image")
    }

    private fun collection(volume: String): Uri =
        MediaStore.Images.Media.getContentUri(volume)

    private fun existingNames(source: SourceFacts): Set<String> {
        val names = HashSet<String>()
        resolver.query(MediaStore.setIncludePending(collection(source.volume)),
            arrayOf(MediaStore.Images.Media.DISPLAY_NAME),
            MediaStore.Images.Media.RELATIVE_PATH + " = ?",
            arrayOf(source.relativePath), null
        )?.use { cursor ->
            while (cursor.moveToNext()) cursor.getString(0)?.let(names::add)
        } ?: error("Cannot check source folder for name collisions")
        return names
    }

    private fun compressPixels(input: Uri, format: AiEditImageFormat, output: OutputStream) {
        // ImageDecoder applies the candidate's orientation to actual pixels.
        // No downsampling: accept/save at the exact candidate output resolution.
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, input)) {
                decoder, _, _ -> decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        try {
            val compression = when (format) {
                AiEditImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
                AiEditImageFormat.PNG -> Bitmap.CompressFormat.PNG
                AiEditImageFormat.WEBP ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    else error("Lossless WebP encoding requires Android 11")
            }
            check(bitmap.compress(compression, 100, output)) { "Image encoding failed" }
            output.flush()
        } finally {
            bitmap.recycle()
        }
    }

    private fun copyExif(original: Uri, target: Uri, candidate: AiEditCandidate) {
        val originalExif = resolver.openInputStream(original)?.use { ExifInterface(it) }
            ?: error("Cannot read original capture metadata")
        // Freshly encoded pixels contain no original/candidate metadata. Explicit
        // allowlist only; candidate GPS, camera serial, maker notes, comments and
        // user-identifying metadata can never propagate by accident.
        resolver.openFileDescriptor(target, "rw")?.use { descriptor ->
            val outputExif = ExifInterface(descriptor.fileDescriptor)
            val keep = mutableListOf(
                ExifInterface.TAG_DATETIME,
                ExifInterface.TAG_DATETIME_ORIGINAL,
                ExifInterface.TAG_DATETIME_DIGITIZED
            )
            if (candidate.keepGps) keep += listOf(
                ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
                ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
                ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF
            )
            for (tag in keep) originalExif.getAttribute(tag)?.let {
                outputExif.setAttribute(tag, it)
            }
            outputExif.setAttribute(ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString())
            outputExif.setAttribute(ExifInterface.TAG_SOFTWARE, "ATLAS AI Edit")
            // Provider/model are already bounded by AiEditCandidate validation.
            outputExif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION,
                if (candidate.identity == null) candidate.provider + "/" + candidate.model
                else "ATLAS AI identity edit")
            outputExif.saveAttributes()
        } ?: error("Cannot write new image metadata")
    }

    /**
     * #458: add the portable AI label (IPTC Digital Source Type in XMP) to
     * the still-pending copy, after EXIF so the platform writer cannot drop
     * it. Only this app-owned pending row is rewritten; never the original.
     */
    private fun embedAiXmp(target: Uri, format: AiEditImageFormat) {
        val encoded = resolver.openInputStream(target)?.use { it.readBytes() }
            ?: error("Cannot read new image for AI metadata")
        val labelled = AiEditXmp.embed(encoded, format)
        resolver.openOutputStream(target, "wt")?.use { it.write(labelled) }
            ?: error("Cannot write AI metadata")
    }

    private fun pendingValues(source: SourceFacts, name: String,
                              format: AiEditImageFormat): ContentValues =
        ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.RELATIVE_PATH, source.relativePath)
            put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
            put(MediaStore.Images.Media.IS_PENDING, 1)
            if (source.dateTaken != null && source.dateTaken > 0L)
                put(MediaStore.Images.Media.DATE_TAKEN, source.dateTaken)
        }

    /**
     * Journal a token-specific temporary filename before insert. The final
     * _AI_n name is not a safe recovery identity: another app-owned insert
     * can legitimately have that name before the URI is recorded.
     */
    /** A file candidate must be a regular file inside this app's private cache or files folder. */
    private fun checkCandidateLocation(uri: Uri) {
        if (uri.scheme != "file") return
        val file = java.io.File(requireNotNull(uri.path) { "Candidate has no path" }).canonicalFile
        val roots = listOf(context.cacheDir, context.filesDir).map { it.canonicalFile }
        check(file.isFile && roots.any { file.path.startsWith(it.path + java.io.File.separator) }) {
            "Candidate is not an app-private file"
        }
    }

    private fun acceptanceKey(candidate: AiEditCandidate, source: SourceFacts): String {
        val originalId = ContentUris.parseId(candidate.originalUri)
        check(originalId >= 0) { "Original MediaStore id is invalid" }
        val canonical = ContentUris.withAppendedId(collection(source.volume), originalId).toString()
        val pixels = MessageDigest.getInstance("SHA-256")
        resolver.openInputStream(candidate.candidateUri)?.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) pixels.update(buffer, 0, count)
            }
        } ?: error("Cannot read accepted candidate for retry correlation")
        val digest = MessageDigest.getInstance("SHA-256")
        fun field(value: ByteArray) {
            digest.update(ByteBuffer.allocate(4).putInt(value.size).array())
            digest.update(value)
        }
        fun field(value: String) = field(value.toByteArray(Charsets.UTF_8))
        field("atlas-copy-acceptance-v1")
        field(canonical); field(candidate.originalRevision); field(pixels.digest())
        field(candidate.format.name); field(candidate.keepGps.toString())
        // These fields affect the EXIF description. Other provenance-only settings
        // do not affect the encoded output and do not widen the retry correlation.
        field(if (candidate.identity == null) candidate.provider + "/" + candidate.model else "identity")
        return "v1:" + digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun challenge(key: String, source: SourceFacts): AiEditSaveChallenge {
        val pending = lineageStore.pending()
        val legacy = pending.filter { !it.bound && !it.legacyAcknowledged &&
            it.volume == source.volume && it.relativePath == source.relativePath }.map { it.token }.toSet()
        val keyed = pending.filter { it.bound && it.acceptanceKey == key }.map { it.token }.toSet()
        return AiEditSaveChallenge(key, legacy + keyed, legacy)
    }

    private fun saveBlocking(candidate: AiEditCandidate, acknowledgement: AiEditSaveChallenge?,
                             token: String): AiEditSaveResult {
        checkCandidateLocation(candidate.candidateUri)
        recoverInterruptedSaves()
        val source = sourceFacts(candidate.originalUri)
        val key = acceptanceKey(candidate, source)
        val current = challenge(key, source)
        if (acknowledgement == null) {
            if (current.journalIds.isNotEmpty())
                throw AiEditSaveUncertainException(current, "UNRESOLVED_PRIOR_SAVE")
        } else {
            val unused = acknowledgement.consume()
            if (!unused || acknowledgement.acceptanceKey != key || acknowledgement.journalIds != current.journalIds ||
                acknowledgement.legacyIds != current.legacyIds)
                throw AiEditSaveUncertainException(current, "ACKNOWLEDGEMENT_MISMATCH")
            lineageStore.acknowledgeLegacy(current.legacyIds)
        }
        val name = AiEditNaming.next(source.name, candidate.format, existingNames(source))
        val temporaryName = AiEditNaming.pendingName(token, candidate.format)
        lineageStore.registerIntent(token, source.volume, source.relativePath, temporaryName,
            candidate.originalUri.toString(), candidate.originalRevision, key)
        var insertedForDiagnostic: Uri? = null
        try {
            val inserted = resolver.insert(collection(source.volume),
                pendingValues(source, temporaryName, candidate.format))?.also(beforeInsertReply)
                ?: error("MediaStore refused the new AI edit")
            insertedForDiagnostic = inserted
            // After this durable write, recovery uses the exact URI even
            // when MediaStore has renamed the image for publication.
            lineageStore.recordInserted(token, inserted.toString())
            afterInsert(inserted)
            resolver.openOutputStream(inserted, "w")?.use {
                compressPixels(candidate.candidateUri, candidate.format, it)
            } ?: error("Cannot write accepted image")
            copyExif(candidate.originalUri, inserted, candidate)
            embedAiXmp(inserted, candidate.format)
            val lineage = AiEditLineage(
                editedUri = inserted.toString(),
                originalUri = candidate.originalUri.toString(),
                originalRevision = candidate.originalRevision,
                provider = candidate.provider,
                model = candidate.model,
                modelVersion = candidate.modelVersion,
                prompt = candidate.prompt,
                settingsJson = candidate.settingsJson,
                createdAtMillis = candidate.createdAtMillis,
                candidateParentUri = candidate.candidateParentUri?.toString(),
                identity = candidate.identity,
                operationToken = token,
                acceptanceKey = key
            )
            // Persist the exact operation binding before publishing. Recovery
            // retains unresolved evidence rather than rolling it back.
            lineageStore.put(lineage)
            val update = ContentValues().apply {
                // Rename and publish together: there is no unjournaled
                // interval with a collision-prone final filename.
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            check(resolver.update(inserted, update, null, null) == 1) {
                "MediaStore did not publish AI edit"
            }
            afterPublish(inserted)
            try {
                lineageStore.finishIntent(token)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                report("PUBLISHED_JOURNAL_FINALIZE_FAILED", token, failure,
                    privateValues(candidate, source, inserted))
            }
            return AiEditSaveResult(inserted, candidate.originalUri, name, lineage)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Only the committed journal may identify an operation; never use the
            // insert reply, token filename or a first-of-many row for recovery.
            val sensitive = privateValues(candidate, source, insertedForDiagnostic)
            report("SAVE_ATTEMPT_FAILED", token, failure, sensitive)
            var current = AiEditSaveChallenge(key, setOf(token), emptySet())
            try {
                val rows = lineageStore.pending()
                val durable = rows.singleOrNull { it.token == token }
                if (durable != null) {
                    val proven = recoverOne(durable, rows)
                    if (proven != null) return AiEditSaveResult(Uri.parse(proven.editedUri),
                        candidate.originalUri, name, proven)
                }
                current = challenge(key, source)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cleanupFailure: Exception) {
                failure.addSuppressed(cleanupFailure)
                report("FAILED_SAVE_LOCAL_RECOVERY_FAILED", token, cleanupFailure, sensitive)
            }
            val unresolved = AiEditSaveUncertainException(current, "SAVE_OUTCOME_UNRESOLVED", failure)
            report("SAVE_REFUSED_OR_FAILED", token, unresolved, sensitive)
            throw unresolved
        }
    }

    /**
     * Bridge for future AI Edit UI: refresh the existing catalog/Coil cache
     * epoch, then focus the *new* URI while retaining the original anchor.
     * Caller should keep the focus intent until the refreshed catalog contains
     * the new URI; old viewer/editor routes are deliberately unchanged.
     */
    suspend fun save(
        candidate: AiEditCandidate,
        onRefresh: () -> Unit = {},
        acknowledgement: AiEditSaveChallenge? = null,
        onFocus: (Uri) -> Unit = {}
    ): AiEditSaveResult {
        val result = withContext(Dispatchers.IO) {
            saveMutex.withLock {
                val token = UUID.randomUUID().toString()
                try {
                    saveBlocking(candidate, acknowledgement, token)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    // The post-insert path already logged with its inserted URI and source facts.
                    // Avoid logging that throwable again with fewer known private values.
                    if (failure !is AiEditSaveUncertainException || failure.reason != "SAVE_OUTCOME_UNRESOLVED")
                        report("SAVE_REFUSED_OR_FAILED", token, failure, privateValues(candidate))
                    throw failure
                }
            }
        }
        withContext(Dispatchers.Main.immediate) {
            clearViewerMetadataCache()
            onRefresh()
            onFocus(result.uri)
        }
        return result
    }

    suspend fun saveForGallery(
        candidate: AiEditCandidate, gallery: GalleryViewModel,
        onFocus: (Uri) -> Unit
    ): AiEditSaveResult = save(candidate, onRefresh = { gallery.refresh() }, onFocus = onFocus)

    /** Serialized with new saves; no provider mutation from recovery observations. */
    suspend fun recoverOnStartup() = withContext(Dispatchers.IO) {
        saveMutex.withLock {
            try {
                recoverInterruptedSaves()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                report("STARTUP_RECOVERY_FAILED", UUID.randomUUID().toString(), failure)
                throw failure
            }
        }
    }

    fun recoverInterruptedSaves() {
        val rows = lineageStore.pending()
        for (pending in rows) recoverOne(pending, rows)
    }

    private fun recoverOne(pending: AiEditLineageStore.PendingSave,
                           all: List<AiEditLineageStore.PendingSave>): AiEditLineage? {
        val sensitive = listOfNotNull(pending.originalUri, pending.insertedUri, pending.relativePath, pending.displayName)
        fun unresolved(reason: String): AiEditLineage? {
            report(reason, pending.token, null, sensitive)
            return null
        }
        return try {
            if (!pending.bound) return unresolved("LEGACY_UNBOUND")
            val recorded = pending.insertedUri?.let(Uri::parse) ?: return unresolved("NO_DURABLE_URI")
            val id = ContentUris.parseId(recorded)
            if (id < 0 || recorded != ContentUris.withAppendedId(collection(pending.volume), id))
                return unresolved("WRONG_COLLECTION_OR_ID")
            if (all.count { it.insertedUri == pending.insertedUri } != 1)
                return unresolved("AMBIGUOUS_JOURNAL_BINDING")
            val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.OWNER_PACKAGE_NAME, MediaStore.Images.Media.RELATIVE_PATH)
            val queryUri = MediaStore.setIncludePending(recorded)
            val cursor = (if (recoveryQuery == null)
                resolver.query(queryUri, projection, null, null, null)
            else recoveryQuery.invoke(queryUri, projection))
                ?: return unresolved("PROVIDER_NULL_CURSOR")
            cursor.use {
                if (!it.moveToFirst()) return unresolved("PROVIDER_ZERO_ROWS")
                val rowId = if (it.isNull(0)) null else it.getLong(0)
                val state = if (it.isNull(1)) null else it.getInt(1)
                val owner = it.getString(2)
                val path = it.getString(3)
                if (it.moveToNext()) return unresolved("PROVIDER_MULTIPLE_ROWS")
                if (rowId != id) return unresolved("PROVIDER_ID_MISMATCH")
                if (owner != context.packageName) return unresolved("PROVIDER_OWNER_MISMATCH")
                if (path != pending.relativePath) return unresolved("PROVIDER_PATH_MISMATCH")
                if (state != 0 && state != 1) return unresolved("PROVIDER_PENDING_STATE_UNKNOWN")
                if (state == 1) return unresolved("PROVIDER_STILL_PENDING")
            }
            val lineage = lineageStore.get(recorded.toString()) ?: return unresolved("MISSING_LINEAGE")
            if (!pending.matches(lineage)) return unresolved("LINEAGE_BINDING_MISMATCH")
            lineageStore.finishIntent(pending.token)
            lineage
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            report("RECOVERY_QUERY_OR_JOURNAL_FAILED", pending.token, failure, sensitive)
            null
        }
    }

    private fun privateValues(candidate: AiEditCandidate, source: SourceFacts? = null, inserted: Uri? = null) =
        listOfNotNull(candidate.originalUri.toString(), candidate.candidateUri.toString(),
            candidate.candidateUri.path, inserted?.toString(), source?.relativePath, source?.name,
            candidate.prompt, candidate.settingsJson)

    /** Keep the precise local diagnostic, removing only the actual private values. */
    private fun report(reason: String, correlation: String?, failure: Throwable?, sensitive: List<String> = emptyList()) {
        var detail = failure?.let { java.io.StringWriter().also { writer ->
            it.printStackTrace(java.io.PrintWriter(writer))
        }.toString() } ?: ""
        for (value in sensitive.filter { it.isNotEmpty() }.sortedByDescending { it.length })
            detail = detail.replace(value, "[private]")
        val message = "$reason correlation=${correlation ?: "none"}\n$detail"
        Log.w("AiEditSaver", message)
        diagnosticObserver(message)
    }

    /**
     * Session Undo (AIE-21): delete exactly the copy [result] published, after proving it is
     * still this app's own published row with the same lineage. Serialized with saves and
     * recovery. Never touches the original, a sibling or a pending-save journal row; never asks
     * for broader permission. A refusal or failure leaves the copy in place.
     */
    suspend fun undoPublished(result: AiEditSaveResult, onRefresh: () -> Unit = {}): AiEditUndoOutcome {
        val outcome = withContext(Dispatchers.IO) {
            saveMutex.withLock {
                try {
                    undoBlocking(result)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w("AiEditSaver", "Undo failed", failure)
                    AiEditUndoOutcome.FAILED
                }
            }
        }
        if (outcome == AiEditUndoOutcome.REMOVED) withContext(Dispatchers.Main.immediate) {
            try {
                clearViewerMetadataCache()
                onRefresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Publication is already gone; a refresh error cannot reverse deletion.
                Log.w("AiEditSaver", "Undo removed copy but refresh failed", failure)
            }
        }
        return outcome
    }

    private fun undoBlocking(result: AiEditSaveResult): AiEditUndoOutcome {
        val saved = result.uri
        val id = runCatching { ContentUris.parseId(saved) }
            .onFailure { Log.w("AiEditSaver", "Undo could not parse saved row id", it) }.getOrNull()
        val volume = saved.pathSegments.firstOrNull()
        val canonical = if (id != null && id >= 0 && volume != null && saved.authority == MediaStore.AUTHORITY)
            runCatching { ContentUris.withAppendedId(collection(volume), id).toString() }
                .onFailure { Log.w("AiEditSaver", "Undo could not construct canonical row", it) }.getOrNull() else null
        val expectedPath = runCatching { sourceFacts(result.originalUri).relativePath }
            .onFailure { Log.w("AiEditSaver", "Undo could not inspect original folder", it) }.getOrNull()
        var exists = false
        var owner: String? = null
        var pending = false
        var path: String? = null
        if (canonical == saved.toString()) {
            resolver.query(MediaStore.setIncludePending(saved), arrayOf(
                MediaStore.Images.Media.OWNER_PACKAGE_NAME,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.RELATIVE_PATH), null, null, null)?.use {
                if (it.moveToFirst()) {
                    exists = true
                    owner = it.getString(0)
                    pending = it.getInt(1) != 0
                    path = it.getString(2)
                }
            } ?: error("Undo MediaStore query returned no cursor")
        }
        val verdict = AiEditUndoPolicy.decide(AiEditUndoPolicy.Facts(
            savedUri = saved.toString(), originalUri = result.originalUri.toString(),
            canonicalUri = canonical, rowExists = exists, ownerPackage = owner,
            appPackage = context.packageName, pending = pending, relativePath = path,
            expectedRelativePath = expectedPath,
            lineageOriginalUri = lineageStore.get(saved.toString())?.originalUri))
        return when (verdict) {
            AiEditUndoPolicy.Verdict.REFUSE -> {
                Log.w("AiEditSaver", "Undo refused: canonical=${canonical == saved.toString()}, " +
                    "original=${saved == result.originalUri}, exists=$exists, owned=${owner == context.packageName}, " +
                    "pending=$pending, folderKnown=${expectedPath != null}, folderMatches=${path == expectedPath}")
                AiEditUndoOutcome.FAILED
            }
            AiEditUndoPolicy.Verdict.ALREADY_GONE -> {
                finishUndo(result)
                AiEditUndoOutcome.REMOVED
            }
            AiEditUndoPolicy.Verdict.DELETE -> {
                // An app may delete its own MediaStore rows without a consent prompt; a
                // RecoverableSecurityException (or 0 rows) means nothing was deleted.
                val deleted = resolver.delete(saved, null, null)
                if (deleted != 1) {
                    Log.w("AiEditSaver", "Undo delete returned $deleted rows")
                    AiEditUndoOutcome.FAILED
                }
                else {
                    finishUndo(result)
                    AiEditUndoOutcome.REMOVED
                }
            }
        }
    }

    private fun finishUndo(result: AiEditSaveResult) {
        try {
            if (!lineageStore.finishUndo(result))
                report("UNDO_LOCAL_BINDING_UNRESOLVED", result.lineage.operationToken, null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            report("UNDO_LOCAL_CLEANUP_FAILED", result.lineage.operationToken, failure,
                listOf(result.uri.toString(), result.originalUri.toString(), result.lineage.prompt))
        }
    }

    /**
     * One-off sanitized upload source for AIE-5. Returns an app-cache JPEG
     * owned by the caller, which MUST delete it in finally after the request.
     * The re-encode carries no EXIF at all (including GPS/camera/person tags).
     * Never silently sends bytes to any provider.
     */
    fun createSanitizedUploadCopy(original: Uri): File {
        sourceFacts(original) // reject non-selected/non-MediaStore inputs
        val file = File.createTempFile("atlas-ai-upload-", ".jpg", context.cacheDir)
        try {
            file.outputStream().use { compressPixels(original, AiEditImageFormat.JPEG, it) }
            return file
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }

    companion object {
        private val saveMutex = Mutex()

        internal fun reportAdapterFailure(reason: String, failure: Throwable, sensitive: List<String>) {
            var detail = java.io.StringWriter().also {
                failure.printStackTrace(java.io.PrintWriter(it))
            }.toString()
            for (value in sensitive.filter { it.isNotEmpty() }.sortedByDescending { it.length })
                detail = detail.replace(value, "[private]")
            Log.w("AiEditSaver", "$reason\n$detail")
        }
    }
}
