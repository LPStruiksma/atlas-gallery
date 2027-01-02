package nl.atlas.gallery

import android.database.Cursor
import android.os.SystemClock
import android.provider.MediaStore
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Rows per page of the full projection: they fit in one 2 MB cursor window, long names included. */
internal const val GALLERY_PAGE_ROWS = 4_000

/** The presence pass reads five short columns per row, so four times as many rows fit. */
internal const val GALLERY_PRESENCE_PAGE_ROWS = 16_000

/** The provider answered a page out of `_ID` order; the caller reads with one plain cursor instead. */
internal class GalleryPagingUnsupported(detail: String) : RuntimeException(detail)

/**
 * #1547: reads a whole MediaStore collection in pages of ascending `_ID`.
 *
 * One cursor over a large library costs far more than its rows. They reach the
 * app in windows of about 2 MB, and for each window the provider runs the whole
 * statement again and steps to where it stopped (`SQLiteCursor.fillWindow`).
 * Sorted by DATE_ADDED, which has no index, a library of 270,000 photos was
 * sorted from scratch about thirty times in one scan. A page asks for the rows
 * after the last `_ID` seen, which the primary key finds directly, so every row
 * is read once. The caller restores the DATE_ADDED order ([NewestAddedOrder]).
 *
 * The next page is asked for on a helper thread while this one is processed.
 * [query] therefore runs one call at a time, never two together.
 */
internal class MediaIdPages(private val query: (afterId: Long) -> Cursor) {
    var pages = 0
        private set
    /** Time the reading thread had nothing to do but wait for the provider. */
    var waitNanos = 0L
        private set
    /** Time spent inside [query], most of it while the previous page was processed. */
    @Volatile var providerNanos = 0L
        private set

    private fun timedQuery(afterId: Long): Cursor {
        val started = SystemClock.elapsedRealtimeNanos()
        try { return query(afterId) } finally {
            providerNanos += SystemClock.elapsedRealtimeNanos() - started
        }
    }

    /** Calls [onPage] with each non-empty page, positioned before its first row, until one comes back empty. */
    fun forEach(onPage: (Cursor) -> Unit) {
        val ahead = Executors.newSingleThreadExecutor { Thread(it, "atlas-scan-ahead") }
        var next: Future<Cursor>? = ahead.submit(Callable { timedQuery(Long.MIN_VALUE) })
        try {
            while (true) {
                val waiting = SystemClock.elapsedRealtimeNanos()
                val page = checkNotNull(next).result()
                next = null
                waitNanos += SystemClock.elapsedRealtimeNanos() - waiting
                page.use { rows ->
                    if (!rows.moveToLast()) return
                    val last = rows.getLong(rows.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                    next = ahead.submit(Callable { timedQuery(last) })
                    rows.moveToPosition(-1)
                    pages++
                    onPage(rows)
                }
            }
        } finally {
            // A cancelled or failed scan still owns the page being fetched.
            next?.let { runCatching { it.result().close() } }
            ahead.shutdown()
        }
    }

    /** The original failure (a denied grant, a cancelled query), not the executor's wrapper. */
    private fun Future<Cursor>.result(): Cursor =
        try { get() } catch (failure: ExecutionException) { throw failure.cause ?: failure }
}

/** The check that makes `_ID` paging safe: a page that is not strictly ascending would skip rows. */
internal fun requireAscendingMediaId(previous: Long, id: Long): Long {
    if (id <= previous) throw GalleryPagingUnsupported("Media provider returned _ID $id after $previous")
    return id
}

/**
 * Puts rows that were read by ascending `_ID` in the library's scan order:
 * DATE_ADDED newest first, rows of the same second by ascending `_ID`, which is
 * how SQLite answered `ORDER BY date_added DESC`. One primitive array, no
 * object per row.
 */
internal class NewestAddedOrder(expectedRows: Int = 0) {
    private var keys = LongArray(maxOf(expectedRows, 1_024))
    private var size = 0

    fun add(addedSeconds: Long) {
        check(size <= MAX_INDEX) { "Media catalogue too large to order" }
        if (size == keys.size) keys = keys.copyOf(size * 2)
        keys[size] = ((MAX_SECONDS - addedSeconds.coerceIn(0L, MAX_SECONDS)) shl INDEX_BITS) or size.toLong()
        size++
    }

    /** Sorts what was announced; false when it came in the right order already. */
    private fun sort(): Boolean {
        for (i in 1 until size) if (keys[i - 1] > keys[i]) {
            java.util.Arrays.sort(keys, 0, size)
            return true
        }
        return false
    }

    /** For each place in the order, which of the rows announced with [add] stands there. */
    fun positions(): IntArray {
        sort()
        return IntArray(size) { (keys[it] and MAX_INDEX).toInt() }
    }

    /** Reorders [rows] from index [from] on; exactly the rows announced with [add], in that order. */
    fun <T> applyTo(rows: MutableList<T>, from: Int) {
        check(rows.size - from == size) { "Row count changed while ordering the catalogue" }
        if (!sort()) return
        val read = ArrayList(rows.subList(from, rows.size))
        for (i in 0 until size) rows[from + i] = read[(keys[i] and MAX_INDEX).toInt()]
    }

    private companion object {
        const val INDEX_BITS = 24
        const val MAX_INDEX = (1L shl INDEX_BITS) - 1
        const val MAX_SECONDS = (1L shl (63 - INDEX_BITS)) - 1
    }
}
