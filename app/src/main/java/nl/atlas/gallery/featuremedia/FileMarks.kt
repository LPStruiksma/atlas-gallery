package nl.atlas.gallery.featuremedia

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The camera wrote that this photo was taken with the front camera. */
internal const val MARK_FRONT_CAMERA = 1

/** The camera wrote that this photo is a panorama. */
internal const val MARK_PANORAMA = 2

/** [marks] that were found; [problem] when a part of the file could not be followed. */
internal class FileMarks(val marks: Int, val problem: IOException?)

/**
 * COLLECT-1 (#576): what the camera wrote into the photo itself. Only these count:
 *
 * front camera
 * - Samsung's block "Front_Cam_Selfie_Info" (0x0910) in the directory at the end of the file
 * - the EXIF lens name, as Pixels and iPhones write it: "Pixel 7 front camera 2.74mm f/2.2",
 *   "iPhone 14 front TrueDepth camera 2.69mm f/1.9"
 *
 * panorama
 * - Samsung's block "Panorama_Shot_Info" (0x08e0)
 * - Google's Photo Sphere XMP with a projection, unless it says not to open it as a panorama
 *
 * A photo without any of them has no marks. EXIF and XMP are read from JPEG only: in a HEIC file
 * they can be anywhere, so a HEIC photo has Samsung's block or nothing.
 *
 * Reads the first 64 KiB, a later APP1 segment if there is one, and Samsung's directory. Every
 * number in the file is untrusted. What [read] throws passes through.
 */
internal fun readFileMarks(length: Long, read: (Long, Int) -> ByteArray): FileMarks {
    var marks = 0
    val problems = ArrayList<IOException>(2)
    try {
        jpegApp1Segments(length, read) { segment ->
            if (lensName(segment)?.let(FRONT_CAMERA::containsMatchIn) == true) marks = marks or MARK_FRONT_CAMERA
            if (isPhotoSphere(segment)) marks = marks or MARK_PANORAMA
        }
    } catch (malformed: MalformedPhoto) {
        problems += malformed
    }
    val blocks = samsungBlockTypes(length, read) { problems += MalformedPhoto("Malformed Samsung trailer: $it") }
    if (SAMSUNG_FRONT_CAMERA in blocks) marks = marks or MARK_FRONT_CAMERA
    if (SAMSUNG_PANORAMA in blocks) marks = marks or MARK_PANORAMA
    return FileMarks(marks, problems.firstOrNull()?.also { first -> problems.drop(1).forEach(first::addSuppressed) })
}

private class MalformedPhoto(message: String) : IOException(message)

private const val SAMSUNG_FRONT_CAMERA = 0x0910
private const val SAMSUNG_PANORAMA = 0x08e0
private val FRONT_CAMERA = Regex("\\bfront (?:\\w+ )?camera\\b", RegexOption.IGNORE_CASE)

private const val HEAD = 64 * 1024
private const val MAX_SEGMENTS = 64

/** The EXIF and XMP segments of a JPEG, which stand before the picture; none for another file. */
private fun jpegApp1Segments(length: Long, read: (Long, Int) -> ByteArray, segment: (ByteArray) -> Unit) {
    if (length < 4) return
    val head = read(0, minOf(length, HEAD.toLong()).toInt())
    fun part(offset: Long, size: Int) = if (offset + size <= head.size)
        head.copyOfRange(offset.toInt(), offset.toInt() + size) else read(offset, size)
    if (head[0] != 0xff.toByte() || head[1] != 0xd8.toByte()) return
    var at = 2L
    repeat(MAX_SEGMENTS) {
        if (at + 4 > length) return
        val header = part(at, 4)
        val marker = header[1].toInt() and 0xff
        if (header[0] != 0xff.toByte()) throw MalformedPhoto("No JPEG segment but ${header.hexed()} at $at of $length bytes")
        if (marker == 0xda || marker == 0xd9) return // The picture itself, or its end.
        if (marker == 0xff) { at++; return@repeat } // A fill byte.
        val size = ByteBuffer.wrap(header).getShort(2).toInt() and 0xffff
        if (size < 2 || at + 2 + size > length)
            throw MalformedPhoto("JPEG segment ${header.hexed()} at $at does not fit $length bytes")
        if (marker == 0xe1) segment(part(at + 4, size - 2))
        at += 2 + size
    }
}

