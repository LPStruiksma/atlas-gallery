package nl.atlas.gallery.featuremedia

/** The byte range occupied by the video embedded in a motion photo. */
data class MotionVideoRange(val offset: Long, val length: Long)

/** A diagnostic-preserving form of motion-photo detection. */
sealed interface MotionPhotoDetectionResult {
    data class Found(val range: MotionVideoRange) : MotionPhotoDetectionResult
    data object NotFound : MotionPhotoDetectionResult
    data class Failure(val cause: Throwable) : MotionPhotoDetectionResult
}

/**
 * Finds the video appended to a motion photo using only metadata in the supplied file head.
 * This class deliberately has no file or Android dependencies so callers retain control over I/O.
 */
object MotionPhotoDetector {
    private const val SAMSUNG_MARKER = "MotionPhoto_Data"
    private const val CAMERA_NS = "http://ns.google.com/photos/1.0/camera/"
    private const val CONTAINER_NS = "http://ns.google.com/photos/1.0/container/"
    private const val ITEM_NS = "http://ns.google.com/photos/1.0/container/item/"

    fun detect(head: ByteArray, totalLength: Long): MotionVideoRange? =
        when (val result = detectWithDiagnostics(head, totalLength)) {
            is MotionPhotoDetectionResult.Found -> result.range
            MotionPhotoDetectionResult.NotFound, is MotionPhotoDetectionResult.Failure -> null
        }

    /**
     * Detects a range while retaining the original exception and stack trace when parsing fails.
     * [detect] remains the convenience API for callers that only distinguish found/not-found.
     */
    fun detectWithDiagnostics(head: ByteArray, totalLength: Long): MotionPhotoDetectionResult {
        if (totalLength <= 0L) return MotionPhotoDetectionResult.NotFound
        return try {
            val text = head.toString(Charsets.ISO_8859_1)
            val range = detectXmp(text, totalLength) ?: detectSamsung(head, totalLength)
            range?.let(MotionPhotoDetectionResult::Found) ?: MotionPhotoDetectionResult.NotFound
        } catch (cause: Throwable) {
            MotionPhotoDetectionResult.Failure(cause)
        }
    }

    private fun detectXmp(text: String, totalLength: Long): MotionVideoRange? {
        val xmp = xmpPacket(text) ?: return null
        val namespaces = namespaceBindings(xmp)

        val microVideo = value(xmp, namespaces, CAMERA_NS, "MicroVideo")
        if (microVideo == "1") {
            val offset = positiveLong(value(xmp, namespaces, CAMERA_NS, "MicroVideoOffset"))
            if (offset != null) return rangeFromEnd(totalLength, offset, offset)
        }

        val item = Regex("<([A-Za-z_][\\w.-]*):Item\\b[^>]*>", RegexOption.IGNORE_CASE)
            .findAll(xmp)
            .filter { namespaces[it.groupValues[1]] == CONTAINER_NS }
            .firstOrNull { match ->
                value(match.value, namespaces, ITEM_NS, "Mime")?.equals("video/mp4", true) == true
            }
            ?.value ?: return null
        val length = positiveLong(value(item, namespaces, ITEM_NS, "Length")) ?: return null
        val paddingText = value(item, namespaces, ITEM_NS, "Padding")
        val padding = if (paddingText == null) 0L else nonNegativeLong(paddingText) ?: return null
        if (padding > totalLength || length > totalLength - padding) return null
        return MotionVideoRange(totalLength - padding - length, length)
    }

    private fun xmpPacket(text: String): String? {
        val opening = Regex("<([A-Za-z_][\\w.-]*:)?(xmpmeta|RDF)\\b", RegexOption.IGNORE_CASE)
            .find(text) ?: return null
        val prefix = opening.groupValues[1]
        val localName = opening.groupValues[2]
        val closing = Regex("</${Regex.escape(prefix + localName)}\\s*>", RegexOption.IGNORE_CASE)
            .find(text, opening.range.first) ?: return null
        return text.substring(opening.range.first, closing.range.last + 1)
    }

    private fun namespaceBindings(text: String): Map<String, String> =
        Regex("\\bxmlns:([A-Za-z_][\\w.-]*)\\s*=\\s*(['\"])(.*?)\\2", RegexOption.IGNORE_CASE)
            .findAll(text)
            .associate { it.groupValues[1] to it.groupValues[3] }

    private fun value(
        text: String,
        namespaces: Map<String, String>,
        namespace: String,
        localName: String,
    ): String? {
        val qualifiedNames = namespaces.filterValues { it == namespace }.keys
            .map { "${Regex.escape(it)}:${Regex.escape(localName)}" }
        for (name in qualifiedNames) {
            val attribute = Regex("\\b$name\\s*=\\s*(['\"])(.*?)\\1", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(text)?.groupValues?.get(2)
            if (attribute != null) return attribute.trim()
            val element = Regex("<$name\\b[^>]*>\\s*([^<]*?)\\s*</$name\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(text)?.groupValues?.get(1)
            if (element != null) return element.trim()
        }
        return null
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

        // Versionless Samsung files place the MP4 directly after the marker. Its range extends to EOF.
        val firstBoxSize = head.uint32Be(after)
        if (firstBoxSize != null && firstBoxSize >= 8L && head.matches(after + 4, "ftyp".toByteArray(Charsets.US_ASCII))) {
            val length = totalLength - after
            if (length <= 0L) return null
            return MotionVideoRange(after.toLong(), length)
        }

        // Some older producers use an explicit trailer length after the marker.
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
