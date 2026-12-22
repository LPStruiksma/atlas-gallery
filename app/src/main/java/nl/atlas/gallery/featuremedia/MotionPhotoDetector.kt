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

    private val SAMSUNG_MARKER_BYTES = SAMSUNG_MARKER.toByteArray(Charsets.US_ASCII)
    private val MPV2_BYTES = "mpv2".toByteArray(Charsets.US_ASCII)
    private val FTYP_BYTES = "ftyp".toByteArray(Charsets.US_ASCII)

    private val XMP_OPEN_REGEX =
        Regex("<([A-Za-z_][\\w.-]*:)?(xmpmeta|RDF)\\b", RegexOption.IGNORE_CASE)
    private val XMLNS_REGEX =
        Regex("(?<![A-Za-z0-9_.:-])xmlns:([A-Za-z_][\\w.-]*)\\s*=\\s*(['\"])(.*?)\\2", RegexOption.IGNORE_CASE)
    private val ITEM_OPEN_REGEX =
        Regex("<([A-Za-z_][\\w.-]*):Item\\b([^>]*)>", RegexOption.IGNORE_CASE)

    fun detect(head: ByteArray, totalLength: Long): MotionVideoRange? =
        when (val result = detectWithDiagnostics(head, totalLength)) {
            is MotionPhotoDetectionResult.Found -> result.range
            MotionPhotoDetectionResult.NotFound, is MotionPhotoDetectionResult.Failure -> null
        }

    /**
     * Detects a range while retaining the original exception and stack trace when parsing fails.
     * [detect] remains the convenience API for callers that only distinguish found/not-found.
     */
    fun detectWithDiagnostics(head: ByteArray, totalLength: Long): MotionPhotoDetectionResult =
        detectWithDiagnostics(head, totalLength) { bytes, length ->
            val text = bytes.toString(Charsets.ISO_8859_1)
            detectXmp(text, length) ?: detectSamsung(bytes, length)
        }

    internal fun detectWithDiagnostics(
        head: ByteArray,
        totalLength: Long,
        parse: (ByteArray, Long) -> MotionVideoRange?,
    ): MotionPhotoDetectionResult {
        if (totalLength <= 0L) return MotionPhotoDetectionResult.NotFound
        return try {
            val range = parse(head, totalLength)
            range?.let(MotionPhotoDetectionResult::Found) ?: MotionPhotoDetectionResult.NotFound
        } catch (cause: Exception) {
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

        val item = containerItems(xmp, namespaces)
            .firstOrNull { block ->
                value(block, namespaces, ITEM_NS, "Mime")?.equals("video/mp4", true) == true
            }
            ?: return null
        val length = positiveLong(value(item, namespaces, ITEM_NS, "Length")) ?: return null
        val paddingText = value(item, namespaces, ITEM_NS, "Padding")
        val padding = if (paddingText == null) 0L else nonNegativeLong(paddingText) ?: return null
        if (padding > totalLength || length > totalLength - padding) return null
        return MotionVideoRange(totalLength - padding - length, length)
    }

    private fun containerItems(xmp: String, namespaces: Map<String, Set<String>>): Sequence<String> {
        val containerPrefixes = namespaces[CONTAINER_NS].orEmpty()
        if (containerPrefixes.isEmpty()) return emptySequence()
        return ITEM_OPEN_REGEX.findAll(xmp)
            .filter { it.groupValues[1] in containerPrefixes }
            .mapNotNull { open ->
                val prefix = open.groupValues[1]
                val attrs = open.groupValues[2]
                if (attrs.trimEnd().endsWith("/")) {
                    open.value
                } else {
                    val close = Regex("</${Regex.escape(prefix)}:Item\\s*>", RegexOption.IGNORE_CASE)
                        .find(xmp, open.range.last + 1) ?: return@mapNotNull null
                    xmp.substring(open.range.first, close.range.last + 1)
                }
            }
    }

    private fun xmpPacket(text: String): String? {
        val opening = XMP_OPEN_REGEX.find(text) ?: return null
        val prefix = opening.groupValues[1]
        val localName = opening.groupValues[2]
        val closing = Regex("</${Regex.escape(prefix + localName)}\\s*>", RegexOption.IGNORE_CASE)
            .find(text, opening.range.first) ?: return null
        return text.substring(opening.range.first, closing.range.last + 1)
    }

    private fun namespaceBindings(text: String): Map<String, Set<String>> {
        val byUri = LinkedHashMap<String, MutableSet<String>>()
        for (match in XMLNS_REGEX.findAll(text)) {
            val prefix = match.groupValues[1]
            val uri = match.groupValues[3]
            byUri.getOrPut(uri) { LinkedHashSet() }.add(prefix)
        }
        return byUri
    }

    private fun value(
        text: String,
        namespaces: Map<String, Set<String>>,
        namespace: String,
        localName: String,
    ): String? {
        val prefixes = namespaces[namespace] ?: return null
        val escapedLocal = Regex.escape(localName)
        for (prefix in prefixes) {
            val name = "${Regex.escape(prefix)}:$escapedLocal"
            val attribute = Regex(
                "(?<![A-Za-z0-9_.:-])$name\\s*=\\s*(['\"])(.*?)\\1",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            ).find(text)?.groupValues?.get(2)
            if (attribute != null) return attribute.trim()
            val element = Regex(
                "<$name\\b[^>]*>\\s*([^<]*?)\\s*</$name\\s*>",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            ).find(text)?.groupValues?.get(1)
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
        val at = head.indexOf(SAMSUNG_MARKER_BYTES)
        if (at < 0) return null
        val after = at + SAMSUNG_MARKER_BYTES.size

        // Newer Samsung metadata: "mpv2", then absolute start and video length (big endian).
        if (head.matches(after, MPV2_BYTES)) {
            val start = head.uint32Be(after + 4) ?: return null
            val length = head.uint32Be(after + 8) ?: return null
            if (start <= 0L || length <= 0L || start > totalLength || length > totalLength - start) return null
            return MotionVideoRange(start, length)
        }

        // Versionless Samsung files place the MP4 directly after the marker. Its range extends to EOF.
        val firstBoxSize = head.uint32Be(after)
        if (firstBoxSize != null && firstBoxSize >= 8L && head.matches(after + 4, FTYP_BYTES)) {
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