private fun ByteArray.hexed() = joinToString("") { "%02x".format(it) }

private fun ByteArray.startsWith(text: String) =
    size >= text.length && text.indices.all { this[it] == text[it].code.toByte() }

/** Tag LensModel (0xa434) of an EXIF segment; null without one. */
private fun lensName(segment: ByteArray): String? {
    if (!segment.startsWith("Exif\u0000\u0000") || segment.size < 14) return null
    val tiff = ByteBuffer.wrap(segment, 6, segment.size - 6).slice()
    tiff.order(when (tiff.getShort(0).toInt()) {
        0x4949 -> ByteOrder.LITTLE_ENDIAN
        0x4d4d -> ByteOrder.BIG_ENDIAN
        else -> throw MalformedPhoto("No byte order in the EXIF of ${segment.size} bytes")
    })
    val exif = tiff.entry(tiff.offset(4), 0x8769) ?: return null
    val lens = tiff.entry(tiff.offset(exif + 8), 0xa434) ?: return null
    if (tiff.getShort(lens + 2).toInt() != 2) return null // Not text.
    val count = tiff.offset(lens + 4)
    val start = if (count <= 4) lens + 8 else tiff.offset(lens + 8)
    if (start + count > tiff.limit()) throw MalformedPhoto("Lens name of $count bytes at $start, EXIF has ${tiff.limit()}")
    return String(segment, 6 + start, count, Charsets.UTF_8)
}

/** Where the entry of [tag] stands in the directory at [directory]: tag, type (u16), count, value (u32). */
private fun ByteBuffer.entry(directory: Int, tag: Int): Int? {
    if (directory + 2 > limit()) throw MalformedPhoto("EXIF directory at $directory, EXIF has ${limit()} bytes")
    val entries = getShort(directory).toInt() and 0xffff
    for (index in 0 until entries) {
        val entry = directory + 2 + 12 * index
        if (entry + 12 > limit()) throw MalformedPhoto("$entries EXIF entries at $directory, EXIF has ${limit()} bytes")
        if (getShort(entry).toInt() and 0xffff == tag) return entry
    }
    return null
}

/** A u32 that points into the EXIF or counts bytes of it. */
private fun ByteBuffer.offset(at: Int): Int {
    val value = getInt(at)
    if (value < 0 || value > limit()) throw MalformedPhoto("EXIF offset ${value.toUInt()} at $at, EXIF has ${limit()} bytes")
    return value
}

private const val XMP = "http://ns.adobe.com/xap/1.0/\u0000"
private val PHOTO_SPHERE = Regex("xmlns:([\\w.-]+)\\s*=\\s*[\"']http://ns\\.google\\.com/photos/1\\.0/panorama/[\"']")

/** https://developers.google.com/streetview/spherical-metadata: a property is an attribute or an element. */
private fun isPhotoSphere(segment: ByteArray): Boolean {
    if (!segment.startsWith(XMP)) return false
    val xmp = String(segment, XMP.length, segment.size - XMP.length, Charsets.UTF_8)
    val prefix = PHOTO_SPHERE.find(xmp)?.groupValues?.get(1) ?: return false
    fun value(name: String) = Regex("$prefix:$name(?:\\s*=\\s*[\"']([^\"']*)[\"']|\\s*>([^<]*)<)").find(xmp)
        ?.groupValues?.drop(1)?.joinToString("")?.trim()
    return !value("ProjectionType").isNullOrEmpty() && !value("UsePanoramaViewer").equals("false", ignoreCase = true)
}
