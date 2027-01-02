package nl.atlas.gallery.featurecollections

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import nl.atlas.gallery.MediaRecord
import java.io.File
import java.util.UUID

/** A group a person made. It holds references; it never holds, copies or moves a file. */
data class AtlasCollection(
    val id: Long,
    /** Portable id, the same in every export of this collection. */
    val uid: String,
    val kind: CollectionKind,
    val title: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long
)

/**
 * Only kinds whose members a person chooses one by one live in the ledger.
 * Folders, Favourites, People, Places and searches keep their own source of
 * truth and are not copied here.
 */
enum class CollectionKind(val code: Int) {
    LIST(1),

    /**
     * ORG-LIVE (#1788): an album that fills itself from a rule. Its members
     * table rows are the photos added by hand (pins), which stay in whatever
     * the rule says; its exclusions are the photos removed by hand, which stay
     * out whatever the rule says.
     */
    LIVING(2);

    companion object {
        fun of(code: Int): CollectionKind? = entries.firstOrNull { it.code == code }
    }
}

data class StoredMediaRef(
    val id: Long,
    val ref: MediaRef,
    val state: MediaRefState,
    val reason: MediaRefReason?,
    /** Shown in its albums until the update to schema 3, and not yet looked for since. */
    val liveBeforeUpdate: Boolean = false
) {
    /** In its albums until this resolve: the older evidence of [MediaRefResolver] may still count. */
    val wasLive: Boolean get() = state == MediaRefState.LIVE || liveBeforeUpdate
}

data class CollectionMember(val stored: StoredMediaRef, val addedAtMillis: Long)

data class AddToCollectionResult(
    val added: Int,
    val alreadyThere: Int,
    val refIds: List<Long>,
    /** Only the references this call made members, for an exact Undo. */
    val newMembers: List<Long> = emptyList(),
    /** Living albums: removals this add cancelled (ref, time), put back by Undo. */
    val clearedExclusions: List<Pair<Long, Long>> = emptyList()
)

/** ORG-LIVE: the stored rule of one living album. [rule] is null when its text could not be read. */
data class LivingRuleRecord(
    val collectionId: Long,
    val rule: LivingRule?,
    /** The exact reason the stored rule could not be read; the text itself stays stored. */
    val ruleError: String?,
    val ruleText: String,
    val changedAtMillis: Long,
    /** True until the first evaluation after a create or rule edit has recorded its baseline. */
    val baselinePending: Boolean
)

/** What one Remove from a living album did, so Undo puts back exactly that. */
data class ExcludeResult(
    val excluded: Int,
    val newExclusions: List<Long>,
    /** Hand-added memberships (ref, time) that the removal also ended. */
    val removedPins: List<Pair<Long, Long>>
)

/** One row of "first seen" bookkeeping, for "N added this week". */
data class LivingSeen(val volumeName: String, val mediaId: Long, val firstSeenMillis: Long, val baseline: Boolean)

/** A living album's own rows, carried by Delete so Undo restores them. */
data class DeletedLiving(
    val ruleText: String,
    val changedAtMillis: Long,
    val baselinePending: Boolean,
    val exclusions: List<Pair<Long, Long>>,
    val seen: List<LivingSeen>
)

/** Everything needed to put a deleted collection back exactly (Undo). */
data class DeletedCollection(
    val collection: AtlasCollection,
    val members: List<Pair<Long, Long>>,
    val living: DeletedLiving? = null
)

data class LedgerCounts(val collections: Int, val refs: Int, val memberships: Int, val unresolvedRefs: Int)

/**
 * ORG-0 (#1565): the organization ledger. One private SQLite file,
 * `atlas_collections.db`, in the style of the other Atlas stores.
 *
 * Adding a photo writes two small rows and touches no file. One photo has one
 * reference row however many collections it is in. Nothing here is the
 * portable format: [CollectionManifestCodec] is, so this schema can change
 * with an ordinary migration.
 *
 * Blocking: call from an IO dispatcher. A schema this class does not know is
 * refused, never dropped.
 */
