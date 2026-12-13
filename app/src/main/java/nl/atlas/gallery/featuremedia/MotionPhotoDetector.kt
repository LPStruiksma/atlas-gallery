package nl.atlas.gallery.featuremedia

/** The byte range occupied by the video embedded in a motion photo. */
data class MotionVideoRange(val offset: Long, val length: Long)

/**
 * Finds the video appended to a motion photo using only metadata in the supplied file head.
 * This class deliberately has no file or Android dependencies so callers retain control over I/O.
 */
object MotionPhotoDetector {
    private const val SAMSUNG_MARKER = "MotionPhoto_Data"

    fun detect(head: ByteArray, totalLength: Long): MotionVideoRange? {
        if (totalLength <= 0L) return null
        return runCatching {
            val text = head.toString(Charsets.ISO_8859_1)
            detectXmp(text, totalLength) ?: detectSamsung(head, totalLength)
        }.getOrNull()
    }

    private fun detectXmp(text: String, totalLength: Long): MotionVideoRange? {
        val xmpStart = listOf(text.indexOf("<x:xmpmeta"), text.indexOf("<rdf:RDF"))
            .filter { it >= 0 }.minOrNull() ?: return null
        val packetEnd = sequenceOf("</x:xmpmeta>", "</rdf:RDF>", "<?xpacket end=")
            .map { text.indexOf(it, xmpStart) }.filter { it >= 0 }.minOrNull() ?: return null
        val xmp = text.substring(xmpStart, packetEnd + 1)

        val microVideo = value(xmp, "GCamera:MicroVideo")
        if (microVideo == "1") {
            val offset = positiveLong(value(xmp, "GCamera:MicroVideoOffset"))
            if (offset != null) return rangeFromEnd(totalLength, offset, offset)
        }

        val item = Regex("<[^>]*Container:Item\\b[^>]*>", RegexOption.IGNORE_CASE)
            .findAll(xmp)
            .firstOrNull { match -> value(match.value, "Item:Mime")?.equals("video/mp4", true) == true }
            ?.value ?: return null
        val length = positiveLong(value(item, "Item:Length")) ?: return null
        val paddingText = value(item, "Item:Padding")
        val padding = if (paddingText == null) 0L else nonNegativeLong(paddingText) ?: return null
        if (padding > totalLength || length > totalLength - padding) return null
        return MotionVideoRange(totalLength - padding - length, length)
    }

    private fun value(text: String, name: String): String? {
        val escaped = Regex.escape(name)
        val attribute = Regex("\\b$escaped\\s*=\\s*(['\"])(.*?)\\1", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(text)?.groupValues?.get(2)
        if (attribute != null) return attribute.trim()
        return Regex("<$escaped\\b[^>]*>\\s*([^<]*?)\\s*</$escaped\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(text)?.groupValues?.get(1)?.trim()
    }

    private fun positiveLong(value: String?): Long? = value?.toLongOrNull()?.takeIf { it > 0L }
    private fun nonNegativeLong(value: String): Long? = value.toLongOrNull()?.takeIf { it >= 0L }

    private fun rangeFromEnd(totalLength: Long, distanceFromEnd: Long, length: Long): MotionVideoRange? {
        if (distanceFromEnd <= 0L || length <= 0L || distanceFromEnd > totalLength || length > distanceFromEnd) return null
        return MotionVideoRange(totalLength - distanceFromEnd, length)
    }

    private fun detectSamsung(head: ByteArray, totalLength: Long): MotionVideoRange? {
        val marker = SAMSUNG_MARKER.toByteArray(Charsets.US_ASCII)
        val at = head.indexOf(marker)
        if (at < 0) return null
        val after = at + marker.size

        // Newer Samsung metadata: "mpv2", then absolute start and video length (big endian).
        if (head.matches(after, byteArrayOf('m'.code.toByte(), 'p'.code.toByte(), 'v'.code.toByte(), '2'.code.toByte()))) {
            val start = head.uint32Be(after + 4) ?: return null
            val length = head.uint32Be(after + 8) ?: return null
            if (start <= 0L || length <= 0L || start > totalLength || length > totalLength - start) return null
            return MotionVideoRange(start, length)
        }

        // Legacy fixtures store the appended trailer/video length immediately after the marker.
        val bigEndian = head.uint32Be(after)
        val littleEndian = head.uint32Le(after)
        val length = sequenceOf(bigEndian, littleEndian).filterNotNull()
            .firstOrNull { it > 0L && it <= totalLength } ?: return null
        return rangeFromEnd(totalLength, length, length)
    }

    private fun ByteArray.indexOf(needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > size) return -1
        outer@ for (start in 0..size - needle.size) {
            for (index in needle.indices) if (this[start + index] != needle[index]) continue@outer
            return start
        }
        return -1
    }

    private fun ByteArray.matches(offset: Int, bytes: ByteArray): Boolean =
        offset >= 0 && offset <= size - bytes.size && bytes.indices.all { this[offset + it] == bytes[it] }

    private fun ByteArray.uint32Be(offset: Int): Long? {
        if (offset < 0 || offset > size - 4) return null
        return ((this[offset].toLong() and 0xff) shl 24) or
            ((this[offset + 1].toLong() and 0xff) shl 16) or
            ((this[offset + 2].toLong() and 0xff) shl 8) or
            (this[offset + 3].toLong() and 0xff)
    }

    private fun ByteArray.uint32Le(offset: Int): Long? {
        if (offset < 0 || offset > size - 4) return null
        return (this[offset].toLong() and 0xff) or
            ((this[offset + 1].toLong() and 0xff) shl 8) or
            ((this[offset + 2].toLong() and 0xff) shl 16) or
            ((this[offset + 3].toLong() and 0xff) shl 24)
    }
}
