package nl.atlas.gallery.featuremedia

import java.io.ByteArrayOutputStream
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MotionPhotoDetectorTest {
    @Test fun googleMicroVideoOffset() {
        val head = xmp("GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"240\"")
        assertEquals(MotionVideoRange(760, 240), MotionPhotoDetector.detect(head, 1_000))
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
