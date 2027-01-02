package nl.atlas.gallery.featurevisual.store

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import nl.atlas.gallery.featureface.CatalogueDeltaResult
import nl.atlas.gallery.featureface.StoredCatalogueRow
import java.util.UUID
import nl.atlas.gallery.featurevisual.VisualScanIndexPort

/**
 * A MediaStore-scoped identity, never a filesystem path. A null frame is the
 * source item (a photo, or a whole video as one unit of work); a keyframe of a
 * video has its position in [frameMs] (>= 0).
 */
data class VisualMedia(val key: String, val revision: String, val frameMs: Long? = null)

/** The token is opaque, single-use and bound to a grant, revision and model. */
data class VisualIndexLease(
    val media: VisualMedia,
    val modelVersion: String,
    val dimension: Int,
    val permissionEpoch: String,
    val token: String
)
data class VisualVectorWrite(val lease: VisualIndexLease, val vector: FloatArray)

/** VS-V2: one embedded keyframe of a video, at [frameMs] (>= 0). */
class VisualMoment(val frameMs: Long, val vector: FloatArray)

/**
 * VS-V2: all moments of the video leased by [lease] (a source row, null
 * frame). They replace every earlier moment of that video atomically.
 */
class VisualMomentsWrite(val lease: VisualIndexLease, val moments: List<VisualMoment>)

/**
 * Index progress of the ACTIVE epoch, in source items (a video counts once,
 * however many moments it has). [skipped] items could not be read (#480):
 * they hold no vector and are not retried until their revision or the model changes.
 */
data class VisualIndexProgress(
    val queued: Int, val running: Int, val indexed: Int, val skipped: Int
) {
    val total: Int get() = queued + running + indexed + skipped
    val done: Int get() = indexed + skipped
}
data class VisualVectorCursor(
    val permissionEpoch: String, val modelVersion: String,
    val mediaKey: String, val frameMs: Long?
)
data class VisualIndexedVector(
    val media: VisualMedia, val modelVersion: String,
    val vector: FloatArray, val cursor: VisualVectorCursor
)

/**
 * #2322: a point in the store's processed-row history ([VisualIndexStore.rowStamp]). [seq] is the last
 * line of the change list in the database; [generation] starts again with every process.
 */
data class VisualRowStamp(val generation: Long, val seq: Long)

/** #2322: the resident copy on disk that the database vouches for, and the rows it was made from. */
internal data class KeptVisualCopy(
    val name: String, val modelVersion: String, val dimension: Int,
    val rows: Int, val namesBytes: Long, val stamp: VisualRowStamp
)

/**
 * #2322: what changed after a [VisualRowStamp]: every media key a write
 * journaled, and the current processed rows of those keys in (key, frame)
 * order. [now] is the stamp these rows are current at.
 */
class VisualRowDelta(val keys: Set<String>, val rows: List<VisualVectorCode>, val now: VisualRowStamp)

/**
 * #2322: one stored row as the store keeps it, int8 codes plus their scale,
 * without decoding. A scan that ranks every row reads these and decodes only
 * its top rows, with [VisualVectorCodec.decode] as [VisualIndexedVector] does.
 * The caller must not change [codes].
 */
class VisualVectorCode(
    val media: VisualMedia, val modelVersion: String,
    val codes: ByteArray, val scale: Float, val cursor: VisualVectorCursor
) {
    fun decode(): FloatArray = VisualVectorCodec.decode(codes, scale, codes.size)
}

/**
 * App-private semantic index. Caller owns Android grant checking and provides
 * fresh, single-use permission epochs; a database reopen keeps the previous
 * epoch dormant, never readable until the host independently authorizes it. All public APIs are serialised against synchronous revocation.
 *
 * One catalogue row per image or keyframe, with source revision and an int8
 * embedding stored separately. A model/dimension bump clears all vectors;
 * an unchanged source/model survives a new authorised snapshot. Leases fence
 * late worker writes, and every completion batch commits atomically.
 *
 * VS-V2: a video is ONE catalogue row (null frame) that is leased like a
 * photo; its embedded keyframes live in `moments`, keyed by frame_ms and
 * cascade-deleted with that row, so a changed revision drops all of them in
 * the commit that re-queues the video, and a completion replaces all of them
 * in one transaction. [loadActiveVectors] serves photos and moments together.
 * `failures` counts unexpected failures per item (#482 follow-up).
 */
