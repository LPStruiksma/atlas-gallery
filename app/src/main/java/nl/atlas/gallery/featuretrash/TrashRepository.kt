package nl.atlas.gallery.featuretrash

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import java.time.ZoneId
import nl.atlas.gallery.resolveMediaDate

/**
 * TRASH-1 (#1188): Android's own MediaStore Trash, read under the access Atlas
 * already has. Atlas never moves, copies or deletes files itself: restore is
 * createTrashRequest(false) and permanent deletion is createDeleteRequest. Android
 * asks about both in its own window, or answers yes at once when it lets Atlas
 * manage media (#1648); the screen then asks first itself before it deletes for
 * good. Nothing here empties Trash automatically.
 */
data class TrashItem(
    val uri: String,
    val id: Long,
    val isVideo: Boolean,
    /** DATE_EXPIRES in epoch seconds; null when the provider gives none. */
    val expiresAtSeconds: Long?,
    val width: Int,
    val height: Int,
    /** Video length in ms from MediaStore; null for photos or when unknown. */
    val durationMs: Long? = null,
    /** SORT-1T (#2139): what the media sort keys compare, read as Pictures reads them. */
    val sizeBytes: Long = 0L,
    val name: String = "",
    /** Date taken with Pictures' fallbacks ([resolveMediaDate]); 0 when nothing dates the item. */
    val takenAtMillis: Long = 0L,
    val modifiedAtSeconds: Long = 0L
)

sealed interface TrashLoad {
    data object Loading : TrashLoad
    /** Confirmed empty under full access. */
    data object Empty : TrashLoad
    /** [limited]: partial media access, so other items in Trash may not show. */
    data class Items(val items: List<TrashItem>, val limited: Boolean) : TrashLoad
    /** [reason]: the provider's own exception text, kept whole (raw diagnostics rule). */
    data class Error(val reason: String) : TrashLoad
}

enum class TrashOp { RESTORE, DELETE_FOREVER }

/** The provider's current view of one frozen URI. */
enum class TrashRowState { TRASHED, ACTIVE, MISSING, UNREADABLE }

/** Pure request planning: JVM-tested in TrashPlanTest. */
object TrashPlan {
    /** MediaStore's createTrashRequest/createDeleteRequest accept at most this many URIs. */
    const val MAX_BATCH = 2_000
    private const val DAY = 86_400L

    private val itemUri = Regex("^content://media/[^/]+/(images|video)/media/(\\d+)$")

    fun isTrashItemUri(uri: String): Boolean = itemUri.matches(uri)

    /**
     * Freeze the exact visible set at the tap: valid item URIs only,
     * duplicates removed, first-seen order kept. Rows arriving later are not in it.
     */
    fun freeze(visible: List<String>): List<String> =
        visible.asSequence().filter(::isTrashItemUri).distinct().toList()

    /** Bounded batches; every batch is its own request to Android, nothing is dropped. */
    fun batches(frozen: List<String>, limit: Int = MAX_BATCH): List<List<String>> {
        require(limit in 1..MAX_BATCH)
        return frozen.chunked(limit)
    }

    /** Only rows that are still trashed right now may be submitted. */
    fun submittable(batch: List<String>, current: Map<String, TrashRowState>): List<String> =
        batch.filter { current[it] == TrashRowState.TRASHED }

    /**
     * Success counted from the provider after the result, never from the dialog:
     * a restored row is ACTIVE again, a deleted row is MISSING.
     */
    fun succeeded(op: TrashOp, submitted: List<String>, after: Map<String, TrashRowState>): List<String> =
        submitted.filter {
            when (op) {
                TrashOp.RESTORE -> after[it] == TrashRowState.ACTIVE
                TrashOp.DELETE_FOREVER -> after[it] == TrashRowState.MISSING
            }
        }

    fun expiryLabel(expiresAtSeconds: Long?, nowSeconds: Long): String {
        if (expiresAtSeconds == null || expiresAtSeconds <= nowSeconds) return "Deletion date unavailable"
        val days = ((expiresAtSeconds - nowSeconds) + DAY - 1) / DAY
        return if (days == 1L) "Deleted for good in 1 day" else "Deleted for good in $days days"
    }

