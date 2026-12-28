package nl.atlas.gallery

/**
 * DIAG-ANR-1 (#2324): what every thread was doing when the app stopped answering, from the dump
 * Android keeps with the process exit. The main thread stays whole. Every other thread keeps its
 * first [TOP_FRAMES] native and Java frames and every frame of Atlas itself; what is left out is
 * counted in place. Text is copied as it is, except for the private parts [withoutPrivateText] names.
 */
internal fun anrTraceLines(trace: String): List<String> {
    val threads = threadsOf(trace)
    val main = threads.firstOrNull { it.first().startsWith("\"main\"") }
        ?: return listOf("no main thread in Android's dump of ${trace.length} characters; it starts with:") +
            trace.lineSequence().take(HEAD_LINES).map(::withoutPrivateText)
    return main.map(::withoutPrivateText) + (threads - setOf(main)).flatMap(::shortened)
}

private const val TOP_FRAMES = 8
private const val HEAD_LINES = 40
private const val APP_FRAME = " nl.atlas."

/** A thread starts with its quoted name and ends at the first empty line. */
private fun threadsOf(trace: String): List<List<String>> {
    val threads = mutableListOf<MutableList<String>>()
    var open = false
    for (line in trace.lineSequence()) {
        when {
            line.startsWith("\"") -> { threads += mutableListOf(line); open = true }
            line.isBlank() -> open = false
            open -> threads.last() += line
        }
    }
    return threads
}

private fun shortened(thread: List<String>): List<String> = buildList {
    add(withoutPrivateText(thread.first()))
    var native = 0
    var java = 0
    var skipped = 0
    var kept = true
    fun closeGap() { if (skipped > 0) add("  ... $skipped more frames"); skipped = 0 }
    for (line in thread.drop(1)) {
        val text = line.trimStart()
        when {
            // Scheduler and stack address details matter for the main thread only.
            text.startsWith("|") -> continue
            text.startsWith("native:") -> kept = native++ < TOP_FRAMES || APP_FRAME in line
            text.startsWith("at ") -> kept = java++ < TOP_FRAMES || APP_FRAME in line
            // A lock line ("- waiting to lock ... held by thread 14") belongs to the frame above it.
            else -> { if (kept) add(withoutPrivateText(line)); continue }
        }
        if (kept) { closeGap(); add(withoutPrivateText(line)) } else skipped++
    }
    closeGap()
}

private const val MEDIA = "jpe?g|png|hei[cf]|webp|gif|dng|avif|bmp|tiff?|mp4|m4v|mov|mkv|webm|3gp"

/**
 * What Android writes behind a path to the end of the line: the class of a lock, the state of a
 * thread, the error of a call. A folder name may hold any other character, so only these end a path.
 */
private const val PATH_TO_ITS_END =
    ".*?(?=>? \\(a [\\w.$]+\\)(?: held by thread \\d+)?$|\"(?: daemon)? prio=\\d+ tid=\\d+ \\w+$|['\"]?: (?:open failed: )?E[A-Z0-9]+ \\([\\w ]+\\)$|$)"
private val PRIVATE_TEXT = listOf(
    Regex("(?:\\w+://[^\\s)\\]\"']*?)?/(?:storage|sdcard|mnt|data/media)/$PATH_TO_ITS_END") to "<storage path>",
    Regex("(?:\\w+://[^\\s)\\]\"']*?)?/data/(?:user|user_de|data)/$PATH_TO_ITS_END") to "<app file>",
    Regex("\\w+://[^\\s)\\]\"']+") to "<address>",
    Regex("[^\"'()\\[\\]=:,/<>]*\\.(?:$MEDIA)(?![A-Za-z0-9])", RegexOption.IGNORE_CASE) to "<media file name>"
)

/** A class in a package that is called like a media type, such as `androidx.media3.extractor.mp4.Mp4Extractor`. */
private val CODE_NAME = Regex("(?<![\\w.$])(?:androidx?|com|org|io|nl|javax?|kotlinx?|coil3?)(?:\\.[a-z][a-z0-9_]*)*" +
    "\\.(?:$MEDIA)(?:\\.[a-z][a-z0-9_]*)*\\.[A-Z][\\w$]*(?:\\.(?!(?:$MEDIA)(?![A-Za-z0-9]))[\\w$<>]+)*(?![\\w.$])")

/**
 * [line] with each address, storage or app file path and media file name replaced by its kind.
 * Libraries of Android and of the installed app keep their path, and classes their name: they
 * name code, not a photo.
 */
internal fun withoutPrivateText(line: String): String {
    val withoutPaths = PRIVATE_TEXT.dropLast(1).fold(line) { text, (pattern, kind) -> pattern.replace(text, kind) }
    val (mediaName, kind) = PRIVATE_TEXT.last()
    var from = 0
    return buildString {
        for (code in CODE_NAME.findAll(withoutPaths)) {
            append(mediaName.replace(withoutPaths.substring(from, code.range.first), kind)).append(code.value)
            from = code.range.last + 1
        }
        append(mediaName.replace(withoutPaths.substring(from), kind))
    }
}
