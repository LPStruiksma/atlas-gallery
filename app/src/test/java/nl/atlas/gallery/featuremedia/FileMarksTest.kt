package nl.atlas.gallery.featuremedia

import java.io.IOException
import java.nio.ByteOrder
import nl.atlas.gallery.testkit.CameraFile
import nl.atlas.gallery.testkit.CameraFile.Companion.FRONT_LENS
import nl.atlas.gallery.testkit.CameraFile.Companion.SAMSUNG_PANORAMA
import nl.atlas.gallery.testkit.CameraFile.Companion.SAMSUNG_SELFIE
import nl.atlas.gallery.testkit.CameraFile.Companion.photoSphere
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** COLLECT-1 (#576): which photos say themselves that they are a selfie or a panorama. Synthetic files only. */
class FileMarksTest {
    private fun marks(file: CameraFile) = marks(file.bytes())

    private fun marks(bytes: ByteArray): Int = readFileMarks(bytes.size.toLong(), bytes::part).run {
        assertNull("no problem: $problem", problem)
        marks
    }

    @Test fun camerasThatNameTheirFrontCamera() {
        for (lens in listOf(FRONT_LENS, "iPhone 6s front camera 2.65mm f/2.2",
            "iPhone 14 Pro front TrueDepth camera 2.69mm f/1.9"))
            for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN))
                assertEquals("$lens, $order", MARK_FRONT_CAMERA, marks(CameraFile(lens = lens, order = order)))
        assertEquals("Samsung", MARK_FRONT_CAMERA, marks(CameraFile(samsung = listOf(0x0a01 to "Image_UTC_Data", SAMSUNG_SELFIE))))
    }

    @Test fun otherLensesAndOtherTextAreNoSelfie() {
        for (lens in listOf("Pixel 7 back camera 6.81mm f/1.85", "iPhone 14 back dual wide camera 5.7mm f/1.5",
            "Waterfront 24mm", "camera front", "Front", "f/2", ""))
            assertEquals("lens \"$lens\"", 0, marks(CameraFile(lens = lens)))
        assertEquals("the words in the caption", 0, marks(CameraFile(
            xmp = "<rdf:Description dc:title=\"Pixel 7 front camera selfie\"/>")))
        assertEquals("another Samsung block", 0, marks(CameraFile(samsung = listOf(0x0a01 to "Front_Cam_Selfie_Info"))))
        assertEquals("a photo with nothing", 0, marks(CameraFile()))
    }

    @Test fun camerasThatSayPanorama() {
        assertEquals("Samsung", MARK_PANORAMA, marks(CameraFile(samsung = listOf(SAMSUNG_PANORAMA))))
        assertEquals("as attributes", MARK_PANORAMA, marks(CameraFile(xmp = photoSphere())))
        assertEquals("cylinder", MARK_PANORAMA, marks(CameraFile(xmp = photoSphere("GPano:ProjectionType='cylindrical'"))))
        assertEquals("as elements, with another prefix", MARK_PANORAMA, marks(CameraFile(xmp =
            "<rdf:Description xmlns:pano=\"http://ns.google.com/photos/1.0/panorama/\">" +
                "<pano:ProjectionType>equirectangular</pano:ProjectionType></rdf:Description>")))
        assertEquals("behind a segment that ends after the first 64 KiB", MARK_PANORAMA or MARK_FRONT_CAMERA,
            marks(CameraFile(lens = FRONT_LENS, before = 65_000, xmp = photoSphere() + " ".repeat(2_000))))
    }

    @Test fun otherXmpIsNoPanorama() {
        for ((why, xmp) in listOf(
            "no projection" to photoSphere("GPano:FullPanoWidthPixels=\"8000\""),
            "an empty one" to photoSphere("GPano:ProjectionType=\"\""),
            "says not to" to photoSphere("GPano:ProjectionType=\"equirectangular\" GPano:UsePanoramaViewer=\"False\""),
            "the name without the namespace" to "<rdf:Description GPano:ProjectionType=\"equirectangular\"/>",
            "another namespace" to "<rdf:Description xmlns:GPano=\"http://ns.google.com/photos/1.0/camera/\" " +
                "GPano:ProjectionType=\"equirectangular\"/>",
            "the words" to "<rdf:Description dc:title=\"PANO_20260101 panorama equirectangular\"/>"))
            assertEquals(why, 0, marks(CameraFile(xmp = xmp)))
        val picture = CameraFile().bytes() + photoSphere().toByteArray()
        assertEquals("the text after the picture", 0, marks(picture))
    }

    @Test fun filesThatAreNoJpeg() {
        assertEquals(0, marks(ByteArray(0)))
        assertEquals(0, marks(ByteArray(3)))
        assertEquals("PNG", 0, marks(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47) + CameraFile(lens = FRONT_LENS).bytes()))
        val heic = ByteArray(200_000) + CameraFile(samsung = listOf(SAMSUNG_SELFIE)).bytes()
        assertEquals("HEIC from a Samsung", MARK_FRONT_CAMERA, marks(heic))
    }

    /** What is found counts; what cannot be followed is told with its numbers and never becomes a mark. */
    @Test fun brokenFiles() {
        val good = CameraFile(lens = FRONT_LENS, xmp = photoSphere(), samsung = listOf(SAMSUNG_PANORAMA)).bytes()
        // Cut off anywhere: no crash, and at most what the whole file says, which is one of the two marks.
        for ((what, whole, mark) in listOf(
            Triple("a selfie", CameraFile(lens = FRONT_LENS, xmp = photoSphere("GPano:UsePanoramaViewer=\"True\"")), MARK_FRONT_CAMERA),
            Triple("a Samsung selfie", CameraFile(samsung = listOf(SAMSUNG_SELFIE, 0x0a01 to "Image_UTC_Data")), MARK_FRONT_CAMERA),
            Triple("a panorama", CameraFile(lens = "Pixel 7 back camera", xmp = photoSphere()), MARK_PANORAMA),
            Triple("a Samsung panorama", CameraFile(samsung = listOf(SAMSUNG_PANORAMA)), MARK_PANORAMA))) {
            val bytes = whole.bytes()
            assertEquals(what, mark, marks(bytes))
            for (size in 0 until bytes.size) {
                val found = readFileMarks(size.toLong(), bytes.copyOf(size)::part).marks
                assertTrue("$what cut at $size: $found", found == 0 || found == mark)
            }
        }
        // Any one byte changed: no crash.
        for (index in good.indices) for (value in listOf(0x00, 0x7f, 0xff)) {
            val changed = good.copyOf().also { it[index] = value.toByte() }
            readFileMarks(changed.size.toLong(), changed::part)
        }
        val directory = CameraFile(lens = FRONT_LENS, samsung = listOf(SAMSUNG_PANORAMA)).bytes()
        directory[directory.size - 8] = 0x7f
        val broken = readFileMarks(directory.size.toLong(), directory::part)
        assertEquals("the lens still counts", MARK_FRONT_CAMERA, broken.marks)
        assertTrue(broken.problem.toString(), broken.problem!!.message!!.startsWith("Malformed Samsung trailer: not SEFH but"))
    }

    @Test fun anErrorWhileReadingIsNoAnswer() {
        val failure = IOException("EIO")
        assertSame(failure, assertThrows(IOException::class.java) { readFileMarks(10) { _, _ -> throw failure } })
    }
}

private fun ByteArray.part(offset: Long, size: Int): ByteArray {
    check(offset >= 0 && offset + size <= this.size) { "read $size at $offset of ${this.size}" }
    return copyOfRange(offset.toInt(), offset.toInt() + size)
}
