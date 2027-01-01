package nl.atlas.gallery

import android.content.SharedPreferences
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featurepeopleui.PersonPageTarget

/**
 * SORT-1P (#1796): a person's page sorts like Pictures, with the same five
 * keys, the same direction and the same shared control. Samsung keeps a sort
 * per album (`SortByDialogCmd.saveSortBy(albumId)`), so a named person keeps
 * their own choice. An unknown group has no stable key and shares one slot.
 * Stored in the same `atlas_media_sort` file as Pictures (`pictures.*`).
 */
internal const val MEDIA_SORT_PREFS = "atlas_media_sort"

internal fun personSortPrefPrefix(target: PersonPageTarget): String = when (target) {
    is PersonPageTarget.Named -> "person:" + target.person.value
    is PersonPageTarget.Unnamed -> "person:unnamed"
}

/** An unknown or missing stored value falls back to the shared default (Newest). */
internal fun decodeMediaSort(key: String?, direction: String?): MediaSort = MediaSort(
    MediaSortKey.entries.firstOrNull { it.name == key } ?: MediaSort.default.key,
    SortDirection.entries.firstOrNull { it.name == direction } ?: MediaSort.default.direction
)

internal fun SharedPreferences.readMediaSort(prefix: String): MediaSort =
    decodeMediaSort(getString("$prefix.key", null), getString("$prefix.direction", null))

internal fun SharedPreferences.writeMediaSort(prefix: String, sort: MediaSort) {
    edit().putString("$prefix.key", sort.key.name)
        .putString("$prefix.direction", sort.direction.name).apply()
}

/** The timeline grouping that matches a media sort (same mapping as Pictures). */
internal fun MediaSort.timelineSort(): TimelineSort = when (key) {
    MediaSortKey.DATE_CREATED, MediaSortKey.DATE_MODIFIED ->
        if (direction == SortDirection.DESCENDING) TimelineSort.NEWEST else TimelineSort.OLDEST
    MediaSortKey.SIZE ->
        if (direction == SortDirection.DESCENDING) TimelineSort.LARGEST else TimelineSort.SMALLEST
    MediaSortKey.FILE_NAME, MediaSortKey.RANDOM, MediaSortKey.ALBUM -> TimelineSort.RANDOM
}

/** #2530: Pictures' keys and Album, after the dates. */
internal val personSortOptions: List<MediaSortOption> = standardMediaSortOptions.toMutableList().apply {
    add(indexOfFirst { it.key == MediaSortKey.FILE_NAME.name.lowercase() },
        MediaSortOption(MediaSortKey.ALBUM, mediaSortOptionLabel(MediaSortKey.ALBUM)))
}

/**
 * What the page sorts by once [chosen] is picked over [now]. Another key keeps the direction, but newest first is
 * no reason to start at the last album, nor A to Z one to start at the oldest photo.
 */
internal fun personSortAfter(now: MediaSort, chosen: MediaSort): MediaSort = when {
    chosen.key == now.key -> chosen
    chosen.key == MediaSortKey.ALBUM -> chosen.copy(direction = SortDirection.ASCENDING)
    now.key == MediaSortKey.ALBUM && chosen.key != MediaSortKey.FILE_NAME -> chosen.copy(direction = SortDirection.DESCENDING)
    else -> chosen
}

/**
 * The person's photos in the chosen order. The route already delivers them
 * newest first, so the default keeps that list as it is (no extra pass).
 */
internal fun personPageOrder(
    items: List<MediaRecord>,
    sort: MediaSort,
    seed: Long,
    cancellationCheckpoint: (() -> Unit)? = null
): List<MediaRecord> =
    if (sort == MediaSort.default) items
    else sortMedia(items, sort, seed, cancellationCheckpoint = cancellationCheckpoint)

/** One finished off-main ordering, valid only for exactly this source, sort and seed. */
internal class PersonPageOrdered(
    val source: List<MediaRecord>,
    val sort: MediaSort,
    val seed: Long,
    val items: List<MediaRecord>
)
