package nl.atlas.gallery.featuremedia

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import nl.atlas.gallery.MediaRecord
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * #555: ATLAS's own disk cache of micro thumbnails (Samsung T2, parity research option a).
 *
 * - One small JPEG per photo revision. The file name is a hash of the
 *   revision key ([microThumbnailDiskKey]), so an edited, rotated or
 *   re-indexed photo gets a new file automatically; there is no persistent index (the
 *   file existing is the hit), like Samsung's own cache.
 * - 256 subfolders keep directories small for a 250k-photo library.
 * - Writes go to a temp file and are renamed, so a reader never sees half a
 *   thumbnail.
 * - A size budget: [bytesUsed] tracks the folder size once [scan] has run.
 *   What to delete at the budget is the warmer's call: first the copies of
 *   photos that are gone ([retainOnly]), then by capture age ([fillMicroStore]).
 * - A thumbnail made for the screen is kept a little past the budget
 *   ([keepsBrowsed], #2323), so the same scroll never has to make it twice.
 *
 * The folder is app-private (no other app can read it). Keys are not
 * permission: callers only ask for photos in the current authorized
 * inventory, and the whole folder is deleted when full access ends
 * ([MicroThumbnails.applyGrant]).
 */
internal class MicroThumbnailStore(
    val root: File, budgetBytes: Long, budgetPending: Boolean = false
) {
    @Volatile var budgetBytes: Long = budgetBytes
        private set
    private val budgetRefined = CompletableDeferred<Unit>().apply {
        if (!budgetPending) complete(Unit)
    }
    val budgetReady: Boolean get() = budgetRefined.isCompleted

    /** Warmer waits off the critical lane; no eviction at a provisional limit. */
    suspend fun awaitBudget() { budgetRefined.await() }

    fun updateBudget(newBudgetBytes: Long) {
        require(newBudgetBytes > 0L)
        budgetBytes = newBudgetBytes
        budgetRefined.complete(Unit)
    }

    private val used = AtomicLong(-1L)

    /** Folder size in bytes, or -1 until [scan] has run. */
    val bytesUsed: Long get() = used.get()

    /** Optional JVM fixture counters, at the operations rather than the call sites. */
    internal data class Costs(
        var hashes: Int = 0, var probes: Int = 0, var directoryProbes: Int = 0,
        var listings: Int = 0, var entries: Int = 0, var writes: Int = 0, var marks: Int = 0
    )
    var costs: Costs? = null

    // Catalogue only. The paged worker never builds a second in-memory catalogue.
    // Record equality includes every component of the durable key. Bound old revisions
    // even when a publication is interrupted or only a prefix is visited.
    // Share the filename from the budget walk with the catalogue. On replacement
    // or deletion the shard map remains authoritative, even for an old Revision.
    private class Revision(val shard: Shard, val name: String, val bytes: Long)
    private val revisions = LinkedHashMap<MediaRecord, Revision>(16, 0.75f, true)
    private var revisionLimit = 0
    private class Shard(val folder: File) {
        var sizes = HashMap<String, Revision>()
        var bytes = 0L
        var stamp = -1L
    }
    private val shards = Array(256) { Shard(File(root, it.toString(16).padStart(2, '0'))) }

    // A normal mtime can repeat on an immediate unlink. Mark verified directories
    // with an old time so even a same-tick external deletion changes it. Never mark
    // over a change already pending when a browsing write starts.
    private fun Shard.mark() {
        costs?.apply { marks++ }
        stamp = if (folder.setLastModified(VERIFIED_TIME)) VERIFIED_TIME else -1L
    }

    private fun File.directoryTime(): Long {
        costs?.apply { directoryProbes++ }
        return lastModified()
    }

    private fun File.listEntries(): Array<File>? {
        val files = listFiles()
        costs?.apply { listings++; entries += files?.size ?: 0 }
        return files
    }

    private fun File.storedLength(): Long? {
        costs?.apply { probes++ }
        if (!isFile) return null
        costs?.apply { probes++ }
        return length()
    }

    private fun shard(name: String) = shards[name.substring(0, 2).toInt(16)]

    // Mark before listing so an unlink during enumeration remains visible next pass.
    // Replace the previous map only after a successful listing.
    private fun Shard.refresh(time: Long): Boolean {
        val next = HashMap<String, Revision>()
        var total = 0L
        if (time == 0L) costs?.apply { directoryProbes++ }
        if (time == 0L && !folder.exists()) {
            stamp = 0L
        } else {
            mark()
            val files = folder.listEntries()
            if (files == null) {
                stamp = -1L
                return false
            }
            for (file in files) {
                if (!file.name.endsWith(".jpg")) continue
                val length = file.storedLength() ?: continue
                next[file.name] = Revision(this, file.name, length)
                total += length
            }
        }
        sizes = next
        bytes = total
        return true
    }

    /** Reuse the initial budget walk. Commit only complete shards, one lock at a time. */
    suspend fun prepareCatalog(count: Int, goOn: suspend () -> Boolean = { true }): Boolean {
        synchronized(this) {
            revisionLimit = count * 2
            while (revisions.size > revisionLimit) revisions.remove(revisions.keys.first())
        }
        for (part in shards) {
            coroutineContext.ensureActive()
            if (!goOn()) return false
            synchronized(this) {
                val time = part.folder.directoryTime()
                if (part.stamp != time && !part.refresh(time)) return false
            }
        }
        coroutineContext.ensureActive()
        synchronized(this) { used.set(shards.sumOf { it.bytes }) }
        return true
    }

    /** Null for unknown revisions, zero for a missing copy. No negative disk cache for readers. */
    @Synchronized fun verifiedSize(media: MediaRecord): Long? {
        val revision = revisions[media] ?: run {
            val key = microThumbnailDiskKey(media) ?: return null
            costs?.apply { hashes++ }
            val hash = sha1Hex(key)
            val part = shard(hash)
            val name = hash.substring(2) + ".jpg"
            (part.sizes[name] ?: Revision(part, name, 0L)).also {
                if (revisionLimit > 0) {
                    revisions[media] = it
                    if (revisions.size > revisionLimit) revisions.remove(revisions.keys.first())
                }
            }
        }
        return revision.shard.sizes[revision.name]?.bytes ?: 0L
    }

    fun fileFor(diskKey: String): File {
        costs?.apply { hashes++ }
        val hash = sha1Hex(diskKey)
        return File(File(root, hash.substring(0, 2)), hash.substring(2) + ".jpg")
    }

    fun contains(diskKey: String): Boolean = fileFor(diskKey).isFile.also { costs?.apply { probes++ } }

    /** Bytes of the stored copy, 0 when there is none. */
    fun sizeOf(diskKey: String): Long = fileFor(diskKey).length().also { costs?.apply { probes++ } }

    /** The stored bytes, or null. */
    fun read(diskKey: String): ByteArray? = try {
        fileFor(diskKey).readBytes()
    } catch (e: FileNotFoundException) {
        null
    }

    @Synchronized fun write(diskKey: String, bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val target = fileFor(diskKey)
        val folder = target.parentFile ?: return false
        val part = shard(folder.name)
        val tracked = part.stamp >= 0L && part.stamp == folder.directoryTime()
        costs?.apply { writes++; directoryProbes++ }
        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) return false
        val temp = File(folder, "${target.name}.${Thread.currentThread().id}.tmp")
        return try {
            temp.writeBytes(bytes)
            val previous = target.storedLength() ?: 0L
            if (!temp.renameTo(target)) {
                temp.delete()
                false
            } else {
                if (part.stamp >= 0L || revisionLimit > 0) {
                    val copy = Revision(part, target.name, bytes.size.toLong())
                    part.bytes += copy.bytes - (part.sizes.put(copy.name, copy)?.bytes ?: 0L)
                    if (tracked) part.mark()
                }
                used.getAndUpdate { if (it < 0L) it else it + bytes.size - previous }
                true
            }
        } catch (e: java.io.IOException) {
            temp.delete()
            false
        }
    }

    /** Drops one entry, e.g. a file that no longer decodes. */
    fun remove(diskKey: String) {
        removeFile(fileFor(diskKey))
    }

    @Synchronized fun removeFile(file: File): Boolean {
        val part = file.parentFile?.name?.toIntOrNull(16)?.let { shards.getOrNull(it) }
        val tracked = part != null && part.stamp >= 0L && part.stamp == part.folder.directoryTime()
        val length = file.storedLength() ?: 0L
        if (!file.delete()) return false
        freed(length)
        if (part != null) {
            part.bytes -= part.sizes.remove(file.name)?.bytes ?: 0L
            if (tracked) part.mark()
        }
        return true
    }

    private fun freed(bytes: Long) {
        used.getAndUpdate { if (it < 0L) it else (it - bytes).coerceAtLeast(0L) }
    }

    /** True once the folder is known to be at or over the budget. */
    fun full(): Boolean {
        val bytes = used.get()
        return bytes >= 0L && bytes >= budgetBytes
    }

    /**
     * Whether a thumbnail made while the user looks at the photo may still be stored:
     * up to a sixteenth past the budget (#2323). A full store used to drop it, so every
     * fling through the same photos made them all again. The warmer leaves that reserve
     * alone and brings the folder back to the budget once it is used ([fillMicroStore]).
     */
    fun keepsBrowsed(): Boolean {
        val bytes = used.get()
        return bytes < 0L || bytes < budgetBytes + budgetBytes / 16
    }

    @Volatile private var lastSweepNs = 0L

    /**
     * Copies of photos that are gone are looked for at most once a day per process:
     * it lists the whole folder, and a full store meets this with every new photo.
     */
    fun sweepDue(nowNs: Long = System.nanoTime()): Boolean =
        lastSweepNs == 0L || nowNs - lastSweepNs > SWEEP_EVERY_NS

    fun sweptNow(nowNs: Long = System.nanoTime()) { lastSweepNs = if (nowNs == 0L) 1L else nowNs }

    /** Walks the folder once to learn its size (background thread). */
    @Synchronized fun scan(): Long {
        // An explicit rescan after direct deletions refreshes an existing index.
        // A worker running alone only needs the total and retains no filenames.
        if (revisionLimit > 0) {
            for (part in shards) {
                if (!part.refresh(part.folder.directoryTime())) return -1L
            }
            return shards.sumOf { it.bytes }.also { used.set(it) }
        }
        var total = 0L
        root.listEntries()?.forEach { folder ->
            folder.listEntries()?.forEach { file ->
                if (file.name.endsWith(".jpg")) total += file.storedLength() ?: 0L
            }
        }
        used.set(total)
        return total
    }

    /**
     * Deletes every stored file that belongs to none of [diskKeys], e.g. the
     * copies of deleted photos or of old revisions. Returns the number deleted.
     * This takes seconds in a full folder: [goOn] is asked all along, may wait there
     * (the user scrolls), and false ends the work early.
     */
    suspend fun retainOnly(diskKeys: Iterable<String>, goOn: suspend () -> Boolean = { true }): Int {
        // Eight bytes of each name, not its path: 270,000 paths took some 45 MB of heap.
        var keep = LongArray(1_024)
        var count = 0
        val sha1 = MessageDigest.getInstance("SHA-1")
        for (key in diskKeys) {
            if (count % 1_024 == 0 && !goOn()) return 0
            if (count == keep.size) keep = keep.copyOf(count * 2)
            costs?.apply { hashes++ }
            keep[count++] = namePrefix(sha1.digest(key.toByteArray(Charsets.UTF_8)))
        }
        keep.sort(0, count)
        var total = 0L
        var deleted = 0
        for (folder in root.listEntries().orEmpty()) {
            if (!goOn()) return deleted
            for (file in folder.listEntries().orEmpty()) {
                costs?.apply { probes++ }
                if (!file.isFile) continue
                // Being written right now, or left behind by a process that ended.
                if (file.name.endsWith(".tmp")) {
                    if (System.currentTimeMillis() - file.lastModified() > TEMP_LIFE_MS) file.delete()
                    continue
                }
                val name = storedNamePrefix(folder.name, file.name)
                val kept = name != null && java.util.Arrays.binarySearch(keep, 0, count, name) >= 0
                if (!kept && removeFile(file)) deleted++ else {
                    costs?.apply { probes++ }
                    total += file.length()
                }
            }
        }
        used.compareAndSet(-1L, total)
        return deleted
    }

    @Synchronized fun clear() {
        revisionLimit = 0
        revisions.clear()
        shards.forEach { it.sizes.clear(); it.bytes = 0L; it.stamp = -1L }
        root.deleteRecursively()
        used.set(0L)
    }

    private companion object {
        const val VERIFIED_TIME = 1_000L
        const val SWEEP_EVERY_NS = 24L * 3_600L * 1_000_000_000L
        const val TEMP_LIFE_MS = 3_600_000L

        fun sha1(text: String): ByteArray =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))

        /** The first eight bytes of a file's hash. */
        fun namePrefix(digest: ByteArray): Long {
            var out = 0L
            for (i in 0 until 8) out = (out shl 8) or (digest[i].toLong() and 0xFF)
            return out
        }

        /** [namePrefix] read back from `ab/cdef….jpg`; null for any other file. */
        fun storedNamePrefix(folder: String, file: String): Long? {
            if (folder.length != 2 || file.length != 42 || !file.endsWith(".jpg")) return null
            return (folder + file.substring(0, 14)).toULongOrNull(16)?.toLong()
        }

        fun sha1Hex(text: String): String {
            val digest = sha1(text)
            val out = CharArray(digest.size * 2)
            val hex = "0123456789abcdef"
            digest.forEachIndexed { i, b ->
                out[i * 2] = hex[(b.toInt() ushr 4) and 0xF]
                out[i * 2 + 1] = hex[b.toInt() and 0xF]
            }
            return String(out)
        }
    }
}
