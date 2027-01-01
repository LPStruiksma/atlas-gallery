package nl.atlas.gallery

/**
 * A provider row is identified by its physical volume, media kind and numeric ID.
 * Image/video and removable-volume IDs may overlap. No URI parsing or indexing
 * based on filename/relative path is used to decide which existing row changes.
 */
internal data class GalleryMediaDeltaKey(
    val volume: String, val video: Boolean, val id: Long
) {
    companion object {
        fun of(record: MediaRecord): GalleryMediaDeltaKey =
            GalleryMediaDeltaKey(record.volumeName, record.isVideo, record.id)
    }
}

/** null record means a provider-confirmed deletion for this exact identity. */
internal data class GalleryMediaDeltaChange(
    val key: GalleryMediaDeltaKey, val record: MediaRecord?
) {
    init {
        require(key.id > 0L && key.volume.isNotBlank())
        require(record == null || GalleryMediaDeltaKey.of(record) == key)
    }
}

/**
 * Pure, JVM-testable diff. Existing rows retain their position and object
 * identity unless metadata changed. New rows append; established sort/album
 * projections own presentation order and are not altered here.
 *
 * One O(n + changed) copy on a background thread, not a provider re-query.
 * The caller publishes only after rechecking provider generation, observer
 * revision, grant and its current scan/request ownership.
 */
internal fun mergeGalleryMediaDelta(
    previous: List<MediaRecord>,
    changes: List<GalleryMediaDeltaChange>
): List<MediaRecord> {
    if (changes.isEmpty()) return previous
    val pending = LinkedHashMap<GalleryMediaDeltaKey, MediaRecord?>()
    changes.forEach { pending[it.key] = it.record }
    val result = ArrayList<MediaRecord>(previous.size + pending.size)
    var modified = false
    for (before in previous) {
        val key = GalleryMediaDeltaKey.of(before)
        if (pending.containsKey(key)) {
            val now = pending.remove(key)
            if (now == null) modified = true
            else if (before == now) result.add(before)
            else { modified = true; result.add(now) }
        } else {
            result.add(before)
        }
    }
    for (newItem in pending.values) {
        if (newItem != null) { result.add(newItem); modified = true }
    }
    return if (modified) result else previous
}

/** #602: more changed rows than this since the checkpoint: a full scan is simpler. */
internal const val COLD_DELTA_MAX_CHANGES = 4096

/** #602: a saved checkpoint a cold-start delta may start from (API 30+ shape). */
internal fun coldDeltaCheckpointUsable(checkpoint: GalleryMediaCheckpoint): Boolean =
    checkpoint.versions.isNotEmpty() &&
        checkpoint.versions.values.all { !it.isNullOrBlank() } &&
        checkpoint.generations.keys == checkpoint.versions.keys &&
        checkpoint.generations.values.all { it != null && it >= 0L }

/**
 * #602: the provider now is the provider the checkpoint was taken from: the
 * same mounted volumes with the same versions (no reset) and no generation
 * behind the saved one.
 */
internal fun coldDeltaMayResume(
    checkpoint: GalleryMediaCheckpoint,
    versions: Map<String, String?>,
    generations: Map<String, Long?>
): Boolean = coldDeltaCheckpointUsable(checkpoint) &&
    versions == checkpoint.versions && generations.keys == versions.keys &&
    generations.all { (volume, now) ->
        val saved = checkpoint.generations[volume]
        now != null && saved != null && now >= saved
    }

/** #2575: what [coldDeltaMayResume] refused, in counts and generations; no volume name. */
internal fun checkpointMismatch(
    checkpoint: GalleryMediaCheckpoint, versions: Map<String, String?>, generations: Map<String, Long?>
): String = when {
    versions.keys != checkpoint.versions.keys ->
        "the mounted volumes changed (${checkpoint.versions.size} then, ${versions.size} now, " +
            "${versions.keys.intersect(checkpoint.versions.keys).size} the same)"
    versions != checkpoint.versions -> "Android rebuilt its media list (another version)"
    else -> generations.entries.firstOrNull { (volume, now) ->
        val then = checkpoint.generations[volume]
        now == null || then == null || now < then
    }?.let { (volume, now) -> "generation $now now, ${checkpoint.generations[volume]} then" }
        ?: "the generations are of other volumes"
}

