package nl.atlas.gallery.featurevisual.store

import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.BitSet
import java.util.UUID

/**
 * #2322 slice 2: a resident copy of every processed row of the visual index,
 * so a scene query reads it in one pass instead of paging through SQLite.
 * On the owner's phone (113k vectors, 0.42.3) the paged read alone took
 * 4.2 s of a 4.4 s query.
 *
 * The copy lives in two app-private files (no backup) that are memory-mapped
 * read-only: the codes and fixed fields of each row, and its key and
 * revision. The pages belong to the file, not to the Java heap, and Android
 * can drop them under memory pressure and read them again. The heap holds
 * only this object and per-query bit sets.
 *
 * When the copy may be used: its rows are the store's processed rows at
 * [VisualCodeSnapshot.stamp]. Every store write names its effect on those
 * rows: none, the rows of the keys it journals, or any row. A query takes
 * the copy minus every journaled key since the stamp, plus those keys'
 * current rows, read under the store's monitor in the same step as the
 * check that the query's epoch is active for this model
 * ([VisualIndexStore.changedSince]). A write that may change any row, a
 * journal that no longer reaches back, or more than [MAX_CHANGED] changed
 * keys build a new copy first. Building reads the same pages as the paged
 * scan, so it costs what one paged query cost before.
 */