    private fun items(n: Int) = if (n == 1) "1 item" else "$n items"

    /**
     * Truthful outcome copy. [done]: items the provider confirms; [remaining]:
     * frozen items not done (includes skipped/changed and later batches).
     */
    fun outcome(
        op: TrashOp,
        cancelled: Boolean,
        done: Int,
        remaining: Int,
        skipped: Int,
        /** The real reason the provider or Android gave, shown whole when items remain. */
        reason: String? = null
    ): String {
        if (done == 0 && cancelled) return if (reason == null) "Cancelled. Everything is still in Trash."
            else "Everything is still in Trash: $reason."
        val parts = mutableListOf<String>()
        parts += when {
            done == 0 -> "Nothing changed."
            op == TrashOp.RESTORE -> "$done restored."
            else -> "$done deleted forever."
        }
        if (skipped > 0) parts += "${items(skipped)} changed outside Atlas and " +
            (if (skipped == 1) "was" else "were") + " left alone."
        if (cancelled && reason == null) parts += "Cancelled."
        if (remaining > 0) parts += "${items(remaining)} still in Trash" +
            (reason?.takeIf { it.isNotBlank() }?.let { ": $it." } ?: ".")
        return parts.joinToString(" ")
    }

    /** #1648: Atlas's own question where Android doesn't ask one. */
    fun foreverQuestion(count: Int) = "Delete ${items(count)} forever?"

    /** "Restore again, 2 items": retries only what this run left in Trash. */
    fun againLabel(op: TrashOp, count: Int) =
        (if (op == TrashOp.RESTORE) "Restore again, " else "Delete forever again, ") + items(count)

    /** Section line under an expiry title: "2 photos and 1 video". */
    fun kindsLabel(photos: Int, videos: Int): String {
        fun n(c: Int, one: String) = if (c == 1) "1 $one" else "$c ${one}s"
        return when {
            photos > 0 && videos > 0 -> "${n(photos, "photo")} and ${n(videos, "video")}"
            videos > 0 -> n(videos, "video")
            else -> n(photos, "photo")
        }
    }

    /**
     * Sections newest trashed first, each titled by its real expiry
     * ([expiryLabel]); items without a usable date form one
     * "Deletion date unavailable" section at the end. Order inside is kept.
     */
    fun <T> sections(items: List<T>, expiresAt: (T) -> Long?, nowSeconds: Long): List<Pair<String, List<T>>> {
        val (known, unknown) = items.partition { (expiresAt(it) ?: 0L) > nowSeconds }
        val groups = LinkedHashMap<String, MutableList<T>>()
        known.forEach { groups.getOrPut(expiryLabel(expiresAt(it), nowSeconds)) { mutableListOf() } += it }
        if (unknown.isNotEmpty()) groups.getOrPut(expiryLabel(null, nowSeconds)) { mutableListOf() } += unknown
        return groups.map { (k, v) -> k to v.toList() }
    }

