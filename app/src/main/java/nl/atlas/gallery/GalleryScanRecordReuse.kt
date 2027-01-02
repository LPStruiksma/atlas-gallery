package nl.atlas.gallery

/**
 * #33, #41: keeps a MediaStore rescan from holding a second full copy of the
 * library on the Java heap.
 *
 * A scan used to build every record and every string anew while the previous
 * (published or cached) inventory was still on screen, so the heap briefly
 * held the library twice; on a large library that is where the app ran out of
 * memory (OutOfMemoryError in GalleryRepository.readMedia). Most rows do not
 * change between two scans, so a freshly read row that equals the previous
 * record with the same content URI is replaced by that previous object, and
 * the fresh one is garbage at once. The few folder and volume names of a
 * library are shared between rows instead of being stored once per row.
 *
 * Reuse is by full [MediaRecord] equality only: a row whose size, dates,
 * revision or any other field changed is never replaced by its predecessor.
 * Nothing is read from MediaStore here and no access decision is made here;
 * the scan result holds exactly the rows the provider returned, in its order.
 * Used by one scan on one thread.
 */
internal class GalleryScanRecordReuse(previous: List<MediaRecord> = emptyList()) {
    // #63: records no longer hold URI strings, so look the previous record up
    // by id in a sorted primitive array (no string and no boxed key per row),
    // then compare URIs without building them. Ids may repeat across volumes.
    private val ids: LongArray?
    private val records: Array<MediaRecord>?
    init {
        if (previous.isEmpty()) { ids = null; records = null } else {
            // PERF-18 (#225): one array copy, sorted in place by a primitive
            // comparator (no boxed Long per comparison, no intermediate list).
            // Arrays.sort on objects is a stable TimSort, like sortedBy, and
            // an inventory already in id order is not sorted at all.
            val sorted = previous.toTypedArray()
            if (!isSortedById(sorted)) java.util.Arrays.sort(sorted, BY_ID)
            records = sorted
            ids = LongArray(sorted.size) { sorted[it].id }
        }
    }

    private companion object {
        val BY_ID = Comparator<MediaRecord> { a, b -> a.id.compareTo(b.id) }

        fun isSortedById(records: Array<MediaRecord>): Boolean {
            for (i in 1 until records.size) if (records[i - 1].id > records[i].id) return false
            return true
        }
    }

    private fun previousWithSameUri(fresh: MediaRecord): MediaRecord? {
        val ids = ids ?: return null
        val records = records ?: return null
        var i = java.util.Arrays.binarySearch(ids, fresh.id)
        if (i < 0) return null
        while (i > 0 && ids[i - 1] == fresh.id) i--
        while (i < ids.size && ids[i] == fresh.id) {
            if (records[i].hasSameUri(fresh)) return records[i]
            i++
        }
        return null
    }

    /** The previous record of exactly this photo, whatever changed in it. */
    fun previous(volume: String, video: Boolean, id: Long): MediaRecord? {
        val ids = ids ?: return null
        val records = records ?: return null
        var i = java.util.Arrays.binarySearch(ids, id)
        if (i < 0) return null
        while (i > 0 && ids[i - 1] == id) i--
        while (i < ids.size && ids[i] == id) {
            if (records[i].isVideo == video && records[i].volumeName == volume) return records[i]
            i++
        }
        return null
    }
    private val strings = HashMap<String, String>()

    /** Rows of this scan answered with the previous inventory's own object. */
    var reused: Int = 0
        private set

    /** One shared instance per distinct folder or volume name. */
    fun shared(value: String): String = strings.getOrPut(value) { value }

    /** The previous object when [fresh] equals it in every field, else [fresh]. */
    fun canonical(fresh: MediaRecord): MediaRecord {
        val before = previousWithSameUri(fresh) ?: return fresh
        return if (before == fresh) { reused++; before } else fresh
    }

    /**
     * True when [rows] are the previous inventory's own objects, each once and none
     * missing, in any order: a delta can have put the same library in another order.
     * Judged on the final list, because [reused] also counts rows that were read
     * twice or taken back (a page read that fell back, a denied media type).
     */
    fun isPrevious(rows: List<MediaRecord>): Boolean {
        val ids = ids ?: return rows.isEmpty()
        val records = records ?: return rows.isEmpty()
        if (rows.size != records.size) return false
        val seen = java.util.BitSet(records.size)
        for (row in rows) {
            var i = java.util.Arrays.binarySearch(ids, row.id)
            if (i < 0) return false
            while (i > 0 && ids[i - 1] == row.id) i--
            while (i < ids.size && ids[i] == row.id && records[i] !== row) i++
            if (i >= ids.size || ids[i] != row.id || seen.get(i)) return false
            seen.set(i)
        }
        return true
    }
}

/**
 * The catalogue scan ran out of Java heap. Raised in place of the
 * OutOfMemoryError so the refresh fails like any other unreadable scan (the
 * last published or cached catalogue stays on screen and Refresh retries)
 * instead of ending the process. Carries no provider data.
 */
internal class GalleryScanOutOfMemory : RuntimeException("Gallery scan ran out of memory")

/** Runs one catalogue scan, turning heap exhaustion into [GalleryScanOutOfMemory]. */
internal inline fun <T> failGalleryScanOnHeapExhaustion(scan: () -> T): T =
    try {
        scan()
    } catch (_: OutOfMemoryError) {
        // The partial result list is unreachable from here on and can be collected.
        throw GalleryScanOutOfMemory()
    }

/**
 * The rows a scan may share: what is on screen after the disk-cache load has
 * finished, failed or been cancelled. [shown] is read only after that, so a
 * cache published while the scan was starting is the scan's previous
 * inventory. Cancelling the waiting scan cancels the wait, not the cache load.
 */
internal suspend fun <T> inventoryShownAfterCacheSettles(
    cacheLoad: kotlinx.coroutines.Job?, shown: () -> T
): T {
    cacheLoad?.join()
    return shown()
}
