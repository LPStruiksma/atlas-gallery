package nl.atlas.gallery

import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.stream.IntStream

/**
 * #505: the last published MediaStore catalogue, kept in app-private
 * no-backup storage so a cold start opens straight into the grid while the
 * background scan refreshes it. Never leaves the device (no-backup dir, not
 * in Android backup) and is deleted when media access is fully revoked.
 *
 * Compact binary: folder, volume, provider-version and URI-prefix strings are
 * interned once, so a 250k-item library is a few MB, not tens of MB.
 *
 * #603: the rows are in parts that say how long they are, so that all cores read them at once.
 */
internal object GalleryInventoryCacheCodec {
    private const val MAGIC = 0x41544c43 // "ATLC"
    private const val VERSION = 4
    /** #602: v3 added the MediaStore checkpoint. Its rows, and those of v2, follow each other in one part. */
    private const val VERSION_IN_ONE_PART = 3
    private const val VERSION_WITHOUT_CHECKPOINT = 2
    private const val PART_ROWS = 8192
    // Upper bound well above any phone library; rejects a corrupt count early.
    private const val MAX_ITEMS = 5_000_000
    private const val MAX_VOLUMES = 64

    data class Snapshot(
        val grant: GalleryMediaGrant, val items: List<MediaRecord>,
        /**
         * #602: the provider versions and generations [items] were published
         * at, so a cold start can resume with a delta. Null for a v2 file or a
         * publication without one; the cold start then runs the full scan.
         */
        val checkpoint: GalleryMediaCheckpoint? = null
    )

    fun encode(out: OutputStream, grant: GalleryMediaGrant, items: List<MediaRecord>,
               checkActive: () -> Unit = {}, checkpoint: GalleryMediaCheckpoint? = null) {
        val data = DataOutputStream(BufferedOutputStream(out, 1 shl 16))
        val table = LinkedHashMap<String, Int>()
        fun intern(value: String): Int = table.getOrPut(value) { table.size }
        fun uriPrefixOf(r: MediaRecord): String? {
            val idSuffix = "/" + r.id
            return if (r.uri.endsWith(idSuffix)) r.uri.dropLast(idSuffix.length) else null
        }
        // Pass 1 builds the shared string table so pass 2 can stream rows.
        for ((i, r) in items.withIndex()) {
            if ((i and 4095) == 0) checkActive()
            uriPrefixOf(r)?.let { intern(it) }
            intern(r.relativePath)
            intern(r.volumeName)
            r.providerVersion?.let { intern(it) }
        }
        data.writeInt(MAGIC)
        data.writeInt(VERSION)
        data.writeByte((if (grant.images) 1 else 0) or
            (if (grant.videos) 2 else 0) or (if (grant.selected) 4 else 0))
        writeCheckpoint(data, checkpoint)
        data.writeInt(table.size)
        for (key in table.keys) data.writeUTF(key)
        data.writeInt(items.size)
        val part = ByteArrayOutputStream(1 shl 20)
        for (from in items.indices step PART_ROWS) {
            checkActive()
            part.reset()
            DataOutputStream(part).let { rows ->
                for (i in from until minOf(from + PART_ROWS, items.size)) {
                    val r = items[i]
                    val uriPrefix = uriPrefixOf(r)
                    rows.writeLong(r.id)
                    if (uriPrefix != null) {
                        rows.writeInt(table.getValue(uriPrefix))
                    } else {
                        rows.writeInt(-1)
                        rows.writeUTF(r.uri)
                    }
                    rows.writeUTF(r.name)
                    rows.writeInt(table.getValue(r.relativePath))
                    rows.writeLong(r.sizeBytes)
                    rows.writeLong(r.takenAtMillis)
                    rows.writeLong(r.durationMillis)
                    rows.writeLong(r.modifiedAtSeconds)
                    rows.writeInt(table.getValue(r.volumeName))
                    rows.writeInt(r.providerVersion?.let { table.getValue(it) } ?: -1)
                    rows.writeLong(r.generationModified)
                    rows.writeInt(r.widthPixels)
                    rows.writeInt(r.heightPixels)
                    rows.writeInt(r.orientationDegrees)
                    rows.writeByte((if (r.isVideo) 1 else 0) or
                        (if (r.isFavorite) 2 else 0) or (if (r.favoriteKnown) 4 else 0))
                    rows.writeByte(r.dateSource.ordinal)
                }
            }
            data.writeInt(part.size())
            part.writeTo(data)
        }
        data.flush()
    }