/** #602: every cached row whose identity the provider no longer lists. */
internal fun coldDeltaDeletions(
    previous: List<MediaRecord>, present: Set<GalleryMediaDeltaKey>
): List<GalleryMediaDeltaChange> = previous.mapNotNull { record ->
    val key = GalleryMediaDeltaKey.of(record)
    if (key in present) null else GalleryMediaDeltaChange(key, null)
}

/**
 * #602: the rows of one collection as the cold delta's presence pass read them: which
 * photo ([video], volume and number) and whether its GENERATION_ADDED or
 * GENERATION_MODIFIED is above the checkpoint. #2575: nine bytes a row and no objects,
 * because every look for changes makes one of the whole library.
 */
internal class GalleryPresence(val video: Boolean, private val volumes: List<String>, expectedRows: Int = 0) {
    private var ids = LongArray(maxOf(expectedRows, 1_024))
    private var marks = ByteArray(ids.size)
    private val order = NewestAddedOrder(ids.size)
    var size = 0
        private set

    init { require(volumes.size <= 64) { "${volumes.size} mounted volumes" } }

    fun add(id: Long, volume: String, changed: Boolean, addedSeconds: Long) {
        if (size == ids.size) {
            ids = ids.copyOf(size * 2)
            marks = marks.copyOf(size * 2)
        }
        val at = volumes.indexOf(volume)
        require(at >= 0) { "a row of a volume that is not mounted" }
        ids[size] = id
        marks[size] = (at * 2 + if (changed) 1 else 0).toByte()
        order.add(addedSeconds)
        size++
    }

    /** The rows as the full scan lists them, newest added first: numbers for [id], [volume] and [changed]. */
    fun newestFirst(): IntArray = order.positions()
    fun id(row: Int): Long = ids[row]
    fun volume(row: Int): String = volumes[marks[row] / 2]
    fun changed(row: Int): Boolean = marks[row] % 2 == 1
}

/**
 * #602: the catalogue a full scan would list, in its order (each of [collections],
 * images before videos, newest first), built from the presence pass, the re-read
 * [changed] rows and the cached [previous] rows, which [known] finds by number. Rows
 * the presence pass did not see but [changed] holds (added during the read) go first
 * in their collection, as the newest. Null when a present row has no record at all,
 * or a changed one was not re-read: the caller then runs the full scan. Returns
 * [previous] itself when nothing differs.
 */
internal fun assembleColdDelta(
    previous: List<MediaRecord>,
    known: GalleryScanRecordReuse,
    collections: List<GalleryPresence>,
    changed: Map<GalleryMediaDeltaKey, MediaRecord>
): List<MediaRecord>? {
    // A few rows changed at most: their numbers decide whether a row needs a key at all.
    val changedIds = changed.keys.mapTo(ArrayList(changed.size)) { it.id }.toLongArray().apply { sort() }
    fun reread(rows: GalleryPresence, row: Int): GalleryMediaDeltaKey? =
        if (java.util.Arrays.binarySearch(changedIds, rows.id(row)) < 0) null
        else GalleryMediaDeltaKey(rows.volume(row), rows.video, rows.id(row)).takeIf { it in changed }

    val duringTheRead = LinkedHashSet(changed.keys)
    if (changed.isNotEmpty()) for (rows in collections)
        for (row in 0 until rows.size) reread(rows, row)?.let(duringTheRead::remove)
    val result = ArrayList<MediaRecord>(collections.sumOf { it.size } + duringTheRead.size)
    for (rows in collections) {
        for (key in duringTheRead) if (key.video == rows.video) result += changed.getValue(key)
        for (row in rows.newestFirst()) {
            val key = reread(rows, row)
            result += when {
                key != null -> changed.getValue(key)
                rows.changed(row) -> return null
                else -> known.previous(rows.volume(row), rows.video, rows.id(row)) ?: return null
            }
        }
    }
    if (result.size == previous.size &&
        result.indices.all { result[it] === previous[it] }) return previous
    return result
}
