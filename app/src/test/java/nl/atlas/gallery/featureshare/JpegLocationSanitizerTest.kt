package nl.atlas.gallery.featureshare

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class JpegLocationSanitizerTest {
    @get:Rule val folder = TemporaryFolder()

    // Hand-built structural JPEGs: android.jar has no javax.imageio on the unit-test classpath, and
    // the sanitizer only validates marker structure, never decodes pixels.
    private fun segment(marker: Int, bytes: ByteArray) = ByteBuffer.allocate(bytes.size + 4)
        .put(-1).put(marker.toByte()).putShort((bytes.size + 2).toShort()).put(bytes).array()

    private fun syntheticJpeg(progressive: Boolean): ByteArray {
        val soi = byteArrayOf(-1, 0xd8.toByte())
        val dqt = segment(0xdb, byteArrayOf(0) + ByteArray(64) { 1 })
        val sof = segment(
            if (progressive) 0xc2 else 0xc0,
            byteArrayOf(8, 0, 3, 0, 4, 1, 1, 0x11, 0),
        )
        val dht = segment(0xc4, byteArrayOf(0) + byteArrayOf(1) + ByteArray(15) + byteArrayOf(0))
        val scan = segment(0xda, byteArrayOf(1, 1, 0, 0, 0x3f, 0)) + byteArrayOf(0x12, 0x34)
        val eoi = byteArrayOf(-1, 0xd9.toByte())
        return soi + dqt + sof + dht + scan + (if (progressive) scan else byteArrayOf()) + eoi
    }

    private val jpeg = syntheticJpeg(progressive = false)

    private fun inject(metadata: ByteArray) = jpeg.copyOf(2) + metadata + jpeg.copyOfRange(2, jpeg.size)

    private fun sanitize(bytes: ByteArray): ShareLocationSanitizer.Result =
        ShareLocationSanitizer(folder.root).sanitize(object : ShareLocationSanitizer.Source {
            override fun identity() = ShareLocationSanitizer.Identity(
                "content://synthetic/jpeg", 1, bytes.size.toLong(), 1, 1, "image/jpeg", true,
            )
            override fun open() = bytes.inputStream()
        })

    private fun exif(order: ByteOrder, gps: Boolean): ByteArray {
        val tiff = ByteBuffer.allocate(80).order(order)
        tiff.put(if (order == ByteOrder.BIG_ENDIAN) "MM".toByteArray() else "II".toByteArray())
        tiff.putShort(42).putInt(8).putShort(if (gps) 3 else 2)
        tiff.putShort(0x10f).putShort(2).putInt(6).putInt(50)
        tiff.putShort(0x112).putShort(3).putInt(1).putShort(6).putShort(0)
        if (gps) tiff.putShort(0x8825.toShort()).putShort(4).putInt(1).putInt(56)
        tiff.putInt(0)
        tiff.position(50)
        tiff.put("Atlas\u0000".toByteArray())
        if (gps) {
            tiff.putShort(1).putShort(18).putShort(2).putInt(6).putInt(74).putInt(0)
            tiff.put("WGS84\u0000".toByteArray())
        }
        return segment(0xe1, "Exif\u0000\u0000".toByteArray() + tiff.array())
    }

    @Test fun removesGpsAndPointerButPreservesOrientationMakeAndCompressedImage() {
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            val input = inject(exif(order, true))
            val original = input.clone()
            val result = sanitize(input) as ShareLocationSanitizer.Result.Verified
            assertEquals(ShareLocationSanitizer.OriginalLocation.PRESENT, result.originalLocation)
            result.handle.use { assertArrayEquals(inject(exif(order, false)), it.file.readBytes()) }
            assertArrayEquals(original, input)
        }
    }

    @Test fun stripsXmpIptcMpfAndGainMapIncludingSecondaryMetadata() {
        val xmp = segment(0xe1, "http://ns.adobe.com/xap/1.0/\u0000exif:GPSLatitude hdrgm:Version".toByteArray())
        val iptc = segment(0xed, "Photoshop 3.0\u00008BIM City".toByteArray())
        val mpf = segment(0xe2, "MPF\u0000".toByteArray())
        for (index in listOf(mpf, byteArrayOf())) {
            val input = inject(xmp + iptc + index) + inject(exif(ByteOrder.BIG_ENDIAN, true))
            val result = sanitize(input) as ShareLocationSanitizer.Result.Verified
            assertTrue(result.secondaryImageDropped)
            result.handle.use { assertArrayEquals(jpeg, it.file.readBytes()) }
        }
    }

    @Test fun progressiveImageKeepsAllScansAndDropsMetadataBetweenScans() {
        val clean = syntheticJpeg(progressive = true)
        val second = (1 until clean.size).filter { clean[it - 1] == (-1).toByte() && clean[it] == 0xda.toByte() }[1] - 1
        val input = clean.copyOf(second) + segment(0xed, "IPTC City".toByteArray()) + clean.copyOfRange(second, clean.size)
        val result = sanitize(input) as ShareLocationSanitizer.Result.Verified
        assertFalse(result.secondaryImageDropped)
        result.handle.use { assertArrayEquals(clean, it.file.readBytes()) }
    }

    @Test fun preservesNestedExifDateAndRemovesEmbeddedXmp() {
        fun metadata(xmp: Boolean): ByteArray {
            val tiff = ByteBuffer.allocate(80)
            tiff.putShort(0x4d4d).putShort(42).putInt(8)
            tiff.putShort(1).putShort(0x8769.toShort()).putShort(4).putInt(1).putInt(26).putInt(0)
            tiff.putShort(if (xmp) 2 else 1)
            if (xmp) tiff.putShort(0x02bc).putShort(1).putInt(4).put("GPS!".toByteArray())
            tiff.putShort(0x9003.toShort()).putShort(2).putInt(20).putInt(60).putInt(0)
            tiff.position(60)
            tiff.put("2026:12:19 12:00:00\u0000".toByteArray())
            return segment(0xe1, "Exif\u0000\u0000".toByteArray() + tiff.array())
        }
        val result = sanitize(inject(metadata(true))) as ShareLocationSanitizer.Result.Verified
        result.handle.use { assertArrayEquals(inject(metadata(false)), it.file.readBytes()) }
    }

    @Test fun verifierRejectsGpsOrphansMetadataAndTrailers() {
        val orphan = exif(ByteOrder.BIG_ENDIAN, false).apply { this[lastIndex] = 1 }
        for (unsafe in listOf(
            inject(exif(ByteOrder.BIG_ENDIAN, true)), inject(orphan),
            inject(segment(0xe1, "XMP".toByteArray())), jpeg + jpeg,
        )) {
            assertThrows(JpegLocationSanitizer.Invalid::class.java) { JpegLocationSanitizer.verify(unsafe) }
        }
    }

    @Test fun declinesMalformedSegmentsAndOffsetsWithContext() {
        val bad = exif(ByteOrder.BIG_ENDIAN, true)
        bad[10 + 46 - 1] = -1
        for ((bytes, detail) in listOf(
            inject(byteArrayOf(-1, -31, 0, 1)) to "length",
            inject(bad) to "IFD",
            jpeg.copyOf(jpeg.size - 2) to "EOI",
        )) {
            val result = sanitize(bytes) as ShareLocationSanitizer.Result.Declined
            assertTrue(result.reason, result.reason.contains(detail))
        }
    }
}