    /** Returns null for any unknown, truncated or corrupt file. */
    fun decode(input: InputStream, checkActive: () -> Unit = {}): Snapshot? {
        val bytes = input.readBytes()
        return decode(CacheBytes(bytes.size.toLong()) { at, into, offset, count ->
            System.arraycopy(bytes, at.toInt(), into, offset, count)
        }, checkActive)
    }

    fun decode(file: File, checkActive: () -> Unit = {}): Snapshot? =
        FileChannel.open(file.toPath()).use { channel ->
            decode(CacheBytes(channel.size()) { at, into, offset, count ->
                val to = ByteBuffer.wrap(into, offset, count)
                while (to.hasRemaining()) {
                    if (channel.read(to, at + to.position() - offset) < 0) throw EOFException("the file became shorter")
                }
            }, checkActive)
        }

    private fun decode(bytes: CacheBytes, checkActive: () -> Unit): Snapshot? = try {
        bytes.read(0L, bytes.size) { data ->
            val magic = data.int()
            val version = data.int()
            if (magic != MAGIC || version !in VERSION_WITHOUT_CHECKPOINT..VERSION) return@read null
            val bits = data.byte()
            val grant = GalleryMediaGrant(bits and 1 != 0, bits and 2 != 0, bits and 4 != 0)
            val checkpoint = if (version != VERSION_WITHOUT_CHECKPOINT) readCheckpoint(data) else null
            val tableSize = data.int()
            require(tableSize in 0..MAX_ITEMS * 4)
            val table = Array(tableSize) { data.text() }
            val count = data.int()
            require(count in 0..MAX_ITEMS)
            val rows = Rows(table, count)
            if (version != VERSION) {
                rows.read(data, 0, count, checkActive)
                require(data.position == bytes.size)
            } else {
                val parts = (count + PART_ROWS - 1) / PART_ROWS
                val starts = LongArray(parts + 1)
                var at = data.position
                for (part in 0 until parts) {
                    val length = bytes.read(at, at + 4) { it.int() }
                    require(length > 0)
                    starts[part] = at + 4
                    at += 4 + length
                }
                require(at == bytes.size)
                starts[parts] = at + 4
                IntStream.range(0, parts).parallel().forEach { part ->
                    val end = starts[part + 1] - 4
                    bytes.read(starts[part], end) {
                        rows.read(it, part * PART_ROWS, minOf(count, (part + 1) * PART_ROWS), checkActive)
                        require(it.position == end)
                    }
                }
            }
            Snapshot(grant, rows.done(), checkpoint)
        }
    } catch (cancelled: java.util.concurrent.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private class Rows(private val table: Array<String>, count: Int) {
        private val records = arrayOfNulls<MediaRecord>(count)
        private val sources = MediaDateSource.values()
        /** The start that a row's address shares with others; empty when it cannot, null when not asked for yet. */
        private val shared = arrayOfNulls<String>(table.size)

        private fun address(prefix: Int, id: Long): String {
            val start = shared[prefix] ?: MediaUriPrefixes.shared(table[prefix] + "/").orEmpty().also { shared[prefix] = it }
            return if (start.isNotEmpty() && id >= 0) start else table[prefix] + "/" + id
        }

        fun read(data: CacheReader, from: Int, until: Int, checkActive: () -> Unit) {
            for (i in from until until) {
                if ((i and 4095) == 0) checkActive()
                val id = data.long()
                val prefix = data.int()
                val uri = if (prefix >= 0) address(prefix, id) else data.text()
                val name = data.text()
                val folder = table[data.int()]
                val size = data.long()
                val taken = data.long()
                val duration = data.long()
                val modified = data.long()
                val volume = table[data.int()]
                val version = data.int().let { if (it >= 0) table[it] else null }
                val generation = data.long()
                val width = data.int()
                val height = data.int()
                val orientation = data.int()
                val flags = data.byte()
                val source = sources.getOrElse(data.byte()) { MediaDateSource.UNKNOWN }
                records[i] = MediaRecord(
                    id = id, uri = uri, name = name, relativePath = folder,
                    sizeBytes = size, takenAtMillis = taken,
                    isVideo = flags and 1 != 0, durationMillis = duration,
                    modifiedAtSeconds = modified, volumeName = volume,
                    providerVersion = version, generationModified = generation,
                    widthPixels = width, heightPixels = height,
                    orientationDegrees = orientation,
                    isFavorite = flags and 2 != 0, favoriteKnown = flags and 4 != 0,
                    dateSource = source)
            }
        }

        @Suppress("UNCHECKED_CAST")
        fun done(): List<MediaRecord> = (records as Array<MediaRecord>).asList()
    }

    /** -1 = no checkpoint. Then per volume: name, version, generation (-1 = none). */
    private fun writeCheckpoint(data: DataOutputStream, checkpoint: GalleryMediaCheckpoint?) {
        val usable = checkpoint?.takeIf {
            it.versions.isNotEmpty() && it.versions.size <= MAX_VOLUMES &&
                it.versions.values.all { v -> !v.isNullOrEmpty() } &&
                (it.generations.isEmpty() || it.generations.keys == it.versions.keys)
        }
        if (usable == null) { data.writeInt(-1); return }
        data.writeInt(usable.versions.size)
        for ((volume, version) in usable.versions) {
            data.writeUTF(volume)
            data.writeUTF(version!!)
            data.writeLong(usable.generations[volume] ?: -1L)
        }
    }

    private fun readCheckpoint(data: CacheReader): GalleryMediaCheckpoint? {
        val count = data.int()
        if (count == -1) return null
        require(count in 1..MAX_VOLUMES)
        val versions = LinkedHashMap<String, String?>()
        val generations = LinkedHashMap<String, Long?>()
        var anyGeneration = false
        for (i in 0 until count) {
            val volume = data.text()
            val version = data.text()
            val generation = data.long()
            require(volume.isNotEmpty() && version.isNotEmpty() && volume !in versions)
            versions[volume] = version
            if (generation >= 0L) { generations[volume] = generation; anyGeneration = true }
        }
        // All volumes carry a generation (API 30+) or none does (API 29).
        require(!anyGeneration || generations.size == versions.size)
        return GalleryMediaCheckpoint(versions, generations)
    }
}

/** The bytes of a kept library, read at several places at once; [copy] takes them from wherever they are. */
private class CacheBytes(val size: Long, private val copy: (at: Long, into: ByteArray, offset: Int, count: Int) -> Unit) {
    private val buffers = ConcurrentLinkedQueue<ByteArray>()

