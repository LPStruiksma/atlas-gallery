package nl.atlas.gallery.featuremedia

import android.content.Context
import android.os.Process
import android.util.AtomicFile
import android.util.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.zip.CRC32
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureinsights.isScreenshot

/** How far the photos have been looked through: [done] of [total]. */
internal data class FileMarkProgress(val done: Int, val total: Int)

/**
 * COLLECT-1 (#576): the marks ([readFileMarks]) of the photos on this phone. A photo is read once:
 * the answer is kept in [file], in the app's own storage that is never backed up, and belongs to
 * that volume, id, change date and size. A photo that changed is read again. The file holds a hash
 * of those four and two bits per photo, no names and no places.
 */
internal class FileMarkStore(private val file: File, private val read: (MediaRecord) -> FileMarks) {
    private val known = MarkTable()
    @Volatile private var loaded = false
    /** Without full photo access nothing is kept beyond this process, like the small thumbnails. */
    @Volatile private var keep = true
    /** Could not be opened or read: left out, and tried again the next time Atlas starts. */
    private val unreadable = HashSet<Long>()

    /** Null while the photo has not been read. Any thread. */
    fun marksOf(record: MediaRecord): Int? = known[markKey(record)]

    fun applyGrant(fullAccess: Boolean) {
        keep = fullAccess
        if (!fullAccess) Thread({ synchronized(file) { AtomicFile(file).delete() } }, "atlas-file-marks-clear").start()
    }

    /**
     * After [load]: reads the photos of [records] that were not read before, newest first, on one background
     * thread that waits while a grid scrolls and until [mayRead]. [onProgress] is told about once a
     * second, and at the end; `found` is true when a photo with a mark came since the last time it was.
     */
    suspend fun readMissing(
        records: List<MediaRecord>, mayRead: StateFlow<Boolean>,
        everyMillis: Long = 1_000L, onProgress: (FileMarkProgress, found: Boolean) -> Unit
    ) = withContext(dispatcher) {
        val job = currentCoroutineContext()
        val photos = records.filter { mayHaveMarks(it) }
        job.ensureActive()
        val missing = photos.filter { markKey(it).let { key -> known[key] == null && key !in unreadable } }
            .sortedByDescending { it.takenAtMillis }
        var unsaved = 0
        var failures = 0
        var found = false
        var told = System.nanoTime()
        suspend fun awaitTurn() {
            while (true) when {
                !mayRead.value -> {
                    // Android can end an app that waits without a word: first keep what was read.
                    if (unsaved > 0) { save(); unsaved = 0 }
                    mayRead.first { it }
                }
                ThumbnailPipeline.gridScrolling -> delay(120L)
                else -> return
            }
        }
        try {
            missing.forEachIndexed { index, record ->
                job.ensureActive()
                awaitTurn()
                try {
                    val answer = read(record)
                    answer.problem?.let { Log.w(TAG, "part of ${record.uri} could not be followed", it) }
                    known[markKey(record)] = answer.marks
                    if (answer.marks != 0) found = true
                    if (++unsaved == SAVE_EVERY) { save(); unsaved = 0 }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    unreadable += markKey(record)
                    // Every one with its reason; the first ones also with the way it got there.
                    if (++failures <= 20) Log.w(TAG, "could not read ${record.uri}, left out", failure)
                    else Log.w(TAG, "could not read ${record.uri}, left out: $failure")
                }
                if (System.nanoTime() - told >= everyMillis * 1_000_000L) {
                    onProgress(FileMarkProgress(photos.size - missing.size + index + 1, photos.size), found)
                    found = false
                    told = System.nanoTime()
                }
            }
        } finally {
            if (unsaved > 0) save()
            if (failures > 0) Log.w(TAG, "$failures of ${missing.size} photos could not be read")
        }
        onProgress(FileMarkProgress(photos.size, photos.size), found)
        // Photos that are gone or changed: written again without them once they are the larger part.
        // No photo at all is a library that could not be read; when access ends, [applyGrant] clears.
        if (photos.isNotEmpty() && known.size > 2 * photos.size + 1_000) {
            known.keepOnly(photos.mapTo(HashSet(photos.size * 2)) { markKey(it) })
            save()
        }
    }

    /** Reads what was kept, once; after that nobody waits here behind a photo that is being read. */
    suspend fun load() {
        if (!loaded) withContext(dispatcher) { if (!loaded) { restore(); loaded = true } }
    }

    private fun restore() {
        synchronized(file) {
            if (!keep || !file.exists()) return
            try {
                val bytes = AtomicFile(file).readFully()
                val body = bytes.size - Long.SIZE_BYTES
                if (body < 8) throw IOException("${bytes.size} bytes")
                val sum = DataInputStream(ByteArrayInputStream(bytes, body, Long.SIZE_BYTES)).readLong()
                val actual = CRC32().apply { update(bytes, 0, body) }.value
                if (sum != actual) throw IOException("checksum $actual, written as $sum, over $body bytes")
                DataInputStream(ByteArrayInputStream(bytes, 0, body)).use { input ->
                    val version = input.readInt()
                    if (version != VERSION) throw IOException("version $version, this app writes $VERSION")
                    repeat(input.readInt()) { known.addSlot(input.readLong()) }
                }
            } catch (failure: IOException) {
                Log.w(TAG, "the kept marks could not be used: every photo is read again", failure)
                known.keepOnly(emptySet())
            }
        }
    }

