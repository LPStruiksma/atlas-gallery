package nl.atlas.gallery.featuremedia

import android.content.ContentResolver
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Keeps the last 128 focused revisions, including negative results and original failures. */
internal class MotionPhotoLookup(
    private val capacity: Int = 128,
    private val read: (String) -> MotionPhotoDetectionResult,
) {
    constructor(resolver: ContentResolver) : this(read = { uri ->
        val descriptor = resolver.openFileDescriptor(Uri.parse(uri), "r")
            ?: throw FileNotFoundException("openFileDescriptor returned null for $uri")
        descriptor.use { file ->
            val stat = Os.fstat(file.fileDescriptor)
            if (!OsConstants.S_ISREG(stat.st_mode)) {
                throw IOException("No seekable file for $uri (st_mode=${stat.st_mode})")
            }
            val length = stat.st_size
            detectMotionPhoto(length) { offset, size ->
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
    })

    private val mutex = Mutex()
    private val cache = LinkedHashMap<Pair<String, Long>, MotionPhotoDetectionResult>(16, 0.75f, true)

    suspend fun lookup(uri: Uri, mediaKey: String, modifiedMillis: Long): MotionPhotoDetectionResult =
        lookup(uri.toString(), mediaKey, modifiedMillis)

    suspend fun lookup(uri: String, mediaKey: String, modifiedMillis: Long): MotionPhotoDetectionResult =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val key = mediaKey to modifiedMillis
                cache[key]?.let { return@withLock it }
                val result = try {
                    read(uri)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (cause: Exception) {
                    MotionPhotoDetectionResult.Failure(cause)
                }
                cache[key] = result
                if (cache.size > capacity) cache.remove(cache.keys.first())
                result
            }
        }
}

private const val WINDOW = 256 * 1024

/**
 * Reads the first 256 KiB (the large XMP head in MotionPhotoDetectorTest), then on a miss
 * at most the last 256 KiB for Samsung. The fixtures need a 16-byte marker and up to 12
 * following bytes (mpv2). A marker entirely in the skipped middle cannot be detected.
 */
internal fun detectMotionPhoto(length: Long, read: (Long, Int) -> ByteArray): MotionPhotoDetectionResult {
    val head = read(0, minOf(length, WINDOW.toLong()).toInt())
    val result = MotionPhotoDetector.detectWithDiagnostics(head, length)
    if (result != MotionPhotoDetectionResult.NotFound || length <= WINDOW) return result

    val start = length - WINDOW
    // Reuse overlapping bytes for small photos so no byte is read twice.
    val tail = if (start < WINDOW) {
        head.copyOfRange(start.toInt(), WINDOW) + read(WINDOW.toLong(), start.toInt())
    } else {
        read(start, WINDOW)
    }
    val marker = "MotionPhoto_Data"
    val index = tail.toString(Charsets.ISO_8859_1).indexOf(marker)
    if (index < 0) return result
    val after = index + marker.length
    val header = tail.copyOfRange(index, minOf(after + 12, tail.size))
    val samsung = MotionPhotoDetector.detectWithDiagnostics(header, length)
    // Only the versionless layout starts immediately after the marker. The other
    // layouts already use absolute offsets or distances from the real EOF.
    if (samsung is MotionPhotoDetectionResult.Found && samsung.range.offset == marker.length.toLong() &&
        header.size >= marker.length + 8 &&
        String(header, marker.length + 4, 4, Charsets.US_ASCII) == "ftyp"
    ) {
        val offset = start + after
        return MotionPhotoDetectionResult.Found(MotionVideoRange(offset, length - offset))
    }
    return samsung
}
