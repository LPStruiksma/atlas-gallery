package nl.atlas.gallery.featureaiedit.save

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Small app-private, no-backup SQLite table for Photo DNA and a write-ahead
 * journal for MediaStore inserts. All calls should run on Dispatchers.IO.
 * A journal intent is committed BEFORE any pending MediaStore row is created.
 */
internal class AiEditLineageStore(
    context: Context,
    private val file: File = File(context.noBackupFilesDir, "atlas-ai-edit-lineage-v1.sqlite")
) {
    private val lock = dbLock

    internal data class PendingSave(
        val token: String, val volume: String, val relativePath: String,
        val displayName: String, val insertedUri: String?,
        val originalUri: String? = null, val originalRevision: String? = null,
        val acceptanceKey: String? = null, val legacyAcknowledged: Boolean = false
    ) {
        val bound: Boolean get() = !originalUri.isNullOrBlank() &&
            !originalRevision.isNullOrBlank() && acceptanceKey?.startsWith("v1:") == true

        fun matches(lineage: AiEditLineage): Boolean = bound &&
            insertedUri == lineage.editedUri && originalUri == lineage.originalUri &&
            originalRevision == lineage.originalRevision && token == lineage.operationToken &&
            acceptanceKey == lineage.acceptanceKey
    }

    private fun <T> db(block: (SQLiteDatabase) -> T): T = synchronized(lock) {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { database ->
            database.execSQL(
                """CREATE TABLE IF NOT EXISTS edit_lineage(
                    edited_uri TEXT PRIMARY KEY NOT NULL,
                    original_uri TEXT NOT NULL, original_revision TEXT NOT NULL,
                    provider TEXT NOT NULL, model TEXT NOT NULL, model_version TEXT NOT NULL,
                    prompt TEXT NOT NULL, settings_json TEXT NOT NULL,
                    created_at INTEGER NOT NULL, candidate_parent_uri TEXT,
                    identity_schema_version INTEGER, identity_kind TEXT,
                    identity_engine_id TEXT, identity_engine_version TEXT,
                    identity_route TEXT, identity_profile_id TEXT,
                    identity_variant_id TEXT, identity_candidate_index INTEGER,
                    identity_seed INTEGER, identity_refinement_parent TEXT)"""
            )
            // Existing AIE-4 databases predate the nullable identity block.
            val columns = database.rawQuery("PRAGMA table_info(edit_lineage)", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
            }
            (IDENTITY_COLUMNS + BINDING_COLUMNS).forEach { (name, type) ->
                if (name !in columns) database.execSQL("ALTER TABLE edit_lineage ADD COLUMN $name $type")
            }
            database.execSQL(
                """CREATE TABLE IF NOT EXISTS pending_save(
                    token TEXT PRIMARY KEY NOT NULL, volume TEXT NOT NULL,
                    relative_path TEXT NOT NULL, display_name TEXT NOT NULL,
                    inserted_uri TEXT)"""
            )
            val pendingColumns = database.rawQuery("PRAGMA table_info(pending_save)", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
            }
            PENDING_COLUMNS.forEach { (name, type) ->
                if (name !in pendingColumns) database.execSQL("ALTER TABLE pending_save ADD COLUMN $name $type")
            }
            block(database)
        }
    }

    fun registerIntent(token: String, volume: String, path: String, name: String,
                       originalUri: String? = null, originalRevision: String? = null,
                       acceptanceKey: String? = null) = db { database ->
        val row = ContentValues().apply {
            put("token", token)
            put("volume", volume)
            put("relative_path", path)
            put("display_name", name)
            put("original_uri", originalUri)
            put("original_revision", originalRevision)
            put("acceptance_key", acceptanceKey)
        }
        check(database.insertOrThrow("pending_save", null, row) != -1L)
    }

    fun recordInserted(token: String, uri: String) = db { database ->
        check(database.update("pending_save",
            ContentValues().apply { put("inserted_uri", uri) },
            "token = ?", arrayOf(token)) == 1) { "Missing AI edit pending intent" }
    }

    fun put(lineage: AiEditLineage) = db { database ->
        val row = ContentValues().apply {
            put("edited_uri", lineage.editedUri)
            put("original_uri", lineage.originalUri)
            put("original_revision", lineage.originalRevision)
            put("provider", lineage.provider)
            put("model", lineage.model)
            put("model_version", lineage.modelVersion)
            put("prompt", lineage.prompt)
            put("settings_json", lineage.settingsJson)
            put("created_at", lineage.createdAtMillis)
            if (lineage.candidateParentUri == null) putNull("candidate_parent_uri")
            else put("candidate_parent_uri", lineage.candidateParentUri)
            put("operation_token", lineage.operationToken)
            put("acceptance_key", lineage.acceptanceKey)
            lineage.identity?.let { identity ->
                put("identity_schema_version", identity.schemaVersion)
                put("identity_kind", identity.kind)
                put("identity_engine_id", identity.engineId)
                put("identity_engine_version", identity.engineVersion)
                put("identity_route", identity.route)
                put("identity_profile_id", identity.profileId)
                if (identity.variantId == null) putNull("identity_variant_id") else put("identity_variant_id", identity.variantId)
                put("identity_candidate_index", identity.candidateIndex)
                put("identity_seed", identity.seed)
                if (identity.refinementParent == null) putNull("identity_refinement_parent")
                else put("identity_refinement_parent", identity.refinementParent)
            }
        }
        database.insertOrThrow("edit_lineage", null, row)
        Unit
    }

    fun get(uri: String): AiEditLineage? = db { database ->
        database.query("edit_lineage", arrayOf(
            "edited_uri", "original_uri", "original_revision", "provider",
            "model", "model_version", "prompt", "settings_json", "created_at",
            "candidate_parent_uri", *IDENTITY_COLUMN_NAMES, "operation_token", "acceptance_key"
        ), "edited_uri = ?", arrayOf(uri), null, null, null).use { cursor ->
            if (!cursor.moveToFirst()) null else AiEditLineage(
                editedUri = cursor.getString(0),
                originalUri = cursor.getString(1),
                originalRevision = cursor.getString(2),
                provider = cursor.getString(3),
                model = cursor.getString(4),
                modelVersion = cursor.getString(5),
                prompt = cursor.getString(6),
                settingsJson = cursor.getString(7),
                createdAtMillis = cursor.getLong(8),
                candidateParentUri = if (cursor.isNull(9)) null else cursor.getString(9),
                identity = cursor.identity(10),
                operationToken = cursor.getString(10 + IDENTITY_COLUMN_NAMES.size),
                acceptanceKey = cursor.getString(11 + IDENTITY_COLUMN_NAMES.size)
            )
        }
    }

    /**
     * Forget one completed edit after its published copy was deleted by a confirmed session Undo
     * (AIE-21). Only the exact edited Uri row; never a pending-save journal entry.
     */
    fun remove(editedUri: String): Boolean = db { database ->
        database.delete("edit_lineage", "edited_uri = ?", arrayOf(editedUri)) == 1
    }

    /** Read only persisted, completed edit relationships; never changes MediaStore. */
    fun all(): List<AiEditLineage> = db { database ->
        database.query("edit_lineage", arrayOf(
            "edited_uri", "original_uri", "original_revision", "provider",
            "model", "model_version", "prompt", "settings_json", "created_at",
            "candidate_parent_uri", *IDENTITY_COLUMN_NAMES, "operation_token", "acceptance_key"
        ), null, null, null, null, "created_at ASC").use { cursor ->
            val rows = ArrayList<AiEditLineage>()
            while (cursor.moveToNext()) rows += AiEditLineage(
                editedUri = cursor.getString(0),
                originalUri = cursor.getString(1),
                originalRevision = cursor.getString(2),
                provider = cursor.getString(3),
                model = cursor.getString(4),
                modelVersion = cursor.getString(5),
                prompt = cursor.getString(6),
                settingsJson = cursor.getString(7),
                createdAtMillis = cursor.getLong(8),
                candidateParentUri = if (cursor.isNull(9)) null else cursor.getString(9),
                identity = cursor.identity(10),
                operationToken = cursor.getString(10 + IDENTITY_COLUMN_NAMES.size),
                acceptanceKey = cursor.getString(11 + IDENTITY_COLUMN_NAMES.size)
            )
            rows
        }
    }

    fun pending(): List<PendingSave> = db { database ->
        database.query("pending_save", arrayOf(
            "token", "volume", "relative_path", "display_name", "inserted_uri",
            "original_uri", "original_revision", "acceptance_key", "legacy_acknowledged"
        ), null, null, null, null, null).use { cursor ->
            val rows = ArrayList<PendingSave>()
            while (cursor.moveToNext()) rows += PendingSave(
                token = cursor.getString(0), volume = cursor.getString(1),
                relativePath = cursor.getString(2), displayName = cursor.getString(3),
                insertedUri = cursor.getString(4), originalUri = cursor.getString(5),
                originalRevision = cursor.getString(6), acceptanceKey = cursor.getString(7),
                legacyAcknowledged = !cursor.isNull(8) && cursor.getInt(8) == 1
            )
            rows
        }
    }

    /** Local journal-only finalization; recovery never discards lineage. */
    fun finishIntent(token: String) = db { database ->
        check(database.delete("pending_save", "token = ?", arrayOf(token)) == 1) {
            "Missing AI edit intent during finalization"
        }
    }

    /** Called with the saver mutex held after a fresh exact challenge check. */
    fun acknowledgeLegacy(ids: Set<String>) = db { database ->
        database.beginTransaction()
        try {
            for (id in ids) {
                val changed = database.update("pending_save",
                    ContentValues().apply { put("legacy_acknowledged", 1) },
                    "token = ? AND legacy_acknowledged IS NULL AND " +
                        "(acceptance_key IS NULL OR acceptance_key NOT LIKE 'v1:%' OR " +
                        "original_uri IS NULL OR original_uri = '' OR original_revision IS NULL OR original_revision = '')",
                    arrayOf(id))
                check(changed == 1) { "Legacy acknowledgement no longer matches journal" }
            }
            database.setTransactionSuccessful()
        } finally { database.endTransaction() }
    }

    /** Exact durable binding is required before touching a leftover journal on Undo. */
    fun finishUndo(result: AiEditSaveResult): Boolean = db { database ->
        database.beginTransaction()
        try {
            val uri = result.uri.toString()
            val journals = database.query("pending_save", arrayOf(
                "token", "volume", "relative_path", "display_name", "inserted_uri",
                "original_uri", "original_revision", "acceptance_key"
            ), "inserted_uri = ?", arrayOf(uri), null, null, null).use { c ->
                buildList {
                    while (c.moveToNext()) add(PendingSave(c.getString(0), c.getString(1),
                        c.getString(2), c.getString(3), c.getString(4), c.getString(5),
                        c.getString(6), c.getString(7)))
                }
            }
            if (journals.isEmpty()) {
                database.delete("edit_lineage", "edited_uri = ?", arrayOf(uri))
            } else {
                val journal = journals.singleOrNull() ?: return@db false
                val lineage = result.lineage
                if (!journal.matches(lineage) || result.originalUri.toString() != journal.originalUri ||
                    lineage.editedUri != uri) return@db false
                val binding = arrayOf(uri, journal.token, requireNotNull(journal.acceptanceKey),
                    requireNotNull(journal.originalUri), requireNotNull(journal.originalRevision))
                if (database.delete("edit_lineage",
                        "edited_uri = ? AND operation_token = ? AND acceptance_key = ? AND original_uri = ? AND original_revision = ?",
                        binding) != 1) return@db false
                check(database.delete("pending_save", "token = ?", arrayOf(journal.token)) == 1)
            }
            database.setTransactionSuccessful()
            true
        } finally { database.endTransaction() }
    }

    private fun android.database.Cursor.identity(offset: Int): IdentityEditLineage? {
        if (isNull(offset)) return null
        return IdentityEditLineage(
            schemaVersion = getInt(offset), kind = getString(offset + 1),
            engineId = getString(offset + 2), engineVersion = getString(offset + 3),
            route = getString(offset + 4), profileId = getString(offset + 5),
            variantId = if (isNull(offset + 6)) null else getString(offset + 6),
            candidateIndex = getInt(offset + 7), seed = getLong(offset + 8),
            refinementParent = if (isNull(offset + 9)) null else getString(offset + 9)
        )
    }

    companion object {
        private val dbLock = Any()
        private val BINDING_COLUMNS = mapOf("operation_token" to "TEXT", "acceptance_key" to "TEXT")
        private val PENDING_COLUMNS = mapOf("original_uri" to "TEXT", "original_revision" to "TEXT",
            "acceptance_key" to "TEXT", "legacy_acknowledged" to "INTEGER")
        private val IDENTITY_COLUMNS = linkedMapOf(
            "identity_schema_version" to "INTEGER", "identity_kind" to "TEXT",
            "identity_engine_id" to "TEXT", "identity_engine_version" to "TEXT",
            "identity_route" to "TEXT", "identity_profile_id" to "TEXT",
            "identity_variant_id" to "TEXT", "identity_candidate_index" to "INTEGER",
            "identity_seed" to "INTEGER", "identity_refinement_parent" to "TEXT"
        )
        private val IDENTITY_COLUMN_NAMES = IDENTITY_COLUMNS.keys.toTypedArray()
    }
}
