package nl.atlas.gallery

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * #505: the last published MediaStore catalogue, kept in app-private
 * no-backup storage so a cold start opens straight into the grid while the
 * background scan refreshes it. Never leaves the device (no-backup dir, not
 * in Android backup) and is deleted when media access is fully revoked.
 *
 * Compact binary: folder, volume, provider-version and URI-prefix strings are
 * interned once, so a 250k-item library is a few MB, not tens of MB.
 */
internal fun interface CacheReadDiagnostic {
    fun observe(stage: String, outcome: String, error: Throwable?)
}

// A diagnostic failure must never replace a cache fallback or original throw.
private fun CacheReadDiagnostic?.report(stage: String, outcome: String, error: Throwable? = null) {
    if (this == null) return
    try {
        observe(stage, outcome, error)
    } catch (_: Throwable) {
        // Best effort, including when the original failure was heap exhaustion.
    }
}

internal object GalleryInventoryCacheCodec {
    private const val MAGIC = 0x41544c43 // "ATLC"
    /** #602: v3 adds the MediaStore checkpoint; v2 files still decode without one. */
    private const val VERSION = 3
    private const val VERSION_WITHOUT_CHECKPOINT = 2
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
        for ((i, r) in items.withIndex()) {
            if ((i and 4095) == 0) checkActive()
            val uriPrefix = uriPrefixOf(r)
            data.writeLong(r.id)
            if (uriPrefix != null) {
                data.writeInt(table.getValue(uriPrefix))
            } else {
                data.writeInt(-1)
                data.writeUTF(r.uri)
            }
            data.writeUTF(r.name)
            data.writeInt(table.getValue(r.relativePath))
            data.writeLong(r.sizeBytes)
            data.writeLong(r.takenAtMillis)
            data.writeLong(r.durationMillis)
            data.writeLong(r.modifiedAtSeconds)
            data.writeInt(table.getValue(r.volumeName))
            data.writeInt(r.providerVersion?.let { table.getValue(it) } ?: -1)
            data.writeLong(r.generationModified)
            data.writeInt(r.widthPixels)
            data.writeInt(r.heightPixels)
            data.writeInt(r.orientationDegrees)
            data.writeByte((if (r.isVideo) 1 else 0) or
                (if (r.isFavorite) 2 else 0) or (if (r.favoriteKnown) 4 else 0))
            data.writeByte(r.dateSource.ordinal)
        }
        data.flush()
    }

    /** Returns null for any unknown, truncated or corrupt file. */
    fun decode(input: InputStream, checkActive: () -> Unit = {}): Snapshot? =
        decode(input, null, checkActive)

    fun decode(input: InputStream, diagnostic: CacheReadDiagnostic?,
               checkActive: () -> Unit = {}): Snapshot? = try {
        val data = DataInputStream(BufferedInputStream(input, 1 shl 16))
        val magic = data.readInt()
        val version = data.readInt()
        if (magic != MAGIC ||
            (version != VERSION && version != VERSION_WITHOUT_CHECKPOINT)) {
            diagnostic.report("decode", "invalid_header")
            null
        } else {
            val bits = data.readUnsignedByte()
            val grant = GalleryMediaGrant(bits and 1 != 0, bits and 2 != 0, bits and 4 != 0)
            val checkpoint = if (version == VERSION) readCheckpoint(data) else null
            val tableSize = data.readInt()
            require(tableSize in 0..MAX_ITEMS * 4)
            val table = Array(tableSize) { data.readUTF() }
            val count = data.readInt()
            require(count in 0..MAX_ITEMS)
            val sources = MediaDateSource.values()
            val items = ArrayList<MediaRecord>(count)
            for (i in 0 until count) {
                if ((i and 4095) == 0) checkActive()
                val id = data.readLong()
                val prefix = data.readInt()
                val uri = if (prefix >= 0) table[prefix] + "/" + id else data.readUTF()
                val name = data.readUTF()
                val folder = table[data.readInt()]
                val size = data.readLong()
                val taken = data.readLong()
                val duration = data.readLong()
                val modified = data.readLong()
                val volume = table[data.readInt()]
                val version = data.readInt().let { if (it >= 0) table[it] else null }
                val generation = data.readLong()
                val width = data.readInt()
                val height = data.readInt()
                val orientation = data.readInt()
                val flags = data.readUnsignedByte()
                val source = sources.getOrElse(data.readUnsignedByte()) { MediaDateSource.UNKNOWN }
                items.add(MediaRecord(
                    id = id, uri = uri, name = name, relativePath = folder,
                    sizeBytes = size, takenAtMillis = taken,
                    isVideo = flags and 1 != 0, durationMillis = duration,
                    modifiedAtSeconds = modified, volumeName = volume,
                    providerVersion = version, generationModified = generation,
                    widthPixels = width, heightPixels = height,
                    orientationDegrees = orientation,
                    isFavorite = flags and 2 != 0, favoriteKnown = flags and 4 != 0,
                    dateSource = source))
            }
            if (data.read() != -1) {
                diagnostic.report("decode", "trailing_bytes")
                null
            } else {
                val snapshot = Snapshot(grant, items, checkpoint)
                diagnostic.report("decode", "hit")
                snapshot
            }
        }
    } catch (cancelled: java.util.concurrent.CancellationException) {
        diagnostic.report("decode", "cancelled", cancelled)
        throw cancelled
    } catch (error: Exception) {
        diagnostic.report("decode", "decode_exception", error)
        null
    } catch (oom: OutOfMemoryError) {
        diagnostic.report("decode", "out_of_memory", oom)
        throw oom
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

    private fun readCheckpoint(data: DataInputStream): GalleryMediaCheckpoint? {
        val count = data.readInt()
        if (count == -1) return null
        require(count in 1..MAX_VOLUMES)
        val versions = LinkedHashMap<String, String?>()
        val generations = LinkedHashMap<String, Long?>()
        var anyGeneration = false
        for (i in 0 until count) {
            val volume = data.readUTF()
            val version = data.readUTF()
            val generation = data.readLong()
            require(volume.isNotEmpty() && version.isNotEmpty() && volume !in versions)
            versions[volume] = version
            if (generation >= 0L) { generations[volume] = generation; anyGeneration = true }
        }
        // All volumes carry a generation (API 30+) or none does (API 29).
        require(!anyGeneration || generations.size == versions.size)
        return GalleryMediaCheckpoint(versions, generations)
    }
}

