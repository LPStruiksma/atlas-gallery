package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import java.util.Calendar
import java.util.TimeZone

/** Visible only when the current granted, already-published catalogue proves matches. */
enum class SearchStartChoice(val label: String) {
    VIDEOS("Videos"),
    FAVOURITES("Favourites"),
    SCREENSHOTS("Screenshots"),
    THIS_MONTH_EARLIER_YEARS("This month in earlier years"),
    LARGEST_FILES("Largest files")
}

/** Immutable output of an off-main-thread scan; no media paths, face IDs or photos. */
data class SearchStartSummary(
    val available: Set<SearchStartChoice>,
    /** Inclusive floor for the largest 100 known-size accessible files. */
    val largestFileFloorBytes: Long?
)

/**
 * The caller supplies only the already-granted catalogue, never a MediaStore query.
 * The size floor is computed from its positive sizes; all ties stay visible.
 */
fun planSearchStart(
    records: List<MediaRecord>,
    nowMillis: Long,
    zone: TimeZone = TimeZone.getDefault(),
    checkpoint: () -> Unit = {}
): SearchStartSummary {
    val now = Calendar.getInstance(zone).apply { timeInMillis = nowMillis }
    val year = now.get(Calendar.YEAR)
    val month = now.get(Calendar.MONTH)
    val itemDate = Calendar.getInstance(zone)
    val choices = mutableSetOf<SearchStartChoice>()
    val largest = java.util.PriorityQueue<Long>()
    for ((index, item) in records.withIndex()) {
        if ((index and 511) == 0) checkpoint()
        if (item.isVideo) choices.add(SearchStartChoice.VIDEOS)
        if (item.favoriteKnown && item.isFavorite) choices.add(SearchStartChoice.FAVOURITES)
        if (isScreenshotLocation(item.relativePath)) choices.add(SearchStartChoice.SCREENSHOTS)
        if (item.takenAtMillis > 0) {
            itemDate.timeInMillis = item.takenAtMillis
            if (itemDate.get(Calendar.YEAR) < year && itemDate.get(Calendar.MONTH) == month)
                choices.add(SearchStartChoice.THIS_MONTH_EARLIER_YEARS)
        }
        if (item.sizeBytes > 0) {
            largest.add(item.sizeBytes)
            if (largest.size > 100) largest.poll()
        }
    }
    checkpoint()
    val threshold = largest.peek()
    if (threshold != null) choices.add(SearchStartChoice.LARGEST_FILES)
    return SearchStartSummary(choices, threshold)
}

/** Stable ranking based on the already grant-bound People publication. */
fun rankSearchStartPeople(
    people: List<SearchPerson>,
    accessiblePhotoCounts: Map<String, Int>
): List<SearchPerson> = people.asSequence()
    .filter { (accessiblePhotoCounts[it.key] ?: 0) > 0 }
    .distinctBy { it.key }
    .sortedWith(compareByDescending<SearchPerson> { accessiblePhotoCounts[it.key] ?: 0 }
        .thenBy { plainSearchText(it.name) }.thenBy { it.key })
    .take(5).toList()
