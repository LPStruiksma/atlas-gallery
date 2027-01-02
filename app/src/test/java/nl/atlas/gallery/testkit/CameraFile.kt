package nl.atlas.gallery.testkit

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * What a camera writes around a picture, byte by byte, so a test names exactly what it puts there.
 * Synthetic: [picture] is any JPEG, or nothing where only the metadata is read.
 */
class CameraFile(
    /** EXIF LensModel, as in "Pixel 7 front camera 2.74mm f/2.2". */
    val lens: String? = null,
    /** The XMP packet. */
    val xmp: String? = null,
    /** Type and name of the blocks of a Samsung camera, at the end of the file. */
    val samsung: List<Pair<Int, String>> = emptyList(),
    val order: ByteOrder = ByteOrder.LITTLE_ENDIAN,
    /** A segment of this many bytes before the XMP, as an embedded thumbnail makes the EXIF large. */
    val before: Int = 0,
    val picture: ByteArray = START + END
) {
    fun bytes(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(START)
        lens?.let { out.segment(0xe1, "Exif\u0000\u0000".toByteArray() + exif(it)) }
        if (before > 0) out.segment(0xe2, ByteArray(before))
        xmp?.let { out.segment(0xe1, "http://ns.adobe.com/xap/1.0/\u0000".toByteArray() + it.toByteArray()) }
        out.write(picture, START.size, picture.size - START.size)
        if (samsung.isNotEmpty()) out.write(trailer())
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.segment(marker: Int, content: ByteArray) {
        val size = content.size + 2
        write(byteArrayOf(0xff.toByte(), marker.toByte(), (size shr 8).toByte(), size.toByte()))
        write(content)
    }

    /** IFD0 with the camera's name and a pointer to the EXIF directory, which holds the lens name. */
    private fun exif(lens: String): ByteArray {
        val name = lens.toByteArray() + 0
        val buffer = ByteBuffer.allocate(60 + name.size).order(order)
        buffer.put((if (order == ByteOrder.LITTLE_ENDIAN) "II" else "MM").toByteArray()).putShort(42).putInt(8)
        buffer.putShort(2)
        buffer.putShort(0x0110).putShort(2).putInt(4).put("ATL\u0000".toByteArray())
        buffer.putShort(0x8769.toShort()).putShort(4).putInt(1).putInt(38)
        buffer.putInt(0)
        buffer.putShort(1)
        buffer.putShort(0xa434.toShort()).putShort(2).putInt(name.size)
        if (name.size <= 4) buffer.put(name.copyOf(4)) else buffer.putInt(56)
        buffer.putInt(0)
        if (name.size > 4) buffer.put(name)
        return buffer.array()
    }

    private fun trailer(): ByteArray {
        val blocks = samsung.map { (type, name) ->
            type to little(8 + name.length) { putShort(0).putShort(type.toShort()).putInt(name.length).put(name.toByteArray()) }
        }
        val directory = little(12 + 12 * blocks.size) {
            put("SEFH".toByteArray()).putInt(107).putInt(blocks.size)
            blocks.forEachIndexed { index, (type, block) ->
                putShort(0).putShort(type.toShort()).putInt(blocks.drop(index).sumOf { it.second.size }).putInt(block.size)
            }
        }
        return blocks.fold(ByteArray(0)) { all, (_, block) -> all + block } + directory +
            little(8) { putInt(directory.size).put("SEFT".toByteArray()) }
    }

    private fun little(size: Int, fill: ByteBuffer.() -> Unit) =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()

    companion object {
        private val START = byteArrayOf(0xff.toByte(), 0xd8.toByte())
        private val END = byteArrayOf(0xff.toByte(), 0xd9.toByte())
        const val FRONT_LENS = "Pixel 7 front camera 2.74mm f/2.2"
        val SAMSUNG_SELFIE = 0x0910 to "Front_Cam_Selfie_Info"
        val SAMSUNG_PANORAMA = 0x08e0 to "Panorama_Shot_Info"

        fun photoSphere(properties: String = "GPano:ProjectionType=\"equirectangular\"") =
            "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">" +
                "<rdf:Description xmlns:GPano=\"http://ns.google.com/photos/1.0/panorama/\" $properties/>" +
                "</rdf:RDF></x:xmpmeta>"
    }
}