/**
 * File wrapper: atomic replacement and serialized read/write/revoke IO.
 *
 * A revoked flag is set before acquiring the file lock, so an in-flight
 * encoder cannot publish after access loss. The lock protects both the
 * final rename and deletion (including the temporary file).
 */
internal class GalleryInventoryCacheFile private constructor(
    fileProvider: () -> File,
    private val openForRead: (File) -> InputStream
) {
    constructor(fileProvider: () -> File) : this(fileProvider, { it.inputStream() })
    constructor(file: File) : this({ file })
    // Test seam for the existing open/use/close boundary, not a second read.
    internal constructor(file: File, openForRead: (File) -> InputStream) :
        this({ file }, openForRead)

    /**
     * #435: resolved on first IO, never in the constructor. Reading
     * `noBackupFilesDir` checks (and may create) the directory, which is a
     * disk read on whichever thread builds this wrapper, usually Main.
     */
    private val file: File by lazy(fileProvider)
    private val fileLock = Any()
    private val revoked = AtomicBoolean(false)
    /** Guarded by [fileLock]: a [beginRestore] cleanup not yet done on disk. */
    private var pendingRestore = PendingRestore.NONE
    // Only the last successfully renamed snapshot may suppress a rewrite.
    // Guarded by fileLock; never treat an unverified cold read as persisted.
    private var persisted: GalleryInventoryCacheCodec.Snapshot? = null
    private var successfulWrites = 0L
    internal fun successfulWritesForTest(): Long = synchronized(fileLock) { successfulWrites }

    private enum class PendingRestore { NONE, TEMP_ONLY, FILE_AND_TEMP }

    fun read(checkActive: () -> Unit = {}): GalleryInventoryCacheCodec.Snapshot? =
        read(null, checkActive)

    fun read(diagnostic: CacheReadDiagnostic?,
             checkActive: () -> Unit = {}): GalleryInventoryCacheCodec.Snapshot? =
        synchronized(fileLock) {
            // These operations were outside the fallback catch before the
            // witness. Observe, but keep the original exception boundary.
            val unavailable = try {
                settleLocked()
                when {
                    revoked.get() -> "revoked"
                    !file.isFile -> "not_file"
                    else -> null
                }
            } catch (error: Throwable) {
                diagnostic.report("read", when (error) {
                    is java.util.concurrent.CancellationException -> "pre_open_cancelled"
                    is OutOfMemoryError -> "pre_open_out_of_memory"
                    else -> "pre_open_exception"
                }, error)
                throw error
            }
            if (unavailable != null) {
                diagnostic.report("read", unavailable)
                null
            } else try {
                var decodedOutcome = "not_observed"
                val decoder = diagnostic?.let { sink ->
                    CacheReadDiagnostic { stage, outcome, error ->
                        decodedOutcome = outcome
                        sink.report(stage, outcome, error)
                    }
                }
                val result = openForRead(file).use {
                    GalleryInventoryCacheCodec.decode(it, decoder, checkActive)
                }
                // Only report terminal success/null after close succeeded.
                diagnostic.report("read", decodedOutcome)
                result
            } catch (cancelled: java.util.concurrent.CancellationException) {
                diagnostic.report("read", "cancelled", cancelled)
                throw cancelled
            } catch (error: Exception) {
                diagnostic.report("read", "file_exception", error)
                null
            } catch (oom: OutOfMemoryError) {
                diagnostic.report("read", "out_of_memory", oom)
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
            if (revoked.get()) return
            val last = persisted
            if (last != null && !revoked.get() && file.isFile &&
                last.grant == grant && last.checkpoint == checkpoint && last.items == items) return
            val tmp = File(file.parentFile, file.name + ".tmp")
            try {
                tmp.outputStream().use {
                    GalleryInventoryCacheCodec.encode(it, grant, items, checkActive, checkpoint)
                }
                // Revocation can arrive during encode, even when cancellation
                // hasn't reached the writer. Never publish that late snapshot.
                checkActive()
                if (revoked.get()) {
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
        revoked.set(true)
        // Cannot clear here without waiting on the IO monitor; settle/delete
        // invalidate the persisted reference before any regranted write.
    }

    internal fun isInvalidatedForTest(): Boolean = revoked.get()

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
     * #435: the no-IO half of [restore], safe on Main. It decides now, under
     * the lock, what [restore] would delete and clears the revoked flag; the
     * deletion itself runs at the next [settle], [read], [write] or delete,
     * whichever comes first, so nothing can read or write the old bytes before
     * they are gone. The caller queues [settle] on an IO dispatcher.
     */
    fun beginRestore(current: GalleryMediaGrant) {
        synchronized(fileLock) {
            val clearFile = revoked.get() || !current.hasAny || current.selectionScoped
            pendingRestore = if (clearFile || pendingRestore == PendingRestore.FILE_AND_TEMP)
                PendingRestore.FILE_AND_TEMP else PendingRestore.TEMP_ONLY
            revoked.set(false)
        }
    }

    /** Runs the disk half of a [beginRestore], if one is still due. Blocking IO. */
    fun settle() {
        synchronized(fileLock) { settleLocked() }
    }

    private fun settleLocked() {
        val pending = pendingRestore
        if (pending == PendingRestore.NONE) return
        pendingRestore = PendingRestore.NONE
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
            if (revoked.get()) delete()
        }
    }

    fun delete() {
        synchronized(fileLock) {
            pendingRestore = PendingRestore.NONE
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