    /** Video badge text: 0:38, 12:05, 1:02:03. */
    fun durationLabel(ms: Long): String {
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val sec = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    fun emptyLabel(count: Int) = "Empty Trash, ${items(count)}"
}

private const val TAG = "AtlasTrash"

class TrashRepository(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver

    /** API 29 has no Trash entry; existing behaviour unchanged there. */
    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** Partial ("selected photos") access: other trashed items may be invisible. */
    fun limitedAccess(): Boolean {
        fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= 34 ->
                !granted(Manifest.permission.READ_MEDIA_IMAGES) &&
                    granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> !granted(Manifest.permission.READ_MEDIA_IMAGES)
            else -> !granted(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    /** Call off the main thread. Trashed photo/video rows only, newest trashed first. */
    @RequiresApi(Build.VERSION_CODES.R)
    fun load(): TrashLoad = try {
        val out = ArrayList<TrashItem>()
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()))
            // Android sets DATE_EXPIRES to trash time + 30 days: latest expiry = newest trashed.
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                "${MediaStore.MediaColumns.DATE_EXPIRES} DESC, ${MediaStore.MediaColumns._ID} DESC")
        }
        val projection = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DATE_EXPIRES, MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.IS_TRASHED,
            MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.VOLUME_NAME,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATE_ADDED)
        val cursor = resolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
            projection, args, null)
            ?: return TrashLoad.Error("MediaStore returned no cursor for the trashed-items query")
        cursor.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val type = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val exp = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_EXPIRES)
            val w = c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
            val h = c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
            val trashed = c.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_TRASHED)
            val duration = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
            val volume = c.getColumnIndexOrThrow(MediaStore.MediaColumns.VOLUME_NAME)
            val size = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val displayName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val taken = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
            val modified = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val added = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val zone = ZoneId.systemDefault()
            while (c.moveToNext()) {
                if (c.getInt(trashed) == 0) continue
                val video = c.getInt(type) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val rowId = c.getLong(id)
                // The row's own volume (external_primary, an SD card), so the URI is the
                // same one the rest of Atlas and the viewer use for this item.
                val vol = c.getString(volume)?.takeIf { it.isNotBlank() } ?: MediaStore.VOLUME_EXTERNAL
                // getLong reads NULL as 0, which is "unknown" for each of these.
                val name = c.getString(displayName).orEmpty()
                val modifiedAt = c.getLong(modified)
                out += TrashItem(itemUri(rowId, video, vol).toString(), rowId, video,
                    if (c.isNull(exp)) null else c.getLong(exp).takeIf { it > 0L },
                    c.getInt(w), c.getInt(h),
                    if (video && !c.isNull(duration)) c.getLong(duration).takeIf { it > 0L } else null,
                    sizeBytes = c.getLong(size), name = name,
                    takenAtMillis = resolveMediaDate(
                        c.getLong(taken), name, modifiedAt, c.getLong(added), zone).millis,
                    modifiedAtSeconds = modifiedAt)
            }
        }
        val limited = limitedAccess()
        if (out.isEmpty() && !limited) TrashLoad.Empty else TrashLoad.Items(out, limited)
    } catch (e: RuntimeException) {
        Log.w(TAG, "Trash query failed", e)
        TrashLoad.Error(e.toString())
    }

    /** Requery each frozen URI right now: grant, identity and trashed state. Off main thread. */
    @RequiresApi(Build.VERSION_CODES.R)
    fun states(uris: List<String>): Map<String, TrashRowState> = uris.associateWith { s ->
        if (!TrashPlan.isTrashItemUri(s)) return@associateWith TrashRowState.UNREADABLE
        val uri = Uri.parse(s)
        val expectedId = uri.lastPathSegment?.toLongOrNull()
        try {
            val args = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            }
            resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_TRASHED),
                args, null)?.use { c ->
                when {
                    !c.moveToFirst() -> TrashRowState.MISSING
                    c.getLong(0) != expectedId || c.count != 1 -> TrashRowState.UNREADABLE
                    c.getInt(1) != 0 -> TrashRowState.TRASHED
                    else -> TrashRowState.ACTIVE
                }
            } ?: TrashRowState.UNREADABLE
        } catch (e: RuntimeException) {
            // SecurityException included: the grant no longer covers this row.
            Log.w(TAG, "Trash requery failed for $s", e)
            TrashRowState.UNREADABLE
        }
    }

    /**
     * Android's request for exactly [uris]. Building it changes nothing. Launching it opens Android's
     * question, or changes them at once when Android lets Atlas manage media (#1648).
     */
    @RequiresApi(Build.VERSION_CODES.R)
    fun request(op: TrashOp, uris: List<String>) = uris.map(Uri::parse).let { list ->
        when (op) {
            TrashOp.RESTORE -> MediaStore.createTrashRequest(resolver, list, false)
            TrashOp.DELETE_FOREVER -> MediaStore.createDeleteRequest(resolver, list)
        }
    }

    private fun itemUri(id: Long, video: Boolean, volume: String): Uri = ContentUris.withAppendedId(
        if (video) MediaStore.Video.Media.getContentUri(volume)
        else MediaStore.Images.Media.getContentUri(volume), id)
}

/** A display-only record for the shared preview renderer; never fed into trash/edit paths. */
fun TrashItem.asPreviewRecord() = nl.atlas.gallery.MediaRecord(
    id = id, uri = uri, name = "", relativePath = "", sizeBytes = 0L, takenAtMillis = 0L,
    isVideo = isVideo, widthPixels = width, heightPixels = height)
