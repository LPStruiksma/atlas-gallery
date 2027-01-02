package nl.atlas.gallery.featureeditor.save

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.atlas.gallery.clearViewerMetadataCache
import nl.atlas.gallery.featureaiedit.save.AiEditImageFormat
import nl.atlas.gallery.featureaiedit.save.AiEditXmp
import nl.atlas.gallery.featurecollections.OwnPhotoWrites
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.RecipeJson
import nl.atlas.gallery.featureeditor.engine.isContentHash
import nl.atlas.gallery.featureeditor.tools.ai.AiPatchStore
import nl.atlas.gallery.featureeditor.tools.ai.AiToolHost
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.lang.reflect.Modifier
import java.util.UUID

internal sealed class EditorSaveResult {
    data class Saved(
        val uri: Uri,
        val displayName: String,
        val mode: SaveMode,
        val format: AiEditImageFormat,
        val clip: ClipOutcome,
        val hdr: HdrOutcome,
        /** The source's descriptive XMP was carried into the saved file. */
        val xmpCarried: Boolean,
    ) : EditorSaveResult()

    /**
     * Android requires the user's consent to change a photo another app created
     * (`MediaStore.createWriteRequest`, Android 11+; `RecoverableSecurityException` on 10).
     * Launch [request] and call Save again after RESULT_OK. Nothing was written.
     */
    data class NeedsWriteConsent(val request: IntentSender) : EditorSaveResult()

    /** Save over this source would change its format (HEIF and similar): offer Save as copy. */
    data class CopyRequired(val sourceMime: String, val copyFormat: AiEditImageFormat) : EditorSaveResult()

    /** The opened version no longer matches the source; reopen and render again. */
    data class SourceChanged(val reason: String) : EditorSaveResult()

    /** Confirmed deleted; this request ID will never insert another copy. */
    data class CopyGone(val requestId: String) : EditorSaveResult()

    /** Retry reconciliation or explicitly abandon; a missing row is not a deletion witness. */
    data class CopyUnresolved(val requestId: String, val reason: String, val abandoned: Boolean = false) : EditorSaveResult()
}

/** Bound to the exact observed external version and the journal the user is reverting. */
internal data class RevertConfirmation(
    val uri: String, val identity: String, val observedSha: String,
    val savedSha: String, val originalSha: String,
)

internal sealed class RevertResult {
    object Reverted : RevertResult()
    /** No Atlas Save is recorded for this photo (never edited, or a copy). */
    object NothingToRevert : RevertResult()
    /** Explicit confirmation may replace only the observed version; null means identity changed. */
    data class ChangedOutside(val confirmation: RevertConfirmation?) : RevertResult()
    data class NeedsWriteConsent(val request: IntentSender) : RevertResult()
}

/** What the editor opens when the user reopens an Atlas-edited photo. */
internal data class ReopenedEdit(
    val recipe: EditRecipe,
    /** Immutable recipe base (decode this, not the rendered MediaStore item). */
    val originalFile: File?,
    /** Legacy source URI fallback; new records always keep the actual base bytes. */
    val baseUri: Uri?,
)

/** The bytes decoded by the renderer and the version that must still exist at Save. */
internal class OpenedEditorSource internal constructor(
    val uri: Uri,
    internal val identity: String,
    internal val readableSha: String,
    internal val originalSha: String?,
    internal val rowVersion: String,
    internal val record: EditorSaveStore.Entry?,
    val recipe: EditRecipe?,
    private val baseBytes: ByteArray,
) {
    val aiTools by lazy { AiToolHost(UUID.randomUUID().toString(), readableSha) { UUID.randomUUID().toString() } }
    fun renderBytes(): ByteArray = baseBytes.copyOf()
}

internal data class RecoveryConflict(
    val uri: Uri?, val observedSha: String?, val reason: String,
    val journalDirectory: String? = null,
)

internal sealed class RecoveryResolution {
    object Resolved : RecoveryResolution()
    data class NeedsWriteConsent(val request: IntentSender) : RecoveryResolution()
    object ChangedAgain : RecoveryResolution()
}

/**
 * EDIT-3 (#633): the editor's one save path. **Save** writes the edited picture over the photo
 * through MediaStore after keeping its original bytes and the recipe in app-private storage;
 * **Save as copy** publishes a new item next to it; **Revert** writes the original back byte for
 * byte. See `docs/editor/SAVE.md` for the full contract, EXIF/XMP, Ultra HDR, HEIF and motion
 * photo rules.
 *
 * Never requests a permission, never touches the manifest, never writes a photo without the
 * platform's own consent. Call from a coroutine; IO runs on [Dispatchers.IO], callbacks on Main.
 */