class CollectionLedger(context: Context, name: String? = DATABASE_NAME) :
    SQLiteOpenHelper(context, name, null, SCHEMA_VERSION) {

    /**
     * Bounded sample of a photo a person just pointed at, taken inside the same
     * transaction that stores its reference, so no reference is ever saved
     * without the proof it needs. Null: not needed now, or unreadable.
     */
    @Volatile internal var sampleNewRef: (MediaRecord) -> MediaFingerprint? = { null }

    // Restoring the database on another installation must not restore its row authority.
    private val installation by lazy { MediaRefRowCodec.installationId(context) }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        db.execSQL("UPDATE refs SET installation=NULL, bound_generation=NULL, bound_modified=NULL, " +
            "own_algorithm=NULL, own_view=NULL, own_size=NULL, own_sha256=NULL, " +
            "state='MISSING', reason='NO_CANDIDATE' WHERE installation IS NOT NULL AND installation<>?",
            arrayOf(installation))
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE collections(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uid TEXT NOT NULL UNIQUE,
            kind INTEGER NOT NULL,
            title TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE refs(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uid TEXT NOT NULL UNIQUE,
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
            reason TEXT)""")
        // One reference per photo that is known to be here. Unresolved references keep their last row
        // as a hint and stay out of this index, so the same photo can be added again meanwhile.
        db.execSQL("CREATE UNIQUE INDEX refs_row ON refs(volume, media_id) WHERE state='LIVE'")
        db.execSQL("CREATE INDEX refs_open ON refs(state) WHERE state != 'LIVE'")
        db.execSQL("CREATE INDEX refs_no_fingerprint ON refs(id) WHERE fp_sha256 IS NULL")
        db.execSQL("""CREATE TABLE members(
            collection_id INTEGER NOT NULL REFERENCES collections(id) ON DELETE CASCADE,
            ref_id INTEGER NOT NULL REFERENCES refs(id) ON DELETE CASCADE,
            added_at INTEGER NOT NULL,
            PRIMARY KEY(collection_id, ref_id)) WITHOUT ROWID""")
        db.execSQL("CREATE INDEX members_by_ref ON members(ref_id, collection_id)")
        createLivingTables(db)
        addBindingColumns(db)
        createRefAliases(db)
    }

    private fun createRefAliases(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE ref_aliases(
            old_id INTEGER PRIMARY KEY,
            old_uid TEXT NOT NULL UNIQUE,
            ref_id INTEGER NOT NULL REFERENCES refs(id) ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX aliases_by_ref ON ref_aliases(ref_id)")
    }

    private fun addBindingColumns(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE refs ADD COLUMN installation TEXT")
        db.execSQL("ALTER TABLE refs ADD COLUMN bound_generation INTEGER")
        db.execSQL("ALTER TABLE refs ADD COLUMN bound_modified INTEGER")
        // What Atlas's own editor wrote over a proven photo, until a catalogue shows it.
        db.execSQL("ALTER TABLE refs ADD COLUMN own_algorithm TEXT")
        db.execSQL("ALTER TABLE refs ADD COLUMN own_view TEXT")
        db.execSQL("ALTER TABLE refs ADD COLUMN own_size INTEGER")
        db.execSQL("ALTER TABLE refs ADD COLUMN own_sha256 TEXT")
        db.execSQL("ALTER TABLE refs ADD COLUMN live_before_update INTEGER NOT NULL DEFAULT 0")
    }

    /** Schema 2 (ORG-LIVE #1788) only adds tables: every version-1 row keeps its meaning. */
    private fun createLivingTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE living_rules(
            collection_id INTEGER PRIMARY KEY REFERENCES collections(id) ON DELETE CASCADE,
            rule TEXT NOT NULL,
            changed_at INTEGER NOT NULL,
            baseline_pending INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE exclusions(
            collection_id INTEGER NOT NULL REFERENCES collections(id) ON DELETE CASCADE,
            ref_id INTEGER NOT NULL REFERENCES refs(id) ON DELETE CASCADE,
            excluded_at INTEGER NOT NULL,
            PRIMARY KEY(collection_id, ref_id)) WITHOUT ROWID""")
        db.execSQL("CREATE INDEX exclusions_by_ref ON exclusions(ref_id, collection_id)")
        // First time a living album showed a photo. Keyed by the catalogue row:
        // bookkeeping for "N added this week" only, never membership.
        db.execSQL("""CREATE TABLE living_seen(
            collection_id INTEGER NOT NULL REFERENCES collections(id) ON DELETE CASCADE,
            volume TEXT NOT NULL,
            media_id INTEGER NOT NULL,
            first_seen_at INTEGER NOT NULL,
            baseline INTEGER NOT NULL,
            PRIMARY KEY(collection_id, volume, media_id)) WITHOUT ROWID""")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (newVersion !in 3..4 || oldVersion !in 1 until newVersion) {
            throw SQLiteException("Unsupported collections schema $oldVersion -> $newVersion; saved albums are kept, not reset")
        }
        if (oldVersion < 3) {
            if (oldVersion == 1) createLivingTables(db)
            addBindingColumns(db)
            // Free the partial unique index until each legacy row is independently proven. The mark
            // lets the first look with full access know which photos were in their albums until now.
            db.execSQL("UPDATE refs SET state='MISSING', reason='NO_CANDIDATE', live_before_update=1 WHERE state='LIVE'")
        }
        if (newVersion == 4) createRefAliases(db)
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw SQLiteException("Unsupported collections downgrade $oldVersion -> $newVersion; saved albums are kept")
    }

    // Collections

    fun createList(title: String, nowMillis: Long, uid: String = newUid()): AtlasCollection {
        val clean = requireTitle(title)
        val id = writableDatabase.insertOrThrow("collections", null, ContentValues().apply {
            put("uid", uid); put("kind", CollectionKind.LIST.code); put("title", clean)
            put("created_at", nowMillis); put("updated_at", nowMillis)
        })
        return AtlasCollection(id, uid, CollectionKind.LIST, clean, nowMillis, nowMillis)
    }

    /** ORG-LIVE: a living album with its rule. Its first evaluation records a baseline, never "added". */
    fun createLiving(title: String, rule: LivingRule, nowMillis: Long, uid: String = newUid()): AtlasCollection =
        transaction { db ->
            val clean = requireTitle(title)
            val id = db.insertOrThrow("collections", null, ContentValues().apply {
                put("uid", uid); put("kind", CollectionKind.LIVING.code); put("title", clean)
                put("created_at", nowMillis); put("updated_at", nowMillis)
            })
            writeRule(db, id, LivingRuleCodec.encodeText(rule), nowMillis, baselinePending = true)
            AtlasCollection(id, uid, CollectionKind.LIVING, clean, nowMillis, nowMillis)
        }

    /**
     * Replaces the rule. Hand-added and removed photos are untouched. The next
     * evaluation records the photos the new rule brings in as a baseline, so
     * an edit never shows up as "added this week". Returns the previous rule text.
     */
    fun setRule(collectionId: Long, rule: LivingRule, nowMillis: Long): String? = transaction { db ->
        val before = livingRule(collectionId) ?: return@transaction null
        writeRule(db, collectionId, LivingRuleCodec.encodeText(rule), nowMillis, baselinePending = true)
        touch(db, collectionId, nowMillis)
        before.ruleText
    }

    fun livingRule(collectionId: Long): LivingRuleRecord? =
        readableDatabase.rawQuery("SELECT collection_id, rule, changed_at, baseline_pending FROM living_rules " +
            "WHERE collection_id=?", arrayOf(collectionId.toString())).use { c -> if (c.moveToFirst()) ruleRecord(c) else null }

    fun livingRules(): Map<Long, LivingRuleRecord> =
        readableDatabase.rawQuery("SELECT collection_id, rule, changed_at, baseline_pending FROM living_rules", null)
            .use { c -> buildMap { while (c.moveToNext()) ruleRecord(c).let { put(it.collectionId, it) } } }

    private fun ruleRecord(c: Cursor): LivingRuleRecord {
        val text = c.getString(1)
        val parsed = runCatching { LivingRuleCodec.decodeText(text) }
        return LivingRuleRecord(c.getLong(0), parsed.getOrNull(),
            parsed.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" }, text,
            c.getLong(2), c.getInt(3) != 0)
    }

    private fun writeRule(db: SQLiteDatabase, collectionId: Long, text: String, nowMillis: Long, baselinePending: Boolean) {
        db.insertWithOnConflict("living_rules", null, ContentValues().apply {
            put("collection_id", collectionId); put("rule", text); put("changed_at", nowMillis)
            put("baseline_pending", if (baselinePending) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * ORG-LIVE: Remove from a living album. Records an exclusion per photo, so
     * it stays out after every rescan, and ends a hand-added membership if
     * there was one. Writes rows only; the photo stays on the phone.
     */
    fun exclude(collectionId: Long, records: List<MediaRecord>, nowMillis: Long): ExcludeResult = transaction { db ->
        requireNotNull(collection(collectionId)) { "No such collection $collectionId" }
        val fresh = ArrayList<Long>(records.size)
        val pins = ArrayList<Pair<Long, Long>>()
        for (record in records) {
            val refId = refIdForRow(db, record.volumeName, record.id)
                ?: insertNewRef(db, record)
            db.rawQuery("SELECT added_at FROM members WHERE collection_id=? AND ref_id=?",
                arrayOf(collectionId.toString(), refId.toString())).use { c ->
                if (c.moveToFirst()) pins.add(refId to c.getLong(0))
            }
            db.delete("members", "collection_id=? AND ref_id=?", arrayOf(collectionId.toString(), refId.toString()))
            if (insertExclusion(db, collectionId, refId, nowMillis)) fresh.add(refId)
        }
        touch(db, collectionId, nowMillis)
        ExcludeResult(records.size, fresh, pins)
    }

    /** Undo of [exclude]: drops only the exclusions it made and puts back the pins it ended. */
    fun undoExclude(collectionId: Long, result: ExcludeResult, nowMillis: Long): Int = transaction { db ->
        var changed = 0
        for (refId in result.newExclusions) {
            val current = currentRefId(db, refId) ?: continue
            changed += db.delete("exclusions", "collection_id=? AND ref_id=?",
                arrayOf(collectionId.toString(), current.toString()))
        }
        for ((refId, addedAt) in result.removedPins) {
            val current = currentRefId(db, refId) ?: continue
            if (restoreMember(db, collectionId, current, addedAt)) changed++
        }
        if (changed > 0) touch(db, collectionId, nowMillis)
        changed
    }

    /** The removed photos of a living album, oldest first. */
    fun exclusions(collectionId: Long): List<CollectionMember> =
        readableDatabase.rawQuery("SELECT $REF_COLUMNS, e.excluded_at FROM exclusions e JOIN refs r ON r.id = e.ref_id " +
            "WHERE e.collection_id=? ORDER BY e.excluded_at, r.id", arrayOf(collectionId.toString())).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(CollectionMember(storedRef(c), c.getLong(REF_COLUMN_COUNT))) }
        }

    /**
     * Records which photos a living album shows now and returns how many of
     * [shown] arrived on their own in the last [windowMillis]: first seen in
     * that window, and not part of the baseline that a create, a rule edit or
     * an import records. A photo is counted once however often it is rescanned.
     *
     * Null (nothing written) when [ruleChangedAtMillis] is not the stored
     * rule's: the result was computed for an older rule.
     */
    fun recordSeen(
        collectionId: Long,
        shown: Collection<MediaKey>,
        ruleChangedAtMillis: Long,
        nowMillis: Long,
        windowMillis: Long = ADDED_WINDOW_MILLIS
    ): Int? = transaction { db ->
        val rule = livingRule(collectionId) ?: return@transaction null
        if (rule.changedAtMillis != ruleChangedAtMillis) return@transaction null
        val known = HashMap<MediaKey, Pair<Long, Boolean>>()
        db.rawQuery("SELECT volume, media_id, first_seen_at, baseline FROM living_seen WHERE collection_id=?",
            arrayOf(collectionId.toString())).use { c ->
            while (c.moveToNext()) known[MediaKey(c.getString(0), c.getLong(1))] = c.getLong(2) to (c.getInt(3) != 0)
        }
        val baseline = rule.baselinePending
        val insert = db.compileStatement("INSERT OR IGNORE INTO living_seen(collection_id, volume, media_id, " +
            "first_seen_at, baseline) VALUES (?,?,?,?,?)")
        var added = 0
        for (key in shown) {
            val seen = known[key]
            if (seen == null) {
                insert.clearBindings()
                insert.bindLong(1, collectionId); insert.bindString(2, key.volumeName); insert.bindLong(3, key.id)
                insert.bindLong(4, nowMillis); insert.bindLong(5, if (baseline) 1 else 0)
                insert.executeInsert()
                if (!baseline) added++
            } else if (!seen.second && nowMillis - seen.first < windowMillis) added++
        }
        insert.close()
        if (baseline) db.update("living_rules", ContentValues().apply { put("baseline_pending", 0) },
            "collection_id=?", arrayOf(collectionId.toString()))
        added
    }

    fun rename(collectionId: Long, title: String, nowMillis: Long): Boolean =
        writableDatabase.update("collections", ContentValues().apply {
            put("title", requireTitle(title)); put("updated_at", nowMillis)
        }, "id=?", arrayOf(collectionId.toString())) == 1

    fun collections(): List<AtlasCollection> =
        readableDatabase.rawQuery("SELECT id,uid,kind,title,created_at,updated_at FROM collections ORDER BY id", null)
            .use { c -> buildList { while (c.moveToNext()) collectionOrNull(c)?.let(::add) } }

    fun collection(collectionId: Long): AtlasCollection? =
        readableDatabase.rawQuery("SELECT id,uid,kind,title,created_at,updated_at FROM collections WHERE id=?",
            arrayOf(collectionId.toString())).use { c -> if (c.moveToFirst()) collectionOrNull(c) else null }

    /** Removes the collection and its memberships. No file and no reference to a photo elsewhere is touched. */
    fun deleteCollection(collectionId: Long): DeletedCollection? = transaction { db ->
        val existing = collection(collectionId) ?: return@transaction null
        val members = db.rawQuery("SELECT ref_id, added_at FROM members WHERE collection_id=?",
            arrayOf(collectionId.toString())).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0) to c.getLong(1)) } }
        val living = livingRule(collectionId)?.let { rule ->
            val exclusions = db.rawQuery("SELECT ref_id, excluded_at FROM exclusions WHERE collection_id=?",
                arrayOf(collectionId.toString())).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0) to c.getLong(1)) } }
            val seen = db.rawQuery("SELECT volume, media_id, first_seen_at, baseline FROM living_seen WHERE collection_id=?",
                arrayOf(collectionId.toString())).use { c ->
                buildList { while (c.moveToNext()) add(LivingSeen(c.getString(0), c.getLong(1), c.getLong(2), c.getInt(3) != 0)) }
            }
            DeletedLiving(rule.ruleText, rule.changedAtMillis, rule.baselinePending, exclusions, seen)
        }
        db.delete("collections", "id=?", arrayOf(collectionId.toString()))
        DeletedCollection(existing, members, living)
    }

    /** Undo of [deleteCollection]. Members whose reference has since been pruned are skipped. */
    fun restoreCollection(deleted: DeletedCollection): AtlasCollection = transaction { db ->
        val source = deleted.collection
        val id = db.insertOrThrow("collections", null, ContentValues().apply {
            put("uid", source.uid); put("kind", source.kind.code); put("title", source.title)
            put("created_at", source.createdAtMillis); put("updated_at", source.updatedAtMillis)
        })
        for ((refId, addedAt) in deleted.members) {
            currentRefId(db, refId)?.let { restoreMember(db, id, it, addedAt) }
        }
        deleted.living?.let { living ->
            writeRule(db, id, living.ruleText, living.changedAtMillis, living.baselinePending)
            for ((refId, excludedAt) in living.exclusions) {
                currentRefId(db, refId)?.let { insertExclusion(db, id, it, excludedAt) }
            }
            for (seen in living.seen) db.insertWithOnConflict("living_seen", null, ContentValues().apply {
                put("collection_id", id); put("volume", seen.volumeName); put("media_id", seen.mediaId)
                put("first_seen_at", seen.firstSeenMillis); put("baseline", if (seen.baseline) 1 else 0)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
        source.copy(id = id)
    }

    // Membership

    /**
     * Adds current catalogue records to a collection. Writes rows only (and
     * reads what [sampleNewRef] asks for); the photos stay where they are. A
     * photo already referenced reuses its row.
     */
    fun add(collectionId: Long, records: List<MediaRecord>, nowMillis: Long): AddToCollectionResult = transaction { db ->
        requireNotNull(collection(collectionId)) { "No such collection $collectionId" }
        var added = 0
        var already = 0
        val ids = ArrayList<Long>(records.size)
        val fresh = ArrayList<Long>(records.size)
        val cleared = ArrayList<Pair<Long, Long>>()
        for (record in records) {
            val refId = refIdForRow(db, record.volumeName, record.id)
                ?: insertNewRef(db, record)
            ids.add(refId)
            // ORG-LIVE: adding by hand wins over an earlier removal.
            db.rawQuery("SELECT excluded_at FROM exclusions WHERE collection_id=? AND ref_id=?",
                arrayOf(collectionId.toString(), refId.toString())).use { c ->
                if (c.moveToFirst()) cleared.add(refId to c.getLong(0))
            }
            db.delete("exclusions", "collection_id=? AND ref_id=?", arrayOf(collectionId.toString(), refId.toString()))
            if (insertMember(db, collectionId, refId, nowMillis)) { added++; fresh.add(refId) } else already++
        }
        // Adding also counts as using the album, so it moves up in the Add sheet.
        touch(db, collectionId, nowMillis)
        AddToCollectionResult(added, already, ids, fresh, cleared)
    }

    /** Undo of an [add] that cancelled removals: puts those exclusions back with their times. */
    fun reexclude(collectionId: Long, exclusions: List<Pair<Long, Long>>): Int = transaction { db ->
        exclusions.count { (refId, at) ->
            val current = currentRefId(db, refId) ?: return@count false
            insertExclusion(db, collectionId, current, at)
        }
    }

    /** Removes memberships only. Returns how many were removed. */
    fun remove(collectionId: Long, refIds: Collection<Long>, nowMillis: Long): Int = transaction { db ->
        var removed = 0
        // Living albums use remove to undo an Add, whose pin may have moved during a merge.
        val living = collection(collectionId)?.kind == CollectionKind.LIVING
        for (refId in refIds) {
            val current = if (living) (currentRefId(db, refId) ?: continue) else refId
            removed += db.delete("members", "collection_id=? AND ref_id=?",
                arrayOf(collectionId.toString(), current.toString()))
        }
        if (removed > 0) touch(db, collectionId, nowMillis)
        removed
    }

    /** The memberships of [refIds] with their times, read before a Remove so Undo restores them exactly. */
    fun membershipsOf(collectionId: Long, refIds: Collection<Long>): List<Pair<Long, Long>> {
        val wanted = refIds.toHashSet()
        return readableDatabase.rawQuery("SELECT ref_id, added_at FROM members WHERE collection_id=?",
            arrayOf(collectionId.toString())).use { c ->
            buildList { while (c.moveToNext()) if (c.getLong(0) in wanted) add(c.getLong(0) to c.getLong(1)) }
        }
    }

    /** Undo of [remove]: the same memberships with their original times. */
    fun readd(collectionId: Long, members: List<Pair<Long, Long>>, nowMillis: Long): Int = transaction { db ->
        var added = 0
        for ((refId, addedAt) in members) {
            val current = currentRefId(db, refId) ?: continue
            if (restoreMember(db, collectionId, current, addedAt)) added++
        }
        if (added > 0) touch(db, collectionId, nowMillis)
        added
    }

    /** Members in the order they were added, newest last. */
    fun members(collectionId: Long): List<CollectionMember> =
        readableDatabase.rawQuery("SELECT $REF_COLUMNS, m.added_at FROM members m JOIN refs r ON r.id = m.ref_id " +
            "WHERE m.collection_id=? ORDER BY m.added_at, r.id", arrayOf(collectionId.toString())).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(CollectionMember(storedRef(c), c.getLong(REF_COLUMN_COUNT))) }
        }

    fun memberCount(collectionId: Long): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM members WHERE collection_id=?",
            arrayOf(collectionId.toString())).use { c -> c.moveToFirst(); c.getInt(0) }

    /** The collections one photo is in, for "In albums" on a photo. */
    fun collectionsOf(volumeName: String, mediaId: Long): List<AtlasCollection> =
        readableDatabase.rawQuery("SELECT c.id,c.uid,c.kind,c.title,c.created_at,c.updated_at FROM collections c " +
            "JOIN members m ON m.collection_id = c.id JOIN refs r ON r.id = m.ref_id " +
            "WHERE r.volume=? AND r.media_id=? AND r.state='LIVE' ORDER BY c.id", arrayOf(volumeName, mediaId.toString()))
            .use { c -> buildList { while (c.moveToNext()) collectionOrNull(c)?.let(::add) } }

    // References

    fun refs(): List<StoredMediaRef> =
        readableDatabase.rawQuery("SELECT $REF_COLUMNS FROM refs r ORDER BY r.id", null).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(storedRef(c)) }
        }

    fun ref(refId: Long): StoredMediaRef? =
        readableDatabase.rawQuery("SELECT $REF_COLUMNS FROM refs r WHERE r.id=?", arrayOf(refId.toString())).use { c ->
            if (c.moveToFirst()) storedRef(c) else null
        }

    /**
     * The references a background pass reads: without a fingerprint, or with one
     * from another view than [view], oldest first. A photo the editor is writing
     * over keeps its old proof until a catalogue shows the write.
     */
    fun refsToSample(view: MediaByteView, limit: Int): List<StoredMediaRef> =
        readableDatabase.rawQuery("SELECT $REF_COLUMNS FROM refs r WHERE r.state='LIVE' AND (r.fp_sha256 IS NULL " +
            "OR (r.fp_view<>? AND r.own_sha256 IS NULL)) ORDER BY r.id LIMIT ?",
            arrayOf(view.name, limit.coerceIn(1, 10_000).toString())).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(storedRef(c)) }
        }

    /** Stores a fingerprint only while the reference still describes a file of that size. */
    fun setFingerprint(refId: Long, fingerprint: MediaFingerprint): Boolean =
        writableDatabase.update("refs", ContentValues().apply {
            putFingerprint("fp", fingerprint)
        }, "id=? AND size_bytes=?", arrayOf(refId.toString(), fingerprint.sizeBytes.toString())) == 1

    /** Every reference, resolved or not, whose last known row is this one. */
    fun refsAt(volumeName: String, mediaId: Long): List<StoredMediaRef> =
        readableDatabase.rawQuery("SELECT $REF_COLUMNS FROM refs r WHERE r.volume=? AND r.media_id=? ORDER BY r.id",
            arrayOf(volumeName, mediaId.toString())).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(storedRef(c)) }
        }

    /**
     * Atlas is about to write [next] over the photo in this row, which holds
     * [current] now (one sample per byte view). Only a reference proven to be
     * those bytes takes part: by its fingerprint, by an earlier own write no
     * catalogue has shown yet, or, without a fingerprint in a view of [current],
     * as the live reference of the row at that size. Returns how many did.
     */
    fun expectOwnWrite(volumeName: String, mediaId: Long, current: List<MediaFingerprint>, next: MediaFingerprint): Int =
        transaction { db ->
            refsAt(volumeName, mediaId).count { stored ->
                fun MediaFingerprint?.isCurrent() = this != null && current.any { sameSampleAs(it) }
                val known = stored.ref.fingerprint
                val proof = when {
                    known.isCurrent() -> known
                    stored.ref.ownWrite.isCurrent() -> stored.ref.ownWrite
                    (known == null || current.none { it.view == known.view }) && stored.state == MediaRefState.LIVE ->
                        current.firstOrNull { it.sizeBytes == stored.ref.signature.sizeBytes }
                    else -> null
                } ?: return@count false
                db.update("refs", ContentValues().apply {
                    putFingerprint("fp", proof); put("size_bytes", proof.sizeBytes)
                    putFingerprint("own", next)
                }, "id=?", arrayOf(stored.id.toString())) == 1
            }
        }

    /** The bytes of an own write [from], sampled again in the view this process reads in. */
    fun replaceOwnWrite(volumeName: String, mediaId: Long, from: MediaFingerprint, to: MediaFingerprint): Int =
        writableDatabase.update("refs", ContentValues().apply { putFingerprint("own", to) },
            "volume=? AND media_id=? AND own_algorithm=? AND own_view=? AND own_sha256=?",
            arrayOf(volumeName, mediaId.toString(), from.algorithm, from.view.name, from.sha256Hex))

    private fun ContentValues.putFingerprint(prefix: String, value: MediaFingerprint) {
        put("${prefix}_algorithm", value.algorithm); put("${prefix}_view", value.view.name)
        put("${prefix}_size", value.sizeBytes); put("${prefix}_sha256", value.sha256Hex)
    }

    /**
     * Records what [MediaRefResolver] found. A resolved reference takes the
     * record's current row, path and signature; a file whose bytes changed
     * loses its now stale fingerprint, except when Atlas wrote those bytes: then
     * their fingerprint replaces the old one. An unresolved one keeps every stored
     * hint and only changes state, so a later catalogue can still find it.
     *
     * When two references in this batch are proven to be the same file (a
     * photo added again while its first reference was unresolved), they are
     * merged: memberships move to the surviving row and nothing is counted
     * twice. A stored holder of the row that this batch has not proven is
     * never merged into: it is set aside as unresolved with all its hints and
     * albums, and its own resolution places it.
     */
    fun applyResolutions(stored: List<StoredMediaRef>, resolutions: List<MediaRefResolution>): Int = transaction { db ->
        require(stored.size == resolutions.size) { "One resolution per stored reference" }
        var changed = 0
        // Row -> reference that this batch has proven to be at that row. Only
        // such a reference may absorb another: a stored LIVE owner that this
        // batch has not confirmed may itself have moved (after a provider
        // reset rows are handed out again), so its claim on the row is stale.
        val confirmed = HashMap<Pair<String, Long>, Long>()
        // AUTOINCREMENT ids give a unique creation order, independent of resolution order.
        for (index in stored.indices) {
            val record = resolutions[index].record ?: continue
            val key = record.volumeName to record.id
            val id = stored[index].id
            confirmed[key] = minOf(confirmed[key] ?: id, id)
        }
        val demoted = HashSet<Long>()
        for (index in stored.indices) {
            val before = stored[index]
            val resolution = resolutions[index]
            val record = resolution.record
            if (record == null) {
                // Photo access or storage that cannot answer is not a look yet.
                val stillUnseen = before.liveBeforeUpdate && resolution.state == MediaRefState.INACCESSIBLE
                if (before.state != resolution.state || before.reason != resolution.reason || before.id in demoted ||
                    before.liveBeforeUpdate != stillUnseen) {
                    db.update("refs", ContentValues().apply {
                        put("state", resolution.state.name); put("reason", resolution.reason?.name)
                        put("live_before_update", if (stillUnseen) 1 else 0)
                        clearBinding()
                    }, "id=?", arrayOf(before.id.toString()))
                    changed++
                }
                continue
            }
            val survivor = confirmed.getValue(record.volumeName to record.id)
            if (survivor != before.id) {
                if (mergeRef(db, before.id, survivor)) changed++
                continue
            }
            val owner = refIdForRow(db, record.volumeName, record.id)
            if (owner != null && owner != before.id) {
                // Unconfirmed holder of this row: step it aside, keeping every
                // hint and album. Its own resolution (later in this batch or in
                // the next one) puts it where it belongs, or merges it here.
                db.update("refs", ContentValues().apply {
                    put("state", MediaRefState.MISSING.name); put("reason", MediaRefReason.ROW_NOW_DIFFERENT.name)
                    clearBinding()
                }, "id=?", arrayOf(owner.toString()))
                demoted.add(owner)
                changed++
            }
            val own = resolution.ownWrite
            val now = MediaRef.of(record, before.ref.uid, own ?: before.ref.fingerprint)
                .copy(ownWrite = if (own == null) before.ref.ownWrite else null)
            val staleFingerprint = own == null && (MediaRefDrift.CONTENT_CHANGED in resolution.drift ||
                before.ref.fingerprint?.sizeBytes?.let { it != record.sizeBytes } == true)
            if (now != before.ref || before.state != MediaRefState.LIVE || staleFingerprint || before.id in demoted) {
                db.update("refs", refValues(if (staleFingerprint) now.copy(fingerprint = null) else now,
                    MediaRefState.LIVE, null), "id=?", arrayOf(before.id.toString()))
                // Only the write that was seen; the editor may have announced a newer one meanwhile.
                if (own != null) db.execSQL("UPDATE refs SET own_algorithm=NULL, own_view=NULL, own_size=NULL, " +
                    "own_sha256=NULL WHERE id=? AND own_sha256=?", arrayOf<Any>(before.id, own.sha256Hex))
                changed++
            }
        }
        changed
    }

    private fun mergeRef(db: SQLiteDatabase, loser: Long, survivor: Long): Boolean {
        // Keep redirects one hop long, including tokens from an earlier merge.
        db.execSQL("UPDATE ref_aliases SET ref_id=? WHERE ref_id=?", arrayOf(survivor, loser))
        db.execSQL("INSERT INTO ref_aliases(old_id, old_uid, ref_id) SELECT id, uid, ? FROM refs WHERE id=?",
            arrayOf(survivor, loser))
        db.execSQL("""INSERT OR REPLACE INTO members(collection_id, ref_id, added_at)
            SELECT m.collection_id, ?, min(m.added_at, coalesce(existing.added_at, m.added_at))
            FROM members m LEFT JOIN members existing
            ON existing.collection_id=m.collection_id AND existing.ref_id=?
            WHERE m.ref_id=?""", arrayOf(survivor, survivor, loser))
        db.execSQL("""INSERT OR IGNORE INTO exclusions(collection_id, ref_id, excluded_at)
            SELECT collection_id, ?, excluded_at FROM exclusions WHERE ref_id=?""", arrayOf(survivor, loser))
        return db.delete("refs", "id=?", arrayOf(loser.toString())) == 1
    }

    /** Drops references no collection uses any more. */
    fun pruneUnusedRefs(): Int =
        writableDatabase.delete("refs", "id NOT IN (SELECT ref_id FROM members) AND " +
            "id NOT IN (SELECT ref_id FROM exclusions)", null)

    fun counts(): LedgerCounts = readableDatabase.let { db ->
        fun count(sql: String) = db.rawQuery(sql, null).use { c -> c.moveToFirst(); c.getInt(0) }
        LedgerCounts(
            collections = count("SELECT COUNT(*) FROM collections"),
            refs = count("SELECT COUNT(*) FROM refs"),
            memberships = count("SELECT COUNT(*) FROM members"),
            unresolvedRefs = count("SELECT COUNT(*) FROM refs WHERE state != 'LIVE'")
        )
    }

    // Export and restore

    fun exportManifest(nowMillis: Long): CollectionManifest {
        val refs = refs()
        val uidOf = HashMap<Long, String>(refs.size * 2)
        refs.forEach { uidOf[it.id] = it.ref.uid }
        val collections = collections().map { collection ->
            val items = readableDatabase.rawQuery("SELECT ref_id, added_at FROM members WHERE collection_id=? " +
                "ORDER BY added_at, ref_id", arrayOf(collection.id.toString())).use { c ->
                buildList(c.count) {
                    while (c.moveToNext()) uidOf[c.getLong(0)]?.let { add(ManifestItem(it, c.getLong(1))) }
                }
            }
            val living = if (collection.kind != CollectionKind.LIVING) null else {
                val rule = livingRule(collection.id)
                val excluded = readableDatabase.rawQuery("SELECT ref_id, excluded_at FROM exclusions WHERE collection_id=? " +
                    "ORDER BY excluded_at, ref_id", arrayOf(collection.id.toString())).use { c ->
                    buildList(c.count) {
                        while (c.moveToNext()) uidOf[c.getLong(0)]?.let { add(ManifestItem(it, c.getLong(1))) }
                    }
                }
                ManifestLiving(rule?.ruleText ?: "", rule?.changedAtMillis ?: collection.updatedAtMillis, excluded)
            }
            ManifestCollection(collection.uid, collection.kind, collection.title,
                collection.createdAtMillis, collection.updatedAtMillis, items, living)
        }
        return CollectionManifest(nowMillis, collections, refs.map { it.ref.copy(binding = null, ownWrite = null) })
    }

    /**
     * Merges a manifest. Collections and references are matched by uid, so
     * importing the same file twice changes nothing and importing a newer
     * export of the same album adds its new photos. Nothing is removed.
     * Imported references start as MISSING, with the exported row as a hint,
     * until the resolver has proven where each photo is on this phone.
     * Even a matching provider version cannot establish a local binding.
     */
    fun importManifest(manifest: CollectionManifest): ManifestImportResult = transaction { db ->
        val refIdByUid = HashMap<String, Long>()
        var newRefs = 0
        for (ref in manifest.refs) {
            val existing = db.rawQuery("SELECT id FROM refs WHERE uid=? UNION ALL " +
                "SELECT ref_id FROM ref_aliases WHERE old_uid=?", arrayOf(ref.uid, ref.uid))
                .use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            val id = existing ?: run {
                newRefs++
                insertRef(db, ref.copy(binding = null), MediaRefState.MISSING, MediaRefReason.NO_CANDIDATE)
            }
            refIdByUid[ref.uid] = id
        }
        var newCollections = 0
        var newMemberships = 0
        for (source in manifest.collections) {
            val existing = db.rawQuery("SELECT id FROM collections WHERE uid=?", arrayOf(source.uid))
                .use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            val id = existing ?: run {
                newCollections++
                db.insertOrThrow("collections", null, ContentValues().apply {
                    put("uid", source.uid); put("kind", source.kind.code); put("title", requireTitle(source.title))
                    put("created_at", source.createdAtMillis); put("updated_at", source.updatedAtMillis)
                })
            }
            for (item in source.items) {
                val refId = refIdByUid[item.refUid] ?: continue
                if (restoreMember(db, id, refId, item.addedAtMillis)) newMemberships++
            }
            val living = source.living
            if (living != null) {
                // An existing album keeps its own rule; a new one takes the exported rule
                // with a fresh baseline, so restored photos never count as "added".
                if (existing == null) writeRule(db, id, living.ruleText, living.ruleChangedAtMillis, baselinePending = true)
                for (item in living.excluded) {
                    val refId = refIdByUid[item.refUid] ?: continue
                    insertExclusion(db, id, refId, item.addedAtMillis)
                }
            }
        }
        ManifestImportResult(newCollections, newRefs, newMemberships)
    }

    // Internals

    private fun refIdForRow(db: SQLiteDatabase, volume: String, mediaId: Long): Long? =
        db.rawQuery("SELECT id FROM refs WHERE volume=? AND media_id=? AND state='LIVE'", arrayOf(volume, mediaId.toString()))
            .use { c -> if (c.moveToFirst()) c.getLong(0) else null }

    private fun insertNewRef(db: SQLiteDatabase, record: MediaRecord): Long =
        insertRef(db, MediaRef.of(record, newUid(), sampleNewRef(record)?.takeIf { it.sizeBytes == record.sizeBytes }),
            MediaRefState.LIVE, null)

    private fun insertRef(db: SQLiteDatabase, ref: MediaRef, state: MediaRefState, reason: MediaRefReason?): Long =
        db.insertOrThrow("refs", null, refValues(ref, state, reason).apply { put("uid", ref.uid) })

    private fun ContentValues.clearBinding() = MediaRefRowCodec.clearBinding(this)

    private fun refValues(ref: MediaRef, state: MediaRefState, reason: MediaRefReason?) =
        MediaRefRowCodec.refValues(ref, state, reason, installation).apply { put("live_before_update", 0) }

    private fun insertExclusion(db: SQLiteDatabase, collectionId: Long, refId: Long, at: Long): Boolean =
        db.insertWithOnConflict("exclusions", null, ContentValues().apply {
            put("collection_id", collectionId); put("ref_id", refId); put("excluded_at", at)
        }, SQLiteDatabase.CONFLICT_IGNORE) != -1L

    private fun currentRefId(db: SQLiteDatabase, id: Long): Long? =
        db.rawQuery("SELECT id FROM refs WHERE id=? UNION ALL SELECT ref_id FROM ref_aliases WHERE old_id=?",
            arrayOf(id.toString(), id.toString())).use { c -> if (c.moveToFirst()) c.getLong(0) else null }

    /** Undo and older exports may supply an earlier time for an already merged membership. */
    private fun restoreMember(db: SQLiteDatabase, collectionId: Long, refId: Long, at: Long): Boolean {
        if (insertMember(db, collectionId, refId, at)) return true
        db.execSQL("UPDATE members SET added_at=? WHERE collection_id=? AND ref_id=? AND added_at>?",
            arrayOf(at, collectionId, refId, at))
        return false
    }

    private fun insertMember(db: SQLiteDatabase, collectionId: Long, refId: Long, addedAt: Long): Boolean =
        db.insertWithOnConflict("members", null, ContentValues().apply {
            put("collection_id", collectionId); put("ref_id", refId); put("added_at", addedAt)
        }, SQLiteDatabase.CONFLICT_IGNORE) != -1L

    private fun touch(db: SQLiteDatabase, collectionId: Long, nowMillis: Long) {
        db.update("collections", ContentValues().apply { put("updated_at", nowMillis) },
            "id=?", arrayOf(collectionId.toString()))
    }

    private fun collectionOrNull(c: Cursor): AtlasCollection? {
        val kind = CollectionKind.of(c.getInt(2)) ?: return null
        return AtlasCollection(c.getLong(0), c.getString(1), kind, c.getString(3), c.getLong(4), c.getLong(5))
    }

    private fun storedRef(c: Cursor): StoredMediaRef {
        val decoded = MediaRefRowCodec.readRef(c, offset = 1, installation = installation)
        return StoredMediaRef(c.getLong(0), decoded.ref, decoded.state, decoded.reason, c.getInt(27) != 0)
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

    private fun requireTitle(title: String): String {
        val clean = title.trim()
        require(clean.isNotEmpty() && clean.length <= MAX_TITLE_CHARS && clean.none { it.isISOControl() }) {
            "A collection needs a name of 1 to $MAX_TITLE_CHARS characters"
        }
        return clean
    }

    companion object {
        const val DATABASE_NAME = "atlas_collections.db"
        const val SCHEMA_VERSION = 4
        /** "Added this week": a rolling seven days. */
        const val ADDED_WINDOW_MILLIS = 7L * 24 * 60 * 60 * 1000
        const val MAX_TITLE_CHARS = 100
        private const val REF_COLUMN_COUNT = 28
        private val REF_COLUMNS = "r.id, ${MediaRefRowCodec.selectColumns("r")}, r.live_before_update"

        fun newUid(): String = UUID.randomUUID().toString()
    }
}