    private fun save() {
        val bytes = ByteArrayOutputStream(known.size * Long.SIZE_BYTES + 16)
        DataOutputStream(bytes).run {
            val slots = known.slots()
            writeInt(VERSION)
            writeInt(slots.size)
            slots.forEach(::writeLong)
            writeLong(CRC32().apply { update(bytes.toByteArray()) }.value)
        }
        synchronized(file) {
            if (!keep) return
            val target = AtomicFile(file)
            try {
                val stream = target.startWrite()
                try {
                    bytes.writeTo(stream)
                    target.finishWrite(stream)
                } catch (failure: IOException) {
                    target.failWrite(stream)
                    throw failure
                }
            } catch (failure: IOException) {
                Log.w(TAG, "the marks could not be kept: these photos are read again next time", failure)
            }
        }
    }

    companion object {
        private const val TAG = "AtlasFileMarks"
        /** Another number when [readFileMarks] recognises more: the photos are then read again. */
        private const val VERSION = 1
        private const val SAVE_EVERY = 5_000
        private val PHOTO = Regex(".+\\.(?:jpe?g|hei[cf])", RegexOption.IGNORE_CASE)

        /** Only a camera writes marks, into a JPEG or HEIC. */
        private fun mayHaveMarks(record: MediaRecord) =
            !record.isVideo && PHOTO.matches(record.name) && !isScreenshot(record)

        private val dispatcher = Executors.newSingleThreadExecutor { task ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                task.run()
            }, "atlas-file-marks")
        }.asCoroutineDispatcher()

        private var app: Pair<Context, FileMarkStore>? = null

        /** One for the process, so a turned phone goes on where it was. */
        @Synchronized fun forApp(context: Context): FileMarkStore {
            val owner = context.applicationContext
            app?.takeIf { it.first === owner }?.let { return it.second }
            return FileMarkStore(File(owner.noBackupFilesDir, "file-marks")) { record ->
                readMediaFile(owner.contentResolver, record.uri, ::readFileMarks)
            }.also { app = owner to it }
        }
    }
}

/** 61 bits of one version of one photo; the low three are free for [MarkTable]. */
private fun markKey(record: MediaRecord): Long {
    fun mixed(value: Long, next: Long): Long {
        var hash = (value xor next) + -7046029254386353131L
        hash = (hash xor (hash ushr 30)) * -4658895280553007687L
        hash = (hash xor (hash ushr 27)) * -7723592293110705685L
        return hash xor (hash ushr 31)
    }
    val volume = record.volumeName.fold(0L) { hash, char -> mixed(hash, char.code.toLong()) }
    return mixed(mixed(mixed(volume, record.id), record.modifiedAtSeconds), record.sizeBytes) and SLOT_BITS.inv()
}

private const val SLOT_BITS = 7L
private const val SLOT_USED = 4L

/** Marks by key in one flat array: 270,000 photos take 4 MB instead of 20. Safe for any thread. */
private class MarkTable {
    private var slots = LongArray(1 shl 10)
    var size = 0
        @Synchronized get
        private set

    @Synchronized operator fun get(key: Long): Int? {
        val slot = slots[indexOf(key)]
        return if (slot == 0L) null else (slot and 3L).toInt()
    }

    operator fun set(key: Long, marks: Int) = addSlot(key or SLOT_USED or marks.toLong())

    /** What [slots] gave. */
    @Synchronized fun addSlot(slot: Long) {
        if (size * 2 >= slots.size) resize(slots.size * 2, slots())
        val index = indexOf(slot and SLOT_BITS.inv())
        if (slots[index] == 0L) size++
        slots[index] = slot
    }

    @Synchronized fun slots(): LongArray {
        var at = 0
        return LongArray(size).also { used -> for (slot in slots) if (slot != 0L) used[at++] = slot }
    }

    @Synchronized fun keepOnly(keys: Set<Long>) {
        val kept = slots().filter { (it and SLOT_BITS.inv()) in keys }.toLongArray()
        resize(maxOf(1 shl 10, Integer.highestOneBit(kept.size + 1) * 4), kept)
    }

    private fun resize(capacity: Int, content: LongArray) {
        slots = LongArray(capacity)
        size = 0
        content.forEach(::addSlot)
    }

    /** Where [key] is, or the free place where it would go. */
    private fun indexOf(key: Long): Int {
        var index = (key ushr 20).toInt() and (slots.size - 1)
        while (slots[index].let { it != 0L && (it and SLOT_BITS.inv()) != key }) index = (index + 1) and (slots.size - 1)
        return index
    }
}