internal class EditorSaver(
    private val context: Context,
    private val store: EditorSaveStore = EditorSaveStore(File(context.noBackupFilesDir, "editor-save")),
    /** Deterministic fault injection for instrumented tests: runs after the journal, before MediaStore. */
    private val beforeMediaWrite: (Uri) -> Unit = {},
    private val afterCopyPublish: (Uri) -> Unit = {},
    private val beforeRead: (Uri) -> Unit = {},
    private val afterCopyDelete: (Uri) -> Unit = {},
    /** Albums hear about a write over an existing photo, so it stays in them (#1584). */
    private val ownWrites: OwnPhotoWrites? = null,
) {
    private val resolver: ContentResolver = context.contentResolver

    private data class SourceFacts(
        val name: String, val relativePath: String, val volume: String,
        val mime: String, val dateTaken: Long?, val identity: String,
    )

    /** Saved copies and interrupted writes can reopen after the current editor is gone. */
    suspend fun sweepPatches(patches: AiPatchStore, history: EditHistory) = withContext(Dispatchers.IO) {
        if (!patches.hasFiles()) return@withContext
        mutex.withLock {
            val keep = history.referencedContentHashes().toMutableSet()
            for (entry in store.entries()) {
                store.recipe(entry.uri)?.let { keep += it.referencedContentHashes() }
                val sha = entry.nextRecipeSha
                if (sha.isNotEmpty()) {
                    require(isContentHash(sha)) { "Invalid pending recipe hash $sha" }
                    val bytes = File(store.dir(entry.uri), "recipe-$sha").readBytes()
                    check(EditorSaveStore.sha256(bytes) == sha) { "Damaged pending recipe $sha" }
                    keep += RecipeJson.decode(bytes.toString(Charsets.UTF_8)).referencedContentHashes()
                }
            }
            patches.sweep(keep)
        }
    }

    // ------------------------------------------------------------------ public API

    /**
     * Open once, decode renderBytes(), and retain this snapshot through rendering and consent.
     * A read-only fingerprint is retained even when the unredacted bytes are accessible.
     */
    suspend fun openSource(uri: Uri): OpenedEditorSource = withContext(Dispatchers.IO) {
        mutex.withLock {
            recoverBlocking()
            val (identity, version, readable, original, readableSha) = settledSource(uri)
            val current = original ?: readable
            val record = store.entry(uri.toString())
            check(record == null || record.state == EditorSaveStore.State.COMMITTED) {
                "Unresolved editor transaction; recover before opening"
            }
            check(record == null || record.identity == identity &&
                record.savedSha == EditorSaveStore.sha256(current)) {
                "Media changed outside Atlas; cannot bind a stale recipe"
            }
            val base = if (record == null) current else checkNotNull(store.baseFile(uri.toString())).readBytes()
            OpenedEditorSource(uri, identity, readableSha, original?.let { EditorSaveStore.sha256(it) },
                version, record, store.recipe(uri.toString()), base)
        }
    }

    suspend fun save(
        opened: OpenedEditorSource,
        image: EditedImageSource,
        recipe: EditRecipe,
        mode: SaveMode,
        keepLocation: Boolean = true,
        onRefresh: () -> Unit = {},
        /** Stable per user Copy intent, including retries. A new intent must use a new ID. */
        copyRequestId: String? = null,
        onSaved: (EditorSaveResult.Saved) -> Unit = {},
    ): EditorSaveResult {
        val result = withContext(Dispatchers.IO) {
            mutex.withLock { saveBlocking(opened, image, recipe, mode, keepLocation, copyRequestId) }
        }
        if (result is EditorSaveResult.Saved) withContext(Dispatchers.Main.immediate) {
            clearViewerMetadataCache()
            onRefresh()
            onSaved(result)
        }
        return result
    }

    suspend fun revert(
        uri: Uri, confirmation: RevertConfirmation? = null,
        onRefresh: () -> Unit = {}, onReverted: (Uri) -> Unit = {},
    ): RevertResult {
        val result = withContext(Dispatchers.IO) { mutex.withLock { revertBlocking(uri, confirmation) } }
        if (result == RevertResult.Reverted) withContext(Dispatchers.Main.immediate) {
            clearViewerMetadataCache()
            onRefresh()
            onReverted(uri)
        }
        return result
    }

    /** Resume a durable Copy intent without rerendering (even if the source is inaccessible). */
    suspend fun resumeCopy(source: Uri, recipe: EditRecipe, requestId: String): EditorSaveResult? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                require(requestId.isNotBlank())
                val conflicts = recoverBlocking()
                copyReceipt(source, recipe, requestId, conflicts)
            }
        }

    /**
     * Explicit user choice when no deletion witness can be obtained. Keep the journal and
     * request reserved forever; do not claim absence or delete anything. A new copy requires
     * a new, explicit user intent, not an automatic retry of this one.
     */
    suspend fun abandonUnresolvedCopy(source: Uri, requestId: String): EditorSaveResult.CopyUnresolved =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val e = checkNotNull(store.copyAttempt(requestId))
                check(e.sourceUri == source.toString())
                store.abandonCopy(e)
                EditorSaveResult.CopyUnresolved(requestId,
                    "Explicitly abandoned; the old copy row may still exist", abandoned = true)
            }
        }

    /** The recipe to restore when the editor opens [uri], or null for a photo Atlas has not saved. */
    suspend fun reopen(uri: Uri): ReopenedEdit? = withContext(Dispatchers.IO) {
        mutex.withLock { reopenBlocking(uri) }
    }

    /** True when Revert is available for [uri] (an unchanged Atlas Save). */
    suspend fun canRevert(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val e = store.entry(uri.toString())
            e != null && e.kind == EditorSaveStore.Kind.IN_PLACE &&
                e.state == EditorSaveStore.State.COMMITTED &&
                runCatching { mediaIdentity(uri) == e.identity && EditorSaveStore.sha256(read(uri)) == e.savedSha }.getOrDefault(false)
        }
    }

    /** Reconcile exact, verified states only. Ambiguous writes remain untouched. */
    suspend fun recover(): List<RecoveryConflict> =
        withContext(Dispatchers.IO) { mutex.withLock { recoverBlocking() } }

    /**
     * Only after the user explicitly chooses to finish the interrupted write, against the digest
     * shown by recover(). Never infer consent from a retry or a partial-byte prefix.
     */
    suspend fun resolveInterruptedWrite(uri: Uri, observedSha: String): RecoveryResolution =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val e = checkNotNull(store.entry(uri.toString()))
                check(e.state == EditorSaveStore.State.WRITING || e.state == EditorSaveStore.State.REVERTING)
                if (mediaIdentity(uri) != e.identity) return@withLock RecoveryResolution.ChangedAgain
                writeConsent(uri)?.let { return@withLock RecoveryResolution.NeedsWriteConsent(it) }
                val bytes = if (e.state == EditorSaveStore.State.WRITING) {
                    store.originalBytes(e)
                    store.verifyNext(e)
                    store.pendingBytes(e)
                } else store.originalBytes(e)
                if (mediaIdentity(uri) != e.identity ||
                    EditorSaveStore.sha256(readWritable(uri)) != observedSha)
                    return@withLock RecoveryResolution.ChangedAgain
                writeVerified(uri, bytes)
                // The interrupted attempt already announced these bytes.
                announceWritten(uri, bytes)
                if (e.state == EditorSaveStore.State.WRITING) store.commitInPlace(e.uri)
                else store.clear(e.uri)
                RecoveryResolution.Resolved
            }
        }

    // ------------------------------------------------------------------ save

    private fun saveBlocking(
        opened: OpenedEditorSource, image: EditedImageSource, recipe: EditRecipe,
        mode: SaveMode, keepLocation: Boolean, copyRequestId: String?,
    ): EditorSaveResult {
        val source = opened.uri
        val conflicts = recoverBlocking()
        val requestId = if (mode == SaveMode.COPY) requireNotNull(copyRequestId) { "Copy requires a stable request ID" } else null
        if (requestId != null) {
            require(requestId.isNotBlank())
            copyReceipt(source, recipe, requestId, conflicts)?.let { return it }
        }
        openedConflict(opened)?.let { return it }
        val facts = sourceFacts(source)
        if (facts.identity != opened.identity) return EditorSaveResult.SourceChanged("MediaStore identity changed")
        val output = OutputFormat.forSource(facts.mime, Build.VERSION.SDK_INT)
        if (mode == SaveMode.IN_PLACE) {
            if (!output.inPlace) return EditorSaveResult.CopyRequired(facts.mime, output.format)
            writeConsent(source)?.let { return EditorSaveResult.NeedsWriteConsent(it) }
        }
        // A consent round trip never replaces the open snapshot with a new one.
        openedConflict(opened)?.let { return it }
        val current = if (mode == SaveMode.IN_PLACE) readWritable(source) else read(source)
        if (opened.originalSha != null && EditorSaveStore.sha256(current) != opened.originalSha)
            return EditorSaveResult.SourceChanged("Unredacted source digest changed")
        openedConflict(opened)?.let { return it }
        val record = store.entry(source.toString())
        check(record == null || record.state == EditorSaveStore.State.COMMITTED) {
            "Unresolved editor transaction; recover before saving"
        }
        check(record == null || record.identity == facts.identity) { "MediaStore identity changed" }
        val unchanged = record?.savedSha == EditorSaveStore.sha256(current)
        check(record == null || unchanged) { "Media changed outside Atlas; cannot bind a stale recipe" }
        // The recipe returned by reopen applies to the actual base, not the rendered source.
        val recipeBase = if (unchanged) checkNotNull(store.baseFile(source.toString())).readBytes() else current
        val baseMime = if (unchanged) checkNotNull(record).baseMime else facts.mime
        val encoded = encode(recipeBase, baseMime, image, recipe, output.format, keepLocation, opened.aiTools)
        openedConflict(opened)?.let { return it }
        return when (mode) {
            SaveMode.IN_PLACE -> saveInPlace(source, facts, current, recipeBase, baseMime, encoded, recipe, output.format)
            SaveMode.COPY -> saveCopy(source, facts, recipeBase, baseMime, encoded, recipe, output.format,
                checkNotNull(requestId))
        }
    }

    private fun openedConflict(opened: OpenedEditorSource): EditorSaveResult.SourceChanged? {
        return try {
            val uri = opened.uri
            val reason = when {
                mediaIdentity(uri) != opened.identity -> "MediaStore identity changed"
                store.entry(uri.toString()) != opened.record -> "Editor journal changed since open"
                EditorSaveStore.sha256(readPlain(uri)) != opened.readableSha -> "Readable source digest changed"
                opened.originalSha == null && sourceRowVersion(uri) != opened.rowVersion ->
                    "MediaStore version changed while unredacted bytes were unavailable"
                opened.originalSha != null &&
                    readOriginalOrNull(uri)?.let { EditorSaveStore.sha256(it) } != opened.originalSha ->
                    "Original source digest changed or is no longer readable"
                mediaIdentity(uri) != opened.identity -> "MediaStore identity changed during verification"
                else -> null
            }
            reason?.let { EditorSaveResult.SourceChanged(it) }
        } catch (failure: Exception) {
            EditorSaveResult.SourceChanged(failure.toString())
        }
    }

    internal class Encoded(
        val bytes: ByteArray, val clip: ClipOutcome, val hdr: HdrOutcome, val xmpCarried: Boolean,
    )

    private fun saveInPlace(
        uri: Uri, facts: SourceFacts, current: ByteArray, recipeBase: ByteArray, baseMime: String, encoded: Encoded,
        recipe: EditRecipe, format: AiEditImageFormat,
    ): EditorSaveResult.Saved {
        val key = uri.toString()
        val transaction = store.prepareInPlace(key, current, encoded.bytes, recipe, recipeBase, baseMime, facts.identity)
        try {
            beforeMediaWrite(uri)
        } catch (failure: Throwable) {
            store.abortPending(key) // MediaStore untouched
            throw failure
        }
        store.originalBytes(transaction)
        store.verifyNext(transaction)
        check(mediaIdentity(uri) == facts.identity && readWritable(uri).contentEquals(current)) {
            "Media changed before Save; journal retained"
        }
        overwrite(uri, current, encoded.bytes)
        store.commitInPlace(key)
        return EditorSaveResult.Saved(uri, facts.name, SaveMode.IN_PLACE, format,
            encoded.clip, encoded.hdr, encoded.xmpCarried)
    }

    private fun saveCopy(
        source: Uri, facts: SourceFacts, recipeBase: ByteArray, baseMime: String, encoded: Encoded,
        recipe: EditRecipe, format: AiEditImageFormat, requestId: String,
    ): EditorSaveResult.Saved {
        require(requestId.isNotBlank())
        val name = SavePolicy.copyName(facts.name, format.extension, existingNames(facts))
        val temporary = SavePolicy.pendingName(UUID.randomUUID().toString(), format.extension)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, temporary)
            put(MediaStore.Images.Media.RELATIVE_PATH, facts.relativePath)
            put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
            put(MediaStore.Images.Media.IS_PENDING, 1)
            if (facts.dateTaken != null && facts.dateTaken > 0L)
                put(MediaStore.Images.Media.DATE_TAKEN, facts.dateTaken)
        }
        val inserted = resolver.insert(MediaStore.Images.Media.getContentUri(facts.volume), values)
            ?: error("MediaStore refused the edited copy")
        // A crash before this journal is written leaves only an invisible, expiring pending row.
        // Never sweep unrelated rows by name prefix.
        val identity = mediaIdentity(inserted)
        store.prepareCopy(inserted.toString(), source.toString(), requestId, identity, name,
            recipeBase, baseMime, encoded.bytes, recipe, temporary, format.name,
            encoded.clip.name, encoded.hdr.name, encoded.xmpCarried)
        val e = checkNotNull(store.entry(inserted.toString()))
        try {
            beforeMediaWrite(inserted)
            store.verifyNext(e)
            check(ownedPending(inserted, e)) { "Copy pending row changed" }
            writeVerified(inserted, encoded.bytes)
            publishCopy(inserted, e)
            afterCopyPublish(inserted)
            store.commitCopy(e.uri)
        } catch (failure: Throwable) {
            // Publication may have succeeded even if the caller got an exception. Never delete
            // a visible copy or discard its recipe; the stable request will reconcile on retry.
            runCatching {
                if (ownedPending(inserted, e) &&
                    EditorSaveStore.sha256(readWritable(inserted)) != e.pendingSha) {
                    discardCopy(inserted, checkNotNull(store.entry(e.uri)))
                }
            }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        return EditorSaveResult.Saved(inserted, displayName(inserted) ?: name, SaveMode.COPY,
            format, encoded.clip, encoded.hdr, encoded.xmpCarried)
    }

    private fun copyReceipt(
        source: Uri, recipe: EditRecipe, requestId: String, conflicts: List<RecoveryConflict>,
    ): EditorSaveResult? {
        if (store.copyGone(requestId)) return EditorSaveResult.CopyGone(requestId)
        val prior = store.copyAttempt(requestId) ?: return null
        check(prior.sourceUri == source.toString() && prior.kind == EditorSaveStore.Kind.COPY)
        if (prior.state == EditorSaveStore.State.COPY_GONE) return EditorSaveResult.CopyGone(requestId)
        if (prior.state != EditorSaveStore.State.COMMITTED) {
            val abandoned = prior.state == EditorSaveStore.State.COPY_ABANDONED
            val reason = conflicts.firstOrNull { it.uri.toString() == prior.uri }?.reason
                ?: if (abandoned) "Explicitly abandoned; the old copy row may still exist"
                else "Copy request is in ${prior.state}; no deletion witness"
            return EditorSaveResult.CopyUnresolved(requestId, reason, abandoned)
        }
        val uri = Uri.parse(prior.uri)
        check(mediaIdentity(uri) == prior.identity && EditorSaveStore.sha256(read(uri)) == prior.savedSha &&
            store.recipe(prior.uri) == recipe && store.baseFile(prior.uri) != null) {
            "Copy retry does not match the recorded request"
        }
        // Return the actual committed result, even if source access has since been lost.
        return EditorSaveResult.Saved(uri, displayName(uri) ?: prior.copyName, SaveMode.COPY,
            AiEditImageFormat.valueOf(prior.resultFormat), ClipOutcome.valueOf(prior.resultClip),
            HdrOutcome.valueOf(prior.resultHdr), prior.resultXmpCarried)
    }

    private fun discardCopy(uri: Uri, entry: EditorSaveStore.Entry) {
        check(ownedPending(uri, entry)) { "Pending copy identity changed before discard" }
        val discarding = store.beginCopyDiscard(entry)
        check(ownedPending(uri, discarding)) { "Pending copy identity changed after discard journal" }
        val deleted = resolver.delete(uri, null, null)
        check(deleted == 1) { "MediaStore copy delete returned $deleted; absence unknown" }
        afterCopyDelete(uri)
        store.recordCopyDeleted(discarding)
        store.finishCopyGone(checkNotNull(store.entry(discarding.uri)))
    }

    private data class CopyRow(val pending: Boolean, val name: String, val owner: String?)

    private fun copyRow(uri: Uri): CopyRow {
        return resolver.query(MediaStore.setIncludePending(uri),
            arrayOf(MediaStore.Images.Media.IS_PENDING, MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.OWNER_PACKAGE_NAME), null, null, null)?.use {
            check(it.moveToFirst()) { "Copy row inaccessible" }
            CopyRow(it.getInt(0) != 0, it.getString(1), it.getString(2))
        } ?: error("Copy row inaccessible")
    }

    private fun ownedPending(uri: Uri, e: EditorSaveStore.Entry): Boolean {
        if (mediaIdentity(uri) != e.identity) return false
        val row = copyRow(uri)
        return row.pending && row.owner == context.packageName && row.name == e.pendingName
    }

    private fun publishCopy(uri: Uri, e: EditorSaveStore.Entry) {
        store.ensureCopyIndex(e)
        store.verifyNext(e)
        check(ownedPending(uri, e) && EditorSaveStore.sha256(readWritable(uri)) == e.pendingSha)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, e.copyName)
            put(MediaStore.Images.Media.IS_PENDING, 0)
        }
        check(resolver.update(uri, values, null, null) == 1) { "MediaStore did not publish the copy" }
    }

    // ------------------------------------------------------------------ encode

    internal fun encode(
        sourceBytes: ByteArray, sourceMime: String, image: EditedImageSource, recipe: EditRecipe,
        format: AiEditImageFormat, keepLocation: Boolean, aiTools: AiToolHost,
    ): Encoded {
        val sourceIsJpeg = JpegMetadata.isJpeg(sourceBytes)
        var hdr = HdrOutcome.NONE
        val pixels = ByteArrayOutputStream()
        var bitmap = image.base
        var tempCopy: Bitmap? = null
        try {
            if (image.hasGainmap && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                if (format == AiEditImageFormat.JPEG) {
                    if (!bitmap.isMutable) { tempCopy = bitmap.copy(bitmap.config ?: Bitmap.Config.ARGB_8888, true); bitmap = tempCopy }
                    bitmap.gainmap = image.gainmap()
                    hdr = HdrOutcome.KEPT
                } else hdr = HdrOutcome.DROPPED_FORMAT
            }
            val compress = when (format) {
                AiEditImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
                AiEditImageFormat.PNG -> Bitmap.CompressFormat.PNG
                AiEditImageFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                    Bitmap.CompressFormat.WEBP_LOSSLESS else error("Lossless WebP needs Android 11")
            }
            check(bitmap.compress(compress, JPEG_QUALITY, pixels)) { "Image encoding failed" }
        } finally {
            tempCopy?.recycle()
        }

        // EXIF through the platform writer (offset-safe for MPF/Ultra HDR) on a private temp file.
        val temp = File.createTempFile("atlas-edit-", "." + format.extension, context.cacheDir)
        var bytes: ByteArray
        try {
            temp.writeBytes(pixels.toByteArray())
            if (format == AiEditImageFormat.JPEG || Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                copyExif(sourceBytes, temp, image.base, keepLocation)
            }
            bytes = temp.readBytes()
        } finally {
            temp.delete()
        }

        // XMP: carry the source's descriptive packet without its old layout; add a clip descriptor.
        val label = aiTools.requiresAiLabel(EditHistory(recipe))
        // The label owns CreatorTool and DigitalSourceType: the source's own values must go first.
        val sourceXmp = sourceXmp(sourceBytes, sourceMime)?.let { JpegMetadata.sanitizeForCarry(it, keepLocation) }
            ?.let { if (label) JpegMetadata.withoutAiLabelProperties(it) else it }
        val sourceBody = sourceXmp?.let(JpegMetadata::descriptions)
        val carryBody = if (label) {
            checkNotNull(JpegMetadata.descriptions(AiEditXmp.packet)) { "Cannot parse AI label XMP" } + sourceBody.orEmpty()
        } else sourceBody
        val motion = if (sourceIsJpeg) JpegMetadata.motion(sourceBytes) else JpegMetadata.Motion.None
        var clip = when {
            motion is JpegMetadata.Motion.None -> ClipOutcome.NONE
            motion is JpegMetadata.Motion.Unsupported -> ClipOutcome.DROPPED_UNSUPPORTED
            format != AiEditImageFormat.JPEG -> ClipOutcome.DROPPED_FORMAT
            !SavePolicy.isGeometryOnly(recipe) -> ClipOutcome.DROPPED_EDITED
            else -> ClipOutcome.KEPT
        }
        var xmpCarried = false
        if (format == AiEditImageFormat.JPEG) {
            val encoderXmp = JpegMetadata.readXmp(bytes) // Ultra HDR writes its own packet
            var packet = when {
                encoderXmp != null -> if (carryBody != null)
                    (if (label) JpegMetadata.withoutAiLabelProperties(encoderXmp) else encoderXmp)
                        ?.let { JpegMetadata.appendDescriptions(it, carryBody) } ?: encoderXmp else encoderXmp
                label && sourceBody == null -> AiEditXmp.packet
                carryBody != null -> JpegMetadata.packet(carryBody)
                else -> null
            }
            if (packet != null && carryBody != null && packet != encoderXmp) xmpCarried = true
            val clipMotion = motion as? JpegMetadata.Motion.Clip
            if (clip == ClipOutcome.KEPT && clipMotion != null) {
                val withMotion = JpegMetadata.addMotionToPacket(
                    packet ?: JpegMetadata.packet(""), clipMotion.length, clipMotion.presentationTimestampUs)
                if (withMotion == null) clip = ClipOutcome.DROPPED_FORMAT else packet = withMotion
            }
            if (packet != null && packet != encoderXmp) {
                val rewritten = if (encoderXmp != null) JpegMetadata.replaceXmp(bytes, packet)
                    else JpegMetadata.insertXmp(bytes, packet)
                if (rewritten != null && JpegMetadata.readXmp(rewritten)?.let(JpegMetadata::validPacket) == true) bytes = rewritten else {
                    // Could not place it safely (size, or after MPF): keep the encoder's file.
                    xmpCarried = false
                    if (clip == ClipOutcome.KEPT) clip = ClipOutcome.DROPPED_FORMAT
                }
            }
            if (clip == ClipOutcome.KEPT && clipMotion != null) {
                bytes += sourceBytes.copyOfRange(sourceBytes.size - clipMotion.length, sourceBytes.size)
            }
        } else if (carryBody != null) {
            val packet = if (label && sourceBody == null) AiEditXmp.packet else JpegMetadata.packet(carryBody)
            if (JpegMetadata.validPacket(packet)) {
                val embedded = AiEditXmp.embed(bytes, format, packet)
                if (AiEditXmp.read(embedded, format)?.let(JpegMetadata::validPacket) == true) {
                    bytes = embedded
                    xmpCarried = true
                }
            }
        }
        if (label) {
            val written = if (format == AiEditImageFormat.JPEG) JpegMetadata.readXmp(bytes) else AiEditXmp.read(bytes, format)
            check(written != null && written.contains(AiEditXmp.DIGITAL_SOURCE_TYPE) && written.contains(AiEditXmp.CREATOR_TOOL)) {
                "Cannot safely embed the required AI label in $format XMP"
            }
        }
        return Encoded(bytes, clip, hdr, xmpCarried && sourceBody != null)
    }

    private fun sourceXmp(bytes: ByteArray, mime: String): String? = runCatching {
        when {
            JpegMetadata.isJpeg(bytes) -> JpegMetadata.readXmp(bytes)
            mime == "image/png" -> AiEditXmp.read(bytes, AiEditImageFormat.PNG)
            mime == "image/webp" -> AiEditXmp.read(bytes, AiEditImageFormat.WEBP)
            else -> ExifInterface(bytes.inputStream()).getAttribute(ExifInterface.TAG_XMP)
        }
    }.getOrNull()

    /**
     * Every EXIF tag the platform reader knows is carried over, except those that describe the
     * old pixel layout (orientation, dimensions, thumbnail, strip/tile offsets, subject area)
     * and the maker note, whose internal offsets break when relocated. GPS follows
     * [keepLocation]. Orientation becomes normal: rotation is in the pixels.
     */
    private fun copyExif(sourceBytes: ByteArray, target: File, base: Bitmap, keepLocation: Boolean) {
        val from = runCatching { ExifInterface(sourceBytes.inputStream()) }.getOrNull()
        val to = ExifInterface(target.absolutePath)
        if (from != null) for (tag in carriedTags) {
            if (!keepLocation && tag.startsWith("GPS")) continue
            val value = from.getAttribute(tag) ?: continue
            runCatching { to.setAttribute(tag, value) }
        }
        to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        to.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, base.width.toString())
        to.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, base.height.toString())
        to.saveAttributes()
    }

    // ------------------------------------------------------------------ revert / reopen

    private fun revertBlocking(uri: Uri, confirmation: RevertConfirmation?): RevertResult {
        recoverBlocking()
        val key = uri.toString()
        val e = store.entry(key)
        if (e == null || e.kind != EditorSaveStore.Kind.IN_PLACE) return RevertResult.NothingToRevert
        check(e.state == EditorSaveStore.State.COMMITTED) { "Unresolved editor transaction" }
        if (mediaIdentity(uri) != e.identity) return RevertResult.ChangedOutside(null)
        writeConsent(uri)?.let { return RevertResult.NeedsWriteConsent(it) }
        val current = readWritable(uri)
        if (mediaIdentity(uri) != e.identity) return RevertResult.ChangedOutside(null)
        val currentSha = EditorSaveStore.sha256(current)
        val observed = RevertConfirmation(key, e.identity, currentSha, e.savedSha, e.originalSha)
        // Even a return to the last saved bytes cannot validate a stale explicit confirmation.
        if (confirmation != null && confirmation != observed ||
            confirmation == null && currentSha != e.savedSha)
            return RevertResult.ChangedOutside(observed)
        val bytes = store.originalBytes(e)
        store.markReverting(key, currentSha)
        check(mediaIdentity(uri) == e.identity && readWritable(uri).contentEquals(current)) {
            "Media changed before Revert; journal retained"
        }
        overwrite(uri, current, bytes)
        store.clear(key)
        return RevertResult.Reverted
    }

    private fun reopenBlocking(uri: Uri): ReopenedEdit? {
        val key = uri.toString()
        val e = store.entry(key) ?: return null
        check(e.state == EditorSaveStore.State.COMMITTED) { "Unresolved editor transaction" }
        if (mediaIdentity(uri) != e.identity) return null
        val current = read(uri)
        if (EditorSaveStore.sha256(current) != e.savedSha) return null
        val recipe = store.recipe(key) ?: return null
        val base = checkNotNull(store.baseFile(key)) { "Recipe base missing" }
        return ReopenedEdit(recipe, base, null)
    }

    // ------------------------------------------------------------------ recovery

    private fun recoverBlocking(): List<RecoveryConflict> {
        val conflicts = ArrayList<RecoveryConflict>()
        val entries = store.entries { directory, uri, failure ->
            conflicts += RecoveryConflict(uri?.let(Uri::parse), null, failure.stackTraceToString(), directory.name)
        }
        for (e in entries) {
            if (e.state == EditorSaveStore.State.COMMITTED || e.state == EditorSaveStore.State.COPY_ABANDONED) continue
            val uri = Uri.parse(e.uri)
            var observed: String? = null
            try {
                if (e.state == EditorSaveStore.State.COPY_GONE) {
                    store.finishCopyGone(e)
                    continue
                }
                check(mediaIdentity(uri) == e.identity) { "MediaStore identity changed" }
                val current = readWritable(uri) // never compare a redacted or unavailable file
                val sha = EditorSaveStore.sha256(current)
                observed = sha
                when (e.state) {
                    EditorSaveStore.State.COMMITTED, EditorSaveStore.State.COPY_GONE,
                    EditorSaveStore.State.COPY_ABANDONED -> Unit
                    EditorSaveStore.State.WRITING -> {
                        store.originalBytes(e)
                        store.verifyNext(e)
                        when (sha) {
                            e.pendingSha -> { announceWritten(uri, current); store.commitInPlace(e.uri) }
                            e.beforeWriteSha -> store.abortPending(e.uri)
                            else -> error("Interrupted or externally changed Save; explicit resolution required")
                        }
                    }
                    EditorSaveStore.State.REVERTING -> {
                        store.originalBytes(e)
                        when (sha) {
                            e.originalSha -> { announceWritten(uri, current); store.clear(e.uri) }
                            e.beforeWriteSha -> store.abortRevert(e.uri)
                            else -> error("Interrupted or externally changed Revert; explicit resolution required")
                        }
                    }
                    EditorSaveStore.State.COPY_PENDING -> {
                        store.verifyNext(e)
                        val row = copyRow(uri)
                        check(row.owner == context.packageName) { "Copy ownership changed" }
                        if (row.pending) {
                            check(ownedPending(uri, e)) { "Pending copy identity changed" }
                            if (sha == e.pendingSha) {
                                publishCopy(uri, e)
                                store.commitCopy(e.uri)
                            } else {
                                // Only this journal's exact unpublished row, never a prefix sweep.
                                discardCopy(uri, e)
                            }
                        } else {
                            check(sha == e.pendingSha) { "Published copy changed" }
                            store.ensureCopyIndex(e)
                            store.commitCopy(e.uri)
                        }
                    }
                    EditorSaveStore.State.COPY_DISCARDING -> {
                        val row = copyRow(uri)
                        check(row.owner == context.packageName) { "Copy ownership changed during discard" }
                        if (row.pending) {
                            discardCopy(uri, e)
                        } else {
                            // A published item is never deleted; reconcile only exact payload.
                            check(sha == e.pendingSha) { "Published copy changed during discard" }
                            store.ensureCopyIndex(e)
                            store.commitCopy(e.uri)
                        }
                    }
                }
            } catch (failure: Exception) {
                // Inaccessible, corrupt and ambiguous states retain every recoverable artifact.
                conflicts += RecoveryConflict(uri, observed, failure.stackTraceToString(), store.dir(e.uri).name)
            }
        }
        return conflicts
    }

    // ------------------------------------------------------------------ MediaStore helpers

    private fun sourceFacts(uri: Uri): SourceFacts {
        check(uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY) { "Not a MediaStore item" }
        val columns = arrayOf(
            MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.VOLUME_NAME, MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.DATE_TAKEN,
        )
        return resolver.query(MediaStore.setIncludePending(uri), columns, null, null, null)?.use { c ->
            check(c.moveToFirst()) { "The photo is no longer available" }
            val mime = c.getString(3)
            check(mime?.startsWith("image/") == true) { "Editor save needs an image" }
            val volume = c.getString(2)
            check(!volume.isNullOrBlank() && volume in MediaStore.getExternalVolumeNames(context)) {
                "The photo's storage is no longer mounted"
            }
            SourceFacts(
                name = c.getString(0) ?: error("Photo has no name"),
                relativePath = c.getString(1) ?: error("Photo has no folder"),
                volume = volume, mime = mime,
                dateTaken = if (c.isNull(4)) null else c.getLong(4),
                identity = mediaIdentity(uri),
            )
        } ?: error("Cannot inspect the photo")
    }

    /** Stable row identity (generation-added on API 30+, database version on every API). */
    internal fun mediaIdentity(uri: Uri): String {
        check(uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY)
        val columns = mutableListOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.VOLUME_NAME,
            MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.OWNER_PACKAGE_NAME)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) columns += MediaStore.Images.Media.GENERATION_ADDED
        return resolver.query(MediaStore.setIncludePending(uri), columns.toTypedArray(), null, null, null)?.use { c ->
            check(c.moveToFirst()) { "MediaStore item unavailable" }
            val volume = c.getString(1)
            check(!volume.isNullOrBlank() && volume in MediaStore.getExternalVolumeNames(context))
            val version = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) MediaStore.getVersion(context, volume)
                else MediaStore.getVersion(context)
            EditorSaveStore.sha256((columns.indices.joinToString("\u0000") { c.getString(it).orEmpty() } +
                "\u0000" + version).toByteArray(Charsets.UTF_8))
        } ?: error("MediaStore identity unavailable")
    }

    private fun existingNames(facts: SourceFacts): Set<String> {
        val names = HashSet<String>()
        resolver.query(MediaStore.setIncludePending(MediaStore.Images.Media.getContentUri(facts.volume)),
            arrayOf(MediaStore.Images.Media.DISPLAY_NAME),
            MediaStore.Images.Media.RELATIVE_PATH + " = ?", arrayOf(facts.relativePath), null
        )?.use { while (it.moveToNext()) it.getString(0)?.let(names::add) }
            ?: error("Cannot check the folder for name collisions")
        return names
    }

    private fun displayName(uri: Uri): String? = resolver.query(uri,
        arrayOf(MediaStore.Images.Media.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }

    /**
     * The item's real bytes. A read-only open of a photo another app created is *redacted* by
     * MediaProvider (GPS EXIF zeroed) unless the app holds ACCESS_MEDIA_LOCATION, which Atlas
     * does not request. A writable open is never redacted, so once Atlas may write the item
     * (its own photo, or after the consent request) this reads through a "rw" descriptor. That
     * keeps the stored original, the hashes and Revert byte-identical to the file on disk.
     * For copying/reopening only, without write access it falls back to `setRequireOriginal`, then to a plain (possibly
     * redacted) read; only Save as copy of another app's photo can land there.
     */
    // The ordinary read mode stays constant on both sides of Android's write-consent prompt.
    private fun readPlain(uri: Uri): ByteArray {
        beforeRead(uri)
        return resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Cannot read $uri")
    }

    // Require-original may be denied to a read-only caller without ACCESS_MEDIA_LOCATION.
    private fun readOriginalOrNull(uri: Uri): ByteArray? {
        return try {
            resolver.openInputStream(MediaStore.setRequireOriginal(uri))?.use { it.readBytes() }
                ?: error("Cannot read original $uri")
        } catch (_: SecurityException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        }
    }

    private data class SourceRead(
        val identity: String, val version: String, val readable: ByteArray, val original: ByteArray?,
        val readableSha: String,
    )

    /**
     * The photo and its MediaStore row, read while neither changed. Android scans a photo once more
     * just after it was written and stamps its row again, so an open straight after a Save can meet
     * that. A read that saw a change is thrown away and done again; a photo that keeps changing is
     * still refused.
     */
    private suspend fun settledSource(uri: Uri): SourceRead {
        repeat(OPEN_READS) { attempt ->
            if (attempt > 0) delay(OPEN_READ_AGAIN_MILLIS)
            val identity = mediaIdentity(uri)
            val version = sourceRowVersion(uri)
            val readable = readPlain(uri)
            val original = readOriginalOrNull(uri)
            val readableSha = EditorSaveStore.sha256(readable)
            val identityAfter = mediaIdentity(uri)
            val versionAfter = sourceRowVersion(uri)
            val shaAfter = EditorSaveStore.sha256(readPlain(uri))
            if (identityAfter == identity && versionAfter == version && shaAfter == readableSha) {
                return SourceRead(identity, version, readable, original, readableSha)
            }
            Log.w("AtlasEditor", "Photo changed while opening, read ${attempt + 1} of $OPEN_READS: " +
                "row $version -> $versionAfter, same item ${identityAfter == identity}, " +
                "same bytes ${shaAfter == readableSha}")
        }
        error("Media changed while opening editor source")
    }

    private fun sourceRowVersion(uri: Uri): String {
        val columns = mutableListOf(MediaStore.Images.Media.DATE_MODIFIED, MediaStore.Images.Media.SIZE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) columns += MediaStore.Images.Media.GENERATION_MODIFIED
        return resolver.query(MediaStore.setIncludePending(uri), columns.toTypedArray(), null, null, null)?.use { c ->
            check(c.moveToFirst()) { "MediaStore version unavailable" }
            columns.indices.joinToString(":") { c.getString(it).orEmpty() }
        } ?: error("MediaStore version unavailable")
    }

    private fun readWritable(uri: Uri): ByteArray {
        beforeRead(uri)
        return resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).readBytes()
        } ?: error("Cannot read unredacted media")
    }

    private fun read(uri: Uri): ByteArray {
        beforeRead(uri)
        runCatching {
            resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                return FileInputStream(pfd.fileDescriptor).readBytes()
            }
        }
        runCatching {
            resolver.openInputStream(MediaStore.setRequireOriginal(uri))?.use { return it.readBytes() }
        }
        return resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Cannot read $uri")
    }

    /** Replaces the bytes of an existing photo; its albums know before and after. */
    private fun overwrite(uri: Uri, current: ByteArray, next: ByteArray) {
        announce(uri) { volume, id -> beforeWrite(volume, id, uri.toString(), current, next) }
        writeVerified(uri, next)
        announceWritten(uri, next)
    }

    private fun announceWritten(uri: Uri, written: ByteArray) =
        announce(uri) { volume, id -> afterWrite(volume, id, uri.toString(), written) }

    /** Album bookkeeping never fails a Save; the album then keeps the photo as a choice. */
    private fun announce(uri: Uri, block: OwnPhotoWrites.(volume: String, id: Long) -> Unit) {
        val albums = ownWrites ?: return
        try {
            val volume = resolver.query(uri, arrayOf(MediaStore.Images.Media.VOLUME_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: error("No volume for $uri")
            albums.block(volume, ContentUris.parseId(uri))
        } catch (failure: Exception) {
            Log.w("ATLAS_COLLECTIONS", "Albums could not record the editor's write to $uri", failure)
        }
    }

    /** Truncate-and-write, then read back: the item must hold exactly [bytes]. */
    private fun writeVerified(uri: Uri, bytes: ByteArray) {
        resolver.openOutputStream(uri, "wt")?.use { it.write(bytes); it.flush() }
            ?: error("Cannot write the photo")
        check(readWritable(uri).contentEquals(bytes)) { "MediaStore did not keep the written bytes" }
    }

    /** Null when this app may write [uri]; otherwise the platform consent request. */
    private fun writeConsent(uri: Uri): IntentSender? = try {
        checkNotNull(resolver.openFileDescriptor(uri, "rw")).close()
        null
    } catch (e: RecoverableSecurityException) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            MediaStore.createWriteRequest(resolver, listOf(uri)).intentSender
        else e.userAction.actionIntent.intentSender
    } catch (e: SecurityException) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            MediaStore.createWriteRequest(resolver, listOf(uri)).intentSender
        else throw e
    }

    companion object {
        private val mutex = Mutex()
        private const val JPEG_QUALITY = 95
        private const val OPEN_READS = 5
        private const val OPEN_READ_AGAIN_MILLIS = 100L

        private val excludedTags = setOf(
            ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_IMAGE_WIDTH, ExifInterface.TAG_IMAGE_LENGTH,
            ExifInterface.TAG_PIXEL_X_DIMENSION, ExifInterface.TAG_PIXEL_Y_DIMENSION,
            ExifInterface.TAG_THUMBNAIL_IMAGE_LENGTH, ExifInterface.TAG_THUMBNAIL_IMAGE_WIDTH,
            ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT, ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT_LENGTH,
            ExifInterface.TAG_STRIP_OFFSETS, ExifInterface.TAG_STRIP_BYTE_COUNTS,
            ExifInterface.TAG_ROWS_PER_STRIP, ExifInterface.TAG_COMPRESSION,
            ExifInterface.TAG_BITS_PER_SAMPLE, ExifInterface.TAG_PHOTOMETRIC_INTERPRETATION,
            ExifInterface.TAG_SAMPLES_PER_PIXEL, ExifInterface.TAG_PLANAR_CONFIGURATION,
            ExifInterface.TAG_Y_CB_CR_SUB_SAMPLING, ExifInterface.TAG_Y_CB_CR_POSITIONING,
            ExifInterface.TAG_MAKER_NOTE, ExifInterface.TAG_SUBJECT_AREA, ExifInterface.TAG_SUBJECT_LOCATION,
            ExifInterface.TAG_XMP, ExifInterface.TAG_NEW_SUBFILE_TYPE, ExifInterface.TAG_SUBFILE_TYPE,
            ExifInterface.TAG_DEFAULT_CROP_SIZE, ExifInterface.TAG_DNG_VERSION,
        )

        /** Every public `TAG_*` the platform reader exposes, minus [excludedTags] and raw-format tags. */
        val carriedTags: List<String> by lazy {
            ExifInterface::class.java.fields.filter {
                Modifier.isStatic(it.modifiers) && it.type == String::class.java &&
                    it.name.startsWith("TAG_") && !it.name.startsWith("TAG_ORF_") &&
                    !it.name.startsWith("TAG_RW2_") && !it.name.startsWith("TAG_THUMBNAIL_")
            }.mapNotNull { runCatching { it.get(null) as String }.getOrNull() }
                .distinct().filter { it !in excludedTags }
        }
    }
}
