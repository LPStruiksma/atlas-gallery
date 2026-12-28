package nl.atlas.gallery.featuremedia

import kotlinx.coroutines.CompletableDeferred
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/**
 * #555: ATLAS's own disk cache of micro thumbnails (Samsung T2, parity research option a).
 *
 * - One small JPEG per photo revision. The file name is a hash of the
 *   revision key ([microThumbnailDiskKey]), so an edited, rotated or
 *   re-indexed photo gets a new file automatically; there is no index (the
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

    fun fileFor(diskKey: String): File {
        val hash = sha1Hex(diskKey)
        return File(File(root, hash.substring(0, 2)), hash.substring(2) + ".jpg")
    }

    fun contains(diskKey: String): Boolean = fileFor(diskKey).isFile

    /** Bytes of the stored copy, 0 when there is none. */
    fun sizeOf(diskKey: String): Long = fileFor(diskKey).length()

    /** The stored bytes, or null. */
    fun read(diskKey: String): ByteArray? = try {
        fileFor(diskKey).readBytes()
    } catch (e: FileNotFoundException) {
        null
    }

    fun write(diskKey: String, bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val target = fileFor(diskKey)
        val folder = target.parentFile ?: return false
        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) return false
        val temp = File(folder, "${target.name}.${Thread.currentThread().id}.tmp")
        return try {
            temp.writeBytes(bytes)
            val previous = if (target.isFile) target.length() else 0L
            if (!temp.renameTo(target)) {
                temp.delete()
                false
            } else {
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
        val file = fileFor(diskKey)
        val length = if (file.isFile) file.length() else 0L
        if (file.delete()) freed(length)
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
    fun scan(): Long {
        var total = 0L
        root.listFiles()?.forEach { folder ->
            folder.listFiles()?.forEach { if (it.isFile && it.name.endsWith(".jpg")) total += it.length() }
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
            keep[count++] = namePrefix(sha1.digest(key.toByteArray(Charsets.UTF_8)))
        }
        keep.sort(0, count)
        var total = 0L
        var deleted = 0
        for (folder in root.listFiles().orEmpty()) {
            if (!goOn()) return deleted
            for (file in folder.listFiles().orEmpty()) {
                if (!file.isFile) continue
                // Being written right now, or left behind by a process that ended.
                if (file.name.endsWith(".tmp")) {
                    if (System.currentTimeMillis() - file.lastModified() > TEMP_LIFE_MS) file.delete()
                    continue
                }
                val length = file.length()
                val name = storedNamePrefix(folder.name, file.name)
                val kept = name != null && java.util.Arrays.binarySearch(keep, 0, count, name) >= 0
                if (!kept && file.delete()) {
                    deleted++
                    freed(length)
                } else total += length
            }
        }
        used.compareAndSet(-1L, total)
        return deleted
    }

    fun clear() {
        root.deleteRecursively()
        used.set(0L)
    }

    private companion object {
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