/**
 * Shared SQLite row codec and installation id for stores that link records to a photo via [MediaRef].
 * Keeps local row binding, fingerprint storage and state/reason decoding identical to [CollectionLedger].
 */
internal object MediaRefRowCodec {
    data class DecodedRef(val ref: MediaRef, val state: MediaRefState, val reason: MediaRefReason?)

    /**
     * One installation id stored outside Android backup (`noBackupFilesDir/collections-installation`),
     * so restoring a database on another installation never carries row authority.
     */
    fun installationId(context: Context): String = synchronized(CollectionLedger::class.java) {
        val file = File(context.noBackupFilesDir, "collections-installation")
        val stored = if (file.exists()) file.readText() else null
        if (stored != null && isInstallationId(stored)) stored else {
            // An empty or damaged file must not keep every album closed. A new ID only unbinds
            // the rows, so each photo is proven again.
            if (stored != null) Log.w("ATLAS_COLLECTIONS",
                "Collections installation ID is not a UUID (${stored.length} characters: '$stored'); writing a new one")
            val fresh = CollectionLedger.newUid()
            val temporary = File.createTempFile("installation", ".tmp", context.noBackupFilesDir)
            try {
                temporary.outputStream().use { it.write(fresh.toByteArray()); it.fd.sync() }
                check(temporary.renameTo(file)) { "Cannot persist collections installation in $file" }
            } finally {
                temporary.delete()
            }
            fresh
        }
    }

