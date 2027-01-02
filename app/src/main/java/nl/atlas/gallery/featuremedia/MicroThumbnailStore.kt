package nl.atlas.gallery.featuremedia

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nl.atlas.gallery.MediaRecord
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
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
 * - A size budget ([room]): [bytesUsed] tracks the folder size once [scan] has run.
 *   What to delete at the budget is the warmer's call: first the copies of
 *   photos that are gone ([retainOnly]), then by capture age ([fillMicroStore]).
 * - A thumbnail made for the screen is kept a little past the budget
 *   ([keepsBrowsed], #2323), so the same scroll never has to make it twice.
 *
 * The folder is app-private (no other app can read it). Keys are not
 * permission: callers only ask for photos in the current authorized
 * inventory, and the whole folder is deleted when access to photos or to
 * videos narrows ([MicroThumbnails.applyGrant]): [bar] at once, then [clear].
 *
 * The sharp copies (#1229) lie in a second folder of this kind
 * ([SharpThumbnailStore]). Every file ends in `.jpg`, whatever is in it.
 */
internal class MicroThumbnailStore(
    val root: File, budgetBytes: Long, budgetPending: Boolean = false,
    /** What the phone has free; null where the budget alone counts. */
    private val freeBytes: (() -> Long)? = null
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
    @Volatile private var clearEpoch = 0L

    /** How often [bar] was called, and how many of those calls [clear] has carried out. */
    private val barsAsked = AtomicInteger()
    @Volatile private var barsDone = 0

    /**
     * Taken before a photo is read for a copy and given back to [write]: a copy made from a read
     * that began before a [clear] is refused, also when full access is back by then.
     */
    val epoch: Long get() = clearEpoch

    /** From now until the next [clear] nothing is read or stored. Never waits, so Main may call it. */
    fun bar() { barsAsked.incrementAndGet() }

    val barred: Boolean get() = barsAsked.get() != barsDone

    /** Folder size in bytes, or -1 until [scan] has run. */
    val bytesUsed: Long get() = used.get()

    /** How many copies there are; null while only their size is known, or not even that. */
    val copies: Int? get() = synchronized(this) {
        if (catalogued && used.get() >= 0L) shards.sumOf { it.copies.count } else null
    }

    /**
     * What the folder may hold now. The first 768 MB of [budgetBytes] always; the rest only while
     * the phone keeps [MICRO_FREE_FLOOR_BYTES] free, so a phone that runs short gets it back (#2649).
     */
    fun room(): Long {
        val bytes = used.get()
        if (freeBytes == null || bytes < 0L || budgetBytes <= MICRO_SURE_BYTES) return budgetBytes
        return (bytes + freeBytes() - MICRO_FREE_FLOOR_BYTES).coerceIn(MICRO_SURE_BYTES, budgetBytes)
    }

    /** Optional JVM fixture counters, at the operations rather than the call sites. */
    internal data class Costs(
        var hashes: Int = 0, var probes: Int = 0, var directoryProbes: Int = 0,
        var listings: Int = 0, var entries: Int = 0, var writes: Int = 0, var marks: Int = 0
    )
    var costs: Costs? = null

    /** Where sizing reports its time, for the speed test's overlap line. */
    internal var overlap: WorkOverlap = WorkOverlap.shared

    // Catalogue only: the paged worker alone keeps nothing per photo. This state lives
    // as long as the process, so it is primitive arrays: 12 bytes a stored copy and
    // about 23 a photo, some 10 MB for 272,000 photos. File names and records took 54.
    private val names = RevisionNames()
    private var catalogued = false
    private class Shard(val folder: File) {
        var copies = StoredCopies(0)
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

    /** Null when there is no such file. A copy is never empty, so one question to the disk is enough. */
    private fun File.storedLength(): Long? {
        costs?.apply { probes++ }
        return length().takeIf { it > 0L }
    }

    private fun shard(folder: String) = shards[folder.toInt(16)]

    // Mark before listing so an unlink during enumeration remains visible next pass.
    // Replace the previous map only after a successful listing.
    private fun Shard.refresh(time: Long): Boolean {
        var next = StoredCopies(0)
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
            next = StoredCopies(files.size)
            for (file in files) {
                if (!file.name.endsWith(".jpg")) continue
                val length = file.storedLength() ?: continue
                storedNamePrefix(folder.name, file.name)?.let { next.put(it, length) }
                total += length
            }
        }
        copies = next
        bytes = total
        return true
    }

    /** Reuse the initial budget walk. Commit only complete shards, one lock at a time. */
    suspend fun prepareCatalog(count: Int, goOn: suspend () -> Boolean = { true }): Boolean {
        overlap.start(WorkOverlap.SIZING)
        try { return prepareCatalogWalk(count, goOn) } finally { overlap.finish(WorkOverlap.SIZING) }
    }

    private suspend fun prepareCatalogWalk(count: Int, goOn: suspend () -> Boolean): Boolean {
        // The battery planner calls this directly, before the warmer's own scroll gate.
        suspend fun ready(): Boolean {
            coroutineContext.ensureActive()
            if (!goOn()) return false
            while (ThumbnailPipeline.gridScrolling) {
                kotlinx.coroutines.delay(120L)
                if (!goOn()) return false
            }
            coroutineContext.ensureActive()
            return true
        }
        if (!ready()) return false
        val epoch = synchronized(this) {
            if (root.exists() && !root.isDirectory) return false
            catalogued = count > 0
            names.fit(count)
            clearEpoch
        }
        for (part in shards) {
            if (!ready()) return false
            val ok = overlap.stepped(WorkOverlap.SIZING) {
                synchronized(this) {
                    val time = part.folder.directoryTime()
                    part.stamp == time || part.refresh(time)
                }
            }
            if (!ok) return false
        }
        if (!ready()) return false
        synchronized(this) {
            if (clearEpoch != epoch) return false
            used.set(shards.sumOf { it.bytes })
        }
        return true
    }

    /** Null for unknown revisions, zero for a missing copy. No negative disk cache for readers. */
    @Synchronized fun verifiedSize(media: MediaRecord): Long? {
        val print = revisionPrint(media)
        val slot = names.find(print)
        val name = if (slot >= 0) names.nameAt(slot) else {
            val key = microThumbnailDiskKey(media) ?: return null
            costs?.apply { hashes++ }
            namePrefix(sha1(key)).also { if (catalogued) names.put(print, it) }
        }
        return shards[(name ushr 56).toInt()].copies.sizeOf(name)
    }

    fun fileFor(diskKey: String): File {
        costs?.apply { hashes++ }
        val hash = sha1Hex(diskKey)
        return File(File(root, hash.substring(0, 2)), hash.substring(2) + ".jpg")
    }

    fun contains(diskKey: String): Boolean =
        !barred && fileFor(diskKey).isFile.also { costs?.apply { probes++ } }

    /** Bytes of the stored copy, 0 when there is none. */
    fun sizeOf(diskKey: String): Long = fileFor(diskKey).length().also { costs?.apply { probes++ } }

    /** The stored bytes, or null. Looked at the bar again after reading: [bar] may come in between. */
    fun read(diskKey: String): ByteArray? = if (barred) null else try {
        fileFor(diskKey).readBytes().takeIf { !barred }
    } catch (e: FileNotFoundException) {
        null
    }

    /** [since]: the [epoch] the photo was read under. The lock makes a copy stored before a [clear] go with it. */
    @Synchronized fun write(diskKey: String, bytes: ByteArray, since: Long = clearEpoch): Boolean {
        if (bytes.isEmpty() || barred || since != clearEpoch) return false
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
                if (part.stamp >= 0L || catalogued) {
                    val name = checkNotNull(storedNamePrefix(folder.name, target.name))
                    part.bytes += bytes.size - part.copies.put(name, bytes.size.toLong())
                    if (tracked) part.mark()
                }
                countDuringWalk(folder.name, bytes.size - previous)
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
        countDuringWalk(file.parentFile?.name, -length)
        freed(length)
        if (part != null) {
            storedNamePrefix(part.folder.name, file.name)?.let { part.bytes -= part.copies.remove(it) }
            if (tracked) part.mark()
        }
        return true
    }

    private fun freed(bytes: Long) {
        used.getAndUpdate { if (it < 0L) it else (it - bytes).coerceAtLeast(0L) }
    }

    /** True once the folder is known to hold all it may. */
    fun full(): Boolean {
        val bytes = used.get()
        return bytes >= 0L && bytes >= room()
    }

    /**
     * Whether a thumbnail made while the user looks at the photo may still be stored:
     * up to a sixteenth past [room] (#2323). A full store used to drop it, so every
     * fling through the same photos made them all again. The warmer leaves that reserve
     * alone and brings the folder back to the budget once it is used ([fillMicroStore]).
     */
    fun keepsBrowsed(): Boolean {
        val bytes = used.get()
        val room = room()
        return bytes < 0L || bytes < room + room / 16
    }

    @Volatile private var lastSweepNs = 0L

    /**
     * Copies of photos that are gone are looked for at most once a day per process:
     * it lists the whole folder, and a full store meets this with every new photo.
     */
    fun sweepDue(nowNs: Long = System.nanoTime()): Boolean =
        lastSweepNs == 0L || nowNs - lastSweepNs > SWEEP_EVERY_NS

    fun sweptNow(nowNs: Long = System.nanoTime()) { lastSweepNs = if (nowNs == 0L) 1L else nowNs }

    // Set only while [scan] with a yield runs: which folders its total already counts.
    // A copy written or removed there afterwards is added to [walkDelta]; one in a
    // folder listed but not yet reached is seen by the walk itself. Guarded by this.
    private val scanLock = Mutex()
    private var walked = 0
    private var walkDelta = 0L

    private fun countDuringWalk(folder: String?, delta: Long) {
        if (walked == 0) return
        val at = folder?.toIntOrNull(16) ?: return
        if (at in 0 until walked) walkDelta += delta
    }

    /**
     * [scan] that waits, between folders, while [goOn] says so (the user scrolls), so sizing a
     * full store never competes with drawing (#2323). Resumes where it stopped. False, with
     * nothing published, when [goOn] gives up (cancelled, grant lost): a partial walk is never
     * a size. One folder is listed under the lock, so a write is counted exactly once.
     */
    suspend fun scan(goOn: suspend () -> Boolean): Boolean = scanLock.withLock {
        overlap.start(WorkOverlap.SIZING)
        try {
            coroutineContext.ensureActive()
            if (!goOn()) return@withLock false
            // The paged worker needs only totals. Keep no per-file index unless the
            // foreground catalogue already uses one. Writes never take scanLock.
            val (indexed, epoch) = synchronized(this) {
                if (root.exists() && !root.isDirectory) return@withLock false
                catalogued to clearEpoch
            }
            var total = 0L
            for ((index, part) in shards.withIndex()) {
                coroutineContext.ensureActive()
                if (!goOn()) return@withLock false
                val ok = overlap.stepped(WorkOverlap.SIZING) {
                    synchronized(this) {
                        if (indexed) part.refresh(part.folder.directoryTime()) else {
                            if (part.folder.exists()) {
                                val files = part.folder.listEntries() ?: return@synchronized false
                                for (file in files) {
                                    if (file.name.endsWith(".jpg")) total += file.storedLength() ?: 0L
                                }
                            }
                            walked = index + 1
                            true
                        }
                    }
                }
                if (!ok) return@withLock false
            }
            if (!goOn()) return@withLock false
            coroutineContext.ensureActive()
            synchronized(this) {
                if (clearEpoch != epoch) return@withLock false
                used.set(if (indexed) shards.sumOf { it.bytes } else total + walkDelta)
            }
            true
        } finally {
            synchronized(this) { walked = 0; walkDelta = 0L }
            overlap.finish(WorkOverlap.SIZING)
        }
    }

    /** Walks the folder once to learn its size (background thread). */
    fun scan(): Long {
        // An explicit rescan after direct deletions refreshes an existing index.
        // A worker running alone only needs the total and retains no names.
        // One lock per folder, so a thumbnail made for the screen never waits for all.
        if (synchronized(this) { catalogued }) {
            for (part in shards) {
                synchronized(this) { if (!part.refresh(part.folder.directoryTime())) return -1L }
            }
            return synchronized(this) { shards.sumOf { it.bytes }.also { used.set(it) } }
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
        for (folder in root.listEntries() ?: return deleted) {
            if (!goOn()) return deleted
            for (file in folder.listEntries() ?: return deleted) {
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

    /**
     * Empties the store. The folder is renamed away in one step, so no copy can be read or added in
     * what is being deleted, and a process that dies meanwhile leaves only [deleteLeftovers].
     */
    fun clear() {
        val gone = File(root.parentFile, "${root.name}$GONE${System.nanoTime()}")
        val moved = synchronized(this) {
            val asked = barsAsked.get()
            clearEpoch++
            catalogued = false
            names.clear()
            shards.forEach { it.copies = StoredCopies(0); it.bytes = 0L; it.stamp = -1L }
            val moved = root.renameTo(gone)
            if (!moved) root.deleteRecursively()
            used.set(0L)
            barsDone = asked
            moved
        }
        if (moved) gone.deleteRecursively()
    }

    /** What a [clear] had renamed when the process ended. */
    fun deleteLeftovers() {
        root.parentFile?.listFiles { file -> file.name.startsWith(root.name + GONE) }?.forEach { it.deleteRecursively() }
    }

    private companion object {
        const val VERIFIED_TIME = 1_000L
        const val GONE = ".gone-"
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

/** What the micro copies may use without asking how much the phone has free. */
internal const val MICRO_SURE_BYTES = 768L * 1024L * 1024L

/** The phone keeps this much free of them: less than of the sharp copies, which so give way first. */
internal const val MICRO_FREE_FLOOR_BYTES = SHARP_FREE_FLOOR_BYTES / 2

/** Name prefix to size of the copies in one folder: sorted, 12 bytes each. */
private class StoredCopies(capacity: Int) {
    private var names = LongArray(capacity)
    private var sizes = IntArray(capacity)
    var count = 0
        private set

    private fun find(name: Long) = java.util.Arrays.binarySearch(names, 0, count, name)

    fun sizeOf(name: Long): Long = find(name).let { if (it < 0) 0L else sizes[it].toLong() }

    /** Returns the size it had, 0 when new. */
    fun put(name: Long, bytes: Long): Long {
        val size = bytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val found = find(name)
        if (found >= 0) return sizes[found].toLong().also { sizes[found] = size }
        val at = -found - 1
        if (count == names.size) {
            val grown = count + count / 8 + 8
            names = names.copyOf(grown)
            sizes = sizes.copyOf(grown)
        }
        names.copyInto(names, at + 1, at, count)
        sizes.copyInto(sizes, at + 1, at, count)
        names[at] = name
        sizes[at] = size
        count++
        return 0L
    }

    /** Returns the size it had, 0 when there was none. */
    fun remove(name: Long): Long {
        val at = find(name)
        if (at < 0) return 0L
        val size = sizes[at].toLong()
        names.copyInto(names, at, at + 1, count)
        sizes.copyInto(sizes, at, at + 1, count)
        count--
        return size
    }
}

/**
 * Which file name belongs to a photo revision, so an unchanged photo is hashed once.
 * Open addressing over two arrays; it holds no record. A full table is emptied: it
 * always has room for one whole catalogue, so old revisions cost one hashing pass.
 */
private class RevisionNames {
    private var prints = LongArray(0)
    private var names = LongArray(0)
    private var count = 0

    private fun room(slots: Int) = (slots * 4L / 5L).toInt()

    /** Room for [items] revisions, with an eighth to spare so that new photos do not move it. */
    fun fit(items: Int) {
        val wanted = ((items + items / 8L) * 5L / 4L).toInt() + 16
        if (room(prints.size) >= items && prints.size <= wanted * 2L) return
        val oldPrints = prints
        val oldNames = names
        prints = LongArray(wanted)
        names = LongArray(wanted)
        val keep = count <= room(wanted)
        count = 0
        if (keep) for (i in oldPrints.indices) if (oldPrints[i] != 0L) put(oldPrints[i], oldNames[i])
    }

    /** The slot of [print], or below zero. */
    fun find(print: Long): Int {
        if (prints.isEmpty()) return -1
        var slot = start(print)
        while (prints[slot] != 0L) {
            if (prints[slot] == print) return slot
            if (++slot == prints.size) slot = 0
        }
        return -1
    }

    fun nameAt(slot: Int): Long = names[slot]

    fun put(print: Long, name: Long) {
        if (count >= room(prints.size)) {
            prints.fill(0L)
            count = 0
        }
        var slot = start(print)
        while (prints[slot] != 0L) if (++slot == prints.size) slot = 0
        prints[slot] = print
        names[slot] = name
        count++
    }

    fun clear() {
        prints = LongArray(0)
        names = LongArray(0)
        count = 0
    }

    private fun start(print: Long) = (((print ushr 33) * prints.size) ushr 31).toInt()
}

/** 64 bits over every part of [microThumbnailDiskKey], without building it; never 0. */
internal fun revisionPrint(media: MediaRecord): Long {
    var h = mix(media.id)
    h = mix(h xor media.uriHashCodeWithoutAllocation().toLong())
    h = mix(h xor media.volumeName.hashCode().toLong())
    h = mix(h xor (media.providerVersion?.hashCode()?.toLong() ?: Long.MIN_VALUE))
    h = mix(h xor media.generationModified)
    h = mix(h xor media.sizeBytes)
    h = mix(h xor media.modifiedAtSeconds)
    h = mix(h xor ((media.widthPixels.toLong() shl 32) or (media.heightPixels.toLong() and 0xFFFFFFFFL)))
    h = mix(h xor ((media.orientationDegrees.toLong() shl 1) or (if (media.isVideo) 1L else 0L)))
    return if (h == 0L) 1L else h
}

/** One round of splitmix64: every input bit reaches every output bit. */
private fun mix(value: Long): Long {
    var z = value + -0x61c8864680b583ebL
    z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
    z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
    return z xor (z ushr 31)
}