class VisualCodeSnapshots internal constructor(
    private val store: VisualIndexStore,
    private val dir: File
) {
    private var current: VisualCodeSnapshot? = null
    private var cleaned = false

    /**
     * The resident rows for a scene query of [epoch] and [modelVersion], or
     * null when they cannot be served now: the epoch is not active for that
     * model, a copy could not be built (the reason is kept in [stats]), or
     * [keepGoing] turned false while building. Null sends the caller to the
     * paged read, which applies every fence again.
     *
     * Building does not stop for a cancelled query (the next query uses the
     * copy), only for [keepGoing] (grant lost, thread interrupted).
     */
    @Synchronized fun resident(epoch: String, modelVersion: String, keepGoing: () -> Boolean): ResidentCodes? {
        val shape = store.activeShape(epoch) ?: return null
        if (shape.first != modelVersion) return null
        val dimension = shape.second
        current?.let { snapshot ->
            if (snapshot.modelVersion == modelVersion && snapshot.dimension == dimension) {
                val delta = store.changedSince(snapshot.stamp, epoch, modelVersion, MAX_CHANGED)
                if (delta != null) return ResidentCodes(snapshot, delta, epoch).also { note(it, built = false) }
            }
        }
        drop()
        val started = System.nanoTime()
        val built = try {
            build(modelVersion, dimension, keepGoing)
        } catch (e: IOException) {
            stats = stats.copy(lastFailure = "build: ${e::class.java.name}: ${e.message}")
            null
        } ?: return null
        current = built
        stats = stats.copy(builds = stats.builds + 1, lastBuildMs = (System.nanoTime() - started) / 1_000_000)
        val delta = store.changedSince(built.stamp, epoch, modelVersion, MAX_CHANGED) ?: return null
        return ResidentCodes(built, delta, epoch).also { note(it, built = true) }
    }

    private fun note(resident: ResidentCodes, built: Boolean) {
        stats = stats.copy(rows = resident.snapshot.count, mappedBytes = resident.snapshot.bytes,
            lastChangedKeys = resident.delta.keys.size, lastServedFromBuild = built)
    }

    /** Forget the copy and delete its files; a scan still holding it keeps its mapping. */
    @Synchronized fun drop() {
        current?.delete()
        current = null
    }

    private fun build(modelVersion: String, dimension: Int, keepGoing: () -> Boolean): VisualCodeSnapshot? {
        if (!cleaned) {
            // Files of an earlier process are never valid: the stamp starts again.
            dir.listFiles()?.forEach { it.delete() }
            cleaned = true
        }
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create ${dir.name}")
        val stamp = store.rowStamp()
        val name = "snap-" + UUID.randomUUID()
        val codesFile = File(dir, "$name.codes")
        val namesFile = File(dir, "$name.names")
        val stride = VisualCodeSnapshot.stride(dimension)
        var count = 0
        var complete = false
        try {
            DataOutputStream(BufferedOutputStream(FileOutputStream(codesFile), 1 shl 16)).use { codes ->
                DataOutputStream(BufferedOutputStream(FileOutputStream(namesFile), 1 shl 16)).use { names ->
                    var after: VisualVectorCursor? = null
                    var nameOffset = 0L
                    while (true) {
                        if (!keepGoing()) return null
                        val page = store.processedCodePage(modelVersion, dimension, after, PAGE)
                        for (row in page) {
                            val media = row.media
                            val previous = after
                            check(previous == null || isAfter(row.cursor, previous)) { "Visual pages out of order" }
                            after = row.cursor
                            if ((count + 1L) * stride > Int.MAX_VALUE) return tooLarge("${count + 1} rows of $stride bytes")
                            val key = media.key.toByteArray(Charsets.UTF_8)
                            val revision = media.revision.toByteArray(Charsets.UTF_8)
                            var squared = 0L
                            for (c in row.codes) squared += (c * c).toLong()
                            val invalid = media.key.isBlank() || media.revision.isBlank() ||
                                (media.frameMs != null && media.frameMs < 0L) || row.codes.size != dimension
                            codes.write(row.codes, 0, dimension)
                            codes.writeFloat(row.scale)
                            codes.writeLong(squared)
                            codes.writeLong(media.frameMs ?: -1L)
                            codes.writeLong(nameOffset)
                            codes.writeInt(key.size)
                            codes.writeInt(revision.size)
                            codes.writeInt(if (invalid) VisualCodeSnapshot.INVALID else 0)
                            names.write(key)
                            names.write(revision)
                            nameOffset += key.size + revision.size
                            if (nameOffset > Int.MAX_VALUE) return tooLarge("$nameOffset bytes of names")
                            count++
                        }
                        if (page.size < PAGE) break
                    }
                }
            }
            val snapshot = VisualCodeSnapshot(modelVersion, dimension, count, stamp,
                map(codesFile), map(namesFile), listOf(codesFile, namesFile))
            complete = true
            return snapshot
        } finally {
            if (!complete) { codesFile.delete(); namesFile.delete() }
        }
    }

    /** One mapping holds at most 2 GB; above that the paged read serves (not expected below 2.6M rows). */
    private fun tooLarge(what: String): VisualCodeSnapshot? {
        stats = stats.copy(lastFailure = "build: too large to map: $what")
        return null
    }

    private fun map(file: File): ByteBuffer {
        if (file.length() == 0L) return ByteBuffer.allocate(0)
        return RandomAccessFile(file, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
    }

    /** For diagnostics: aggregate numbers and the last raw failure, no media identity. */
    data class Stats(
        val rows: Int = 0, val mappedBytes: Long = 0, val builds: Int = 0, val lastBuildMs: Long? = null,
        val lastChangedKeys: Int = 0, val lastServedFromBuild: Boolean = false, val lastFailure: String? = null
    )

    companion object {
        /** More changed keys than this read their rows again by building a new copy. */
        const val MAX_CHANGED = 4096
        private const val PAGE = 512

        @Volatile var stats = Stats()
            private set

        private fun isAfter(next: VisualVectorCursor, previous: VisualVectorCursor): Boolean {
            val byKey = next.mediaKey.compareTo(previous.mediaKey)
            return byKey > 0 || (byKey == 0 && (next.frameMs ?: -1L) > (previous.frameMs ?: -1L))
        }
    }
}

/**
 * #2322: a set of media keys that is asked about each row of the index, and answers without a new
 * String for each. [holds] must not keep the sequence it is given: the next row reuses it.
 */
interface VisualKeySet : Set<String> {
    fun holds(key: CharSequence): Boolean
}

/** #2322: what one scene query scans: the copy without [delta]'s keys, plus [delta]'s rows. */
class ResidentCodes(val snapshot: VisualCodeSnapshot, val delta: VisualRowDelta, val epoch: String) {
    val isEmpty: Boolean get() = snapshot.count == 0 && delta.rows.isEmpty()
}

/**
 * The mapped rows of [VisualCodeSnapshots], in (key, frame) order. Each row
 * is [dimension] code bytes, then scale (float), squared code norm (long),
 * frame (-1 for a photo), offset of its names, key length, revision length
 * and flags (ints), big-endian. Read-only and safe to share between threads:
 * every read is absolute or works on its own [codesView].
 */
class VisualCodeSnapshot internal constructor(
    val modelVersion: String,
    val dimension: Int,
    val count: Int,
    val stamp: VisualRowStamp,
    private val codes: ByteBuffer,
    private val names: ByteBuffer,
    private val files: List<File>
) {
    private val stride = stride(dimension)
    val bytes: Long get() = codes.capacity().toLong() + names.capacity()

    private fun base(i: Int) = i * stride + dimension
    fun scale(i: Int): Float = codes.getFloat(base(i))
    fun squared(i: Int): Long = codes.getLong(base(i) + 4)
    fun frame(i: Int): Long? = codes.getLong(base(i) + 12).takeUnless { it == -1L }
    fun invalid(i: Int): Boolean = codes.getInt(base(i) + 36) and INVALID != 0

    fun key(i: Int): String = name(codes.getLong(base(i) + 20).toInt(), codes.getInt(base(i) + 28))
    fun revision(i: Int): String {
        val b = base(i)
        return name(codes.getLong(b + 20).toInt() + codes.getInt(b + 28), codes.getInt(b + 32))
    }

    private fun name(offset: Int, length: Int): String {
        val bytes = ByteArray(length)
        val view = names.duplicate()
        view.position(offset)
        view.get(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    /** A view for bulk reads of one thread: position it at [codesOffset]. */
    fun codesView(): ByteBuffer = codes.duplicate()
    fun codesOffset(i: Int): Int = i * stride

    /** Row [i] as the store serves it, for the rows a query keeps. */
    fun code(i: Int, epoch: String): VisualVectorCode {
        val bytes = ByteArray(dimension)
        val view = codes.duplicate()
        view.position(codesOffset(i))
        view.get(bytes)
        val key = key(i)
        val frame = frame(i)
        return VisualVectorCode(VisualMedia(key, revision(i), frame), modelVersion, bytes, scale(i),
            VisualVectorCursor(epoch, modelVersion, key, frame))
    }

    /** First row whose key is not before [key] (rows of one key are adjacent). */
    private fun lowerBound(key: String, strict: Boolean): Int {
        var lo = 0
        var hi = count
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            val c = key(mid).compareTo(key)
            if (c < 0 || (strict && c == 0)) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** Rows whose key is in [keys]: by binary search when few, else one pass. */
    fun rowsOf(keys: Set<String>): BitSet {
        val out = BitSet(count)
        if (keys.isEmpty() || count == 0) return out
        if (keys is VisualKeySet) {
            val key = KeyBytes()
            for (i in 0 until count) if (keys.holds(key.read(i))) out.set(i)
        } else if (keys.size.toLong() * 24 < count) {
            for (key in keys) {
                val from = lowerBound(key, strict = false)
                val to = lowerBound(key, strict = true)
                if (to > from) out.set(from, to)
            }
        } else {
            for (i in 0 until count) if (key(i) in keys) out.set(i)
        }
        return out
    }

    /** The key of one row after another, in the same bytes. Keys are ASCII; another byte matches nothing. */
    private inner class KeyBytes : CharSequence {
        private val view = names.duplicate()
        private var bytes = ByteArray(128)
        override var length = 0
            private set

        fun read(i: Int): KeyBytes {
            val b = base(i)
            length = codes.getInt(b + 28)
            if (bytes.size < length) bytes = ByteArray(length)
            view.position(codes.getLong(b + 20).toInt())
            view.get(bytes, 0, length)
            return this
        }

        override fun get(index: Int): Char {
            if (index < 0 || index >= length) throw IndexOutOfBoundsException("$index of $length")
            return (bytes[index].toInt() and 0xff).toChar()
        }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = toString().subSequence(startIndex, endIndex)
        override fun toString(): String = String(bytes, 0, length, Charsets.UTF_8)
    }

    internal fun delete() {
        files.forEach { it.delete() }
    }

    companion object {
        internal const val INVALID = 1
        internal fun stride(dimension: Int) = dimension + 40
    }
}
