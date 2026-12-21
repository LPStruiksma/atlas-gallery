package nl.atlas.gallery.featuremedia

import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MotionPhotoLookupTest {
    private val uri = "content://media/images/1"

    @Test fun cacheHitSkipsReadsAndNewRevisionReadsAgain() = runBlocking {
        val reads = mutableListOf<Long>()
        val xmp = """<x:xmpmeta xmlns:c="http://ns.google.com/photos/1.0/camera/"
            c:MicroVideo="1" c:MicroVideoOffset="240"></x:xmpmeta>""".toByteArray()
        val lookup = MotionPhotoLookup {
            detectMotionPhoto(1_000_000L) { offset, size ->
                reads.add(offset)
                xmp.copyOf(size)
            }
        }
        val found = lookup.lookup(uri, "a", 1)
        assertEquals(MotionPhotoDetectionResult.Found(MotionVideoRange(999_760, 240)), found)
        assertSame(found, lookup.lookup(uri, "a", 1))
        assertEquals(listOf(0L), reads)
        lookup.lookup(uri, "a", 2)
        assertEquals(listOf(0L, 0L), reads)
    }

    @Test fun hitRefreshesLeastRecentlyUsedOrder() = runBlocking {
        var opens = 0
        val lookup = MotionPhotoLookup(capacity = 2) {
            opens++
            MotionPhotoDetectionResult.NotFound
        }
        for (key in listOf("a", "b", "a", "c", "a")) lookup.lookup(uri, key, 1)
        assertEquals(3, opens)
        lookup.lookup(uri, "b", 1)
        assertEquals(4, opens)
    }

    @Test fun missingUriKeepsOriginalCauseAndCachesFailure() = runBlocking {
        val cause = FileNotFoundException(uri)
        val lookup = MotionPhotoLookup { throw cause }
        val failure = lookup.lookup(uri, "a", 1) as MotionPhotoDetectionResult.Failure
        assertSame(cause, failure.cause)
        assertSame(failure, lookup.lookup(uri, "a", 1))
    }

    @Test fun overlappingWindowsReadEachByteOnce() {
        val window = 256 * 1024
        val bytes = ByteArray(window + 300)
        "MotionPhoto_Data".toByteArray().copyInto(bytes, window - 16)
        (byteArrayOf(0, 0, 0, 24) + "ftyp".toByteArray()).copyInto(bytes, window)
        var next = 0
        val result = detectMotionPhoto(bytes.size.toLong()) { offset, size ->
            assertEquals(next.toLong(), offset)
            next += size
            bytes.copyOfRange(offset.toInt(), next)
        }
        assertEquals(bytes.size, next)
        assertEquals(MotionPhotoDetectionResult.Found(MotionVideoRange(window.toLong(), 300)), result)
    }

    @Test fun boundedTailPreservesSamsungFileOffsets() {
        val length = 5_000_000_000L
        val marker = "MotionPhoto_Data".toByteArray()
        fun detect(header: ByteArray): MotionPhotoDetectionResult {
            val reads = mutableListOf<Pair<Long, Int>>()
            val result = detectMotionPhoto(length) { offset, size ->
                reads.add(offset to size)
                ByteArray(size).also {
                    if (offset > 0) (marker + header).copyInto(it, size - 300 - marker.size)
                }
            }
            val window = 256 * 1024
            assertEquals(listOf(0L to window, (length - window) to window), reads)
            return result
        }
        val fromEnd = MotionPhotoDetectionResult.Found(MotionVideoRange(length - 300, 300))
        assertEquals(fromEnd, detect(byteArrayOf(0, 0, 0, 24) + "ftypisom".toByteArray()))
        assertEquals(fromEnd, detect(byteArrayOf(0, 0, 1, 44)))
        assertEquals(
            MotionPhotoDetectionResult.Found(MotionVideoRange(512, 256)),
            detect("mpv2".toByteArray() + byteArrayOf(0, 0, 2, 0, 0, 0, 1, 0)),
        )
    }
}
