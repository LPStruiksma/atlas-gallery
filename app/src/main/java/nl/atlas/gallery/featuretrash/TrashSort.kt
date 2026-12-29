package nl.atlas.gallery.featuretrash

import nl.atlas.gallery.GridSort
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortOption
import nl.atlas.gallery.MediaSortSelection
import nl.atlas.gallery.SortDirection
import nl.atlas.gallery.featuredesign.AtlasOrderDirection
import nl.atlas.gallery.sortedByMedia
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

/** Kept as `trash.*`; an unknown or missing stored key opens on Days left. */
internal val trashSort = GridSort("trash", trashSortOptions, trashDefaultSort)

internal fun decodeTrashSort(key: String?, direction: String?): MediaSortSelection =
    trashSort.decode(key, direction)

/** The Days left sections. The provider lists the most days left first; the other direction turns that around. */
internal fun trashSections(
    items: List<TrashItem>, direction: SortDirection, nowSeconds: Long
): List<Pair<String, List<TrashItem>>> = TrashPlan.sections(
    if (direction == SortDirection.DESCENDING) items else items.asReversed(),
    { it.expiresAtSeconds }, nowSeconds)

/** [items] in a media key's order, by the comparator Pictures uses. */
internal fun trashOrder(
    items: List<TrashItem>, sort: MediaSort, seed: Long, cancellationCheckpoint: (() -> Unit)? = null
): List<TrashItem> = sortedByMedia(items, sort, seed, cancellationCheckpoint) { it.asSortRecord() }

/** Only the fields the shared comparator reads; never fed into restore or delete. */
internal fun TrashItem.asSortRecord() = MediaRecord(
    id = id, uri = uri, name = name, relativePath = "", sizeBytes = sizeBytes,
    takenAtMillis = takenAtMillis, isVideo = isVideo, modifiedAtSeconds = modifiedAtSeconds)
