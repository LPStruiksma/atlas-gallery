package nl.atlas.gallery

import nl.atlas.gallery.featuremedia.MotionPhotoDetectionResult
import nl.atlas.gallery.featuremedia.MotionVideoRange
import nl.atlas.gallery.featuremedia.detectMotionPhoto

/** Made-up files with the byte layouts phones write (#1980, #2137), and where the clip in each lies. */
internal object SyntheticMotionPhotos {
    class File(val name: String, val bytes: ByteArray, val clip: MotionVideoRange) {
        fun detect(): MotionPhotoDetectionResult = detect(bytes)
    }

    fun detect(bytes: ByteArray): MotionPhotoDetectionResult = detectMotionPhoto(bytes.size.toLong()) { at, size ->
        bytes.copyOfRange(at.toInt(), at.toInt() + size) }

    private val mp4 = (byteArrayOf(0, 0, 0, 24) + "ftypisom".toByteArray()).copyOf(4_000)
    private val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe1.toByte())
    private val heic = byteArrayOf(0, 0, 0, 24) + "ftypheic".toByteArray()

    private fun xmp(camera: String, inside: String = "") = """<x:xmpmeta xmlns:x="adobe:ns:meta/">
        <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description
        xmlns:Camera="http://ns.google.com/photos/1.0/camera/"
        xmlns:Container="http://ns.google.com/photos/1.0/container/"
        xmlns:Item="http://ns.google.com/photos/1.0/container/item/" $camera>$inside</rdf:Description>
        </rdf:RDF></x:xmpmeta>""".toByteArray()

    private fun items(still: String) = """<Container:Directory><rdf:Seq>
        <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="$still" Item:Semantic="Primary"/></rdf:li>
        <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto"
        Item:Length="${mp4.size}"/></rdf:li></rdf:Seq></Container:Directory>"""

    private fun google(name: String, head: ByteArray, xmp: ByteArray): File {
        val still = (head + xmp).copyOf(20_000)
        return File(name, still + mp4, MotionVideoRange(still.size.toLong(), mp4.size.toLong()))
    }

    /** The XMP of a motion photo in a file that ends with the still: an app rewrote it without the clip. */
    val stripped: ByteArray = (jpeg + xmp("""Camera:MotionPhoto="1"""", items("image/jpeg"))).copyOf(20_000)

    /** Samsung's trailer; [before] is a clip that stands in the file itself, with only its place in the trailer. */
    private fun samsung(name: String, head: ByteArray, before: Boolean = false): File {
        val still = head.copyOf(20_000) + if (before) mp4 else ByteArray(0)
        val block = "MotionPhoto_Data".toByteArray()
        val data = if (before) "mpv2".toByteArray() + be(20_000, mp4.size) else mp4
        val whole = le(0x0a30 shl 16, block.size) + block + data
        val directory = "SEFH".toByteArray() + le(101, 1, 0x0a30 shl 16, whole.size, whole.size)
        val at = if (before) 20_000 else still.size + 8 + block.size
        return File(name, still + whole + directory + le(directory.size) + "SEFT".toByteArray(),
            MotionVideoRange(at.toLong(), mp4.size.toLong()))
    }

    val all = listOf(
        google("Google JPEG", jpeg, xmp("""Camera:MotionPhoto="1"""", items("image/jpeg"))),
        google("Google HEIC", heic, xmp("""Camera:MotionPhoto="1"""", items("image/heic"))),
        google("older Google JPEG", jpeg, xmp("""Camera:MicroVideo="1" Camera:MicroVideoOffset="${mp4.size}"""")),
        samsung("Samsung JPEG", jpeg),
        samsung("Samsung JPEG with XMP", jpeg + xmp("""Camera:MotionPhoto="1"""", items("image/jpeg"))),
        samsung("Samsung HEIC", heic, before = true))

    private fun le(vararg values: Int) = ByteArray(values.size * 4) { (values[it / 4] ushr (it % 4 * 8)).toByte() }
    private fun be(vararg values: Int) = ByteArray(values.size * 4) { (values[it / 4] ushr (24 - it % 4 * 8)).toByte() }
}