    fun <T> read(from: Long, until: Long, block: (CacheReader) -> T): T {
        if (until > size) throw EOFException("$until of $size bytes")
        val buffer = buffers.poll() ?: ByteArray(CacheReader.BUFFER)
        return block(CacheReader(buffer, from, until, copy)).also { buffers.add(buffer) }
    }
}

/** What DataInputStream reads, out of an array. */
private class CacheReader(
    private val buffer: ByteArray, private var start: Long, private val until: Long,
    private val copy: (at: Long, into: ByteArray, offset: Int, count: Int) -> Unit
) {
    private var at = 0
    private var filled = 0
    val position: Long get() = start + at

    private fun need(count: Int) {
        if (filled - at >= count) return
        val left = filled - at
        System.arraycopy(buffer, at, buffer, 0, left)
        start += at
        at = 0
        val more = minOf((buffer.size - left).toLong(), until - start - left).toInt()
        if (left + more < count) throw EOFException("$count bytes at $start of $until")
        copy(start + left, buffer, left, more)
        filled = left + more
    }

    fun byte(): Int { need(1); return buffer[at++].toInt() and 0xFF }

    fun int(): Int {
        need(4)
        return intAt(at).also { at += 4 }
    }

    fun long(): Long {
        need(8)
        val value = (intAt(at).toLong() shl 32) or (intAt(at + 4).toLong() and 0xFFFFFFFFL)
        at += 8
        return value
    }

    private fun intAt(i: Int) = (buffer[i].toInt() shl 24) or ((buffer[i + 1].toInt() and 0xFF) shl 16) or
        ((buffer[i + 2].toInt() and 0xFF) shl 8) or (buffer[i + 3].toInt() and 0xFF)

    /** As DataOutputStream.writeUTF wrote it. Nearly every name is plain ASCII, which is one copy. */
    fun text(): String {
        need(2)
        val length = ((buffer[at].toInt() and 0xFF) shl 8) or (buffer[at + 1].toInt() and 0xFF)
        need(2 + length)
        val from = at + 2
        at = from + length
        for (i in from until at) if (buffer[i] < 0)
            return DataInputStream(ByteArrayInputStream(buffer, from - 2, 2 + length)).readUTF()
        return String(buffer, from, length, Charsets.ISO_8859_1)
    }

    /** More than the longest text. */
    companion object { const val BUFFER = 1 shl 17 }
}

/**
 * File wrapper: atomic replacement and serialized read/write/revoke IO.
 *
 * A revoked flag is set before acquiring the file lock, so an in-flight
 * encoder cannot publish after access loss. The lock protects both the
 * final rename and deletion (including the temporary file).
 */
internal class GalleryInventoryCacheFile(fileProvider: () -> File) {
    constructor(file: File) : this({ file })

