package nl.atlas.gallery.featureshare

import java.nio.ByteBuffer
import nl.atlas.gallery.featureshare.ShareLocationSanitizer.Result
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HeifLocationSanitizerTest {
    @get:Rule val folder = TemporaryFolder()

    private fun int(n: Int) = ByteBuffer.allocate(4).putInt(n).array()
    private fun short(n: Int) = int(n).copyOfRange(2, 4)
    private fun box(type: String, data: ByteArray) = int(8 + data.size) + type.toByteArray() + data
    private fun full(type: String, data: ByteArray, version: Int = 0) =
        box(type, int(version shl 24) + data)

    private val grid = byteArrayOf(0, 0, 0, 0, 0, 32, 0, 32)
    private val tile = int(4) + byteArrayOf(38, 1, 23, 45)
    private val thumb = int(3) + byteArrayOf(38, 1, 67)
    // Big-endian TIFF, IFD0 GPS pointer to a GPSLatitudeRef entry.
    private val exif = int(0) + "MM".toByteArray() + short(42) + int(8) + short(1) +
        short(0x8825) + short(4) + int(1) + int(26) + int(0) +
        short(1) + short(1) + short(2) + int(2) + int(0x4e000000) + int(0)
    private val xmp = """<rdf:Description exif:GPSLatitude="12" City="synthetic-place"/>""".toByteArray()

    private fun fixture(
        brand: String, offset: Int = 0, target: Int = 2, property: String = "ispe",
        dinf: ByteArray = byteArrayOf(), reference: Int = 0, color: ByteArray = byteArrayOf(),
    ): ByteArray {
        val ftyp = box("ftyp", brand.toByteArray() + int(0) + "mif1heic".toByteArray())
        val start = ftyp.size + 8
        fun info(id: Int, type: String, extra: String = "") = full("infe",
            short(id) + short(0) + type.toByteArray() + byteArrayOf(0) + extra.toByteArray(), 2)
        val infos = full("iinf", short(5) + info(1, "grid") + info(2, "hvc1") + info(3, "hvc1") +
            info(4, "Exif") + info(5, "mime", "application/rdf+xml\u0000"))
        fun loc(id: Int, pos: Int, size: Int) =
            short(id) + short(if (id == 1) 1 else 0) + short(if (id == 2) reference else 0) +
                short(1) + int(pos) + int(size)
        val metadata = start + tile.size + thumb.size
        val locations = full("iloc", short(0x4400) + short(5) + loc(1, 0, grid.size) +
            loc(2, start, tile.size) + loc(3, start + tile.size, thumb.size) +
            loc(4, metadata + offset, exif.size) + loc(5, metadata + exif.size, xmp.size), 1)
        fun ref(type: String, from: Int, to: Int) = box(type, short(from) + short(1) + short(to))
        val refs = full("iref", ref("dimg", 1, target) + ref("thmb", 3, 1) +
            ref("cdsc", 4, 1) + ref("cdsc", 5, 1))
        val config = box("hvcC", byteArrayOf(1) + ByteArray(20) + byteArrayOf(3, 0))
        val primary = if (color.isEmpty()) byteArrayOf(1, 1) else byteArrayOf(2, 1, 3)
        val props = box("iprp", box("ipco", full(property, int(32) + int(32)) + config + color) +
            full("ipma", int(3) + short(1) + primary + short(2) + byteArrayOf(2, 1, -126) +
                short(3) + byteArrayOf(2, 1, -126)))
        return ftyp + box("mdat", tile + thumb + exif + xmp + "stale-location".toByteArray()) +
            full("meta", full("hdlr", int(0) + "pict".toByteArray() + ByteArray(13)) +
                full("pitm", short(1)) + infos + locations + refs + props + box("idat", grid) + dinf)
    }

    private fun sanitize(bytes: ByteArray, mime: String = "image/heic") =
        ShareLocationSanitizer(folder.root).sanitize(object : ShareLocationSanitizer.Source {
            override fun identity() = ShareLocationSanitizer.Identity(
                "content://synthetic/1", 1, bytes.size.toLong(), 1, 1, mime, true)
            override fun open() = bytes.inputStream()
        })

    @Test fun removesMetadataAndRetainsGridTileThumbnailAndProperties() {
        for ((brand, mime, sniffed) in listOf(
            Triple("heic", "image/heic", "image/heic"),
            Triple("mif1", "image/heif", "image/heif"),
            Triple("mif1", "image/heic", "image/heif"),
            Triple("heix", "image/heic", "image/heic"),
            Triple("heic", "image/heif", "image/heic"),
        )) {
            val input = fixture(brand)
            val snapshot = input.clone()
            val result = sanitize(input, mime)
            assertTrue(result.toString(), result is Result.Verified)
            result as Result.Verified
            assertEquals(sniffed, result.mime)
            assertEquals(mime, result.source.identity.declaredMime)
            assertEquals(ShareLocationSanitizer.OriginalLocation.PRESENT, result.originalLocation)
            assertArrayEquals(snapshot, input)
            val bytes = result.handle.use { it.file.readBytes() }
            val text = String(bytes, Charsets.ISO_8859_1)
            for (removed in listOf("Exif", "mime", "GPSLatitude", "synthetic-place", "cdsc",
                "stale-location", String(exif, Charsets.ISO_8859_1))) assertFalse(text.contains(removed))
            for (kept in listOf("dimg", "thmb", "ispe", "ipma")) assertTrue(text.contains(kept))
            val pos = text.indexOf("mdat") + 4
            val images = grid + tile + thumb
            assertArrayEquals(images, bytes.copyOfRange(pos, pos + images.size))
            // Decode the output tables directly, without using the sanitizer's reader.
            val locations = ByteBuffer.wrap(bytes)
            locations.position(text.indexOf("iloc") + 4)
            assertEquals(2 shl 24, locations.int)
            assertEquals(0x4400, locations.short.toInt())
            assertEquals(3, locations.int)
            var cursor = pos
            for ((index, image) in listOf(grid, tile, thumb).withIndex()) {
                assertEquals(index + 1, locations.int)
                assertEquals(0, locations.int)
                assertEquals(1, locations.short.toInt())
                assertEquals(cursor, locations.int)
                assertEquals(image.size, locations.int)
                cursor += image.size
            }
            val references = full("iref", box("dimg", int(1) + short(1) + int(2)) +
                box("thmb", int(3) + short(1) + int(1)), 1)
            val refStart = text.indexOf("iref") - 4
            assertArrayEquals(references, bytes.copyOfRange(refStart, refStart + references.size))
            val again = sanitize(bytes, mime) as Result.Verified
            assertEquals(ShareLocationSanitizer.OriginalLocation.UNKNOWN, again.originalLocation)
            again.handle.use { assertArrayEquals(bytes, it.file.readBytes()) }
        }
    }

    private fun dinf(entry: ByteArray) = box("dinf", full("dref", int(1) + entry))

    private fun verifiedCopy(input: ByteArray): ByteArray {
        val result = sanitize(input)
        assertTrue(result.toString(), result is Result.Verified)
        val bytes = (result as Result.Verified).handle.use { it.file.readBytes() }
        val text = String(bytes, Charsets.ISO_8859_1)
        for (removed in listOf("Exif", "mime", "GPSLatitude", "synthetic-place", String(exif, Charsets.ISO_8859_1))) {
            assertFalse(text.contains(removed))
        }
        return bytes
    }

    @Test fun selfContainedDataReferencesAreDropped() {
        val local = dinf(box("url ", int(1)))
        val expected = verifiedCopy(fixture("heic"))
        for (index in 0..1) {
            assertArrayEquals(expected, verifiedCopy(fixture("heic", dinf = local, reference = index)))
        }
    }

    private fun icc(tag: String, data: ByteArray, offset: Int = 144) =
        int(144 + data.size) + ByteArray(32) + "acsp".toByteArray() + ByteArray(88) +
            int(1) + tag.toByteArray() + int(offset) + int(data.size) + data

    @Test fun preservesIccColorPropertiesByteForByte() {
        val profile = icc("wtpt", "XYZ ".toByteArray() + ByteArray(16))
        for (type in listOf("prof", "rICC")) {
            val color = box("colr", type.toByteArray() + profile)
            val bytes = verifiedCopy(fixture("heic", color = color))
            val at = String(bytes, Charsets.ISO_8859_1).indexOf("colr") - 4
            assertArrayEquals(color, bytes.copyOfRange(at, at + color.size))
        }
    }

    private val motion = box("sefd", tile + "synthetic-clip|motion-location-42".toByteArray())

    @Test fun stripsSurplusAndMotionWhilePreservingStillAndDeclaredProfile() {
        val still = fixture("heic")
        assertArrayEquals(verifiedCopy(still), verifiedCopy(still + motion))
        val profile = icc("wtpt", ByteArray(488) { it.toByte() })
        assertEquals(632, profile.size)
        for (type in listOf("prof", "rICC")) {
            val color = box("colr", type.toByteArray() + profile)
            val expected = verifiedCopy(fixture("heic", color = color))
            for (extra in listOf(ByteArray(2), byteArrayOf(91, 92))) {
                val padded = box("colr", type.toByteArray() + profile + extra)
                for (trailer in listOf(byteArrayOf(), motion)) {
                    val input = fixture("heic", color = padded) + trailer
                    val snapshot = input.clone()
                    val bytes = verifiedCopy(input)
                    assertArrayEquals(snapshot, input)
                    assertArrayEquals(expected, bytes)
                    val text = String(bytes, Charsets.ISO_8859_1)
                    for (marker in listOf("sefd", "synthetic-clip", "motion-location-42")) {
                        assertFalse(text.contains(marker))
                    }
                    val buffer = ByteBuffer.wrap(bytes)
                    fun start(kind: String) = text.indexOf(kind) - 4
                    fun end(kind: String) = start(kind) + buffer.getInt(start(kind))
                    assertArrayEquals(color, bytes.copyOfRange(start("colr"), end("colr")))
                    assertEquals(end("colr"), end("ipco"))
                    assertEquals(end("ipco"), start("ipma"))
                    assertEquals(end("ipma"), end("iprp"))
                    assertEquals(end("iprp"), end("meta"))
                    assertEquals(bytes.size, end("meta"))
                    assertArrayEquals(grid + tile + thumb, bytes.copyOfRange(start("mdat") + 8, end("mdat")))
                    assertArrayEquals(bytes, verifiedCopy(bytes))
                }
            }
        }
    }

    @Test fun rejectsIccHeadersAndTagsOutsideDeclaredProfile() {
        fun input(profile: ByteArray) = fixture("heic", color = box("colr",
            "rICC".toByteArray() + profile + byteArrayOf(1, 2)))
        val profile = icc("wtpt", ByteArray(488))
        fun field(at: Int, value: Int) = profile.clone().also { ByteBuffer.wrap(it).putInt(at, value) }
        for ((bytes, reason) in listOf(
            field(0, 131) to "invalid ICC header",
            field(0, 635) to "invalid ICC header",
            field(36, 0) to "invalid ICC header",
            field(0, 143) to "ICC tag count=1",
            field(140, 490) to "ICC tag 'wtpt' offset=144 length=490",
            icc("XMP ", xmp) to "ICC tag 'XMP '",
        )) assertDeclined(input(bytes), reason)
    }

    @Test fun rejectsInvalidMotionTrailersAndImageStorageOutsideMdat() {
        val still = fixture("heic")
        val redirected = still + motion
        // Version 1 iloc, 16-byte entries, second item extent offset.
        val iloc = String(still, Charsets.ISO_8859_1).indexOf("iloc")
        ByteBuffer.wrap(redirected).putInt(iloc + 12 + 16 + 8, still.size + 8)
        for ((bytes, reason) in listOf(
            still + motion.copyOf(motion.size - 1) to "HEIF/sefd at",
            still + int(7) + "sefd".toByteArray() to "HEIF/sefd at",
            still + motion + motion to "duplicate sefd",
            still + motion + box("free", int(0)) to "sefd must be last",
            fixture("heic", dinf = motion) to "meta unsupported box sefd at",
            redirected to "iloc item=2 extent=0 index=0 method=0 invalid range",
            still + motion + box("loci", xmp) to "HEIF unsupported box loci at",
        )) assertDeclined(bytes, reason)
    }

    private fun assertDeclined(bytes: ByteArray, reason: String) {
        val result = sanitize(bytes)
        assertTrue(result.toString(), result is Result.Declined)
        result as Result.Declined
        assertTrue(result.reason, result.reason.contains(reason))
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun externalOrInvalidReferencesAndUnknownProfilesDecline() {
        for ((bytes, reason) in listOf(
            fixture("heic", dinf = dinf(full("url ", "file:///other".toByteArray() + 0))) to "external",
            fixture("heic", dinf = dinf(box("url ", int(1) + 0))) to "unexpected bytes",
            fixture("heic", dinf = dinf(box("uuid", int(1)))) to "dref unsupported box uuid at",
            fixture("heic", dinf = dinf(box("url ", int(1))), reference = 2) to "data_reference_index=2",
            fixture("heic", color = box("colr", "abcd".toByteArray())) to "opaque colr profile abcd at",
            fixture("heic", color = box("colr", "prof".toByteArray() + xmp)) to "invalid ICC",
            fixture("heic", color = box("colr", "rICC".toByteArray() + icc("XMP ", xmp))) to "ICC tag 'XMP '",
            fixture("heic", color = box("colr", "prof".toByteArray() + icc("wtpt", xmp, 145))) to "offset=145",
        )) {
            val result = sanitize(bytes) as Result.Declined
            assertTrue(result.reason, result.reason.contains(reason))
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
    }

    @Test fun crossFormatMismatchDeclinesWithBothMimeTypes() {
        val result = sanitize(fixture("heic"), "image/jpeg") as Result.Declined
        assertTrue(result.reason, result.reason.contains("declared=image/jpeg"))
        assertTrue(result.reason, result.reason.contains("sniffed=image/heic"))
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun malformedOrUnverifiableStructuresDeclineWithContext() {
        for ((bytes, reason) in listOf(
            fixture("heic").dropLast(1).toByteArray() to "meta",
            fixture("heic", offset = -1) to "overlap",
            fixture("heic", target = 99) to "99",
            fixture("heic", property = "uuid") to "uuid",
            fixture("heic") + box("loci", xmp) to "loci",
            fixture("heic").also { it[24 + 8 + 4] = 78 } to "NAL type 39",
        )) {
            val result = sanitize(bytes) as Result.Declined
            assertTrue(result.reason, result.reason.contains(reason))
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
    }
}
