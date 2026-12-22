package nl.atlas.gallery.featuremedia

import java.io.ByteArrayOutputStream
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionPhotoDetectorTest {
    @Test fun googleMicroVideoOffset() {
        val head = xmp("GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"240\"")
        assertEquals(MotionVideoRange(760, 240), MotionPhotoDetector.detect(head, 1_000))
    }

    @Test fun alternativeXmpNamespacePrefixes() {
        val cameraPrefix = """
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
              <rdf:Description xmlns:Camera="http://ns.google.com/photos/1.0/camera/"
                Camera:MicroVideo="1" Camera:MicroVideoOffset="240"/>
            </rdf:RDF>
        """.trimIndent().toByteArray()
        assertEquals(MotionVideoRange(760, 240), MotionPhotoDetector.detect(cameraPrefix, 1_000))

        val containerCustomPrefix = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description
                  xmlns:c="http://ns.google.com/photos/1.0/container/"
                  xmlns:i="http://ns.google.com/photos/1.0/container/item/">
                  <c:Directory><rdf:Seq><rdf:li rdf:parseType="Resource">
                    <c:Item i:Mime="video/mp4" i:Length="180" i:Padding="20"/>
                  </rdf:li></rdf:Seq></c:Directory>
                </rdf:Description>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent().toByteArray()
        assertEquals(MotionVideoRange(800, 180), MotionPhotoDetector.detect(containerCustomPrefix, 1_000))
    }

    @Test fun containerDirectoryVideoItem() {
        val body = """
            <Container:Directory><rdf:Seq><rdf:li rdf:parseType="Resource">
            <Container:Item Item:Mime="image/jpeg" Item:Length="0"/>
            <Container:Item Item:Mime="video/mp4" Item:Length="180" Item:Padding="20"/>
            </rdf:li></rdf:Seq></Container:Directory>
        """.trimIndent()
        assertEquals(MotionVideoRange(800, 180), MotionPhotoDetector.detect(xmp(body), 1_000))
    }

    @Test fun containerDirectoryChildElementsAndDefaultPadding() {
        val body = """
            <Container:Directory><rdf:Seq><rdf:li rdf:parseType="Resource">
            <Container:Item>
              <Item:Mime>video/mp4</Item:Mime>
              <Item:Length>180</Item:Length>
            </Container:Item>
            </rdf:li></rdf:Seq></Container:Directory>
        """.trimIndent()
        assertEquals(MotionVideoRange(820, 180), MotionPhotoDetector.detect(xmp(body), 1_000))
    }

    @Test fun containerDirectoryWrongNamespaceRejected() {
        val wrongNs = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/">
              <rdf:RDF>
                <rdf:Description
                  xmlns:Container="http://example.com/other/container/"
                  xmlns:Item="http://ns.google.com/photos/1.0/container/item/">
                  <Container:Item Item:Mime="video/mp4" Item:Length="180" Item:Padding="20"/>
                </rdf:Description>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent().toByteArray()
        assertNull(MotionPhotoDetector.detect(wrongNs, 1_000))
    }

    @Test fun containerDirectoryInvalidPaddingAndOverflow() {
        val negPadding = "<Container:Item Item:Mime=\"video/mp4\" Item:Length=\"180\" Item:Padding=\"-1\"/>"
        val exceedsFile = "<Container:Item Item:Mime=\"video/mp4\" Item:Length=\"900\" Item:Padding=\"101\"/>"
        val overflowSum = "<Container:Item Item:Mime=\"video/mp4\" Item:Length=\"${Long.MAX_VALUE}\" Item:Padding=\"10\"/>"
        assertNull(MotionPhotoDetector.detect(xmp(negPadding), 1_000))
        assertNull(MotionPhotoDetector.detect(xmp(exceedsFile), 1_000))
        assertNull(MotionPhotoDetector.detect(xmp(overflowSum), Long.MAX_VALUE))
    }

    @Test fun samsungVersionlessMp4AfterMarker() {
        val marker = "MotionPhoto_Data".toByteArray(Charsets.US_ASCII)
        val out = ByteArrayOutputStream()
        out.write(ByteArray(700 - marker.size) { 0x11 })
        out.write(marker)
        // 24-byte MP4 ftyp box starting at offset 700, with 300-byte clip extending to EOF (1000).
        out.write(byteArrayOf(0, 0, 0, 24))
        out.write("ftypisom".toByteArray(Charsets.US_ASCII))
        out.write(ByteArray(12))
        assertEquals(MotionVideoRange(700, 300), MotionPhotoDetector.detect(out.toByteArray(), 1_000))
        // Truncated totalLength at or before MP4 start must return null rather than reading ftyp size.
        assertNull(MotionPhotoDetector.detect(out.toByteArray(), 700))
    }

    @Test fun samsungMpv2Header() {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xff.toByte(), 0xd8.toByte()))
        out.write("MotionPhoto_Data".toByteArray(Charsets.US_ASCII))
        out.write("mpv2".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(0, 0, 2, 0)) // start = 512
        out.write(byteArrayOf(0, 0, 1, 0)) // length = 256
        assertEquals(MotionVideoRange(512, 256), MotionPhotoDetector.detect(out.toByteArray(), 1_000))
        assertNull(MotionPhotoDetector.detect(out.toByteArray(), 700))
    }

    @Test fun samsungTrailerLength() {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()))
        out.write("MotionPhoto_Data".toByteArray())
        out.write(byteArrayOf(0, 0, 1, 44))
        assertEquals(MotionVideoRange(700, 300), MotionPhotoDetector.detect(out.toByteArray(), 1_000))
    }

    @Test fun stillOnlyJpeg() {
        assertNull(MotionPhotoDetector.detect(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte()), 4))
    }

    @Test fun truncatedXmp() {
        val head = "<x:xmpmeta GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"20\"".toByteArray()
        assertNull(MotionPhotoDetector.detect(head, 100))
    }

    @Test fun invalidRangesAndNumbers() {
        assertNull(MotionPhotoDetector.detect(xmp("GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"101\""), 100))
        assertNull(MotionPhotoDetector.detect(xmp("GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"-1\""), 100))
        assertNull(MotionPhotoDetector.detect(xmp("GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"9223372036854775808\""), 100))
        assertNull(MotionPhotoDetector.detect(xmp("GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"0\""), 100))
        assertNull(MotionPhotoDetector.detect(xmp("GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"10\""), 0))
        assertNull(MotionPhotoDetector.detect(xmp("GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"10\""), -5))
    }

    @Test fun detectWithDiagnosticsPreservesFoundNotFoundAndFailureCause() {
        val head = xmp("GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"240\"")
        assertEquals(
            MotionPhotoDetectionResult.Found(MotionVideoRange(760, 240)),
            MotionPhotoDetector.detectWithDiagnostics(head, 1_000),
        )
        assertEquals(
            MotionPhotoDetectionResult.NotFound,
            MotionPhotoDetector.detectWithDiagnostics(byteArrayOf(0xff.toByte(), 0xd8.toByte()), 2),
        )
        val boom = IllegalStateException("unexpected XMP parser failure at byte 42")
        val failed = MotionPhotoDetector.detectWithDiagnostics(head, 1_000) { _, _ -> throw boom }
        assertTrue(failed is MotionPhotoDetectionResult.Failure)
        assertSame(boom, (failed as MotionPhotoDetectionResult.Failure).cause)
    }

    @Test fun detectWithDiagnosticsDoesNotSwallowJvmError() {
        val head = xmp("GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"240\"")
        val fatal = Error("simulated fatal JVM error")
        var caught: Error? = null
        try {
            MotionPhotoDetector.detectWithDiagnostics(head, 1_000) { _, _ -> throw fatal }
        } catch (error: Error) {
            caught = error
        }
        assertSame(fatal, caught)
    }

    @Test fun largeMalformedXmpHeadReturnsNullWithoutThrowing() {
        val prefix = "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF><rdf:Description ".toByteArray()
        val head = ByteArray(256 * 1024) { 'a'.code.toByte() }
        prefix.copyInto(head)
        assertNull(MotionPhotoDetector.detect(head, 512L * 1024L))
    }

    @Test fun randomInputNeverThrows() {
        val random = Random(1980)
        repeat(1_000) {
            val bytes = ByteArray(random.nextInt(2_048))
            random.nextBytes(bytes)
            MotionPhotoDetector.detect(bytes, random.nextLong())
        }
    }

    private fun xmp(body: String) =
        "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF><rdf:Description xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\" xmlns:Container=\"http://ns.google.com/photos/1.0/container/\" xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\" $body/></rdf:RDF></x:xmpmeta>"
            .toByteArray()
}