    private fun isInstallationId(text: String): Boolean =
        runCatching { UUID.fromString(text).toString() }.getOrNull() == text

    fun selectColumns(alias: String): String =
        "$alias.uid, $alias.is_video, $alias.volume, $alias.media_id, $alias.provider_version, " +
            "$alias.relative_path, $alias.display_name, $alias.size_bytes, $alias.taken_at, $alias.taken_is_capture, " +
            "$alias.width, $alias.height, $alias.fp_algorithm, $alias.fp_view, $alias.fp_size, $alias.fp_sha256, " +
            "$alias.duration, $alias.state, $alias.reason, " +
            "$alias.installation, $alias.bound_generation, $alias.bound_modified, " +
            "$alias.own_algorithm, $alias.own_view, $alias.own_size, $alias.own_sha256"

    fun clearBinding(values: ContentValues) {
        values.putNull("installation")
        values.putNull("bound_generation")
        values.putNull("bound_modified")
    }

    fun clearOwnWrite(values: ContentValues) {
        values.putNull("own_algorithm")
        values.putNull("own_view")
        values.putNull("own_size")
        values.putNull("own_sha256")
    }

    fun putFingerprint(values: ContentValues, prefix: String, value: MediaFingerprint) {
        values.put("${prefix}_algorithm", value.algorithm)
        values.put("${prefix}_view", value.view.name)
        values.put("${prefix}_size", value.sizeBytes)
        values.put("${prefix}_sha256", value.sha256Hex)
    }

