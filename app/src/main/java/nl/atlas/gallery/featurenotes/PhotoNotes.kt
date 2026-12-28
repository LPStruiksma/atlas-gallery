package nl.atlas.gallery.featurenotes

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.CollectionLedger
import nl.atlas.gallery.featurecollections.MediaByteView
import nl.atlas.gallery.featurecollections.MediaCatalogueScope
import nl.atlas.gallery.featurecollections.MediaFingerprint
import nl.atlas.gallery.featurecollections.MediaRef
import nl.atlas.gallery.featurecollections.MediaRefDrift
import nl.atlas.gallery.featurecollections.MediaRefEvidence
import nl.atlas.gallery.featurecollections.MediaRefReason
import nl.atlas.gallery.featurecollections.MediaRefResolution
import nl.atlas.gallery.featurecollections.MediaRefResolver
import nl.atlas.gallery.featurecollections.MediaRefState

/**
 * NOTE-1A (#2443): how a stored memory currently relates to the photo library.
 *
 * Decided solely by [MediaRefResolver] on the memory's [MediaRef], never by a
 * second identity scheme or a guess.
 */
enum class PhotoNoteLinkState {
    /** Proven to belong to a specific current catalogue photo. */
    ATTACHED,
    /** Resolver is not sure: memory is kept, never guessed, and can be assigned by the person. */
    PHOTO_UNKNOWN,
    /** Photo is currently absent (deleted/trashed or row now names another file): memory waits. */
    PHOTO_MISSING,
    /** Storage volume is unmounted or photo access is limited/revoked: memory waits. */
    PHOTO_INACCESSIBLE
}

fun photoNoteLinkStateOf(state: MediaRefState): PhotoNoteLinkState = when (state) {
    MediaRefState.LIVE, MediaRefState.RELINKED -> PhotoNoteLinkState.ATTACHED
    MediaRefState.AMBIGUOUS -> PhotoNoteLinkState.PHOTO_UNKNOWN
    MediaRefState.MISSING -> PhotoNoteLinkState.PHOTO_MISSING
    MediaRefState.INACCESSIBLE -> PhotoNoteLinkState.PHOTO_INACCESSIBLE
}

/**
 * One persisted photo memory and the [MediaRef] linking it to its photo.
 *
 * [toString] deliberately omits [text] so a memory never leaks into logs,
 * exception messages or crash diagnostics.
 */
data class StoredPhotoNote(
    val id: Long,
    /** Random, portable id; also used as [ref]'s [MediaRef.uid]. */
    val uid: String,
    val text: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val ref: MediaRef,
    val state: MediaRefState,
    val reason: MediaRefReason?
) {
    val linkState: PhotoNoteLinkState get() = photoNoteLinkStateOf(state)
    val isPhotoUnknown: Boolean get() = state == MediaRefState.AMBIGUOUS

    override fun toString(): String =
        "StoredPhotoNote(id=$id, uid=$uid, state=$state, reason=$reason, " +
            "textLength=${text.length}, createdAtMillis=$createdAtMillis, updatedAtMillis=$updatedAtMillis)"
}

/**
 * Result of resolving a [StoredPhotoNote] against the current catalogue.
 *
 * [record] is non-null if and only if [linkState] is [PhotoNoteLinkState.ATTACHED].
 * When [linkState] is [PhotoNoteLinkState.PHOTO_UNKNOWN], [candidates] lists the
 * photos the person may choose from; none is attached automatically.
 *
 * [toString] omits the memory's text.
 */
data class ResolvedPhotoNote(
    val note: StoredPhotoNote,
    val linkState: PhotoNoteLinkState,
    val record: MediaRecord? = null,
    val evidence: MediaRefEvidence? = null,
    val reason: MediaRefReason? = null,
    val drift: Set<MediaRefDrift> = emptySet(),
    val candidates: List<MediaRecord> = emptyList()
) {
    val isAttached: Boolean get() = record != null
    val isPhotoUnknown: Boolean get() = linkState == PhotoNoteLinkState.PHOTO_UNKNOWN

    override fun toString(): String =
        "ResolvedPhotoNote(noteId=${note.id}, uid=${note.uid}, linkState=$linkState, " +
            "evidence=$evidence, reason=$reason, candidates=${candidates.size})"

    companion object {
        fun from(note: StoredPhotoNote, resolution: MediaRefResolution): ResolvedPhotoNote = ResolvedPhotoNote(
            note = note,
            linkState = photoNoteLinkStateOf(resolution.state),
            record = resolution.record,
            evidence = resolution.evidence,
            reason = resolution.reason,
            drift = resolution.drift,
            candidates = resolution.candidates
        )
    }
}

/**
 * Snapshot of a cleared memory carried so Undo puts back the exact same record.
 * [toString] omits the memory's text.
 */
data class ClearedPhotoNote(val note: StoredPhotoNote) {
    override fun toString(): String = "ClearedPhotoNote(noteId=${note.id}, uid=${note.uid})"
}

