package nl.atlas.gallery.featuretrash

import android.content.SharedPreferences
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortOption
import nl.atlas.gallery.MediaSortSelection
import nl.atlas.gallery.SortDirection
import nl.atlas.gallery.decodeMediaSort
import nl.atlas.gallery.featuredesign.AtlasOrderDirection
import nl.atlas.gallery.sortMedia
import nl.atlas.gallery.standardMediaSortOptions

/**
 * SORT-1T (#2139): Trash sorts like Pictures, on the same order line, with the
 * same five keys and one of its own: "Days left", the default, which keeps the
 * expiry sections Trash always had. A media key shows one flat grid.
 */
internal const val TRASH_DAYS_LEFT = "days_left"

/** Most days left first: the sections as [TrashPlan.sections] lists them, newest trashed on top. */
internal val trashDefaultSort = MediaSortSelection(TRASH_DAYS_LEFT, SortDirection.DESCENDING)

internal val trashSortOptions: List<MediaSortOption> =
    listOf(MediaSortOption(TRASH_DAYS_LEFT, "Days left", direction = AtlasOrderDirection.COUNT)) +
        standardMediaSortOptions

/** Stored beside Pictures' own `pictures.*` in the `atlas_media_sort` file. */
private const val TRASH_SORT_PREFIX = "trash"

/** An unknown or missing stored key falls back to Days left, as Trash opens by default. */
internal fun decodeTrashSort(key: String?, direction: String?): MediaSortSelection {
    val option = trashSortOptions.firstOrNull { it.key.uppercase() == key } ?: return trashDefaultSort
    return MediaSortSelection(option.key, decodeMediaSort(key, direction).direction)
}

internal fun SharedPreferences.readTrashSort(): MediaSortSelection = decodeTrashSort(
    getString("$TRASH_SORT_PREFIX.key", null), getString("$TRASH_SORT_PREFIX.direction", null))

internal fun SharedPreferences.writeTrashSort(sort: MediaSortSelection) {
    edit().putString("$TRASH_SORT_PREFIX.key", sort.key.uppercase())
        .putString("$TRASH_SORT_PREFIX.direction", sort.direction.name).apply()
}

/** The Days left sections. The provider lists the most days left first; the other direction turns that around. */
internal fun trashSections(
    items: List<TrashItem>, direction: SortDirection, nowSeconds: Long
): List<Pair<String, List<TrashItem>>> = TrashPlan.sections(
    if (direction == SortDirection.DESCENDING) items else items.asReversed(),
    { it.expiresAtSeconds }, nowSeconds)

/** [items] in a media key's order, by the comparator Pictures uses. */
internal fun trashOrder(
    items: List<TrashItem>, sort: MediaSort, seed: Long, cancellationCheckpoint: (() -> Unit)? = null
): List<TrashItem> {
    val byUri = items.associateBy { it.uri }
    return sortMedia(items.map { it.asSortRecord() }, sort, seed,
        cancellationCheckpoint = cancellationCheckpoint).map { byUri.getValue(it.uri) }
}

/** Only the fields the shared comparator reads; never fed into restore or delete. */
internal fun TrashItem.asSortRecord() = MediaRecord(
    id = id, uri = uri, name = name, relativePath = "", sizeBytes = sizeBytes,
    takenAtMillis = takenAtMillis, isVideo = isVideo, modifiedAtSeconds = modifiedAtSeconds)
