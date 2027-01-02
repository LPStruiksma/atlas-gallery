package nl.atlas.gallery.featuremedia

import android.os.StatFs
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.presentationCacheKeyPrefixOrNull
import java.io.File
import kotlin.math.min

/**
 * #1229: the disk side of the sharp copies, one file per photo revision, app-private and outside
 * backups. The files themselves are kept by a [MicroThumbnailStore] of their own: same names by
 * hash, same rename into place, same way of emptying.
 *
 * - At most [budgetBytes] and a sixteenth, which is what browsing may add before [evict] has run.
 * - Never a write that leaves the phone less than [SHARP_FREE_FLOOR_BYTES]; below that [evict]
 *   gives space back.
 * - [evict] deletes first what belongs to no photo of the library, then the oldest photos by the
 *   date they were taken, down to a sixteenth under the budget, so it runs once in some 5,000 copies.
 */
internal class SharpThumbnailStore(
    root: File, val budgetBytes: Long, private val freeBytes: () -> Long
) {
    val files = MicroThumbnailStore(root, budgetBytes)

    /** What [evict] leaves when the budget was used up, so what charging fills up to (#2630). */
    val settledBytes: Long = budgetBytes - budgetBytes / 16

    /** Whether there is room for a copy, asked before a photo is decoded for it. */
    fun takes(bytes: Int = TYPICAL_BYTES): Boolean =
        files.keepsBrowsed() && freeBytes() - bytes >= SHARP_FREE_FLOOR_BYTES

    fun write(diskKey: String, bytes: ByteArray, since: Long): Boolean =
        takes(bytes.size) && files.write(diskKey, bytes, since)

    /** How many bytes of copies may stay now; the budget and the phone's free space both count. */
    private fun room(): Long {
        val short = SHARP_FREE_FLOOR_BYTES - freeBytes()
        val used = files.bytesUsed
        return if (short > 0L) min(budgetBytes, used - short).coerceAtLeast(0L) else budgetBytes
    }

    /** False until the size is known ([MicroThumbnailStore.scan]). */
    fun overfull(): Boolean = files.bytesUsed.let { it > 0L && it > room() }

    /**
     * Brings the store back under its budget and the phone back to its free space. [library]: every
     * photo Atlas may show now. [goOn] is asked all along, may wait there while the user scrolls, and
     * ends the work with false. Returns how many copies went.
     */
    suspend fun evict(library: List<MediaRecord>, goOn: suspend () -> Boolean = { true }): Int {
        if (!overfull()) return 0
        var gone = retainOnly(library, goOn)
        val room = min(room(), settledBytes)
        if (files.bytesUsed <= room || !goOn()) return gone
        val kept = ArrayList<MediaRecord>()
        for ((index, media) in library.withIndex()) {
            if (index % CHECK_EVERY == 0 && !goOn()) return gone
            if (sharpThumbnailDiskKey(media)?.let(files::contains) == true) kept += media
        }
        kept.sortBy { it.takenAtMillis }
        for ((index, media) in kept.withIndex()) {
            if (files.bytesUsed <= room) break
            if (index % CHECK_EVERY == 0 && !goOn()) break
            if (remove(media)) gone++
        }
        return gone
    }

    /** Deletes the copies of photos and revisions that are not in [library]. */
    suspend fun retainOnly(library: List<MediaRecord>, goOn: suspend () -> Boolean = { true }): Int =
        files.retainOnly(library.asSequence().mapNotNull(::sharpThumbnailDiskKey).asIterable(), goOn)

    fun remove(media: MediaRecord): Boolean {
        val file = files.fileFor(sharpThumbnailDiskKey(media) ?: return false)
        return file.exists() && files.removeFile(file)
    }

    private companion object {
        const val CHECK_EVERY = 256
        const val TYPICAL_BYTES = 128 * 1024
    }
}

private const val MB = 1024L * 1024L

/** The phone always keeps this much free: the store writes nothing below it and gives back instead. */
internal const val SHARP_FREE_FLOOR_BYTES = 2_048L * MB

/**
 * At most 4 GB, and a thirty-second of the phone below 128 GB. At about 50 KB a copy 4 GB is some
 * 80,000 photos, 30 % of a library of 270,000.
 */
internal fun sharpThumbnailDiskBudgetBytes(totalStorageBytes: Long): Long =
    (totalStorageBytes / 32).coerceIn(256L * MB, 4_096L * MB)

/** What is free where [folder] is or will be; 0, so nothing is written, when Android does not say. */
internal fun freeBytesAt(folder: File): Long = runCatching { StatFs(folder.absolutePath).availableBytes }.getOrDefault(0L)

/**
 * Durable name of one photo revision at [SharpThumbnails.PIXELS], as [microThumbnailDiskKey]: no
 * process-local number in it, and null for a revision the provider does not vouch for.
 */
internal fun sharpThumbnailDiskKey(media: MediaRecord): String? =
    media.presentationCacheKeyPrefixOrNull(grantGeneration = 0L)?.let { "atlas-sharp-v1|${SharpThumbnails.PIXELS}|$it" }