data class PhotoNoteCounts(
    val total: Int,
    val live: Int,
    val photoUnknown: Int,
    val missing: Int,
    val inaccessible: Int
)

/**
 * Aggregate diagnostics only: counts and raw database-recovery errors.
 * Never carries memory text, photo names, paths, row ids or uids.
 */
data class PhotoNoteDiagnostics(
    val total: Int = 0,
    val live: Int = 0,
    val photoUnknown: Int = 0,
    val missing: Int = 0,
    val inaccessible: Int = 0,
    val withoutFingerprint: Int = 0,
    val corruptRecoveries: Int = 0,
    val lastQuarantinedFile: String? = null,
    val lastCorruptError: String? = null
)

/**
 * NOTE-1A (#2443): off-main-thread facade over [PhotoNoteStore].
 *
 * Every read and write runs on [dispatcher] (default [Dispatchers.IO]).
 * Single-photo lookups read only the indexed row(s) for that photo and verify
 * identity through [MediaRefResolver] without reading any other memory.
 */
class PhotoNotes(
    private val store: PhotoNoteStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /**
     * Reads the memory proven to belong to [record], without reading any other
     * memories, off the main thread. Returns null if [record] has no proven memory.
     */
    suspend fun readForPhoto(
        record: MediaRecord,
        scope: MediaCatalogueScope,
        fingerprintOf: (MediaRecord, MediaByteView) -> MediaFingerprint? = { _, _ -> null },
        currentView: MediaByteView? = null
    ): ResolvedPhotoNote? = withContext(dispatcher) {
        store.readForPhoto(record, scope, fingerprintOf, currentView)
    }

    /**
     * Reads every memory proven to belong to [record] (for example if two memories
     * later converge on the same photo), without reading any other memories.
     */
    suspend fun readAllForPhoto(
        record: MediaRecord,
        scope: MediaCatalogueScope,
        fingerprintOf: (MediaRecord, MediaByteView) -> MediaFingerprint? = { _, _ -> null },
        currentView: MediaByteView? = null
    ): List<ResolvedPhotoNote> = withContext(dispatcher) {
        store.readAllForPhoto(record, scope, fingerprintOf, currentView)
    }

    suspend fun read(noteId: Long): StoredPhotoNote? = withContext(dispatcher) {
        store.note(noteId)
    }

    suspend fun write(
        record: MediaRecord,
        text: String,
        nowMillis: Long,
        fingerprint: MediaFingerprint? = null,
        uid: String = CollectionLedger.newUid()
    ): StoredPhotoNote = withContext(dispatcher) {
        store.write(record, text, nowMillis, fingerprint, uid)
    }

    suspend fun change(noteId: Long, text: String, nowMillis: Long): StoredPhotoNote? = withContext(dispatcher) {
        store.change(noteId, text, nowMillis)
    }

    suspend fun clear(noteId: Long): ClearedPhotoNote? = withContext(dispatcher) {
        store.clear(noteId)
    }

    suspend fun undoClear(cleared: ClearedPhotoNote): StoredPhotoNote = withContext(dispatcher) {
        store.undoClear(cleared)
    }

    /** Gives an unknown or unresolved memory to the photo the person chose. */
    suspend fun assignToPhoto(
        noteId: Long,
        record: MediaRecord,
        fingerprint: MediaFingerprint? = null
    ): StoredPhotoNote? = withContext(dispatcher) {
        store.assignToPhoto(noteId, record, fingerprint)
    }

    /**
     * Resolves all stored memories against [catalogue] using [MediaRefResolver],
     * updates stored states and hints in place, and returns each memory's result.
     */
    suspend fun resolveAll(
        catalogue: List<MediaRecord>,
        scope: MediaCatalogueScope,
        fingerprintOf: (MediaRecord, MediaByteView) -> MediaFingerprint? = { _, _ -> null },
        currentView: MediaByteView? = null,
        checkActive: () -> Unit = {}
    ): List<ResolvedPhotoNote> = withContext(dispatcher) {
        store.resolveAll(catalogue, scope, fingerprintOf, currentView, checkActive)
    }

    suspend fun unknownNotes(): List<StoredPhotoNote> = withContext(dispatcher) {
        store.unknownNotes()
    }

    suspend fun unresolvedNotes(): List<StoredPhotoNote> = withContext(dispatcher) {
        store.unresolvedNotes()
    }

    suspend fun allNotes(): List<StoredPhotoNote> = withContext(dispatcher) {
        store.notes()
    }

    suspend fun notesToSample(view: MediaByteView, limit: Int): List<StoredPhotoNote> = withContext(dispatcher) {
        store.notesToSample(view, limit)
    }

    suspend fun setFingerprint(noteId: Long, fingerprint: MediaFingerprint): Boolean = withContext(dispatcher) {
        store.setFingerprint(noteId, fingerprint)
    }

    suspend fun counts(): PhotoNoteCounts = withContext(dispatcher) {
        store.counts()
    }

    suspend fun diagnostics(): PhotoNoteDiagnostics = withContext(dispatcher) {
        store.diagnostics()
    }

    fun close() = store.close()
}
