package nl.atlas.gallery.featuremedia

import android.content.ContentResolver
import android.net.Uri
import android.system.Os
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps the last 128 answers that follow from a file's own bytes: a clip, no clip, or a malformed
 * trailer. An error while opening or reading is returned with its original cause but not kept, so
 * the next lookup tries again. Nor is an answer kept for a file that nobody can say has changed: the
 * null mediaKey of a photo that another app opened here.
 */
internal class MotionPhotoLookup(
    private val capacity: Int = 128,
    private val read: (String) -> MotionPhotoDetectionResult,
) {
    constructor(resolver: ContentResolver) : this(read = { uri -> readMediaFile(resolver, uri, ::detectMotionPhoto) })

    /** A file is read by one lookup at a time. Another file does not wait: a cloud provider can be slow to open one. */
    private class Turn { val lock = Mutex(); var users = 0 }
    private val reading = HashMap<String, Turn>()
    private val cache = LinkedHashMap<Pair<String, Long>, MotionPhotoDetectionResult>(16, 0.75f, true)

    suspend fun lookup(uri: Uri, mediaKey: String?, modifiedMillis: Long): MotionPhotoDetectionResult =
        lookup(uri.toString(), mediaKey, modifiedMillis)

    suspend fun lookup(uri: String, mediaKey: String?, modifiedMillis: Long): MotionPhotoDetectionResult =
        withContext(Dispatchers.IO) {
            val key = mediaKey?.let { it to modifiedMillis }
            kept(key) ?: inTurn(uri) {
                // The lookup this one waited for may have been for the same photo.
                kept(key) ?: try {
                    read(uri).also { keep(key, it) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (cause: Exception) {
                    MotionPhotoDetectionResult.Failure(cause)
                }
            }
        }

    private suspend fun <T> inTurn(uri: String, block: () -> T): T {
        val turn = synchronized(reading) { reading.getOrPut(uri) { Turn() }.also { it.users++ } }
        try {
            return turn.lock.withLock { block() }
        } finally {
            synchronized(reading) { if (--turn.users == 0) reading.remove(uri) }
        }
    }

    private fun kept(key: Pair<String, Long>?) = key?.let { synchronized(cache) { cache[it] } }

    private fun keep(key: Pair<String, Long>?, result: MotionPhotoDetectionResult) {
        if (key == null) return
        synchronized(cache) {
            cache[key] = result
            if (cache.size > capacity) cache.remove(cache.keys.first())
        }
    }
}

/** Opens the media file [uri] and hands [parse] its length and a way to read any part of it. */
internal fun <T> readMediaFile(
    resolver: ContentResolver, uri: String, parse: (length: Long, read: (Long, Int) -> ByteArray) -> T
): T {
    val descriptor = resolver.openFileDescriptor(Uri.parse(uri), "r")
        ?: throw FileNotFoundException("openFileDescriptor returned null for $uri")
    return descriptor.use { file ->
        val length = file.statSize // -1 for anything that is no regular file.
        if (length < 0) throw IOException("No seekable file for $uri (st_mode=${Os.fstat(file.fileDescriptor).st_mode})")
        parse(length) { offset, size ->
            val bytes = ByteArray(size)
            var filled = 0
            while (filled < size) {
                val count = Os.pread(file.fileDescriptor, bytes, filled, size - filled, offset + filled)
                if (count <= 0) throw EOFException("Read $count at ${offset + filled} of $length for $uri")
                filled += count
            }
            bytes
        }
    }
}

private const val WINDOW = 256 * 1024
private const val MAX_DIRECTORY = 64 * 1024
private const val MARKER = "MotionPhoto_Data"

/**
 * Finds the clip with at most six reads and 576 KiB + 28 bytes, whatever the file claims:
 * 1. the first 256 KiB, for the XMP (the largest head in MotionPhotoDetectorTest), and eight
 *    bytes to see that a clip begins where the XMP says;
 * 2. without such a clip, Samsung's directory at the end of the file, see [samsungDirectory];
 * 3. with neither XMP nor a usable directory, the marker in the first and then the last 256 KiB.
 *    A marker between those two windows is not found.
 *
 * What [read] throws passes through. XMP without its clip and a malformed directory are Failures
 * that name the bad value, unless a later step still finds the clip.
 */
internal fun detectMotionPhoto(length: Long, read: (Long, Int) -> ByteArray): MotionPhotoDetectionResult {
    val head = read(0, minOf(length, WINDOW.toLong()).toInt())
    val marker = head.toString(Charsets.ISO_8859_1).indexOf(MARKER)
    val at = { offset: Long, size: Int ->
        if (offset + size <= head.size) head.copyOfRange(offset.toInt(), offset.toInt() + size) else read(offset, size)
    }
    // The trailer follows the still, so the bytes before the marker hold all of the XMP.
    val xmp = MotionPhotoDetector.detectWithDiagnostics(if (marker < 0) head else head.copyOf(marker), length)
    if (xmp is MotionPhotoDetectionResult.Failure) return xmp
    val noClip = (xmp as? MotionPhotoDetectionResult.Found)?.let { notAClip(it.range, length, at) ?: return xmp }

    val directory = samsungDirectory(length, at)
    if (directory is MotionPhotoDetectionResult.Found) return directory
    val malformed = directory as? MotionPhotoDetectionResult.Failure
    if (noClip != null) return noClip.also { gone -> malformed?.let { gone.cause.addSuppressed(it.cause) } }
    if (directory != null && malformed == null) return directory

    var searched = if (marker < 0) xmp else MotionPhotoDetector.detectWithDiagnostics(head, length)
    if (searched == MotionPhotoDetectionResult.NotFound && length > WINDOW) searched = searchTail(length, head, read)
    return if (searched == MotionPhotoDetectionResult.NotFound && malformed != null) malformed else searched
}

/**
 * Null when an MP4 begins where the XMP says. The XMP counts from the end of the file and outlives
 * the clip: it stays when an app rewrites the photo or the file was cut off, and it points beside
 * the clip when Samsung's trailer follows it.
 */
private fun notAClip(range: MotionVideoRange, length: Long, read: (Long, Int) -> ByteArray): MotionPhotoDetectionResult.Failure? {
    val start = read(range.offset, minOf(range.length, 8).toInt())
    if (start.size == 8 && start.ascii(4) == "ftyp") return null
    return MotionPhotoDetectionResult.Failure(IOException("No clip where the XMP names one: " +
        "${start.hex(8)} at ${range.offset}, ${range.length} bytes, in a file of $length bytes"))
}

/**
 * Follows the directory a Samsung camera writes at the end of the file, little endian:
 * ```
 * per block   0, type (2 x u16), name length (u32), name, data
 * directory   "SEFH", version, entry count, then per block:
 *             0, type (2 x u16), distance from the block to the directory, block size (u32)
 * end of file directory length (u32), "SEFT"
 * ```
 * The data of block type 0x0a30 ("MotionPhoto_Data") is the MP4 itself, or 12 bytes that point to
 * it: "mpv2", absolute start and length (big endian u32). HEIC files use the second form.
 * Layout: ProcessSamsung in https://github.com/exiftool/exiftool/blob/master/lib/Image/ExifTool/Samsung.pm
 *
 * Every number is untrusted; u32 values are kept in a Long, so no sum here overflows. Reads 8
 * bytes, the directory (at most 64 KiB, ExifTool's bound too), 8 and 12 bytes. Returns null when
 * the file does not end in a directory and NotFound when the directory lists no clip.
 */
private fun samsungDirectory(length: Long, read: (Long, Int) -> ByteArray): MotionPhotoDetectionResult? {
    val directory = samsungEntries(length, read) { return malformed(it) } ?: return null
    val start = length - 8 - directory.size
    val entry = directory.entries().firstOrNull { directory.blockType(it) == 0x0a30 }
        ?: return MotionPhotoDetectionResult.NotFound

    val distance = directory.u32(entry + 4)
    val blockSize = directory.u32(entry + 8)
    if (distance > start || blockSize > distance || blockSize < 8) {
        return malformed("clip block of size $blockSize, $distance bytes before the directory at $start")
    }
    val block = start - distance
    val nameLength = read(block, 8).u32(4)
    val dataStart = block + 8 + nameLength
    val dataLength = blockSize - 8 - nameLength
    if (dataLength < 0) return malformed("name length $nameLength in the clip block of size $blockSize at $block")
    if (dataLength < 12) return malformed("clip block at $block holds $dataLength bytes")

    val data = read(dataStart, 12)
    if (data.ascii(4) == "ftyp") return MotionPhotoDetectionResult.Found(MotionVideoRange(dataStart, dataLength))
    if (data.ascii(0) != "mpv2") return malformed("neither an MP4 nor mpv2 but ${data.hex(12)} at $dataStart")
    val clipStart = data.u32(4, ByteOrder.BIG_ENDIAN)
    val clipLength = data.u32(8, ByteOrder.BIG_ENDIAN)
    if (clipStart == 0L || clipLength == 0L || clipLength > length - clipStart) {
        return malformed("mpv2 clip of $clipLength bytes at $clipStart in a file of $length bytes")
    }
    return MotionPhotoDetectionResult.Found(MotionVideoRange(clipStart, clipLength))
}

/** The checked directory of [samsungDirectory], or null when the file does not end in one. */
private inline fun samsungEntries(
    length: Long, read: (Long, Int) -> ByteArray, malformed: (String) -> Nothing
): ByteArray? {
    if (length < 8) return null
    val end = read(length - 8, 8)
    if (end.ascii(4) != "SEFT") return null
    val size = end.u32(0)
    val start = length - 8 - size
    if (size !in 12..MAX_DIRECTORY || start < 0) malformed("directory length $size in a file of $length bytes")
    val directory = read(start, size.toInt())
    if (directory.ascii(0) != "SEFH") malformed("not SEFH but ${directory.hex(4)} at $start")
    val count = directory.u32(8)
    if (count > (size - 12) / 12) malformed("$count entries in a directory of $size bytes")
    return directory
}

/** Where the entries of a checked directory start. */
private fun ByteArray.entries() = (1..u32(8).toInt()).map { 12 * it }

private fun ByteArray.blockType(entry: Int) = (u32(entry) ushr 16).toInt()

/** The types of the blocks a Samsung camera or editor added to the file; empty without a directory. */
internal fun samsungBlockTypes(
    length: Long, read: (Long, Int) -> ByteArray, onMalformed: (String) -> Unit
): Set<Int> {
    val directory = samsungEntries(length, read) { onMalformed(it); return emptySet() } ?: return emptySet()
    return directory.entries().mapTo(HashSet(), directory::blockType)
}

private fun malformed(reason: String) =
    MotionPhotoDetectionResult.Failure(IOException("Malformed Samsung trailer: $reason"))

private fun ByteArray.u32(at: Int, order: ByteOrder = ByteOrder.LITTLE_ENDIAN): Long =
    ByteBuffer.wrap(this).order(order).getInt(at).toLong() and 0xffffffffL

private fun ByteArray.ascii(at: Int) = String(this, at, 4, Charsets.US_ASCII)

private fun ByteArray.hex(size: Int) = take(size).joinToString("") { "%02x".format(it) }

private fun searchTail(length: Long, head: ByteArray, read: (Long, Int) -> ByteArray): MotionPhotoDetectionResult {
    val start = length - WINDOW
    // Reuse overlapping bytes for small photos so the head is not read twice.
    val tail = if (start < WINDOW) {
        head.copyOfRange(start.toInt(), WINDOW) + read(WINDOW.toLong(), start.toInt())
    } else {
        read(start, WINDOW)
    }
    val index = tail.toString(Charsets.ISO_8859_1).indexOf(MARKER)
    if (index < 0) return MotionPhotoDetectionResult.NotFound
    val after = index + MARKER.length
    val header = tail.copyOfRange(index, minOf(after + 12, tail.size))
    val samsung = MotionPhotoDetector.detectWithDiagnostics(header, length)
    // Only the versionless layout starts immediately after the marker. The other
    // layouts already use absolute offsets or distances from the real EOF.
    if (samsung is MotionPhotoDetectionResult.Found && samsung.range.offset == MARKER.length.toLong() &&
        header.size >= MARKER.length + 8 && header.ascii(MARKER.length + 4) == "ftyp"
    ) {
        val offset = start + after
        return MotionPhotoDetectionResult.Found(MotionVideoRange(offset, length - offset))
    }
    return samsung
}
