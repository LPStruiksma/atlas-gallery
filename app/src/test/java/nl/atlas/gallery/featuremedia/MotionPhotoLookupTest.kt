package nl.atlas.gallery.featuremedia

import java.io.FileNotFoundException
import java.io.IOException
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionPhotoLookupTest {
    private val uri = "content://media/images/1"
    private val window = 256 * 1024

    @Test fun cacheHitSkipsReadsAndNewRevisionReadsAgain() = runBlocking {
        val reads = mutableListOf<Long>()
        val xmp = """<x:xmpmeta xmlns:c="http://ns.google.com/photos/1.0/camera/"
            c:MicroVideo="1" c:MicroVideoOffset="240"></x:xmpmeta>""".toByteArray()
        val lookup = MotionPhotoLookup {
            detectMotionPhoto(1_000_000L) { offset, size ->
                reads.add(offset)
                if (offset == 0L) xmp.copyOf(size) else mp4(size)
            }
        }
        val found = lookup.lookup(uri, "a", 1)
        assertEquals(MotionPhotoDetectionResult.Found(MotionVideoRange(999_760, 240)), found)
        assertSame(found, lookup.lookup(uri, "a", 1))
        assertEquals(listOf(0L, 999_760L), reads)
        lookup.lookup(uri, "a", 2)
        assertEquals(listOf(0L, 999_760L, 0L, 999_760L), reads)
    }

    /** The same address, another file: an app that opens its photos here gives no date with them. */
    @Test fun answerWithoutADateOfChangeIsNotKept() = runBlocking {
        val clip = MotionPhotoDetectionResult.Found(MotionVideoRange(100, 50))
        var now: MotionPhotoDetectionResult = MotionPhotoDetectionResult.NotFound
        val lookup = MotionPhotoLookup { now }
        assertEquals(MotionPhotoDetectionResult.NotFound, lookup.lookup(uri, null, 0))
        now = clip
        assertEquals(clip, lookup.lookup(uri, null, 0))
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

    @Test fun missingUriKeepsOriginalCause() = runBlocking {
        val cause = FileNotFoundException(uri)
        val failure = MotionPhotoLookup { throw cause }.lookup(uri, "a", 1) as MotionPhotoDetectionResult.Failure
        assertSame(cause, failure.cause)
    }

    @Test fun readErrorIsNotKeptSoTheNextLookupFindsTheClip() = runBlocking {
        val file = samsungFile(clip = mp4(3_000_000))
        val cause = IOException("pread failed: EIO")
        var opens = 0
        val lookup = MotionPhotoLookup {
            opens++
            // The first open fails after the head, where the directory is read.
            detectMotionPhoto(file.length) { offset, size ->
                if (opens == 1 && offset > 0) throw cause
                file.read(offset, size)
            }
        }
        assertSame(cause, (lookup.lookup(uri, "a", 1) as MotionPhotoDetectionResult.Failure).cause)
        assertEquals(MotionPhotoDetectionResult.Found(file.clip), lookup.lookup(uri, "a", 1))
        lookup.lookup(uri, "a", 1)
        assertEquals(2, opens)
    }

    @Test fun malformedDirectoryIsKeptBecauseTheSameBytesGiveTheSameAnswer() = runBlocking {
        val file = samsungFile(clip = mp4(3_000_000), blockSize = -1)
        var opens = 0
        val lookup = MotionPhotoLookup {
            opens++
            file.detect()
        }
        val failure = lookup.lookup(uri, "a", 1)
        assertTrue("$failure", failure is MotionPhotoDetectionResult.Failure)
        assertSame(failure, lookup.lookup(uri, "a", 1))
        assertEquals(1, opens)
        lookup.lookup(uri, "a", 2)
        assertEquals(2, opens)
    }

    @Test fun cachedAnswerDoesNotWaitForAnotherPhotosRead() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val lookup = MotionPhotoLookup {
            if (it == "slow") {
                started.countDown()
                check(release.await(30, TimeUnit.SECONDS)) { "the slow read was never released" }
            }
            MotionPhotoDetectionResult.NotFound
        }
        lookup.lookup(uri, "a", 1)
        val slow = async { lookup.lookup("slow", "b", 1) }
        try {
            // Suspends rather than blocks, so the slow lookup can start on this event loop.
            while (started.count > 0) delay(1)
            assertEquals(MotionPhotoDetectionResult.NotFound, withTimeout(10_000) { lookup.lookup(uri, "a", 1) })
        } finally {
            release.countDown()
        }
        assertEquals(MotionPhotoDetectionResult.NotFound, slow.await())
    }

    @Test fun aFileThatDoesNotOpenHoldsUpNoOtherAndIsReadOnce() = runBlocking {
        val clip = MotionPhotoDetectionResult.Found(MotionVideoRange(100, 50))
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val opened = java.util.concurrent.CopyOnWriteArrayList<String>()
        val lookup = MotionPhotoLookup {
            opened += it
            if (it == "cloud") {
                started.countDown()
                check(release.await(30, TimeUnit.SECONDS)) { "the slow read was never released" }
            }
            clip
        }
        val slow = async { lookup.lookup("cloud", "a", 1) }
        try {
            while (started.count > 0) delay(1)
            // Swiped away and back: it waits for the read that is under way.
            val again = async { lookup.lookup("cloud", "a", 1) }
            assertEquals("another photo", clip, withTimeout(10_000) { lookup.lookup(uri, "b", 1) })
            assertTrue(slow.isActive && again.isActive)
            release.countDown()
            assertEquals(clip, slow.await())
            assertSame(clip, again.await())
        } finally {
            release.countDown()
        }
        assertEquals(listOf("cloud", uri), opened)
    }

    /** An app that rewrites a photo keeps the XMP and drops the clip: there is nothing to play. */
    @Test fun xmpOfAClipThatIsGoneIsNoClipAndSaysWhatIsThere() {
        for ((name, xmp) in listOf("container" to containerXmp(3_000_000), "MicroVideo" to microVideoXmp(3_000_000))) {
            // Still longer than the clip was, so the range fits the file.
            val file = FakeFile(5_000_000, mapOf(4L to xmp, 2_000_000L to byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)))
            val result = file.detect()
            assertTrue("$name: $result", result is MotionPhotoDetectionResult.Failure)
            assertEquals(name, "No clip where the XMP names one: 0102030405060708 at 2000000, 3000000 bytes, " +
                "in a file of 5000000 bytes", (result as MotionPhotoDetectionResult.Failure).cause.message)
            assertEquals(name, listOf(0L to window, 2_000_000L to 8, 4_999_992L to 8), file.reads)
        }
    }

    /** Counted from the end, a clip that lost its last bytes would begin inside the still. */
    @Test fun xmpOfAClipThatIsCutOffIsNoClip() {
        val file = FakeFile(5_000_000, mapOf(4L to containerXmp(3_000_000), 2_000_000L to mp4(3_000_000)))
        assertEquals(MotionPhotoDetectionResult.Found(MotionVideoRange(2_000_000, 3_000_000)), file.detect())
        assertEquals(listOf(0L to window, 2_000_000L to 8), file.reads)
        for (cut in listOf(1, 4, 8, 1_000, 1_900_000)) {
            val result = file.truncated(cut).detect()
            assertTrue("cut $cut: $result", result is MotionPhotoDetectionResult.Failure)
        }
        // Less than the clip's own length is left: the XMP names no range at all.
        assertEquals(MotionPhotoDetectionResult.NotFound, file.truncated(2_500_000).detect())
        // Nor is there room for a clip in fewer than eight bytes, at the very end of the file.
        val tiny = FakeFile(1_000, mapOf(4L to microVideoXmp(5)))
        assertTrue("${tiny.detect()}", tiny.detect() is MotionPhotoDetectionResult.Failure)
    }

    /** With both, the trailer stands between the clip and the end that the XMP counts from. */
    @Test fun aSamsungPhotoWithXmpTooIsFoundThroughItsDirectory() {
        for (still in listOf(1_500_000, 100_000)) {
            val file = samsungFile(still = still, clip = mp4(3_000_000), xmp = containerXmp(3_000_000))
            assertEquals("still $still", MotionPhotoDetectionResult.Found(file.clip), file.detect())
        }
        // Cut off with its directory: what is left of the clip is not offered.
        val cut = samsungFile(still = 100_000, clip = mp4(3_000_000), xmp = containerXmp(2_000_000)).truncated(1_000)
        assertTrue("${cut.detect()}", cut.detect() is MotionPhotoDetectionResult.Failure)
        // A directory without a clip in it is as good as no directory.
        val none = samsungFile(clip = mp4(3_000_000), type = 0x0a01, xmp = containerXmp(2_000_000))
        assertTrue("${none.detect()}", none.detect() is MotionPhotoDetectionResult.Failure)
        // Both are wrong: the log gets both reasons.
        val both = samsungFile(clip = mp4(3_000_000), directoryLength = 11, xmp = containerXmp(2_000_000))
            .without("MotionPhoto_Data").detect() as MotionPhotoDetectionResult.Failure
        assertTrue("${both.cause}", "No clip where the XMP names one" in both.cause.message.orEmpty())
        assertTrue("directory length 11" in both.cause.suppressed.single().message.orEmpty())
    }

    @Test fun samsungClipLargerThanTheWindowIsFoundThroughTheDirectory() {
        val file = samsungFile(clip = mp4(5_000_000))
        assertEquals(MotionPhotoDetectionResult.Found(file.clip), file.detect())
        assertEquals(5_000_000L, file.clip.length)
        assertEquals(
            listOf(0L to window, (file.length - 8) to 8, file.directory, file.block to 8, file.clip.offset to 12),
            file.reads,
        )
    }

    @Test fun samsungHeaderPointingAtALargeClipIsFoundThroughTheDirectory() {
        // HEIC layout: the clip stands before the trailer and the block only holds its place.
        val clipStart = 2_000_000L
        val file = samsungFile(still = 7_000_000, clip = "mpv2".toByteArray() + be(clipStart.toInt(), 4_900_000))
        assertEquals(MotionPhotoDetectionResult.Found(MotionVideoRange(clipStart, 4_900_000)), file.detect())
        assertEquals(
            listOf(0L to window, (file.length - 8) to 8, file.directory, file.block to 8, file.clip.offset to 12),
            file.reads,
        )
    }

    @Test fun smallSamsungPhotoEndsTheClipBeforeTheDirectoryWithoutAnotherRead() {
        val file = samsungFile(still = 1_000, clip = mp4(500))
        assertEquals(MotionPhotoDetectionResult.Found(file.clip), file.detect())
        assertEquals(500L, file.clip.length)
        assertEquals(listOf(0L to file.length.toInt()), file.reads)
    }

    @Test fun samsungPhotoWithoutAClipIsAnsweredByItsDirectory() {
        val file = samsungFile(clip = mp4(3_000_000), type = 0x0a01)
        assertEquals(MotionPhotoDetectionResult.NotFound, file.detect())
        assertEquals(listOf(0L to window, (file.length - 8) to 8, file.directory), file.reads)
    }

    @Test fun malformedDirectoryNamesTheBadValueAndStaysBounded() {
        val max = -1 // 0xffffffff in the file
        val cases = listOf(
            "directory length 0" to samsungFile(directoryLength = 0),
            "directory length 11" to samsungFile(directoryLength = 11),
            "directory length 65537" to samsungFile(directoryLength = 65_537),
            "directory length 4294967295" to samsungFile(directoryLength = max),
            "directory length 60000" to samsungFile(still = 100, clip = mp4(40), directoryLength = 60_000),
            "not SEFH" to samsungFile(magic = "SEFX"),
            "4294967295 entries" to samsungFile(count = max),
            "3 entries" to samsungFile(count = 3),
            "4294967295 bytes before" to samsungFile(distance = max),
            "0 bytes before" to samsungFile(distance = 0),
            "size 4294967295" to samsungFile(blockSize = max),
            "size 7" to samsungFile(blockSize = 7),
            "name length 4294967295" to samsungFile(nameLength = max),
            "name length 3000017" to samsungFile(nameLength = 3_000_017),
            "holds 11 bytes" to samsungFile(clip = ByteArray(11)),
            "6e6f7420616e206d70342121" to samsungFile(clip = "not an mp4!!".toByteArray()),
            "4294967295 bytes at 4294967295" to samsungFile(clip = "mpv2".toByteArray() + be(max, max)),
            "4294967295 bytes at 16" to samsungFile(clip = "mpv2".toByteArray() + be(16, max)),
            "0 bytes at 16" to samsungFile(clip = "mpv2".toByteArray() + be(16, 0)),
            "16 bytes at 0" to samsungFile(clip = "mpv2".toByteArray() + be(0, 16)),
        )
        for ((reason, file) in cases) {
            // Without the name there is nothing for the fallback search to find.
            val result = file.without("MotionPhoto_Data").detect()
            assertTrue("$reason: $result", result is MotionPhotoDetectionResult.Failure)
            val cause = (result as MotionPhotoDetectionResult.Failure).cause
            assertTrue("$reason: $cause", cause is IOException && reason in cause.message.orEmpty())
        }
    }

    @Test fun malformedDirectoryStillFindsAClipInTheTail() {
        val file = samsungFile(clip = mp4(100_000), directoryLength = 0)
        assertEquals(
            MotionPhotoDetectionResult.Found(MotionVideoRange(file.clip.offset, file.length - file.clip.offset)),
            file.detect(),
        )
    }

    @Test fun truncatedTrailerIsNotFound() {
        val file = samsungFile(clip = mp4(3_000_000))
        for (cut in listOf(1, 7, 8, 30, 1_000)) {
            assertEquals("cut $cut", MotionPhotoDetectionResult.NotFound, file.truncated(cut).detect())
        }
    }

    @Test fun randomDirectoriesNeverThrowOrReadOutOfBounds() {
        val random = Random(2137)
        repeat(500) {
            fun value(sane: Int) = if (random.nextInt(3) > 0) sane else random.nextInt() ushr random.nextInt(32)
            samsungFile(
                still = random.nextInt(600_000),
                clip = ByteArray(random.nextInt(40)).also(random::nextBytes),
                directoryLength = value(36),
                count = value(2),
                distance = value(64),
                blockSize = value(48),
                nameLength = value(16),
            ).detect()
        }
    }

    @Test fun overlappingWindowsDoNotReadTheHeadTwice() {
        val file = FakeFile(
            window + 300L,
            mapOf(
                window - 16L to "MotionPhoto_Data".toByteArray(),
                window.toLong() to byteArrayOf(0, 0, 0, 24) + "ftyp".toByteArray(),
            ),
        )
        assertEquals(MotionPhotoDetectionResult.Found(MotionVideoRange(window.toLong(), 300)), file.detect())
        assertEquals(listOf(0L to window, window + 292L to 8, window.toLong() to 300), file.reads)
    }

    @Test fun boundedTailPreservesSamsungFileOffsets() {
        val length = 5_000_000_000L
        val marker = "MotionPhoto_Data".toByteArray()
        fun detect(header: ByteArray): MotionPhotoDetectionResult {
            val file = FakeFile(length, mapOf(length - 300 - marker.size to marker + header))
            val result = file.detect()
            assertEquals(listOf(0L to window, (length - 8) to 8, (length - window) to window), file.reads)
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

    /** A file of zeros except for [parts]. It records every read and refuses one outside the file. */
    private open class FakeFile(val length: Long, val parts: Map<Long, ByteArray>) {
        val reads = mutableListOf<Pair<Long, Int>>()

        /** Runs the detection and checks the read budget stated in the KDoc of [detectMotionPhoto]. */
        fun detect(): MotionPhotoDetectionResult {
            reads.clear()
            val result = detectMotionPhoto(length, ::read)
            assertTrue("reads $reads", reads.size <= 6 && reads.sumOf { it.second } <= 576 * 1024 + 28)
            return result
        }

        fun read(offset: Long, size: Int): ByteArray {
            assertTrue("$size bytes at $offset of $length", offset >= 0 && size >= 0 && size <= length - offset)
            reads.add(offset to size)
            val bytes = ByteArray(size)
            for ((start, part) in parts) {
                val from = maxOf(offset, start)
                val to = minOf(offset + size, start + part.size)
                if (from < to) part.copyInto(bytes, (from - offset).toInt(), (from - start).toInt(), (to - start).toInt())
            }
            return bytes
        }

        fun without(text: String) = FakeFile(
            length,
            parts.mapValues { (_, part) ->
                String(part, Charsets.ISO_8859_1).replace(text, "x".repeat(text.length)).toByteArray(Charsets.ISO_8859_1)
            },
        )

        fun truncated(bytes: Int) = FakeFile(length - bytes, parts)
    }

    private class SamsungFile(
        length: Long,
        parts: Map<Long, ByteArray>,
        val block: Long,
        val clip: MotionVideoRange,
        val directory: Pair<Long, Int>,
    ) : FakeFile(length, parts)

    /**
     * The trailer Samsung writes after the still: named blocks, then the SEFH directory that gives
     * each block's distance back from the directory, then the directory length and SEFT. The
     * defaults make a valid file; each argument puts one other value in it.
     */
    private fun samsungFile(
        still: Int = 1_500_000,
        clip: ByteArray = mp4(3_000_000),
        type: Int = 0x0a30,
        nameLength: Int = 16,
        distance: Int? = null,
        blockSize: Int? = null,
        magic: String = "SEFH",
        count: Int = 2,
        directoryLength: Int? = null,
        xmp: ByteArray = ByteArray(0),
    ): SamsungFile {
        val name = "MotionPhoto_Data"
        val version = le(0x0a31 shl 16, 19) + "MotionPhoto_Version".toByteArray() + "mpv3".toByteArray()
        val header = le(type shl 16, nameLength) + name.toByteArray()
        val block = still.toLong()
        val clipStart = block + header.size
        val versionStart = clipStart + clip.size
        val directoryStart = versionStart + version.size
        val directory = magic.toByteArray() + le(
            101, count,
            type shl 16, distance ?: (directoryStart - block).toInt(), blockSize ?: (header.size + clip.size),
            0x0a31 shl 16, version.size, version.size,
        )
        val end = le(directoryLength ?: directory.size) + "SEFT".toByteArray()
        return SamsungFile(
            directoryStart + directory.size + end.size,
            mapOf(4L to xmp, block to header, clipStart to clip, versionStart to version, directoryStart to directory + end),
            block,
            MotionVideoRange(clipStart, clip.size.toLong()),
            directoryStart to directory.size,
        )
    }

    private fun microVideoXmp(clip: Int) = """<x:xmpmeta xmlns:c="http://ns.google.com/photos/1.0/camera/"
        c:MicroVideo="1" c:MicroVideoOffset="$clip"></x:xmpmeta>""".toByteArray()

    private fun containerXmp(clip: Int) = """<x:xmpmeta xmlns:d="http://ns.google.com/photos/1.0/container/"
        xmlns:i="http://ns.google.com/photos/1.0/container/item/"><d:Directory>
        <d:Item i:Mime="image/jpeg" i:Semantic="Primary"/>
        <d:Item i:Mime="video/mp4" i:Semantic="MotionPhoto" i:Length="$clip"/>
        </d:Directory></x:xmpmeta>""".toByteArray()

    private fun mp4(size: Int) = (byteArrayOf(0, 0, 0, 24) + "ftypisom".toByteArray()).copyOf(size)

    private fun le(vararg values: Int) =
        ByteArray(values.size * 4) { (values[it / 4] ushr (it % 4 * 8)).toByte() }

    private fun be(vararg values: Int) =
        ByteArray(values.size * 4) { (values[it / 4] ushr (24 - it % 4 * 8)).toByte() }
}