    fun refValues(ref: MediaRef, state: MediaRefState, reason: MediaRefReason?, installation: String): ContentValues =
        ContentValues().apply {
            put("is_video", if (ref.isVideo) 1 else 0)
            put("volume", ref.row.volumeName); put("media_id", ref.row.mediaId)
            put("provider_version", ref.row.providerVersion)
            val binding = ref.binding
            if (binding == null) clearBinding(this) else {
                put("installation", installation)
                put("bound_generation", binding.generationModified)
                put("bound_modified", binding.modifiedAtSeconds)
            }
            put("relative_path", ref.path.relativePath); put("display_name", ref.path.displayName)
            put("size_bytes", ref.signature.sizeBytes); put("taken_at", ref.signature.takenAtMillis)
            put("taken_is_capture", if (ref.signature.takenIsCaptureEvidence) 1 else 0)
            put("width", ref.signature.widthPixels); put("height", ref.signature.heightPixels)
            put("duration", ref.signature.durationMillis)
            val fingerprint = ref.fingerprint
            put("fp_algorithm", fingerprint?.algorithm); put("fp_view", fingerprint?.view?.name)
            if (fingerprint != null) put("fp_size", fingerprint.sizeBytes) else putNull("fp_size")
            put("fp_sha256", fingerprint?.sha256Hex)
            put("state", state.name); put("reason", reason?.name)
        }