class VisualIndexStore(context: Context) :
    SQLiteOpenHelper(context, "atlas_visual_index.db", null, SCHEMA_VERSION),
    VisualScanIndexPort {
    private val appContext: Context = context.applicationContext ?: context
    companion object {
        /**
         * v2 (VS-S1c): `skips` records unreadable items per revision and model (#480).
         * v3 (VS-V2): `moments` holds video keyframe vectors; `failures` counts
         * unexpected failures per item and model (#482 follow-up).
         * v4 (#67): a previously active visual epoch is reopened dormant.
         */
        const val SCHEMA_VERSION = 4

        /**
         * #2322: the keyset continuation is a row-value comparison, so SQLite
         * seeks straight to the next (key, frame) in `catalog_queue` and in
         * the moments key. The earlier `key>? OR (key=? AND frame>?)` form
         * could only use `state=?`, so every page walked all processed rows
         * from the start again: about 11.8 million index steps for 110k
         * vectors on the owner's phone (24 s of a 30 s scene search).
         * CROSS JOIN fixes the outer table, so each page walks its own index in
         * (key, frame) order and stops at LIMIT: without it SQLite may drive
         * the moments page from `catalog`, read every later row and sort them.
         */
        internal fun activePhotoPageSql(continued: Boolean): String =
            """SELECT c.media_key,c.revision,c.frame_ms,v.vector,v.scale
            FROM catalog c CROSS JOIN vectors v ON c.media_key=v.media_key
                AND c.frame_ms=v.frame_ms
            WHERE c.state='processed' AND c.revision=v.revision
                AND v.model_version=? AND v.dimension=?""" +
                (if (continued) " AND (c.media_key,c.frame_ms)>(?,?)" else "") +
                " ORDER BY c.media_key,c.frame_ms LIMIT ?"

        internal fun activeMomentPageSql(continued: Boolean): String =
            """SELECT m.media_key,m.revision,m.frame_ms,m.vector,m.scale
            FROM moments m CROSS JOIN catalog c ON c.media_key=m.media_key AND c.frame_ms=-1
            WHERE c.state='processed' AND c.revision=m.revision
                AND m.model_version=? AND m.dimension=?""" +
                (if (continued) " AND (m.media_key,m.frame_ms)>(?,?)" else "") +
                " ORDER BY m.media_key,m.frame_ms LIMIT ?"
        /** [changedSince]: the processed photo rows and moments of up to [KEY_CHUNK] keys. */
        internal fun activePhotoKeysSql(marks: String): String =
            """SELECT c.media_key,c.revision,c.frame_ms,v.vector,v.scale
            FROM catalog c CROSS JOIN vectors v ON c.media_key=v.media_key
                AND c.frame_ms=v.frame_ms
            WHERE c.state='processed' AND c.revision=v.revision
                AND v.model_version=? AND v.dimension=? AND c.media_key IN ($marks)"""

        internal fun activeMomentKeysSql(marks: String): String =
            """SELECT m.media_key,m.revision,m.frame_ms,m.vector,m.scale
            FROM moments m CROSS JOIN catalog c ON c.media_key=m.media_key AND c.frame_ms=-1
            WHERE c.state='processed' AND c.revision=m.revision
                AND m.model_version=? AND m.dimension=? AND m.media_key IN ($marks)"""

        /**
         * #1218: the processed rows [STATE_COUNT_SQL] counts that are skips. A
         * processed row is a vector, a video's moments or a skip, each at the
         * row's own revision and the store's one model: [completeBatch] writes
         * exactly one of them with the state, and [commitSnapshot] queues a
         * processed row that has none. So the rest is what is indexed, and
         * nobody has to visit every vector row to count it. The few skips
         * lead the join.
         */
        internal const val SKIPPED_COUNT_SQL =
            """SELECT COUNT(*) FROM skips k CROSS JOIN catalog c
            ON c.media_key=k.media_key AND c.frame_ms=k.frame_ms
            WHERE c.state='processed' AND k.revision=c.revision AND k.model_version=?"""

        /** One walk over `catalog_queue`, which holds nothing but the state and the key. */
        internal const val STATE_COUNT_SQL = "SELECT state,COUNT(*) FROM catalog GROUP BY state"

        /** Changed keys listed; a copy from before the oldest one is built again. */
        internal const val MAX_JOURNAL = 16_384
        private const val KEY_CHUNK = 400
        private const val SNAPSHOT_EPOCH = "resident"
        const val MAX_MEDIA = 500_000
        const val MAX_BATCH = 1024
        const val DEFAULT_DIMENSION = 768
        /** VideoKeyframePlan.MAX_FRAMES_PER_VIDEO. */
        const val MAX_MOMENTS_PER_VIDEO = 60
        private const val IMAGE_FRAME = -1L
        private val ORDER = compareBy<VisualVectorCursor> { it.mediaKey }
            .thenBy { it.frameMs ?: IMAGE_FRAME }
    }

    init {
        // #47: write-ahead log, as in FaceIndexStore. The public API stays
        // @Synchronized, so this store's own calls still run one at a time;
        // the database itself no longer makes a reader wait for a writer.
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE control(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1),
            active_epoch TEXT, staging_epoch TEXT, dormant_epoch TEXT,
            model_version TEXT, dimension INTEGER, staged_count INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("INSERT INTO control(singleton) VALUES(1)")
        db.execSQL("CREATE TABLE epoch_history(epoch TEXT PRIMARY KEY NOT NULL)")
        db.execSQL("""CREATE TABLE stage(
            media_key TEXT NOT NULL, frame_ms INTEGER NOT NULL,
            revision TEXT NOT NULL, PRIMARY KEY(media_key,frame_ms))""")
        db.execSQL("""CREATE TABLE catalog(
            media_key TEXT NOT NULL, frame_ms INTEGER NOT NULL, revision TEXT NOT NULL,
            state TEXT NOT NULL CHECK(state IN ('queued','running','processed')),
            lease_token TEXT, lease_epoch TEXT,
            PRIMARY KEY(media_key,frame_ms))""")
        db.execSQL("CREATE INDEX catalog_queue ON catalog(state,media_key,frame_ms)")
        db.execSQL("""CREATE TABLE vectors(
            media_key TEXT NOT NULL, frame_ms INTEGER NOT NULL,
            revision TEXT NOT NULL, model_version TEXT NOT NULL,
            dimension INTEGER NOT NULL, vector BLOB NOT NULL, scale REAL NOT NULL,
            PRIMARY KEY(media_key,frame_ms),
            FOREIGN KEY(media_key,frame_ms) REFERENCES catalog(media_key,frame_ms)
                ON DELETE CASCADE)""")
        createSkips(db)
        createMomentsAndFailures(db)
    }

    /** No vector, no retry: keyed to the item's revision and the model that tried it. */
    private fun createSkips(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE skips(
            media_key TEXT NOT NULL, frame_ms INTEGER NOT NULL,
            revision TEXT NOT NULL, model_version TEXT NOT NULL,
            PRIMARY KEY(media_key,frame_ms),
            FOREIGN KEY(media_key,frame_ms) REFERENCES catalog(media_key,frame_ms)
                ON DELETE CASCADE)""")
    }

    /**
     * VS-V2: a video's keyframe vectors, owned by its source row (frame -1),
     * and the per-item failure count. Both cascade with the catalogue row.
     */
    private fun createMomentsAndFailures(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE moments(
            media_key TEXT NOT NULL, frame_ms INTEGER NOT NULL CHECK(frame_ms>=0),
            source_frame INTEGER NOT NULL DEFAULT -1 CHECK(source_frame=-1),
            revision TEXT NOT NULL, model_version TEXT NOT NULL,
            dimension INTEGER NOT NULL, vector BLOB NOT NULL, scale REAL NOT NULL,
            PRIMARY KEY(media_key,frame_ms),
            FOREIGN KEY(media_key,source_frame) REFERENCES catalog(media_key,frame_ms)
                ON DELETE CASCADE)""")
        db.execSQL("""CREATE TABLE failures(
            media_key TEXT NOT NULL, frame_ms INTEGER NOT NULL,
            revision TEXT NOT NULL, model_version TEXT NOT NULL,
            count INTEGER NOT NULL CHECK(count>0),
            PRIMARY KEY(media_key,frame_ms),
            FOREIGN KEY(media_key,frame_ms) REFERENCES catalog(media_key,frame_ms)
                ON DELETE CASCADE)""")
    }

    /** Refuse unrecognised migrations instead of deleting user-derived data. */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (newVersion == 4 && oldVersion in 1..3) {
            if (oldVersion == 1) createSkips(db)
            if (oldVersion <= 2) createMomentsAndFailures(db)
            ensureDormantColumn(db)
            return
        }
        if (newVersion == 3 && oldVersion in 1..2) {
            if (oldVersion == 1) createSkips(db)
            createMomentsAndFailures(db)
            return
        }
        throw SQLiteException("Unsupported visual index upgrade: $oldVersion -> $newVersion")
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw SQLiteException("Unsupported visual index downgrade")
    }

    private fun ensureDormantColumn(db: SQLiteDatabase) {
        val exists = db.rawQuery("PRAGMA table_info(control)", null).use { columns ->
            var present = false
            val name = columns.getColumnIndexOrThrow("name")
            while (columns.moveToNext()) if (columns.getString(name) == "dormant_epoch") present = true
            present
        }
        if (!exists) db.execSQL("ALTER TABLE control ADD COLUMN dormant_epoch TEXT")
    }

    /**
     * #2322: `scan_changes` lists the media keys whose processed rows a write may have changed, newest
     * last; `scan_copy` names the resident copy that holds every row as it was after line [seq]. Both
     * are written in the transaction of the rows themselves, so a copy that outlives the process is
     * never older than its line says. No copy named means that one has to be built.
     */
    private fun ensureScanCopy(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS scan_changes(
            seq INTEGER PRIMARY KEY, media_key TEXT NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS scan_copy(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1), name TEXT NOT NULL,
            model_version TEXT NOT NULL, dimension INTEGER NOT NULL, rows INTEGER NOT NULL,
            names_bytes INTEGER NOT NULL, seq INTEGER NOT NULL)""")
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        forgetCounts()
        ensureDormantColumn(db)
        ensureScanCopy(db)
        db.beginTransaction()
        try {
            // Neither an in-flight job nor a previous process proves a grant.
            db.delete("stage", null, null)
            db.execSQL("""UPDATE control SET dormant_epoch=COALESCE(active_epoch, dormant_epoch),
                active_epoch=NULL, staging_epoch=NULL, staged_count=0 WHERE singleton=1""")
            db.execSQL("""UPDATE catalog SET state='queued', lease_token=NULL,
                lease_epoch=NULL WHERE state='running'""")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        // Not before the reset above: until then the file still names the last process's epoch.
        openedForReads = db
    }

    /** The next open authorises nothing, so nothing counted before may be served. */
    override fun close() {
        try { super.close() } finally { forgetCounts() }
    }

    /**
     * #2322: what a write can do to the processed rows a scene scan reads
     * (catalogue state `processed` with its vector or moments). Every write
     * names one, so [VisualCodeSnapshots] knows when its resident copy of
     * those rows is still whole.
     */
    internal enum class RowEffect {
        /** Touches only control, stage, leases, failures or queued/running state. */
        NONE,
        /** Changes the processed rows of the media keys it lists in `scan_changes`. */
        KEYS,
        /** May change any processed row. */
        ALL
    }

    // #2322: guarded by this store's monitor, like every public method.
    private var rowGeneration = 0L

    /** #1218: how many source items one write moved into (or out of) each state. */
    private class Moved(val queued: Int = 0, val running: Int = 0, val indexed: Int = 0, val skipped: Int = 0)

    /** #1218: the counts of the active [epoch] as its last write left them. */
    private class KeptCounts(val epoch: String, val counts: VisualIndexProgress) {
        fun after(moved: Moved) = KeptCounts(epoch, VisualIndexProgress(counts.queued + moved.queued,
            counts.running + moved.running, counts.indexed + moved.indexed, counts.skipped + moved.skipped))
    }

    /**
     * #1218: read without this store's monitor, so a People status read never
     * waits for a write. Replaced only while [countsLock] is held.
     */
    @Volatile private var keptCounts: KeptCounts? = null
    private val countsLock = Any()

    /** Odd while a write runs. A count made beside a write is returned but never kept. */
    private var countsTurn = 0L

    /** How often [progress] had to count the rows, for tests. */
    @Volatile internal var countsMade = 0
        private set

    private fun forgetCounts() = synchronized(countsLock) { keptCounts = null; countsTurn += 2 }

    /**
     * Every write of this store. [moved] says what a finished write did to the
     * counts [progress] serves. A write that does not say so may change the
     * scope or any row: the counts are dropped before it does, so a revoked
     * epoch is never served from memory, and the next reader counts again.
     */
    private inline fun <T> write(effect: RowEffect, keys: () -> Collection<String> = { emptyList() },
                                 noinline moved: ((T) -> Moved)? = null, block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        var change: Moved? = null
        db.beginTransaction()
        // After the line that can fail: every odd turn is ended below.
        synchronized(countsLock) { countsTurn++; if (moved == null) keptCounts = null }
        try {
            val result = block(db)
            when (effect) {
                RowEffect.NONE -> Unit
                RowEffect.ALL -> forgetCopies(db)
                RowEffect.KEYS -> listChanged(db, keys())
            }
            db.setTransactionSuccessful()
            change = moved?.invoke(result)
            return result
        } finally {
            var ended = false
            try {
                db.endTransaction()
                ended = true
            } finally {
                synchronized(countsLock) {
                    // A write that failed: the next reader counts what the file holds.
                    keptCounts = change?.takeIf { ended }?.let { keptCounts?.after(it) }
                    countsTurn++
                }
            }
        }
    }

    /** Every copy made so far is out of date, also when the write is rolled back after all. */
    private fun forgetCopies(db: SQLiteDatabase) {
        rowGeneration++
        db.delete("scan_copy", null, null)
        db.delete("scan_changes", null, null)
    }

    private fun listChanged(db: SQLiteDatabase, keys: Collection<String>) {
        if (keys.isEmpty()) return
        if (keys.size > MAX_JOURNAL) return forgetCopies(db)
        db.compileStatement("INSERT INTO scan_changes(media_key) VALUES(?)").use { insert ->
            for (key in keys) {
                insert.bindString(1, key)
                check(insert.executeInsert() != -1L) { "Changed visual row was not listed" }
            }
        }
        db.execSQL("DELETE FROM scan_changes WHERE seq<=(SELECT MAX(seq) FROM scan_changes)-$MAX_JOURNAL")
    }

    /** The first and the last line of the change list; (1, 0) when it is empty. */
    private fun listedChanges(db: SQLiteDatabase): LongRange =
        db.rawQuery("SELECT COALESCE(MIN(seq),1),COALESCE(MAX(seq),0) FROM scan_changes", null).use { c ->
            check(c.moveToFirst())
            c.getLong(0)..c.getLong(1)
        }

    /** #2322: where the processed rows stand now, for [changedSince]. */
    @Synchronized internal fun rowStamp(): VisualRowStamp =
        VisualRowStamp(rowGeneration, listedChanges(readableDatabase).last)

    /** #2322: the copy a process may use again, this one or a later one; null when there is none. */
    @Synchronized internal fun keptCopy(): KeptVisualCopy? =
        readableDatabase.rawQuery("""SELECT name,model_version,dimension,rows,names_bytes,seq
            FROM scan_copy WHERE singleton=1""", null).use { c ->
            if (!c.moveToFirst()) null else KeptVisualCopy(c.getString(0), c.getString(1), c.getInt(2),
                c.getInt(3), c.getLong(4), VisualRowStamp(rowGeneration, c.getLong(5)))
        }

    /**
     * #2322: names [copy], whose files are safely on disk, as the one to use again. False when a write
     * since its stamp may have changed any row. The line is written after the changes it counts, so a
     * phone that loses its last writes with its power loses this line before any of them.
     */
    @Synchronized internal fun keepCopy(copy: KeptVisualCopy): Boolean =
        write(RowEffect.NONE, moved = { _: Boolean -> Moved() }) { db ->
            if (copy.stamp.generation != rowGeneration) return@write false
            db.insertWithOnConflict("scan_copy", null, ContentValues().apply {
                put("singleton", 1); put("name", copy.name)
                put("model_version", copy.modelVersion); put("dimension", copy.dimension)
                put("rows", copy.rows); put("names_bytes", copy.namesBytes); put("seq", copy.stamp.seq)
            }, SQLiteDatabase.CONFLICT_REPLACE) != -1L
        }

    /**
     * #2322: the media keys whose processed rows may have changed since
     * [stamp], with their current rows, read in one step under this store's
     * monitor. Null when any row may have changed (a whole-catalogue write,
     * a deleted index, a list that no longer reaches back to [stamp]), when
     * more than [maxKeys] changed, or when [epoch] is not the active epoch of
     * [modelVersion].
     */
    @Synchronized internal fun changedSince(
        stamp: VisualRowStamp, epoch: String, modelVersion: String, maxKeys: Int
    ): VisualRowDelta? {
        validToken(epoch); validToken(modelVersion)
        val db = readableDatabase
        val listed = listedChanges(db)
        if (stamp.generation != rowGeneration || stamp.seq < listed.first - 1 || stamp.seq > listed.last) return null
        val keys = HashSet<String>()
        db.rawQuery("SELECT DISTINCT media_key FROM scan_changes WHERE seq>? LIMIT ${maxKeys + 1}",
            arrayOf(stamp.seq.toString())).use { c -> while (c.moveToNext()) keys += c.getString(0) }
        if (keys.size > maxKeys) return null
        val active = activeModel(db, epoch)
        if (active == null || active.first != modelVersion) return null
        val rows = ArrayList<VisualVectorCode>()
        for (chunk in keys.sorted().chunked(KEY_CHUNK)) {
            val marks = chunk.joinToString(",") { "?" }
            val args = (listOf(modelVersion, active.second.toString()) + chunk).toTypedArray()
            val (photos, moments) = readCodes(db, epoch, modelVersion, active.second, args,
                activePhotoKeysSql(marks), activeMomentKeysSql(marks))
            rows += photos
            rows += moments
        }
        rows.sortWith(compareBy(ORDER) { it.cursor })
        return VisualRowDelta(keys, rows, VisualRowStamp(rowGeneration, listed.last))
    }

    /** #2322: the model and dimension [epoch] is active for, or null. */
    @Synchronized internal fun activeShape(epoch: String): Pair<String, Int>? {
        validToken(epoch)
        return activeModel(readableDatabase, epoch)
    }

    /**
     * #2322: one page of ALL processed rows of [modelVersion]/[dimension] in
     * (key, frame) order, whichever epoch is active, for building a resident
     * copy. It is never served on its own: [changedSince] answers only for
     * the active epoch, and a row that changes while the copy is built is
     * listed as changed and read again.
     */
    @Synchronized internal fun processedCodePage(
        modelVersion: String, dimension: Int, after: VisualVectorCursor?, limit: Int
    ): List<VisualVectorCode> {
        require(limit in 1..512)
        val params = mutableListOf(modelVersion, dimension.toString())
        if (after != null) {
            params += after.mediaKey
            params += (after.frameMs ?: IMAGE_FRAME).toString()
        }
        params += limit.toString()
        return mergePages(readCodes(readableDatabase, after?.permissionEpoch ?: SNAPSHOT_EPOCH, modelVersion,
            dimension, params.toTypedArray(), activePhotoPageSql(after != null),
            activeMomentPageSql(after != null)), limit)
    }

    /** #2322: the resident copy of this store's processed rows. */
    internal val codeSnapshots by lazy {
        VisualCodeSnapshots(this, java.io.File(appContext.noBackupFilesDir, "visual-scan-snapshot"))
    }

    private fun validToken(value: String) {
        require(value.isNotBlank() && value.length <= 256 && '\u0000' !in value)
    }

    private fun validMedia(media: VisualMedia) {
        require(media.key.isNotBlank() && media.key.length <= 1024 &&
            !media.key.startsWith("/") && !media.key.contains("/storage/emulated/") &&
            '\u0000' !in media.key) { "Visual media must use an opaque media key" }
        validToken(media.revision)
        require(media.frameMs == null || media.frameMs >= 0L)
    }

    private fun frame(media: VisualMedia) = media.frameMs ?: IMAGE_FRAME

    private fun stageEpoch(db: SQLiteDatabase): String? =
        db.rawQuery("SELECT staging_epoch FROM control WHERE singleton=1", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    private fun activeModel(db: SQLiteDatabase, epoch: String): Pair<String, Int>? =
        db.rawQuery("""SELECT model_version, dimension FROM control
            WHERE singleton=1 AND active_epoch=?""", arrayOf(epoch)).use {
            if (it.moveToFirst()) Pair(it.getString(0), it.getInt(1)) else null
        }

    private fun clearScope(db: SQLiteDatabase) {
        db.delete("stage", null, null)
        db.execSQL("""UPDATE control SET active_epoch=NULL, staging_epoch=NULL, dormant_epoch=NULL,
            staged_count=0 WHERE singleton=1""")
        db.execSQL("""UPDATE catalog SET state='queued', lease_token=NULL,
            lease_epoch=NULL WHERE state='running'""")
    }

    /**
     * An epoch from a prior process stays unreadable until the host authorizes
     * its one-time revival using the current full Android grant and face scope.
     * The embedding model and dimension must still match the published index.
     */
    @Synchronized fun reviveDormantEpoch(modelVersion: String, dimension: Int): String? {
        validToken(modelVersion)
        require(dimension in 1..4096)
        return write(RowEffect.NONE) { db ->
            val record = db.rawQuery("""SELECT active_epoch, staging_epoch, dormant_epoch,
                model_version, dimension FROM control WHERE singleton=1""", null).use { c ->
                check(c.moveToFirst())
                listOf(c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                    if (c.isNull(4)) null else c.getInt(4).toString())
            }
            val dormant = record[2] ?: return@write null
            if (record[0] != null || record[1] != null || record[3] != modelVersion ||
                record[4] != dimension.toString()) return@write null
            db.execSQL("UPDATE control SET active_epoch=?, dormant_epoch=NULL WHERE singleton=1",
                arrayOf(dormant))
            dormant
        }
    }

    /** Must be called on loss/uncertainty of Android permission, not deferred. */
    @Synchronized fun invalidatePermissionScope() {
        write(RowEffect.NONE, block = ::clearScope)
    }

    /** A stale worker's finally block must not revoke a newer epoch. */
    @Synchronized fun invalidateSnapshotIfCurrent(epoch: String): Boolean {
        validToken(epoch)
        return write(RowEffect.NONE) { db ->
            val current = db.rawQuery("""SELECT 1 FROM control WHERE singleton=1
                AND (active_epoch=? OR staging_epoch=?)""", arrayOf(epoch, epoch))
                .use { it.moveToFirst() }
            if (current) clearScope(db)
            current
        }
    }

    /**
     * Start a grant-scoped complete inventory. Tokens are NEVER reused, even
     * after process restart or cancellation. A replay of an older token must
     * not hide a newer granted catalogue.
     *
     * [keepActiveReadable] (#684): the host has just re-checked that the full
     * Android grant is unchanged and the face catalogue this one follows was
     * staged behind the readable one, so the active visual catalogue stays
     * readable behind the host's face directory (its scan worker holds) until
     * [commitSnapshot] replaces it in one transaction. Staging writes only the
     * stage table. Any rejection still clears every epoch (fail closed).
     */
    @Synchronized fun beginSnapshot(epoch: String, keepActiveReadable: Boolean = false) {
        validToken(epoch)
        val accepted = write(RowEffect.NONE) { db ->
            val used = db.rawQuery("SELECT 1 FROM epoch_history WHERE epoch=?",
                arrayOf(epoch)).use { it.moveToFirst() }
            if (used) {
                val owns = db.rawQuery("""SELECT 1 FROM control WHERE singleton=1 AND
                    (active_epoch=? OR staging_epoch=?)""", arrayOf(epoch,epoch))
                    .use { it.moveToFirst() }
                if (owns) clearScope(db)
                false
            } else {
                if (keepActiveReadable) {
                    db.delete("stage", null, null)
                    db.execSQL("""UPDATE control SET staging_epoch=NULL, dormant_epoch=NULL,
                        staged_count=0 WHERE singleton=1""")
                } else clearScope(db)
                db.insertOrThrow("epoch_history", null,
                    ContentValues().apply { put("epoch", epoch) })
                db.execSQL("UPDATE control SET staging_epoch=? WHERE singleton=1",
                    arrayOf(epoch))
                true
            }
        }
        require(accepted) { "Permission epoch was already consumed" }
    }

    /** Stage at most 1024 candidates per transaction; abort inconsistent inventory. */
    @Synchronized fun stageBatch(epoch: String, rows: List<VisualMedia>) {
        validToken(epoch)
        require(rows.size <= MAX_BATCH)
        val valid = runCatching { rows.forEach(::validMedia) }.isSuccess
        val accepted = write(RowEffect.NONE) { db ->
            require(stageEpoch(db) == epoch) { "Stale staging epoch" }
            var consistent = valid
            var count = db.rawQuery("SELECT staged_count FROM control WHERE singleton=1", null).use {
                check(it.moveToFirst()); it.getInt(0)
            }
            // #1211: one compiled statement and a running count, as in FaceIndexStore;
            // counting the whole stage after every batch grew with the library squared.
            if (consistent) db.compileStatement(
                "INSERT OR IGNORE INTO stage(media_key,frame_ms,revision) VALUES(?,?,?)"
            ).use { insert ->
                for (media in rows) {
                    insert.bindString(1, media.key)
                    insert.bindLong(2, frame(media))
                    insert.bindString(3, media.revision)
                    if (insert.executeInsert() != -1L) { count++; continue }
                    val revision = db.rawQuery("""SELECT revision FROM stage
                        WHERE media_key=? AND frame_ms=?""",
                        arrayOf(media.key, frame(media).toString())).use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                    if (revision != media.revision) { consistent = false; break }
                }
            }
            if (!consistent || count > MAX_MEDIA) {
                clearScope(db)
                false
            } else {
                db.execSQL("UPDATE control SET staged_count=? WHERE singleton=1",
                    arrayOf(count))
                true
            }
        }
        require(accepted) { "Invalid or inconsistent visual inventory; new epoch required" }
    }

    /**
     * #2375: rows of the readable catalogue [epoch] after [afterRow], as in
     * [nl.atlas.gallery.featurepersistence.FaceIndexStore.storedCatalogue].
     */
    @Synchronized internal fun storedCatalogue(epoch: String, afterRow: Long): List<StoredCatalogueRow>? {
        val db = readableDatabase
        if (activeModel(db, epoch) == null) return null
        return db.rawQuery("""SELECT rowid,media_key,revision FROM catalog WHERE rowid>? AND frame_ms=$IMAGE_FRAME
            ORDER BY rowid LIMIT ${StoredCatalogueRow.PAGE}""", arrayOf(afterRow.toString())).use { c ->
            List(c.count) {
                c.moveToNext()
                StoredCatalogueRow(c.getLong(0), c.getString(1), c.getString(2))
            }
        }
    }

    /** Rolls [commitChanges] back; the message is the raw condition that did not hold. */
    private class ChangesRefused(reason: String) : RuntimeException(reason)

    /**
     * #1211: publishes [epoch] by writing only what differs from the catalogue
     * [previousEpoch] holds: [changed] media (new, or at another revision) and
     * [goneKeys]. Same result as staging and committing the whole inventory.
     * Refuses, and writes nothing, unless [previousEpoch] is the readable
     * catalogue of this same model and ends up with [catalogueRows] rows.
     */
    @Synchronized internal fun commitChanges(
        previousEpoch: String, epoch: String, modelVersion: String, dimension: Int,
        changed: List<VisualMedia>, goneKeys: List<String>, catalogueRows: Int
    ): CatalogueDeltaResult {
        validToken(previousEpoch); validToken(epoch); validToken(modelVersion)
        require(dimension in 1..4096)
        return try {
            write(RowEffect.KEYS, { goneKeys + changed.map { it.key } }) { db ->
                changeRefusal(db, previousEpoch, epoch, modelVersion, dimension, changed, catalogueRows)
                    ?.let { throw ChangesRefused(it) }
                fun delete(key: String): Int = db.delete("catalog", "media_key=? AND frame_ms=?",
                    arrayOf(key, IMAGE_FRAME.toString()))
                for (key in goneKeys)
                    if (delete(key) != 1) throw ChangesRefused("a removed row was not in the catalogue")
                db.compileStatement("""INSERT INTO catalog(media_key,frame_ms,revision,state)
                    VALUES(?,?,?,'queued')""").use { insert ->
                    for (media in changed) {
                        // Another capture time alone changes nothing here.
                        val same = db.rawQuery("""SELECT 1 FROM catalog WHERE media_key=? AND frame_ms=?
                            AND revision=?""", arrayOf(media.key, IMAGE_FRAME.toString(), media.revision))
                            .use { it.moveToFirst() }
                        if (same) continue
                        delete(media.key) // cascades the vector, moments, skip and failures
                        insert.bindString(1, media.key)
                        insert.bindLong(2, IMAGE_FRAME)
                        insert.bindString(3, media.revision)
                        if (insert.executeInsert() == -1L) throw ChangesRefused("a new row was not inserted")
                    }
                }
                db.execSQL("""UPDATE catalog SET state='queued', lease_token=NULL,
                    lease_epoch=NULL WHERE state='running'""")
                val rows = db.compileStatement("SELECT COUNT(*) FROM catalog").use { it.simpleQueryForLong() }
                if (rows != catalogueRows.toLong())
                    throw ChangesRefused("the catalogue holds $rows rows, not $catalogueRows")
                db.insertOrThrow("epoch_history", null, ContentValues().apply { put("epoch", epoch) })
                db.execSQL("""UPDATE control SET active_epoch=?, dormant_epoch=NULL
                    WHERE singleton=1""", arrayOf(epoch))
                check(activeModel(db, epoch) != null) { "Changed visual catalogue was not published" }
            }
            CatalogueDeltaResult.Committed
        } catch (refused: ChangesRefused) {
            CatalogueDeltaResult.Refused(refused.message.orEmpty())
        }
    }

    /** Why [commitChanges] may not build on what the store holds; null when it may. */
    private fun changeRefusal(
        db: SQLiteDatabase, previousEpoch: String, epoch: String, modelVersion: String,
        dimension: Int, changed: List<VisualMedia>, catalogueRows: Int
    ): String? {
        val control = db.rawQuery("""SELECT active_epoch,staging_epoch,model_version,dimension
            FROM control WHERE singleton=1""", null).use { c ->
            check(c.moveToFirst()); List(4) { c.getString(it) }
        }
        val used = db.rawQuery("SELECT 1 FROM epoch_history WHERE epoch=?", arrayOf(epoch))
            .use { it.moveToFirst() }
        return when {
            control[0] != previousEpoch -> "the readable epoch is ${control[0]}, not $previousEpoch"
            control[1] != null -> "epoch ${control[1]} is staging"
            control[2] != modelVersion || control[3] != dimension.toString() ->
                "the catalogue was made for ${control[2]}/${control[3]}, not $modelVersion/$dimension"
            used -> "epoch $epoch was used before"
            catalogueRows > MAX_MEDIA -> "$catalogueRows rows is above the limit of $MAX_MEDIA"
            changed.any { it.frameMs != null } -> "a changed row names one frame"
            else -> try { changed.forEach(::validMedia); null }
                catch (invalid: IllegalArgumentException) { "a changed row is not valid: ${invalid.message}" }
        }
    }

    /**
     * Reconcile the entire authorised inventory atomically. Unauthorised keys
     * and changed revisions cascade-delete their vectors; identical sources
     * remain indexed. A changed embedding space invalidates EVERY vector.
     * Verify both directions of the stage/catalog join before publishing.
     */
    @Synchronized fun commitSnapshot(epoch: String, modelVersion: String,
                                     dimension: Int = DEFAULT_DIMENSION) {
        validToken(epoch); validToken(modelVersion)
        require(dimension in 1..4096)
        write(RowEffect.ALL) { db ->
            require(stageEpoch(db) == epoch) { "Stale or missing snapshot" }
            db.execSQL("""DELETE FROM catalog WHERE NOT EXISTS(
                SELECT 1 FROM stage s WHERE s.media_key=catalog.media_key
                    AND s.frame_ms=catalog.frame_ms AND s.revision=catalog.revision)""")
            db.execSQL("""INSERT OR IGNORE INTO catalog(media_key,frame_ms,revision,state)
                SELECT media_key,frame_ms,revision,'queued' FROM stage""")
            val (previousVersion, previousDimension) =
                db.rawQuery("SELECT model_version,dimension FROM control WHERE singleton=1", null)
                    .use { c ->
                        check(c.moveToFirst())
                        Pair(c.getString(0), if (c.isNull(1)) null else c.getInt(1))
                    }
            if (previousVersion != modelVersion || previousDimension != dimension) {
                db.delete("vectors", null, null)
                db.delete("moments", null, null)
                db.delete("skips", null, null)
                db.delete("failures", null, null)
                db.execSQL("""UPDATE catalog SET state='queued', lease_token=NULL,
                    lease_epoch=NULL""")
            } else {
                db.execSQL("""UPDATE catalog SET state='queued', lease_token=NULL,
                    lease_epoch=NULL WHERE state='running'""")
                db.execSQL("""UPDATE catalog SET state='queued' WHERE state='processed'
                    AND NOT EXISTS (SELECT 1 FROM vectors v WHERE
                        v.media_key=catalog.media_key AND v.frame_ms=catalog.frame_ms
                        AND v.revision=catalog.revision AND v.model_version=?
                        AND v.dimension=?)
                    AND NOT EXISTS (SELECT 1 FROM skips k WHERE
                        k.media_key=catalog.media_key AND k.frame_ms=catalog.frame_ms
                        AND k.revision=catalog.revision AND k.model_version=?)
                    AND NOT EXISTS (SELECT 1 FROM moments m WHERE
                        m.media_key=catalog.media_key AND catalog.frame_ms=-1
                        AND m.revision=catalog.revision AND m.model_version=?
                        AND m.dimension=?)""",
                    arrayOf<Any>(modelVersion, dimension, modelVersion, modelVersion, dimension))
            }
            val staged = db.rawQuery("SELECT staged_count FROM control WHERE singleton=1", null)
                .use { c -> check(c.moveToFirst()); c.getInt(0) }
            val count = db.rawQuery("SELECT COUNT(*) FROM catalog", null)
                .use { c -> check(c.moveToFirst()); c.getInt(0) }
            val mismatched = db.rawQuery("""SELECT 1 FROM stage s
                LEFT JOIN catalog c ON c.media_key=s.media_key AND c.frame_ms=s.frame_ms
                WHERE c.media_key IS NULL OR c.revision<>s.revision LIMIT 1""", null)
                .use { it.moveToFirst() }
            val extra = db.rawQuery("""SELECT 1 FROM catalog c
                LEFT JOIN stage s ON s.media_key=c.media_key AND s.frame_ms=c.frame_ms
                WHERE s.media_key IS NULL LIMIT 1""", null).use { it.moveToFirst() }
            check(count == staged && !mismatched && !extra) {
                "Incomplete visual permission inventory: cannot publish"
            }
            db.delete("stage", null, null)
            db.execSQL("""UPDATE control SET active_epoch=?, staging_epoch=NULL,
                model_version=?, dimension=?, staged_count=0 WHERE singleton=1""",
                arrayOf<Any>(epoch, modelVersion, dimension))
        }
    }

    /**
     * Only the supplied, independently grant-authorised candidates can be
     * claimed. Each claim is CAS-updated inside one transaction, so repeated
     * candidates or concurrent old leases cannot duplicate work.
     */
    @Synchronized override fun claimAuthorized(
        epoch: String, modelVersion: String, authorized: List<VisualMedia>, maxItems: Int
    ): List<VisualIndexLease> {
        validToken(epoch); validToken(modelVersion)
        require(maxItems in 1..MAX_BATCH && authorized.size <= MAX_BATCH)
        authorized.forEach(::validMedia)
        return write(RowEffect.NONE, moved = { Moved(queued = -it.size, running = it.size) }) { db ->
            val active = activeModel(db, epoch)
            if (active == null || active.first != modelVersion) return@write emptyList()
            val results = ArrayList<VisualIndexLease>(maxItems)
            for (media in authorized) {
                if (results.size == maxItems) break
                val token = UUID.randomUUID().toString()
                val values = ContentValues().apply {
                    put("state", "running"); put("lease_token", token)
                    put("lease_epoch", epoch)
                }
                val updated = db.update("catalog", values,
                    """media_key=? AND frame_ms=? AND revision=? AND state='queued'
                        AND lease_token IS NULL""",
                    arrayOf(media.key, frame(media).toString(), media.revision))
                if (updated == 1) {
                    results += VisualIndexLease(media, modelVersion, active.second, epoch, token)
                } else {
                    check(updated == 0) { "Ambiguous visual lease update" }
                }
            }
            results
        }
    }

    /**
     * All-or-nothing, even when only the last lease in a batch is stale.
     * [skipped] leases (unreadable items, #480) are recorded in `skips` and
     * marked processed without a vector in the same transaction.
     */
    @Synchronized override fun completeBatch(
        writes: List<VisualVectorWrite>, skipped: List<VisualIndexLease>
    ): Boolean = completeBatch(writes, skipped, emptyList())

    /**
     * VS-V2: [videos] are video source leases (null frame) with their moments
     * (1..60, increasing frame_ms). Each replaces ALL earlier moments of its
     * video in this same transaction, so a reader never sees a mix of two
     * revisions or two passes of one video.
     */
    @Synchronized override fun completeBatch(
        writes: List<VisualVectorWrite>, skipped: List<VisualIndexLease>,
        videos: List<VisualMomentsWrite>
    ): Boolean {
        require(writes.size + skipped.size + videos.size <= MAX_BATCH)
        val leases = writes.map { it.lease } + skipped + videos.map { it.lease }
        if (leases.isEmpty()) return false
        val lease0 = leases.first()
        validToken(lease0.permissionEpoch); validToken(lease0.modelVersion)
        require(lease0.dimension in 1..4096)
        val seen = HashSet<Pair<String, Long>>()
        for (lease in leases) {
            validMedia(lease.media)
            require(lease.permissionEpoch == lease0.permissionEpoch &&
                lease.modelVersion == lease0.modelVersion &&
                lease.dimension == lease0.dimension) { "Mixed leases in batch" }
            require(seen.add(lease.media.key to frame(lease.media))) {
                "Duplicate visual lease in one batch"
            }
        }
        val packed = writes.map { item ->
            require(item.vector.size == lease0.dimension)
            VisualVectorCodec.encode(item.vector)
        }
        val packedMoments = videos.map { video ->
            require(video.lease.media.frameMs == null) { "Moments belong to a video source row" }
            require(video.moments.size in 1..MAX_MOMENTS_PER_VIDEO)
            require(video.moments.first().frameMs >= 0L &&
                video.moments.zipWithNext().all { (a, b) -> a.frameMs < b.frameMs })
            video.moments.map { moment ->
                require(moment.vector.size == lease0.dimension)
                moment.frameMs to VisualVectorCodec.encode(moment.vector)
            }
        }
        return write(RowEffect.KEYS, { leases.map { it.media.key } }, moved = { done ->
            if (done) Moved(running = -leases.size, indexed = writes.size + videos.size, skipped = skipped.size)
            else Moved()
        }) { db ->
            if (activeModel(db, lease0.permissionEpoch) !=
                (lease0.modelVersion to lease0.dimension)) return@write false
            for (lease in leases) {
                val matches = db.rawQuery("""SELECT 1 FROM catalog WHERE media_key=?
                    AND frame_ms=? AND revision=? AND state='running'
                    AND lease_epoch=? AND lease_token=?""",
                    arrayOf(lease.media.key, frame(lease.media).toString(),
                        lease.media.revision, lease.permissionEpoch, lease.token))
                    .use { it.moveToFirst() }
                if (!matches) return@write false
            }
            for (index in writes.indices) {
                val lease = writes[index].lease
                val encoded = packed[index]
                val vectorValues = ContentValues().apply {
                    put("media_key", lease.media.key); put("frame_ms", frame(lease.media))
                    put("revision", lease.media.revision); put("model_version", lease.modelVersion)
                    put("dimension", lease.dimension); put("vector", encoded.bytes)
                    put("scale", encoded.scale)
                }
                val row = db.insertWithOnConflict("vectors", null, vectorValues,
                    SQLiteDatabase.CONFLICT_REPLACE)
                check(row != -1L) { "Visual vector insert ignored" }
                db.delete("skips", "media_key=? AND frame_ms=?",
                    arrayOf(lease.media.key, frame(lease.media).toString()))
            }
            for (index in videos.indices) {
                val lease = videos[index].lease
                db.delete("moments", "media_key=?", arrayOf(lease.media.key))
                db.delete("skips", "media_key=? AND frame_ms=?",
                    arrayOf(lease.media.key, frame(lease.media).toString()))
                for ((frameMs, encoded) in packedMoments[index]) {
                    val values = ContentValues().apply {
                        put("media_key", lease.media.key); put("frame_ms", frameMs)
                        put("revision", lease.media.revision)
                        put("model_version", lease.modelVersion)
                        put("dimension", lease.dimension); put("vector", encoded.bytes)
                        put("scale", encoded.scale)
                    }
                    check(db.insert("moments", null, values) != -1L) { "Visual moment insert ignored" }
                }
            }
            for (lease in skipped) {
                db.delete("vectors", "media_key=? AND frame_ms=?",
                    arrayOf(lease.media.key, frame(lease.media).toString()))
                if (lease.media.frameMs == null) {
                    db.delete("moments", "media_key=?", arrayOf(lease.media.key))
                }
                val skipValues = ContentValues().apply {
                    put("media_key", lease.media.key); put("frame_ms", frame(lease.media))
                    put("revision", lease.media.revision); put("model_version", lease.modelVersion)
                }
                val row = db.insertWithOnConflict("skips", null, skipValues,
                    SQLiteDatabase.CONFLICT_REPLACE)
                check(row != -1L) { "Visual skip insert ignored" }
            }
            for (lease in leases) {
                val values = ContentValues().apply {
                    put("state", "processed")
                    putNull("lease_token"); putNull("lease_epoch")
                }
                val updated = db.update("catalog", values,
                    """media_key=? AND frame_ms=? AND revision=? AND state='running'
                       AND lease_token=? AND lease_epoch=?""",
                    arrayOf(lease.media.key, frame(lease.media).toString(),
                        lease.media.revision, lease.token, lease.permissionEpoch))
                check(updated == 1) { "Visual completion update ignored" }
                db.delete("failures", "media_key=? AND frame_ms=?",
                    arrayOf(lease.media.key, frame(lease.media).toString()))
            }
            true
        }
    }

    /**
     * #482 follow-up: one unexpected failure of a still-leased item, in its own
     * transaction (the failed step publishes nothing else). The count belongs
     * to the item's revision and model: a different revision or model starts
     * again at 1. Returns the new count, or 0 when the lease is stale.
     */
    @Synchronized override fun recordFailure(lease: VisualIndexLease): Int {
        validMedia(lease.media)
        validToken(lease.permissionEpoch); validToken(lease.modelVersion)
        return write(RowEffect.NONE, moved = { Moved() }) { db ->
            if (activeModel(db, lease.permissionEpoch) !=
                (lease.modelVersion to lease.dimension)) return@write 0
            val key = lease.media.key
            val frame = frame(lease.media).toString()
            val leased = db.rawQuery("""SELECT 1 FROM catalog WHERE media_key=?
                AND frame_ms=? AND revision=? AND state='running'
                AND lease_epoch=? AND lease_token=?""",
                arrayOf(key, frame, lease.media.revision, lease.permissionEpoch, lease.token))
                .use { it.moveToFirst() }
            if (!leased) return@write 0
            val previous = db.rawQuery("""SELECT count FROM failures WHERE media_key=?
                AND frame_ms=? AND revision=? AND model_version=?""",
                arrayOf(key, frame, lease.media.revision, lease.modelVersion))
                .use { if (it.moveToFirst()) it.getInt(0) else 0 }
            val count = previous + 1
            val values = ContentValues().apply {
                put("media_key", key); put("frame_ms", frame(lease.media))
                put("revision", lease.media.revision); put("model_version", lease.modelVersion)
                put("count", count)
            }
            check(db.insertWithOnConflict("failures", null, values,
                SQLiteDatabase.CONFLICT_REPLACE) != -1L) { "Visual failure insert ignored" }
            count
        }
    }

    /** Safe cleanup only: an old grant can never mutate a newer grant. */
    @Synchronized override fun releaseBatch(leases: List<VisualIndexLease>): Int {
        require(leases.size <= MAX_BATCH)
        if (leases.isEmpty()) return 0
        return write(RowEffect.NONE, moved = { Moved(queued = it, running = -it) }) { db ->
            var released = 0
            for (lease in leases) {
                if (activeModel(db, lease.permissionEpoch) !=
                    (lease.modelVersion to lease.dimension)) continue
                val values = ContentValues().apply {
                    put("state", "queued"); putNull("lease_token"); putNull("lease_epoch")
                }
                released += db.update("catalog", values,
                    """media_key=? AND frame_ms=? AND revision=? AND state='running'
                       AND lease_epoch=? AND lease_token=?""",
                    arrayOf(lease.media.key, frame(lease.media).toString(),
                        lease.media.revision, lease.permissionEpoch, lease.token))
            }
            released
        }
    }

    /**
     * Page through active version-matched vectors rather than allocating
     * 150k x 768 floats at once. Keyset pagination is stable for a single
     * worker session; callers must recheck Android permission between pages.
     */
    @Synchronized fun loadActiveVectors(
        epoch: String, modelVersion: String,
        after: VisualVectorCursor? = null, limit: Int = 256
    ): List<VisualIndexedVector> = loadActiveVectorCodes(epoch, modelVersion, after, limit).map {
        VisualIndexedVector(it.media, it.modelVersion, it.decode(), it.cursor)
    }

    /**
     * [loadActiveVectors] without the decode: the same rows, order, fences and
     * limits, as stored int8 codes (#2322). Decoding every row of a 110k scan
     * cost two float arrays per row; a ranking scan needs only the codes.
     */
    @Synchronized fun loadActiveVectorCodes(
        epoch: String, modelVersion: String,
        after: VisualVectorCursor? = null, limit: Int = 256
    ): List<VisualVectorCode> {
        validToken(epoch); validToken(modelVersion)
        require(limit in 1..512)
        require(after == null || (after.permissionEpoch == epoch &&
            after.modelVersion == modelVersion)) { "Stale vector page cursor" }
        val db = readableDatabase
        val active = activeModel(db, epoch)
        if (active == null || active.first != modelVersion) return emptyList()
        val params = mutableListOf(modelVersion, active.second.toString())
        if (after != null) {
            params += after.mediaKey
            params += (after.frameMs ?: IMAGE_FRAME).toString()
        }
        params += limit.toString()
        return mergePages(readCodes(db, epoch, modelVersion, active.second, params.toTypedArray(),
            activePhotoPageSql(after != null), activeMomentPageSql(after != null)), limit)
    }

    /** Photos and moments of one query pair, each in (key, frame) order. */
    private fun readCodes(
        db: SQLiteDatabase, epoch: String, modelVersion: String, dimension: Int,
        params: Array<String>, photoSql: String, momentSql: String
    ): Pair<List<VisualVectorCode>, List<VisualVectorCode>> {
        fun read(sql: String): List<VisualVectorCode> =
            db.rawQuery(sql, params).use { cursor ->
                val result = ArrayList<VisualVectorCode>()
                while (cursor.moveToNext()) {
                    val key = cursor.getString(0)
                    val rev = cursor.getString(1)
                    val frame = cursor.getLong(2).takeUnless { it == IMAGE_FRAME }
                    val codes = cursor.getBlob(3)
                    val scale = cursor.getFloat(4)
                    // The same checks decode() makes, so a bad row fails here as before.
                    require(codes.size == dimension) { "Wrong visual dimension" }
                    require(scale.isFinite() && scale > 0f) { "Invalid visual scale" }
                    result += VisualVectorCode(VisualMedia(key, rev, frame), modelVersion,
                        codes, scale, VisualVectorCursor(epoch, modelVersion, key, frame))
                }
                result
            }
        // VS-V2: a processed video's moments, in the same (key, frame) order.
        return read(photoSql) to read(momentSql)
    }

    /** Two keyset pages in the same order: merge and keep the first [limit]. */
    private fun mergePages(pages: Pair<List<VisualVectorCode>, List<VisualVectorCode>>, limit: Int): List<VisualVectorCode> {
        val (photos, moments) = pages
        if (moments.isEmpty()) return photos
        if (photos.isEmpty()) return moments
        val merged = ArrayList<VisualVectorCode>(minOf(limit, photos.size + moments.size))
        var i = 0
        var j = 0
        while (merged.size < limit && (i < photos.size || j < moments.size)) {
            merged += when {
                j == moments.size -> photos[i++]
                i == photos.size -> moments[j++]
                ORDER.compare(photos[i].cursor, moments[j].cursor) <= 0 -> photos[i++]
                else -> moments[j++]
            }
        }
        return merged
    }

    /**
     * Up to [limit] queued items of the active [epoch] in key order, for the
     * host to resolve through its CURRENT grant before claiming. Null when
     * [epoch] is not active. Reading is not authority: claims recheck all.
     */
    @Synchronized fun queuedCandidates(
        epoch: String, limit: Int = 64, after: VisualMedia? = null
    ): List<VisualMedia>? {
        validToken(epoch)
        require(limit in 1..MAX_BATCH)
        after?.let(::validMedia)
        val db = readableDatabase
        if (activeModel(db, epoch) == null) return null
        // #482 follow-up: a window strictly after [after] in (key, frame) order.
        // A row-value comparison seeks there; the OR form walked every queued row before it (#2322).
        val (continuation, args) = if (after == null) "" to arrayOf(limit.toString())
            else " AND (media_key,frame_ms)>(?,?)" to
                arrayOf(after.key, frame(after).toString(), limit.toString())
        return db.rawQuery("""SELECT media_key,revision,frame_ms FROM catalog
            WHERE state='queued'$continuation ORDER BY media_key,frame_ms LIMIT ?""",
            args).use { c ->
            val out = ArrayList<VisualMedia>()
            while (c.moveToNext()) {
                out += VisualMedia(c.getString(0), c.getString(1),
                    c.getLong(2).takeUnless { it == IMAGE_FRAME })
            }
            out
        }
    }

    /**
     * #2157: the database once open, so a counts read need not take this
     * helper's monitor (getReadableDatabase is synchronized on it too).
     */
    @Volatile private var openedForReads: SQLiteDatabase? = null

    /**
     * Counts for the opt-in's progress line; null unless [epoch] is active.
     *
     * #1218: counted once when the index opens or a catalogue is published,
     * then moved along by every claim, completion and release, so a read
     * costs nothing. People status asks after every step of the scan, and the
     * scan asks after every batch whether anything is still queued; each used
     * to join every processed row to its vector (about 1.7 s a time on the
     * owner's phone, 503 s in one session).
     *
     * #2157: on API 35+ the count itself is one read-only transaction on its
     * own WAL reader connection, outside this store's monitor: a restage's
     * whole-catalogue commit never holds up a People status read. The epoch
     * check and the counts share one snapshot. Older releases keep the
     * serialised read.
     */
    fun progress(epoch: String): VisualIndexProgress? {
        validToken(epoch)
        keptCounts?.let { if (it.epoch == epoch) return it.counts }
        val turn = synchronized(countsLock) { countsTurn }
        val counted = countNow(epoch) ?: return null
        countsMade++
        synchronized(countsLock) {
            // Another reader kept its count meanwhile. This one can already hold a write that has not
            // moved the kept counts yet: with it the same reader would go back a step at its next read.
            keptCounts?.let { if (it.epoch == epoch) return it.counts }
            if (turn % 2 == 0L && countsTurn == turn) keptCounts = KeptCounts(epoch, counted)
        }
        return counted
    }

    private fun countNow(epoch: String): VisualIndexProgress? {
        if (Build.VERSION.SDK_INT < 35) return synchronized(this) { countProgress(readableDatabase, epoch) }
        val db = openedForReads?.takeIf { it.isOpen }
            ?: synchronized(this) { readableDatabase.also { openedForReads = it } }
        db.beginTransactionReadOnly()
        try {
            return countProgress(db, epoch)
        } finally {
            db.endTransaction()
        }
    }

    private fun countProgress(db: SQLiteDatabase, epoch: String): VisualIndexProgress? {
        val (model, _) = activeModel(db, epoch) ?: return null
        val states = HashMap<String, Int>()
        db.rawQuery(STATE_COUNT_SQL, null).use { while (it.moveToNext()) states[it.getString(0)] = it.getInt(1) }
        val skipped = db.rawQuery(SKIPPED_COUNT_SQL, arrayOf(model)).use { check(it.moveToFirst()); it.getInt(0) }
        return VisualIndexProgress(states["queued"] ?: 0, states["running"] ?: 0,
            (states["processed"] ?: 0) - skipped, skipped)
    }

    /**
     * The user switched the visual index off and chose to delete it: every
     * catalogue row, vector and skip goes, and no epoch stays active. Used
     * epochs stay consumed, so an old worker can never revive a scope.
     */
    fun deleteIndex() {
        synchronized(this) {
            write(RowEffect.ALL) { db ->
                clearScope(db)
                db.delete("skips", null, null)
                db.delete("failures", null, null)
                db.delete("moments", null, null)
                db.delete("vectors", null, null)
                db.delete("catalog", null, null)
                db.execSQL("UPDATE control SET model_version=NULL, dimension=NULL WHERE singleton=1")
            }
        }
        // Not under this store's monitor: a copy being built holds its own lock and asks this store.
        codeSnapshots.drop()
    }
}
