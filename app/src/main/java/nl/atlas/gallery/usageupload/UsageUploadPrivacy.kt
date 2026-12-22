package nl.atlas.gallery.usageupload

/**
 * USAGE-2 (#2160): what may not leave the phone. Usage aggregates and diagnostics are built from
 * closed vocabularies, but a speed test report keeps whole error records and a trace is written
 * by Android, so both can carry the path, URI or file name of a photo.
 */
internal object UsageUploadPrivacy {
    private const val MEDIA = "jpe?g|png|hei[cf]|webp|gif|dng|avif|bmp|tiff?|mp4|m4v|mov|mkv|webm|3gp"
    private val LOCATION = Regex(
        "\\w+://|(?:^|[\\s('\"=:,\\[])/\\w|\\b(?:DCIM|Pictures|Movies|Download)/|\\w+/[^/\\s]+/|" +
            "\\.(?:$MEDIA)(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)
    private val EXCEPTION = Regex("(?:[a-z]\\w*\\.)+[A-Z][\\w$]*")
    private val FRAME = Regex("\\s*(?:at [\\w.$<>/@-]+\\([\\w.$ -]*(?::\\d+)?\\)|\\.\\.\\. \\d+ (?:more|common frames omitted))")
    /** The report's own typography; any other non-ASCII character is text from somewhere else. */
    private val PRINTABLE = Regex("[ -~\t·…–—’%×≥≤]*")

    /**
     * [report] line by line. A line with a path, URI, media file name or foreign text keeps
     * everything up to its exception class and says what was withheld; every other line, stack
     * frames included, stays as it is. The full report stays on the phone.
     */
    fun text(report: String): String = report.lines().joinToString("\n") { line ->
        if (FRAME.matches(line)) return@joinToString line
        val why = when {
            LOCATION.containsMatchIn(line) -> "contains a path, URI or file name"
            !PRINTABLE.matches(line) -> "contains text Atlas did not write"
            else -> return@joinToString line
        }
        val keep = EXCEPTION.find(line)?.range?.last?.plus(1) ?: 0
        line.take(keep) + (if (keep > 0) ": " else "") +
            "[withheld: $why, ${line.length - keep} characters]"
    }

    /** Where and what kind of private location [trace] holds, or null. Reads the raw bytes. */
    fun traceFinding(trace: ByteArray): String? {
        // One char per byte, so an offset in the text is an offset in the file.
        val found = TRACE.find(LatinView(trace)) ?: return null
        val kind = when {
            found.value.startsWith("content:", ignoreCase = true) -> "a media address"
            found.value.startsWith("/") -> "a storage path"
            else -> "a media file name"
        }
        return "$kind at byte ${found.range.first}"
    }

    private val TRACE = Regex(
        "content://media|/storage/(?:emulated|[0-9A-F]{4}-)|/sdcard/|" + // guard: allow-public (the pattern itself)
            // Six readable characters first: random binary almost never spells a file name.
            "[ -~]{6}\\.(?:$MEDIA)(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)

    private class LatinView(private val bytes: ByteArray, private val from: Int = 0,
                            override val length: Int = bytes.size) : CharSequence {
        override fun get(index: Int): Char = (bytes[from + index].toInt() and 255).toChar()
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            LatinView(bytes, from + startIndex, endIndex - startIndex)
        override fun toString(): String = String(bytes, from, length, Charsets.ISO_8859_1)
    }
}
