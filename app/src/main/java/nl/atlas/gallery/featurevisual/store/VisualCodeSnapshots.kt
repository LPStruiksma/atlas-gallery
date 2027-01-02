package nl.atlas.gallery.featurevisual.store

import android.database.SQLException
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.BitSet
import java.util.Collections
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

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
 * rows: none, the rows of the keys it lists as changed, or any row. A query
 * takes the copy minus every key listed since the stamp, plus those keys'
 * current rows, read under the store's monitor in the same step as the
 * check that the query's epoch is active for this model
 * ([VisualIndexStore.changedSince]).
 *
 * The copy outlives the process: once its files are safely on disk, the
 * database names it, together with the last change it holds
 * ([VisualIndexStore.keepCopy]). The next process maps the same files; before
 * that, the first search after every start paged through the whole index again
 * (5.1 s of the first query on the owner's phone, 0.49.15).
 *
 * With more than [MAX_CHANGED] changed keys the copy is renewed: a new file
 * from the old one and the changed rows, without asking the database for the
 * others. The scan does so while it runs ([keepUp]), so that a query seldom
 * has to. Only a write that may change any row, or a list of changes that no
 * longer reaches back, makes a copy from the database itself. The scan does
 * that too (#2726): in 0.65.0 the first search waited 44.6 s for it.
 */
class VisualCodeSnapshots internal constructor(
    private val store: VisualIndexStore,
    private val dir: File
) {
    private var current: VisualCodeSnapshot? = null
    private var looked = false
    private val renewing = Any()
    /** The last copy could not be written: the scan does not try after every batch, the next search does. */
    @Volatile private var gaveUp = false
    /** Files being written, or written and not yet [current]: [sweep] leaves them alone. */
    private val writing: MutableSet<File> = Collections.synchronizedSet(HashSet())
    @Volatile private var keeping: Thread? = null
    /** Smaller in tests. */
    internal var maxChanged = MAX_CHANGED
    internal var renewAt = RENEW_AT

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
        val held = held()?.takeIf { it.modelVersion == modelVersion && it.dimension == dimension }
        if (held != null) {
            val delta = store.changedSince(held.stamp, epoch, modelVersion, maxChanged)
            if (delta != null) return ResidentCodes(held, delta, epoch).also { note(it, built = false) }
        }
        val made = held?.let { copyOf(Made.RENEWED) { renewed(it, epoch, keepGoing) } } ?: run {
            if (!keepGoing()) return null
            // Nothing can use the old one any more: its room goes to the new one.
            drop()
            copyOf(Made.BUILT) { build(modelVersion, dimension, keepGoing) }
        } ?: return null
        take(made)
        val delta = store.changedSince(made.stamp, epoch, modelVersion, maxChanged) ?: return null
        return ResidentCodes(made, delta, epoch).also { note(it, built = true) }
    }

    /**
     * For the scan, after every step: makes the copy where no usable one is, once the index holds
     * [renewAt] items, and renews it once as many rows changed, so that the next query finds nearly all
     * of them in it. Below that a query reads the rows itself in well under a second. A query is answered
     * from the old copy meanwhile, and without one it does not wait for this: it makes its own, and that
     * one stays. A failure is kept in [stats] and never ends the step that came before.
     */
    fun keepUp(epoch: String, modelVersion: String, keepGoing: () -> Boolean) = synchronized(renewing) {
        if (!gaveUp) try { kept(epoch, modelVersion, keepGoing) }
            catch (e: CancellationException) { throw e }
            catch (e: RuntimeException) { failed("keep up", e); gaveUp = true }
    }

    private fun kept(epoch: String, modelVersion: String, keepGoing: () -> Boolean) {
        val dimension = store.activeShape(epoch)?.takeIf { it.first == modelVersion }?.second ?: return
        val held = synchronized(this) { held() }
        val now = store.rowStamp()
        val usable = held?.takeIf {
            it.modelVersion == modelVersion && it.dimension == dimension && it.stamp.generation == now.generation
        }
        if (usable != null && now.seq - usable.stamp.seq < renewAt) return
        var before = usable
        val made = usable?.let { copyOf(Made.RENEWED) { renewed(it, epoch, keepGoing) } } ?: run {
            if (gaveUp || !keepGoing() || (store.progress(epoch)?.indexed ?: 0) < renewAt) return
            synchronized(this) {
                // A query made one meanwhile.
                if (current !== held) return
                if (held != null) drop()
            }
            before = null
            copyOf(Made.AHEAD) { build(modelVersion, dimension, keepGoing) }
        } ?: return
        synchronized(this) {
            // Another copy, or none (the index was deleted, or all of it was written anew), came first.
            if (current === before && store.rowStamp().generation == made.stamp.generation) take(made)
            else { made.delete(); writing.removeAll(made.files.toSet()) }
        }
    }

    private fun note(resident: ResidentCodes, built: Boolean) {
        stats = stats.copy(rows = resident.snapshot.count, mappedBytes = resident.snapshot.bytes,
            lastChangedKeys = resident.delta.keys.size, lastServedFromBuild = built)
    }

    /** Forget the copy and delete its files; a scan still holding it keeps its mapping. */
    @Synchronized fun drop() {
        current = null
        looked = true
        stats = stats.copy(rows = 0, mappedBytes = 0)
        sweep()
    }

    /** The copy of this process, or else the one an earlier process left. */
    private fun held(): VisualCodeSnapshot? {
        if (!looked) {
            looked = true
            current = try { reopened() } catch (e: IOException) { failed("reopen", e); null }
            sweep()
        }
        return current
    }

    private fun reopened(): VisualCodeSnapshot? {
        val kept = store.keptCopy()?.takeIf { it.name.startsWith(LAYOUT) } ?: return null
        val codes = File(dir, "${kept.name}.codes")
        val names = File(dir, "${kept.name}.names")
        val wanted = kept.rows.toLong() * VisualCodeSnapshot.stride(kept.dimension)
        if (codes.length() != wanted || names.length() != kept.namesBytes)
            throw IOException("${codes.length()} and ${names.length()} bytes, not $wanted and ${kept.namesBytes}")
        return VisualCodeSnapshot(kept.modelVersion, kept.dimension, kept.rows, kept.stamp,
            map(codes), map(names), kept.name, listOf(codes, names))
            .also { stats = stats.copy(rows = it.count, mappedBytes = it.bytes, reopened = stats.reopened + 1) }
    }

    /** Deletes every file that is not the current copy's: of an earlier process, or of an older copy. */
    private fun sweep() {
        val used = current?.files.orEmpty()
        dir.listFiles()?.forEach { if (it !in used && it !in writing) it.delete() }
    }

    /**
     * Queries read [made] from now on, and the database names it once its files are on disk. That takes
     * a while, and the query that made it does not wait. The files of the copy before it go only then,
     * so that there is always one to open again.
     */
    private fun take(made: VisualCodeSnapshot) {
        current = made
        gaveUp = false
        stats = stats.copy(rows = made.count, mappedBytes = made.bytes)
        writing.removeAll(made.files.toSet())
        keeping = Thread({
            try {
                made.sync()
                synchronized(this) { if (current === made && store.keepCopy(made.kept())) sweep() }
            } catch (e: IOException) { failed("keep", e) } catch (e: SQLException) { failed("keep", e) }
        }, "atlas-visual-copy").apply { isDaemon = true; start() }
    }

    /** For tests: until the last copy that was made is named, or was not. */
    internal fun awaitKept() { keeping?.join() }

    private fun failed(step: String, e: Exception) {
        stats = stats.copy(lastFailure = "$step: ${e::class.java.name}: ${e.message}")
    }

    /** How a copy came to be: [step] names it in a failure. */
    private enum class Made(val step: String) { BUILT("build"), AHEAD("ahead"), RENEWED("renew") }

    private inline fun copyOf(how: Made, make: () -> VisualCodeSnapshot?): VisualCodeSnapshot? {
        val started = System.nanoTime()
        val made = try { make() } catch (e: IOException) { failed(how.step, e); gaveUp = true; null } ?: return null
        val ms = (System.nanoTime() - started) / 1_000_000
        stats = when (how) {
            Made.BUILT -> stats.copy(builds = stats.builds + 1, lastBuildMs = ms)
            Made.AHEAD -> stats.copy(ahead = stats.ahead + 1, lastAheadMs = ms)
            Made.RENEWED -> stats.copy(renewals = stats.renewals + 1, lastRenewalMs = ms)
        }
        return made
    }

    /** All processed rows, read from the database. */
    private fun build(modelVersion: String, dimension: Int, keepGoing: () -> Boolean): VisualCodeSnapshot? =
        write(modelVersion, dimension, store.rowStamp()) { out ->
            var after: VisualVectorCursor? = null
            while (true) {
                if (!keepGoing()) return@write false
                val page = store.processedCodePage(modelVersion, dimension, after, PAGE)
                for (row in page) {
                    val previous = after
                    check(previous == null || isAfter(row.cursor, previous)) { "Visual pages out of order" }
                    after = row.cursor
                    out.add(row)
                }
                if (page.size < PAGE) return@write true
            }
            @Suppress("UNREACHABLE_CODE") true
        }

    /** [old] with the rows that changed since; null when the store can no longer tell which. */
    private fun renewed(old: VisualCodeSnapshot, epoch: String, keepGoing: () -> Boolean): VisualCodeSnapshot? {
        val delta = store.changedSince(old.stamp, epoch, old.modelVersion, VisualIndexStore.MAX_JOURNAL) ?: return null
        val changed = old.rowsOf(delta.keys)
        return write(old.modelVersion, old.dimension, delta.now) { out ->
            /** The rows of [old] from [from] to [to] that did not change. */
            fun unchanged(from: Int, to: Int): Boolean {
                var start = changed.nextClearBit(from)
                while (start < to) {
                    if (!keepGoing()) return false
                    val end = changed.nextSetBit(start).let { if (it < 0 || it > to) to else it }
                    val stop = minOf(end, start + COPY_ROWS)
                    out.add(old, start, stop)
                    start = changed.nextClearBit(stop)
                }
                return true
            }
            var next = 0
            for (row in delta.rows) {
                val at = old.lowerBound(row.media.key, strict = false)
                if (!unchanged(next, at)) return@write false
                next = at
                out.add(row)
            }
            unchanged(next, old.count)
        }
    }

    /** Null when [fill] says that it was stopped; nothing stays on disk then. */
    private inline fun write(modelVersion: String, dimension: Int, stamp: VisualRowStamp,
                             fill: (VisualCodeWriter) -> Boolean): VisualCodeSnapshot? {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create ${dir.name}")
        val name = LAYOUT + UUID.randomUUID()
        val files = listOf(File(dir, "$name.codes"), File(dir, "$name.names"))
        var complete = false
        writing += files
        try {
            val count = VisualCodeWriter(dimension, files[0], files[1]).use { out ->
                if (!fill(out)) return null
                out.count
            }
            return VisualCodeSnapshot(modelVersion, dimension, count, stamp, map(files[0]), map(files[1]), name, files)
                .also { complete = true }
        } finally {
            if (!complete) { files.forEach { it.delete() }; writing.removeAll(files.toSet()) }
        }
    }

    private fun map(file: File): ByteBuffer {
        if (file.length() == 0L) return ByteBuffer.allocate(0)
        return RandomAccessFile(file, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
    }

    /** For diagnostics: aggregate numbers and the last raw failure, no media identity. */
    data class Stats(
        val rows: Int = 0, val mappedBytes: Long = 0, val builds: Int = 0, val lastBuildMs: Long? = null,
        val lastChangedKeys: Int = 0, val lastServedFromBuild: Boolean = false, val lastFailure: String? = null,
        val reopened: Int = 0, val renewals: Int = 0, val lastRenewalMs: Long? = null,
        /** #2726: made by the scan before any search needed it. */
        val ahead: Int = 0, val lastAheadMs: Long? = null
    ) {
        /** Where the copy of a search came from that began at [before]: only a built one reads the whole index. */
        fun since(before: Stats): String = "resident copy of $rows rows " + when {
            builds > before.builds -> "built from the database in ${lastBuildMs ?: "?"} ms"
            ahead > before.ahead -> "made ahead by the scan in ${lastAheadMs ?: "?"} ms"
            renewals > before.renewals -> "renewed in ${lastRenewalMs ?: "?"} ms"
            reopened > before.reopened -> "opened again from its files"
            rows > 0 -> "was open"
            else -> "not used"
        } + (lastFailure?.takeIf { it != before.lastFailure }?.let { ", failure: $it" } ?: "")

        /** For the diagnostics: what this process did with the copy. */
        fun line(): String = "$rows rows, $mappedBytes bytes · made ahead by the scan ${times(ahead, lastAheadMs)}" +
            " · made while a search waited ${times(builds, lastBuildMs)} · renewed ${times(renewals, lastRenewalMs)}" +
            " · opened again ${reopened}x" + (lastFailure?.let { " · last failure: $it" } ?: "")

        private fun times(count: Int, lastMs: Long?) = "${count}x" + (lastMs?.let { " (last $it ms)" } ?: "")
    }

    companion object {
        /** More changed keys than this read their rows again by renewing the copy. */
        const val MAX_CHANGED = 4096
        /** Changed rows after which the scan renews the copy, before a query would have to. */
        const val RENEW_AT = 3072
        private const val PAGE = 512
        private const val COPY_ROWS = 8192
        /** Starts the file names; another number whenever the layout of the files changes. */
        private const val LAYOUT = "rows1-"

        @Volatile var stats = Stats()
            private set

        private fun isAfter(next: VisualVectorCursor, previous: VisualVectorCursor): Boolean {
            val byKey = next.mediaKey.compareTo(previous.mediaKey)
            return byKey > 0 || (byKey == 0 && (next.frameMs ?: -1L) > (previous.frameMs ?: -1L))
        }
    }
}

/** Writes the two files of a [VisualCodeSnapshot], row after row in (key, frame) order. */
private class VisualCodeWriter(private val dimension: Int, codesFile: File, namesFile: File) : java.io.Closeable {
    private val stride = VisualCodeSnapshot.stride(dimension)
    private val codes = DataOutputStream(BufferedOutputStream(FileOutputStream(codesFile), BUFFER))
    private val names = DataOutputStream(BufferedOutputStream(FileOutputStream(namesFile), BUFFER))
    private var namesBytes = 0L
    var count = 0
        private set

    fun add(row: VisualVectorCode) {
        val media = row.media
        val key = media.key.toByteArray(Charsets.UTF_8)
        val revision = media.revision.toByteArray(Charsets.UTF_8)
        var squared = 0L
        for (c in row.codes) squared += (c * c).toLong()
        val invalid = media.key.isBlank() || media.revision.isBlank() ||
            (media.frameMs != null && media.frameMs < 0L) || row.codes.size != dimension
        grow(1, key.size.toLong() + revision.size)
        codes.write(row.codes, 0, dimension)
        codes.writeFloat(row.scale)
        codes.writeLong(squared)
        codes.writeLong(media.frameMs ?: -1L)
        codes.writeLong(namesBytes - key.size - revision.size)
        codes.writeInt(key.size)
        codes.writeInt(revision.size)
        codes.writeInt(if (invalid) VisualCodeSnapshot.INVALID else 0)
        names.write(key)
        names.write(revision)
    }

    /** The rows [from] until [to] of [other] as they are; only where their names start moves. */
    fun add(other: VisualCodeSnapshot, from: Int, to: Int) {
        if (from >= to) return
        val first = other.namesStart(from)
        val moved = namesBytes - first
        grow(to - from, other.namesEnd(to - 1) - first)
        val rows = ByteArray(stride * minOf(ROWS, to - from))
        val fields = ByteBuffer.wrap(rows)
        var at = from
        while (at < to) {
            val n = minOf(ROWS, to - at)
            other.readRows(at, rows, n)
            for (i in 0 until n) {
                val place = i * stride + dimension + VisualCodeSnapshot.NAMES_AT
                fields.putLong(place, fields.getLong(place) + moved)
            }
            codes.write(rows, 0, n * stride)
            at += n
        }
        other.writeNames(first, other.namesEnd(to - 1), names)
    }

    /** One mapping holds at most 2 GB; above that the paged read serves (not expected below 2.6M rows). */
    private fun grow(rows: Int, bytes: Long) {
        if ((count.toLong() + rows) * stride > Int.MAX_VALUE) throw IOException("too large to map: ${count.toLong() + rows} rows of $stride bytes")
        if (namesBytes + bytes > Int.MAX_VALUE) throw IOException("too large to map: ${namesBytes + bytes} bytes of names")
        count += rows
        namesBytes += bytes
    }

    override fun close() { codes.use { names.close() } }

    private companion object {
        const val BUFFER = 1 shl 16
        const val ROWS = 64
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
    private val name: String,
    internal val files: List<File>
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

    internal fun namesStart(i: Int): Long = codes.getLong(base(i) + NAMES_AT)
    internal fun namesEnd(i: Int): Long = namesStart(i) + codes.getInt(base(i) + 28) + codes.getInt(base(i) + 32)

    /** [n] whole rows from [first] on, into [out]. */
    internal fun readRows(first: Int, out: ByteArray, n: Int) {
        val view = codes.duplicate()
        view.position(first * stride)
        view.get(out, 0, n * stride)
    }

    internal fun writeNames(from: Long, to: Long, out: OutputStream) {
        val view = names.duplicate()
        view.position(from.toInt())
        val bytes = ByteArray(minOf(1 shl 16, (to - from).toInt()))
        var left = (to - from).toInt()
        while (left > 0) {
            val n = minOf(left, bytes.size)
            view.get(bytes, 0, n)
            out.write(bytes, 0, n)
            left -= n
        }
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
    internal fun lowerBound(key: String, strict: Boolean): Int {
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

    /** Returns when both files are on disk, whatever happens to the phone after that. */
    internal fun sync() = files.forEach { file -> RandomAccessFile(file, "rw").use { it.fd.sync() } }

    internal fun kept() = KeptVisualCopy(name, modelVersion, dimension, count, names.capacity().toLong(), stamp)

    companion object {
        internal const val INVALID = 1
        /** Where in the fields after the codes the place of the names stands. */
        internal const val NAMES_AT = 20
        internal fun stride(dimension: Int) = dimension + 40
    }
}