    /**
     * #435: resolved on first IO, never in the constructor. Reading
     * `noBackupFilesDir` checks (and may create) the directory, which is a
     * disk read on whichever thread builds this wrapper, usually Main.
     */
    private val file: File by lazy(fileProvider)
    private val fileLock = Any()

    /**
     * What Main may change while [fileLock] is held for a whole read or write of the file:
     * whether access is [revoked], how often that happened ([times]), and the cleanup of a
     * [beginRestore] that is not done on disk yet ([pending]).
     */
    private class Access(val revoked: Boolean, val times: Int, val pending: PendingRestore)
    private val access = java.util.concurrent.atomic.AtomicReference(Access(false, 0, PendingRestore.NONE))
    private val revoked: Boolean get() = access.get().revoked
    // Only the last successfully renamed snapshot may suppress a rewrite.
    // Guarded by fileLock; never treat an unverified cold read as persisted.
    private var persisted: GalleryInventoryCacheCodec.Snapshot? = null
    private var successfulWrites = 0L
    internal fun successfulWritesForTest(): Long = synchronized(fileLock) { successfulWrites }

    private enum class PendingRestore { NONE, TEMP_ONLY, FILE_AND_TEMP }

    fun read(checkActive: () -> Unit = {}): GalleryInventoryCacheCodec.Snapshot? =
        synchronized(fileLock) {
            settleLocked()
            if (revoked || !file.isFile) null
            else try {
                GalleryInventoryCacheCodec.decode(file, checkActive)
            } catch (cancelled: java.util.concurrent.CancellationException) {
                throw cancelled
            } catch (_: Exception) { null
            } catch (_: OutOfMemoryError) {
                // #41: the phone ran out of heap in decode twice in one day.
                // The cache is an optimisation: without it the scan fills the
                // screen. The half-built list is unreachable from here on.
                android.util.Log.w("ATLAS_SCAN", "event=cache_read_out_of_memory")
                null
            }
        }

    fun write(grant: GalleryMediaGrant, items: List<MediaRecord>,
              checkpoint: GalleryMediaCheckpoint? = null, checkActive: () -> Unit = {}) {
        synchronized(fileLock) {
            settleLocked()
            val before = access.get()
            if (before.revoked) return
            val last = persisted
            if (last != null && !revoked && file.isFile &&
                last.grant == grant && last.checkpoint == checkpoint && last.items == items) return
            val tmp = File(file.parentFile, file.name + ".tmp")
            try {
                tmp.outputStream().use {
                    GalleryInventoryCacheCodec.encode(it, grant, items, checkActive, checkpoint)
                }
                // Revocation can arrive during encode, even when cancellation
                // hasn't reached the writer. Never publish that late snapshot,
                // not even when access has been given again since.
                checkActive()
                if (access.get().times != before.times) {
                    tmp.delete()
                    return
                }
                if (tmp.renameTo(file)) {
                    persisted = GalleryInventoryCacheCodec.Snapshot(grant, items, checkpoint)
                    successfulWrites++
                } else tmp.delete()
            } catch (e: Exception) {
                tmp.delete()
                if (e is java.util.concurrent.CancellationException) throw e
            }
            catch (_: OutOfMemoryError) {
                // #41: a cache that cannot be written is skipped, never fatal;
                // the previous cache file stays as it was.
                tmp.delete()
                android.util.Log.w("ATLAS_SCAN", "event=cache_write_out_of_memory")
            }
        }
    }

