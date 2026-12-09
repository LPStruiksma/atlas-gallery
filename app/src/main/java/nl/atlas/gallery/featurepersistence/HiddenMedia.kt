package nl.atlas.gallery.featurepersistence

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import nl.atlas.gallery.MediaRecord

/**
 * HIDE-1 (#585): the process-wide live Hidden set, owned by the ViewModel so it
 * survives Activity recreation. A disk read only seeds it while it is unknown;
 * every committed hide/unhide replaces it. A new composition (rotation, theme
 * change) therefore starts from the latest committed set, never a stale read.
 */
class HiddenLiveSet {
    private val _keys = kotlinx.coroutines.flow.MutableStateFlow<Set<String>?>(null)
    val keys: kotlinx.coroutines.flow.StateFlow<Set<String>?> = _keys

    /** A disk read result; ignored once a set is known (a commit may be newer). */
    fun seedFromDisk(read: Set<String>?) {
        if (read != null) _keys.compareAndSet(null, read)
    }

    /** The set after a committed write. Always wins. */
    fun committed(set: Set<String>) { _keys.value = set }
}

/**
 * HIDE-1 (#585): the app-level Hidden set. A hidden item is only a stored media
 * key; no file is moved, renamed, encrypted or changed in MediaStore, and other
 * apps still see the file. This is a presentation filter, not protection.
 *
 * One shared predicate, applied once at the catalogue source in MainActivity,
 * so the timeline, albums, every search, People covers, Stories, Photo DNA and
 * Declutter all receive the same already-filtered list.
 */
object HiddenMedia {
    /** Stable across index rebuilds: MediaStore volume + row id, never a path or name. */
    fun keyOf(record: MediaRecord): String = "${record.volumeName}/${record.id}"

    fun isVisibleToAtlas(record: MediaRecord, hidden: Set<String>): Boolean =
        hidden.isEmpty() || keyOf(record) !in hidden

    /**
     * Items ATLAS may show. Returns [items] itself when nothing is hidden or no
     * item matches, because callers compare catalogue identity (`===`).
     */
    fun visible(items: List<MediaRecord>, hidden: Set<String>): List<MediaRecord> {
        if (hidden.isEmpty() || items.isEmpty()) return items
        if (items.none { keyOf(it) in hidden }) return items
        return items.filterNot { keyOf(it) in hidden }
    }

    /** The inverse set, for the Hidden collection only. */
    fun hiddenOnly(items: List<MediaRecord>, hidden: Set<String>): List<MediaRecord> =
        if (hidden.isEmpty()) emptyList() else items.filter { keyOf(it) in hidden }

    /**
     * A viewer route is a snapshot, not an authority on Hidden membership.
     * Project its current list using the latest committed set. Preserve a
     * surviving focus, otherwise select the nearest following item (or the
     * last preceding one). Unknown membership and closed routes show nothing.
     */
    fun viewerSnapshot(
        items: List<MediaRecord>?, focusedUri: String?, hidden: Set<String>?, hiddenMode: Boolean
    ): Pair<List<MediaRecord>, String>? {
        if (items == null || focusedUri == null || hidden == null) return null
        val allowed = if (hiddenMode) {
            if (items.all { keyOf(it) in hidden }) items else hiddenOnly(items, hidden)
        } else visible(items, hidden)
        if (allowed.isEmpty()) return null
        if (allowed.any { it.uri == focusedUri }) return allowed to focusedUri
        val index = items.indexOfFirst { it.uri == focusedUri }
        val next = if (index < 0) null else items.asSequence().drop(index + 1)
            .firstOrNull { (keyOf(it) in hidden) == hiddenMode }
        return allowed to (next ?: allowed.last()).uri
    }

    /** Idempotent membership transitions; the same key twice never duplicates. */
    fun withHidden(current: Set<String>, keys: Collection<String>): Set<String> = current + keys
    /**
     * The keys an operation would really change: hiding skips keys already
     * hidden, unhiding skips keys not hidden. Results and Undo cover only these.
     */
    fun delta(current: Set<String>, keys: Collection<String>, hide: Boolean): List<String> =
        keys.distinct().filter { (it in current) != hide }

    /**
     * Of [changed] (what an operation committed), the keys still in the state
     * that operation produced. A later transition of a key fences it out of Undo.
     */
    fun stillUndoable(current: Set<String>, changed: Collection<String>, hide: Boolean): List<String> =
        changed.filter { (it in current) == hide }

    fun withoutHidden(current: Set<String>, keys: Collection<String>): Set<String> = current - keys.toSet()
}

/**
 * Tiny versioned private DB (same style as [CurationKeepStore]). Writes are one
 * atomic transaction: all keys commit or none do. Reads that fail return null,
 * never an empty set, so a read error can not reveal hidden media.
 */
class HiddenMediaStore(context: Context) :
    SQLiteOpenHelper(context, "atlas_hidden_media.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE hidden_media(media_key TEXT PRIMARY KEY NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw SQLiteException("Unsupported Hidden schema; not deleting saved choices")
    }
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw SQLiteException("Unsupported Hidden downgrade; data preserved")
    }

    /** Blocking; IO only. Null when the set could not be read. */
    fun readOrNull(): Set<String>? = try {
        val keys = LinkedHashSet<String>()
        readableDatabase.rawQuery("SELECT media_key FROM hidden_media", null).use { c ->
            while (c.moveToNext()) keys += c.getString(0)
        }
        keys
    } catch (_: SQLiteException) { null }

    /** Blocking; IO only. True only after the whole batch committed. */
    fun hide(keys: Collection<String>): Boolean = write { db ->
        keys.forEach { db.insertWithOnConflict("hidden_media", null,
            ContentValues().apply { put("media_key", it) }, SQLiteDatabase.CONFLICT_IGNORE) }
    }

    fun unhide(keys: Collection<String>): Boolean = write { db ->
        keys.forEach { db.delete("hidden_media", "media_key=?", arrayOf(it)) }
    }

    private fun write(block: (SQLiteDatabase) -> Unit): Boolean = try {
        val db = writableDatabase
        db.beginTransaction()
        try { block(db); db.setTransactionSuccessful() } finally { db.endTransaction() }
        true
    } catch (_: SQLiteException) { false }
}
