package nl.atlas.gallery.featurenotes

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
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
import nl.atlas.gallery.featurecollections.MediaRefRowCodec
import nl.atlas.gallery.featurecollections.MediaRefState
import java.io.File
import java.util.Locale

/**
 * NOTE-1A (#2443): small private SQLite store (`atlas_photo_notes.db`) for
 * typed memories linked to photos via [MediaRef].
 *
 * - Photo identity is decided solely by [MediaRefResolver] and the existing
 *   fingerprints; this store never invents a second identity scheme and never
 *   writes into photo files.
 * - Shares the installation id (`noBackupFilesDir/collections-installation`)
 *   and [MediaRefRowCodec] with [CollectionLedger], so a database copied from
 *   another installation loses local row authority until each photo is proven.
 * - A damaged database file is set aside under another name (preserving its
 *   bytes and sidecars) and logged with the raw error and zero memory text;
 *   Atlas starts and new memories can be written immediately.
 * - Memory text never appears in logs, exception messages or diagnostics.
 *
 * Blocking: call from an IO dispatcher (or through [PhotoNotes]).
 */
class PhotoNoteStore(
    context: Context,
    private val dbName: String? = DATABASE_NAME,
    private val clockMillis: () -> Long = System::currentTimeMillis
) : SQLiteOpenHelper(
    context.applicationContext ?: context,
    dbName,
    null,
    SCHEMA_VERSION,
    // Do not let DefaultDatabaseErrorHandler delete a corrupt database before
    // PhotoNoteStore sets it aside under another name and logs the raw error.
    DatabaseErrorHandler { /* handled in withRecovery() with the raw exception */ }
) {
    private val appContext: Context = context.applicationContext ?: context

    /**
     * Optional bounded byte sample taken when a memory is written or manually
     * attached to a photo, so the memory has byte proof right away.
     */
    @Volatile internal var sampleNewRef: (MediaRecord) -> MediaFingerprint? = { null }

    // Same installation id as CollectionLedger: restoring the DB on another
    // installation strips local row authority until MediaRefResolver proves each photo.
    private val installation by lazy { MediaRefRowCodec.installationId(appContext) }

    private val recoveryLock = Any()
    @Volatile private var recoveryGeneration = 0
    @Volatile private var corruptRecoveries = 0
    @Volatile private var lastQuarantinedFile: String? = null
    @Volatile private var lastCorruptError: String? = null

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (db.isReadOnly) return
        db.execSQL(
            "UPDATE photo_notes SET installation=NULL, bound_generation=NULL, bound_modified=NULL, " +
                "own_algorithm=NULL, own_view=NULL, own_size=NULL, own_sha256=NULL, " +
                "state='MISSING', reason='NO_CANDIDATE' " +
                "WHERE installation IS NOT NULL AND installation<>?",
            arrayOf(installation)
        )
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE photo_notes(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uid TEXT NOT NULL UNIQUE,
            text TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            is_video INTEGER NOT NULL,
            volume TEXT NOT NULL,
            media_id INTEGER NOT NULL,
            provider_version TEXT,
            relative_path TEXT NOT NULL,
            display_name TEXT NOT NULL,
            size_bytes INTEGER NOT NULL,
            taken_at INTEGER NOT NULL,
            taken_is_capture INTEGER NOT NULL,
            width INTEGER NOT NULL,
            height INTEGER NOT NULL,
            duration INTEGER NOT NULL,
            fp_algorithm TEXT,
            fp_view TEXT,
            fp_size INTEGER,
            fp_sha256 TEXT,
            state TEXT NOT NULL,
            reason TEXT,
            installation TEXT,
            bound_generation INTEGER,
            bound_modified INTEGER,
            own_algorithm TEXT,
            own_view TEXT,
            own_size INTEGER,
            own_sha256 TEXT)"""
        )
        // Non-unique index so single-photo lookup reads only that photo's row(s)
        // without scanning other memories, while still allowing two memories to
        // survive if a relink or later restore brings two texts to one photo.
        db.execSQL("CREATE INDEX photo_notes_live_row ON photo_notes(volume, media_id) WHERE state='LIVE'")
        db.execSQL("CREATE INDEX photo_notes_open ON photo_notes(state) WHERE state != 'LIVE'")
        db.execSQL("CREATE INDEX photo_notes_no_fingerprint ON photo_notes(id) WHERE fp_sha256 IS NULL")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw UnsupportedPhotoNotesSchemaException(
            "Unsupported photo notes schema $oldVersion -> $newVersion; saved memories are kept, not reset"
        )
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw UnsupportedPhotoNotesSchemaException(
            "Unsupported photo notes downgrade $oldVersion -> $newVersion; saved memories are kept"
        )
    }

    // Single-record writes

    /**
     * Writes one new memory attached to [record]. Never modifies the photo file.
     * Throws [IllegalArgumentException] (without echoing [text]) if [text] is blank.
     */
    fun write(
        record: MediaRecord,
        text: String,
        nowMillis: Long,
        fingerprint: MediaFingerprint? = null,
        uid: String = CollectionLedger.newUid()
    ): StoredPhotoNote {
        requireText(text)
        val resolvedFingerprint = (fingerprint ?: sampleNewRef(record))
            ?.takeIf { it.sizeBytes == record.sizeBytes }
        val ref = MediaRef.of(record, uid, resolvedFingerprint)
        return withRecovery {
            transaction { db ->
                val values = noteValues(
                    uid = ref.uid,
                    text = text,
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis,
                    ref = ref,
                    state = MediaRefState.LIVE,
                    reason = null
                )
                val id = db.insertOrThrow("photo_notes", null, values)
                StoredPhotoNote(
                    id = id,
                    uid = ref.uid,
                    text = text,
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis,
                    ref = ref,
                    state = MediaRefState.LIVE,
                    reason = null
                )
            }
        }
    }

    /**
     * Changes the text of one existing memory, preserving [StoredPhotoNote.createdAtMillis]
     * and its [MediaRef]. Writes one small record. Returns null if [noteId] does not exist.
     */
    fun change(noteId: Long, text: String, nowMillis: Long): StoredPhotoNote? {
        requireText(text)
        return withRecovery {
            transaction { db ->
                val updated = db.update(
                    "photo_notes",
                    ContentValues().apply {
                        put("text", text)
                        put("updated_at", nowMillis)
                    },
                    "id=?",
                    arrayOf(noteId.toString())
                )
                if (updated != 1) null else readNoteById(db, noteId)
            }
        }
    }

    /**
     * Removes one memory and returns a snapshot so [undoClear] puts back the exact
     * same record. Writes one small record. Returns null if [noteId] does not exist.
     */
    fun clear(noteId: Long): ClearedPhotoNote? = withRecovery {
        transaction { db ->
            val existing = readNoteById(db, noteId) ?: return@transaction null
            db.delete("photo_notes", "id=?", arrayOf(noteId.toString()))
            ClearedPhotoNote(existing)
        }
    }

    /**
     * Undo of [clear]: restores the exact cleared record (same uid, text, timestamps,
     * [MediaRef], state and reason) in one small write. Idempotent if the same uid
     * is already stored.
     */
    fun undoClear(cleared: ClearedPhotoNote): StoredPhotoNote = withRecovery {
        transaction { db ->
            val existing = readNoteByUid(db, cleared.note.uid)
            if (existing != null) return@transaction existing
            val source = cleared.note
            val values = noteValues(
                uid = source.uid,
                text = source.text,
                createdAtMillis = source.createdAtMillis,
                updatedAtMillis = source.updatedAtMillis,
                ref = source.ref,
                state = source.state,
                reason = source.reason
            )
            source.ref.ownWrite?.let { MediaRefRowCodec.putFingerprint(values, "own", it) }
            val id = db.insertOrThrow("photo_notes", null, values)
            readNoteById(db, id) ?: source.copy(id = id)
        }
    }

    /**
     * Gives an unknown or unresolved memory to the photo the person chose.
     * Keeps the memory's uid, text and timestamps unchanged; replaces only its [MediaRef]
     * with a live reference to [record]. Returns null if [noteId] does not exist.
     */
    fun assignToPhoto(
        noteId: Long,
        record: MediaRecord,
        fingerprint: MediaFingerprint? = null
    ): StoredPhotoNote? = withRecovery {
        transaction { db ->
            val existing = readNoteById(db, noteId) ?: return@transaction null
            val resolvedFingerprint = (fingerprint ?: sampleNewRef(record))
                ?.takeIf { it.sizeBytes == record.sizeBytes }
            val ref = MediaRef.of(record, existing.uid, resolvedFingerprint)
            val values = MediaRefRowCodec.refValues(ref, MediaRefState.LIVE, null, installation).apply {
                MediaRefRowCodec.clearOwnWrite(this)
            }
            db.update("photo_notes", values, "id=?", arrayOf(noteId.toString()))
            readNoteById(db, noteId)
        }
    }

    // Single-photo and single-note reads (indexed, never scanning other memories)

    /**
     * Reads the single memory proven to belong to [record], querying only the
     * indexed `(volume, media_id)` row(s) without reading other memories, and
     * verifying identity through [MediaRefResolver] so a recycled or replaced row
     * never returns a memory from another photo.
     */
    fun readForPhoto(
        record: MediaRecord,
        scope: MediaCatalogueScope,
        fingerprintOf: (MediaRecord, MediaByteView) -> MediaFingerprint? = { _, _ -> null },
        currentView: MediaByteView? = null
    ): ResolvedPhotoNote? = readAllForPhoto(record, scope, fingerprintOf, currentView).firstOrNull()

    /**
     * Reads every memory proven to belong to [record], querying only the indexed
     * `(volume, media_id)` row(s) without reading any other memory in the database.
     */
    fun readAllForPhoto(
        record: MediaRecord,
        scope: MediaCatalogueScope,
        fingerprintOf: (MediaRecord, MediaByteView) -> MediaFingerprint? = { _, _ -> null },
        currentView: MediaByteView? = null
    ): List<ResolvedPhotoNote> = withRecovery {
        val candidates = readableDatabase.rawQuery(
            "SELECT $NOTE_COLUMNS FROM photo_notes n WHERE n.volume=? AND n.media_id=? AND n.state='LIVE' ORDER BY n.id",
            arrayOf(record.volumeName, record.id.toString())
        ).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(storedNote(c)) }
        }
        if (candidates.isEmpty()) return@withRecovery emptyList()
        val resolutions = MediaRefResolver.resolve(
            refs = candidates.map { it.ref },
            catalogue = listOf(record),
            scope = scope,
            fingerprintOf = fingerprintOf,
            currentView = currentView,
            lastLive = candidates.mapTo(HashSet()) { it.uid }
        )
        buildList(candidates.size) {
            for (index in candidates.indices) {
                val resolution = resolutions[index]
                // A catalogue of one cannot establish uniqueness across the library.
                when (resolution.evidence) {
                    MediaRefEvidence.ROW, MediaRefEvidence.ROW_CONFIRMED, MediaRefEvidence.FINGERPRINT ->
                        add(ResolvedPhotoNote.from(candidates[index], resolution))
                    else -> continue
                }
            }
        }
    }

    fun note(noteId: Long): StoredPhotoNote? = withRecovery {
        readNoteById(readableDatabase, noteId)
    }

    fun noteByUid(uid: String): StoredPhotoNote? = withRecovery {
        readNoteByUid(readableDatabase, uid)
    }

    fun notes(): List<StoredPhotoNote> = withRecovery { readNotes(readableDatabase) }

    private fun readNotes(db: SQLiteDatabase): List<StoredPhotoNote> =
        db.rawQuery("SELECT $NOTE_COLUMNS FROM photo_notes n ORDER BY n.id", null).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(storedNote(c)) }
        }

    /** Memories whose photo is currently unknown ([MediaRefState.AMBIGUOUS]), newest changed first. */
    fun unknownNotes(): List<StoredPhotoNote> = withRecovery {
        readableDatabase.rawQuery(
            "SELECT $NOTE_COLUMNS FROM photo_notes n WHERE n.state='AMBIGUOUS' ORDER BY n.updated_at DESC, n.id DESC",
            null
        ).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(storedNote(c)) }
        }
    }

    /** All memories not currently live (unknown, missing or inaccessible), newest changed first. */
    fun unresolvedNotes(): List<StoredPhotoNote> = withRecovery {
        readableDatabase.rawQuery(
            "SELECT $NOTE_COLUMNS FROM photo_notes n WHERE n.state != 'LIVE' ORDER BY n.updated_at DESC, n.id DESC",
            null
        ).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(storedNote(c)) }
        }
    }

    /** Every memory, live or not, whose last known row is `(volumeName, mediaId)`. */
    fun notesAt(volumeName: String, mediaId: Long): List<StoredPhotoNote> = withRecovery {
        readableDatabase.rawQuery(
            "SELECT $NOTE_COLUMNS FROM photo_notes n WHERE n.volume=? AND n.media_id=? ORDER BY n.id",
            arrayOf(volumeName, mediaId.toString())
        ).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(storedNote(c)) }
        }
    }

    // Fingerprinting and own-write hooks (matching CollectionLedger)

    fun notesToSample(view: MediaByteView, limit: Int): List<StoredPhotoNote> = withRecovery {
        readableDatabase.rawQuery(
            "SELECT $NOTE_COLUMNS FROM photo_notes n WHERE n.state='LIVE' AND (n.fp_sha256 IS NULL " +
                "OR (n.fp_view<>? AND n.own_sha256 IS NULL)) ORDER BY n.id LIMIT ?",
            arrayOf(view.name, limit.coerceIn(1, 10_000).toString())
        ).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(storedNote(c)) }
        }
    }

    /** Stores a fingerprint only while the memory's reference still describes a file of that size. */
    fun setFingerprint(noteId: Long, fingerprint: MediaFingerprint): Boolean = withRecovery {
        writableDatabase.update(
            "photo_notes",
            ContentValues().apply { MediaRefRowCodec.putFingerprint(this, "fp", fingerprint) },
            "id=? AND size_bytes=?",
            arrayOf(noteId.toString(), fingerprint.sizeBytes.toString())
        ) == 1
    }

    fun expectOwnWrite(
        volumeName: String,
        mediaId: Long,
        current: List<MediaFingerprint>,
        next: MediaFingerprint
    ): Int = withRecovery {
        transaction { db ->
            val atRow = db.rawQuery(
                "SELECT $NOTE_COLUMNS FROM photo_notes n WHERE n.volume=? AND n.media_id=? ORDER BY n.id",
                arrayOf(volumeName, mediaId.toString())
            ).use { c -> buildList(c.count) { while (c.moveToNext()) add(storedNote(c)) } }
            atRow.count { stored ->
                fun MediaFingerprint?.isCurrent() = this != null && current.any { sameSampleAs(it) }
                val known = stored.ref.fingerprint
                val proof = when {
                    known.isCurrent() -> known
                    stored.ref.ownWrite.isCurrent() -> stored.ref.ownWrite
                    (known == null || current.none { it.view == known.view }) && stored.state == MediaRefState.LIVE ->
                        current.firstOrNull { it.sizeBytes == stored.ref.signature.sizeBytes }
                    else -> null
                } ?: return@count false
                db.update(
                    "photo_notes",
                    ContentValues().apply {
                        MediaRefRowCodec.putFingerprint(this, "fp", proof)
                        put("size_bytes", proof.sizeBytes)
                        MediaRefRowCodec.putFingerprint(this, "own", next)
                    },
                    "id=?",
                    arrayOf(stored.id.toString())
                ) == 1
            }
        }
    }

    fun replaceOwnWrite(
        volumeName: String,
        mediaId: Long,
        from: MediaFingerprint,
        to: MediaFingerprint
    ): Int = withRecovery {
        writableDatabase.update(
            "photo_notes",
            ContentValues().apply { MediaRefRowCodec.putFingerprint(this, "own", to) },
            "volume=? AND media_id=? AND own_algorithm=? AND own_view=? AND own_sha256=?",
            arrayOf(volumeName, mediaId.toString(), from.algorithm, from.view.name, from.sha256Hex)
        )
    }

    // Resolution

    /**
     * Resolves every stored memory against [catalogue] via [MediaRefResolver],
     * persists state/hint updates via [applyResolutions], and returns the resolved
     * results (including [ResolvedPhotoNote.candidates] for `PHOTO_UNKNOWN`).
     * Omits memories removed or reassigned while the resolver was running.
     */
    fun resolveAll(
        catalogue: List<MediaRecord>,
        scope: MediaCatalogueScope,
        fingerprintOf: (MediaRecord, MediaByteView) -> MediaFingerprint? = { _, _ -> null },
        currentView: MediaByteView? = null,
        checkActive: () -> Unit = {}
    ): List<ResolvedPhotoNote> = withRecovery {
        val stored = notes()
        if (stored.isEmpty()) return@withRecovery emptyList()
        val resolutions = MediaRefResolver.resolve(
            refs = stored.map { it.ref },
            catalogue = catalogue,
            scope = scope,
            fingerprintOf = fingerprintOf,
            checkActive = checkActive,
            currentView = currentView,
            lastLive = stored.mapNotNullTo(HashSet()) { n -> n.uid.takeIf { n.state == MediaRefState.LIVE } }
        )
        applyAndCollectResolutions(stored, resolutions).second
    }

    /**
     * Records what [MediaRefResolver] found for [stored].
     *
     * - A resolved memory updates its row, path, signature and local binding,
     *   keeping its text and timestamps intact.
     * - An unresolved memory (AMBIGUOUS / MISSING / INACCESSIBLE) keeps every
     *   stored hint, its fingerprint and its text, clears local row binding and
     *   records the new state/reason so a later catalogue can still prove it.
     * - Two memories that resolve to the same photo are both kept; text is never
     *   dropped or merged away.
     */
    fun applyResolutions(stored: List<StoredPhotoNote>, resolutions: List<MediaRefResolution>): Int =
        applyAndCollectResolutions(stored, resolutions).first

    private fun applyAndCollectResolutions(
        stored: List<StoredPhotoNote>,
        resolutions: List<MediaRefResolution>
    ): Pair<Int, List<ResolvedPhotoNote>> {
        require(stored.size == resolutions.size) { "One resolution per stored photo note" }
        return withRecovery {
            transaction { db ->
                // Check the link under the write lock. Assignment preserves the text timestamps.
                val currentById = readNotes(db).associateBy { it.id }
                val results = ArrayList<ResolvedPhotoNote>(stored.size)
                var changed = 0
                for (index in stored.indices) {
                    val before = stored[index]
                    val current = currentById[before.id] ?: continue
                    if (current.ref != before.ref || current.state != before.state || current.reason != before.reason) continue
                    val resolution = resolutions[index]
                    var result = current
                    val record = resolution.record
                    if (record == null) {
                        if (before.state != resolution.state || before.reason != resolution.reason ||
                            before.ref.binding != null
                        ) {
                            db.update(
                                "photo_notes",
                                ContentValues().apply {
                                    put("state", resolution.state.name)
                                    put("reason", resolution.reason?.name)
                                    MediaRefRowCodec.clearBinding(this)
                                },
                                "id=?",
                                arrayOf(before.id.toString())
                            )
                            result = current.copy(
                                ref = current.ref.copy(binding = null),
                                state = resolution.state,
                                reason = resolution.reason
                            )
                            changed++
                        }
                        results.add(ResolvedPhotoNote.from(result, resolution))
                        continue
                    }
                    val own = resolution.ownWrite
                    val now = MediaRef.of(record, before.uid, own ?: before.ref.fingerprint)
                        .copy(ownWrite = if (own == null) before.ref.ownWrite else null)
                    val staleFingerprint = own == null && (
                        MediaRefDrift.CONTENT_CHANGED in resolution.drift ||
                            before.ref.fingerprint?.sizeBytes?.let { it != record.sizeBytes } == true
                        )
                    if (now != before.ref || before.state != MediaRefState.LIVE || staleFingerprint) {
                        val effective = if (staleFingerprint) now.copy(fingerprint = null) else now
                        db.update(
                            "photo_notes",
                            MediaRefRowCodec.refValues(effective, MediaRefState.LIVE, null, installation),
                            "id=?",
                            arrayOf(before.id.toString())
                        )
                        if (own != null) {
                            db.execSQL(
                                "UPDATE photo_notes SET own_algorithm=NULL, own_view=NULL, own_size=NULL, " +
                                    "own_sha256=NULL WHERE id=? AND own_sha256=?",
                                arrayOf<Any>(before.id, own.sha256Hex)
                            )
                        }
                        result = current.copy(ref = effective, state = MediaRefState.LIVE, reason = null)
                        changed++
                    }
                    results.add(ResolvedPhotoNote.from(result, resolution))
                }
                changed to results
            }
        }
    }

    // Aggregate counts and diagnostics (zero memory text)

    fun counts(): PhotoNoteCounts = withRecovery {
        val db = readableDatabase
        fun count(sql: String) = db.rawQuery(sql, null).use { c -> c.moveToFirst(); c.getInt(0) }
        PhotoNoteCounts(
            total = count("SELECT COUNT(*) FROM photo_notes"),
            live = count("SELECT COUNT(*) FROM photo_notes WHERE state='LIVE'"),
            photoUnknown = count("SELECT COUNT(*) FROM photo_notes WHERE state='AMBIGUOUS'"),
            missing = count("SELECT COUNT(*) FROM photo_notes WHERE state='MISSING'"),
            inaccessible = count("SELECT COUNT(*) FROM photo_notes WHERE state='INACCESSIBLE'")
        )
    }

    /** Aggregate diagnostics only; never includes memory text, paths, names or uids. */
    fun diagnostics(): PhotoNoteDiagnostics = withRecovery {
        val counts = counts()
        val withoutFp = readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM photo_notes WHERE state='LIVE' AND fp_sha256 IS NULL",
            null
        ).use { c -> c.moveToFirst(); c.getInt(0) }
        PhotoNoteDiagnostics(
            total = counts.total,
            live = counts.live,
            photoUnknown = counts.photoUnknown,
            missing = counts.missing,
            inaccessible = counts.inaccessible,
            withoutFingerprint = withoutFp,
            corruptRecoveries = corruptRecoveries,
            lastQuarantinedFile = lastQuarantinedFile,
            lastCorruptError = lastCorruptError
        )
    }

    // Corruption recovery

    private fun <T> withRecovery(block: () -> T): T {
        val generation = recoveryGeneration
        return try {
            block()
        } catch (failure: SQLiteException) {
            if (dbName == null || !isCorruption(failure)) throw failure
            quarantineAndReset(failure, generation)
            block()
        }
    }

    private fun isCorruption(failure: SQLiteException): Boolean {
        if (failure is UnsupportedPhotoNotesSchemaException) return false
        if (failure is SQLiteDatabaseCorruptException) return true
        val msg = failure.message.orEmpty().lowercase(Locale.ROOT)
        return "not a database" in msg ||
            "malformed" in msg ||
            "corrupt" in msg ||
            "sqlite_notadb" in msg ||
            "sqlite_corrupt" in msg
    }

    private fun quarantineAndReset(failure: SQLiteException, failedGeneration: Int) {
        val name = dbName ?: return
        synchronized(recoveryLock) {
            if (recoveryGeneration != failedGeneration) return
            runCatching { super.close() }
            val dbFile = appContext.getDatabasePath(name)
            val moved = quarantineDatabaseFiles(dbFile)
            val rawError = "${failure.javaClass.name}: ${failure.message ?: "(no message)"}"
            if (moved != null) {
                Log.w(
                    LOG_TAG,
                    "Photo notes database '$name' is damaged; set aside as '${moved.name}' ($rawError)",
                    failure
                )
            } else {
                Log.w(
                    LOG_TAG,
                    "Photo notes database '$name' is damaged and could not be set aside ($rawError)",
                    failure
                )
            }
            corruptRecoveries++
            lastQuarantinedFile = moved?.name
            lastCorruptError = rawError
            recoveryGeneration++
        }
    }

    private fun quarantineDatabaseFiles(dbFile: File): File? {
        if (!dbFile.exists()) return null
        val parent = dbFile.parentFile ?: return null
        val suffix = "corrupt-${clockMillis()}-${CollectionLedger.newUid().take(8)}"
        val target = File(parent, "${dbFile.name}.$suffix")
        val moved = moveFileAside(dbFile, target)
        for (sidecar in listOf("-wal", "-shm", "-journal")) {
            val sourceSidecar = File("${dbFile.path}$sidecar")
            if (sourceSidecar.exists()) {
                val targetSidecar = File("${target.path}$sidecar")
                if (!moveFileAside(sourceSidecar, targetSidecar)) {
                    sourceSidecar.delete()
                }
            }
        }
        return if (moved) target else null
    }

    private fun moveFileAside(source: File, target: File): Boolean {
        if (source.renameTo(target)) return true
        return runCatching {
            source.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            source.delete()
        }.getOrDefault(false)
    }

    // Internals

    private fun readNoteById(db: SQLiteDatabase, noteId: Long): StoredPhotoNote? =
        db.rawQuery("SELECT $NOTE_COLUMNS FROM photo_notes n WHERE n.id=?", arrayOf(noteId.toString())).use { c ->
            if (c.moveToFirst()) storedNote(c) else null
        }

    private fun readNoteByUid(db: SQLiteDatabase, uid: String): StoredPhotoNote? =
        db.rawQuery("SELECT $NOTE_COLUMNS FROM photo_notes n WHERE n.uid=?", arrayOf(uid)).use { c ->
            if (c.moveToFirst()) storedNote(c) else null
        }

    private fun noteValues(
        uid: String,
        text: String,
        createdAtMillis: Long,
        updatedAtMillis: Long,
        ref: MediaRef,
        state: MediaRefState,
        reason: MediaRefReason?
    ): ContentValues = MediaRefRowCodec.refValues(ref, state, reason, installation).apply {
        put("uid", uid)
        put("text", text)
        put("created_at", createdAtMillis)
        put("updated_at", updatedAtMillis)
    }

    private fun storedNote(c: Cursor): StoredPhotoNote {
        val decoded = MediaRefRowCodec.readRef(c, offset = 4, installation = installation)
        return StoredPhotoNote(
            id = c.getLong(0),
            uid = decoded.ref.uid,
            text = c.getString(1),
            createdAtMillis = c.getLong(2),
            updatedAtMillis = c.getLong(3),
            ref = decoded.ref,
            state = decoded.state,
            reason = decoded.reason
        )
    }

    private fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = block(db)
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    private fun requireText(text: String) {
        // Never include any portion of `text` in the exception message.
        require(text.isNotBlank()) { "Memory text cannot be blank" }
    }

    private class UnsupportedPhotoNotesSchemaException(message: String) : SQLiteException(message)

    companion object {
        const val DATABASE_NAME = "atlas_photo_notes.db"
        const val SCHEMA_VERSION = 1
        const val LOG_TAG = "ATLAS_NOTES"
        private val NOTE_COLUMNS = "n.id, n.text, n.created_at, n.updated_at, ${MediaRefRowCodec.selectColumns("n")}"
    }
}