    /**
     * Invalidate synchronously, before the caller queues deletion on IO.
     * Once this returns, any writer still encoding will skip the rename.
     */
    fun invalidate() {
        access.updateAndGet { Access(true, it.times + 1, it.pending) }
        // Cannot clear here without waiting on the IO monitor; settle/delete
        // invalidate the persisted reference before any regranted write.
    }

    internal fun isInvalidatedForTest(): Boolean = revoked

    fun revoke() {
        invalidate()
        delete()
    }

    /**
     * Regranted access may write fresh cache bytes after the old generation
     * drains. Bytes from a revoked generation, and any selected-photos cache
     * (the selection itself may have changed under the same flags), are
     * cleared first.
     *
     * #284: a full-library refresh under an unrevoked grant keeps the current
     * file. Every cold start runs this refresh; deleting here left no
     * trusted inventory on disk until the new scan finished and its write
     * landed, so a process killed in that window (a long scan on a large
     * library) could not resume People scanning in the background. Readers
     * still check the stored grant ([cachedFaceInventory] exactly,
     * [mayShowCachedGalleryInventory] by scope), and the scan overwrites it.
     */
    fun restore(current: GalleryMediaGrant) {
        beginRestore(current)
        settle()
    }

    /**
     * #435: the no-IO half of [restore], safe on Main. It decides now what
     * [restore] would delete and clears the revoked flag; the
     * deletion itself runs at the next [settle], [read], [write] or delete,
     * whichever comes first, so nothing can read or write the old bytes before
     * they are gone. The caller queues [settle] on an IO dispatcher.
     *
     * #603: and it waits for nobody. Every start of Atlas comes here while the
     * kept library is being read, and Main used to wait until all of it was.
     */
    fun beginRestore(current: GalleryMediaGrant) {
        access.updateAndGet {
            val clearFile = it.revoked || !current.hasAny || current.selectionScoped
            Access(false, it.times, if (clearFile || it.pending == PendingRestore.FILE_AND_TEMP)
                PendingRestore.FILE_AND_TEMP else PendingRestore.TEMP_ONLY)
        }
    }

    /** Runs the disk half of a [beginRestore], if one is still due. Blocking IO. */
    fun settle() {
        synchronized(fileLock) { settleLocked() }
    }

    private fun settleLocked() {
        val pending = access.getAndUpdate { Access(it.revoked, it.times, PendingRestore.NONE) }.pending
        if (pending == PendingRestore.NONE) return
        if (pending == PendingRestore.FILE_AND_TEMP) {
            persisted = null
            file.delete()
        }
        File(file.parentFile, file.name + ".tmp").delete()
    }

    /**
     * Deferred cleanup from a revoke must not erase a newer grant's cache.
     * The check and deletion share the write/restore monitor.
     */
    fun deleteIfRevoked() {
        synchronized(fileLock) {
            settleLocked()
            if (revoked) delete()
        }
    }

    fun delete() {
        synchronized(fileLock) {
            access.updateAndGet { Access(it.revoked, it.times, PendingRestore.NONE) }
            persisted = null
            file.delete()
            File(file.parentFile, file.name + ".tmp").delete()
        }
    }
}

/**
 * The cached catalogue may only fill the very first, still-empty publication:
 * never over a real scan result, never after revocation, never without a live
 * grant, and only when it was written under the same kind of access (a
 * selected-photos cache is not shown after the user switched to full access,
 * or the other way round; the scan fills that case in seconds).
 */
internal fun mayShowCachedGalleryInventory(
    current: GalleryPublishedInventory,
    liveGrant: GalleryMediaGrant,
    accessRevoked: Boolean,
    cachedGrant: GalleryMediaGrant
): Boolean = !accessRevoked && liveGrant.hasAny && current.observedGrant == null &&
    current.items.isEmpty() && cachedGrant.hasAny &&
    cachedGrant.selectionScoped == liveGrant.selectionScoped