    fun readRef(c: Cursor, offset: Int, installation: String): DecodedRef {
        val fingerprint = if (c.isNull(offset + 15)) null else MediaFingerprint(
            c.getString(offset + 12), MediaByteView.valueOf(c.getString(offset + 13)),
            c.getLong(offset + 14), c.getString(offset + 15)
        )
        val ref = MediaRef(
            uid = c.getString(offset + 0), isVideo = c.getInt(offset + 1) != 0,
            row = MediaRowLocator(
                c.getString(offset + 2), c.getLong(offset + 3),
                if (c.isNull(offset + 4)) null else c.getString(offset + 4)
            ),
            path = MediaPathHint(c.getString(offset + 5), c.getString(offset + 6)),
            signature = MediaSignature(
                c.getLong(offset + 7), c.getLong(offset + 8), c.getInt(offset + 9) != 0,
                c.getInt(offset + 10), c.getInt(offset + 11), c.getLong(offset + 16)
            ),
            fingerprint = fingerprint,
            binding = if (c.isNull(offset + 19) || c.getString(offset + 19) != installation) null
                else LocalRowBinding(c.getLong(offset + 20), c.getLong(offset + 21)),
            ownWrite = if (c.isNull(offset + 25)) null else MediaFingerprint(
                c.getString(offset + 22), MediaByteView.valueOf(c.getString(offset + 23)),
                c.getLong(offset + 24), c.getString(offset + 25)
            )
        )
        val reason = if (c.isNull(offset + 18)) null else runCatching { MediaRefReason.valueOf(c.getString(offset + 18)) }.getOrNull()
        return DecodedRef(ref, MediaRefState.valueOf(c.getString(offset + 17)), reason)
    }
}
