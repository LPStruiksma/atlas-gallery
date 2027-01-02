package nl.atlas.gallery.featureshare

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32

class ShareLocationSanitizerTest {
    private lateinit var root: File
    @Before fun setup() { root = Files.createTempDirectory("sanitizer").toFile() }
    @After fun cleanup() { root.deleteRecursively() }

    private class SyntheticSource(var bytes: ByteArray, var id: ShareLocationSanitizer.Identity) : ShareLocationSanitizer.Source {
        var after: ShareLocationSanitizer.Identity? = null
        private var calls = 0
        override fun identity() = if (calls++ == 0) id else after ?: id
        override fun open() = ByteArrayInputStream(bytes)
    }
    private fun source(bytes: ByteArray, mime: String) = SyntheticSource(bytes,
        ShareLocationSanitizer.Identity("content://synthetic/7", 7, bytes.size.toLong(), 11, 3, mime, true))

    @Test fun pngStripsEveryTextAndExifCarrierButPreservesPixelsAndColor() {
        val input = png(chunk("IHDR", byteArrayOf(0,0,0,1,0,0,0,1,8,2,0,0,0)),
            chunk("sRGB", byteArrayOf(0)), chunk("eXIf", "GPS".toByteArray()),
            chunk("tEXt", "City\u0000synthetic-place".toByteArray()), chunk("IDAT", byteArrayOf(1,2,3)), chunk("IEND", byteArrayOf()))
        val result = ShareLocationSanitizer(root).sanitize(source(input, "image/png")) as ShareLocationSanitizer.Result.Verified
        val out = result.handle.open().use { it.readBytes() }
        assertFalse(String(out, Charsets.ISO_8859_1).contains("synthetic-place"))
        assertTrue(String(out, Charsets.ISO_8859_1).contains("sRGB"))
        assertTrue(String(out, Charsets.ISO_8859_1).contains("IDAT"))
        assertEquals(ShareLocationSanitizer.OriginalLocation.PRESENT, result.originalLocation)
        assertEquals(input.size.toLong(), result.source.identity.size)
        assertEquals(64, result.source.inputSha256.length)
        result.handle.close(); assertFalse(result.handle.file.exists())
    }

    @Test fun webpStripsExifAndXmpWhileRetainingCompressedPayload() {
        val payload = byteArrayOf(9,8,7,6)
        val input = webp(riffChunk("EXIF", "GPS".toByteArray()), riffChunk("XMP ", "place".toByteArray()), riffChunk("VP8 ", payload))
        val result = ShareLocationSanitizer(root).sanitize(source(input, "image/webp")) as ShareLocationSanitizer.Result.Verified
        val out = result.handle.open().use { it.readBytes() }
        assertFalse(String(out).contains("EXIF")); assertFalse(String(out).contains("XMP "))
        assertArrayEquals(payload, out.copyOfRange(out.size - payload.size, out.size))
        result.handle.close()
    }

    @Test fun allOtherAllowlistedFormatsAreAttemptedAndConcretelyDeclined() {
        val samples = listOf(
            "image/jpeg" to byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()),
            "image/heic" to (byteArrayOf(0,0,0,16) + "ftypheic".toByteArray() + byteArrayOf(0,0,0,0)),
            "image/heif" to (byteArrayOf(0,0,0,16) + "ftypheif".toByteArray() + byteArrayOf(0,0,0,0)),
        )
        for ((mime, bytes) in samples) {
            val r = ShareLocationSanitizer(root).sanitize(source(bytes, mime))
            assertTrue("$mime: $r", r is ShareLocationSanitizer.Result.Declined)
            assertTrue((r as ShareLocationSanitizer.Result.Declined).reason.isNotBlank())
        }
    }

    @Test fun mismatchUnknownMalformedStaleCanceledAndShortReadExposeNoHandle() {
        val good = png(chunk("IHDR", ByteArray(13)), chunk("IDAT", byteArrayOf(1)), chunk("IEND", byteArrayOf()))
        assertTrue(ShareLocationSanitizer(root).sanitize(source(good, "image/jpeg")) is ShareLocationSanitizer.Result.Declined)
        val malformed = good.copyOf(good.size - 1)
        assertTrue(ShareLocationSanitizer(root).sanitize(source(malformed, "image/png")) is ShareLocationSanitizer.Result.Failed)
        val stale = source(good, "image/png").also { it.after = it.id.copy(modified = 12) }
        assertSame(ShareLocationSanitizer.Result.Stale, ShareLocationSanitizer(root).sanitize(stale))
        assertSame(ShareLocationSanitizer.Result.Canceled, ShareLocationSanitizer(root).sanitize(source(good, "image/png")) { true })
        val short = source(good, "image/png").also { it.id = it.id.copy(size = good.size + 1L) }
        assertTrue(ShareLocationSanitizer(root).sanitize(short) is ShareLocationSanitizer.Result.Failed)
        assertTrue(root.listFiles().orEmpty().none { it.name.startsWith("work-") })
    }

    @Test fun unavailableIdentityOversizeAndOrphansFailClosed() {
        val good = png(chunk("IHDR", ByteArray(13)), chunk("IDAT", byteArrayOf(1)), chunk("IEND", byteArrayOf()))
        val unknown = source(good, "image/png").also { it.id = it.id.copy(provenanceKnown = false) }
        assertTrue(ShareLocationSanitizer(root).sanitize(unknown) is ShareLocationSanitizer.Result.Declined)
        val orphan = File(root, "work-dead.input").apply { writeText("synthetic") }
        ShareLocationSanitizer(root).sanitize(source(good, "image/png"))
        assertFalse(orphan.exists())
        val over = source(byteArrayOf(1), "image/png").also { it.id = it.id.copy(size = ShareLocationSanitizer.MAX_BYTES + 1) }
        assertTrue(ShareLocationSanitizer(root).sanitize(over) is ShareLocationSanitizer.Result.Declined)
    }

    private fun png(vararg chunks: ByteArray) = byteArrayOf(137.toByte(),80,78,71,13,10,26,10) + chunks.flatMap { it.asIterable() }.toByteArray()
    private fun chunk(type: String, data: ByteArray): ByteArray {
        val body = type.toByteArray() + data; val crc = CRC32().apply { update(body) }.value.toInt()
        return be(data.size) + body + be(crc)
    }
    private fun webp(vararg chunks: ByteArray): ByteArray { val body = "WEBP".toByteArray() + chunks.flatMap { it.asIterable() }.toByteArray(); return "RIFF".toByteArray() + le(body.size) + body }
    private fun riffChunk(type: String, data: ByteArray) = type.toByteArray() + le(data.size) + data + if (data.size % 2 == 1) byteArrayOf(0) else byteArrayOf()
    private fun be(n: Int) = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
    private fun le(n: Int) = byteArrayOf(n.toByte(), (n ushr 8).toByte(), (n ushr 16).toByte(), (n ushr 24).toByte())
}
