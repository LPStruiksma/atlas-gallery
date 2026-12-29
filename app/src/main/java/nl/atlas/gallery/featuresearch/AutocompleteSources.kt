package nl.atlas.gallery.featuresearch

import java.util.Calendar
import java.util.TimeZone
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.albumDisplayName

/** The three summaries [AutocompleteCandidateIndex] takes, made from one page. */
data class AutocompleteSources(
    val albums: List<AutocompleteAlbum>,
    val dates: List<AutocompleteDate>,
    val filePrefixes: List<String>
)

internal const val AUTOCOMPLETE_MAX_FILE_PREFIXES = 2_000
internal const val AUTOCOMPLETE_MIN_PREFIX_LENGTH = 3
private const val CHECKPOINT_EVERY = 512

// One trailing counter or time part: a separator, up to two letters, then digits.
private val counterTail = Regex("[_\\-. ][A-Za-z]{0,2}[0-9]+$")

/**
 * The file name without its extension and without its last counter or time
 * part (`IMG_20190304_120301.jpg` gives `IMG_20190304`), or null if there is
 * no such part or what is left is under three characters.
 */
internal fun autocompleteFilePrefix(name: String): String? {
    val dot = name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val cut = counterTail.find(stem)?.range?.first ?: return null
    val prefix = stem.substring(0, cut).trimEnd('_', '-', '.', ' ')
    return if (prefix.codePointCount(0, prefix.length) >= AUTOCOMPLETE_MIN_PREFIX_LENGTH) prefix else null
}

/**
 * Pure, one pass over ONE page's records; nothing outside [records] is read.
 * [checkpoint] runs at least every 512 records and may throw to cancel, in
 * which case nothing is returned. Dates use the calendar year and month in
 * [timeZone], as the Search date filter does; a date of 0 or less counts
 * nowhere.
 */
fun autocompleteSources(
    records: List<MediaRecord>,
    timeZone: TimeZone,
    checkpoint: () -> Unit = {}
): AutocompleteSources {
    val albums = LinkedHashMap<Pair<String, String>, AutocompleteAlbum>()
    val months = HashMap<Int, IntArray>()
    val prefixes = HashMap<String, IntArray>()
    val calendar = Calendar.getInstance(timeZone)
    var lastFolder: String? = null
    var lastVolume: String? = null
    for ((index, record) in records.withIndex()) {
        if ((index and (CHECKPOINT_EVERY - 1)) == 0) checkpoint()
        val folder = record.relativePath
        if (folder.isNotBlank() && !(folder == lastFolder && record.volumeName == lastVolume)) {
            albums.getOrPut(record.volumeName to folder) {
                AutocompleteAlbum(record.volumeName, folder, albumDisplayName(folder))
            }
            lastFolder = folder
            lastVolume = record.volumeName
        }
        if (record.takenAtMillis > 0L) {
            calendar.timeInMillis = record.takenAtMillis
            val key = calendar.get(Calendar.YEAR) * 100 + calendar.get(Calendar.MONTH) + 1
            months.getOrPut(key) { IntArray(1) }[0]++
        }
        autocompleteFilePrefix(record.name)?.let { prefixes.getOrPut(it) { IntArray(1) }[0]++ }
    }
    checkpoint()
    val dates = months.entries.sortedByDescending { it.key }
        .map { AutocompleteDate(it.key / 100, it.key % 100, it.value[0]) }
    val files = prefixes.entries.sortedWith(
        compareByDescending<Map.Entry<String, IntArray>> { it.value[0] }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.key }.thenBy { it.key }
    ).take(AUTOCOMPLETE_MAX_FILE_PREFIXES).map { it.key }
    return AutocompleteSources(albums.values.toList(), dates, files)
}
