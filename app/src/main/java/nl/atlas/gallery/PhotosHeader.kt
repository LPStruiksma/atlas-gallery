package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.text.NumberFormat
import nl.atlas.gallery.featuredesign.AtlasOrderDirection
import nl.atlas.gallery.featuredesign.AtlasOrderKey
import nl.atlas.gallery.featuredesign.AtlasOrderLine

/**
 * Photos route controls for the compact header (#492). They replace the
 * former count/sort toolbar row and the "Timeline & dates" / "Original
 * proportions" chip row, which together pushed photos ~110 dp down.
 * Like Samsung Gallery, you pinch out past the largest grid into Original
 * proportions and pinch back in to leave (#494); since ONE-2 (#1210) every
 * stop is also one tap away in the View sheet ([PicturesViewSheet]).
 */
internal fun photosHeaderStatus(isSorting: Boolean, isFiltering: Boolean, count: Int): String =
    when {
        isSorting -> "Sorting your photos…"
        isFiltering -> "Loading…"
        else -> "${NumberFormat.getIntegerInstance().format(count)} photos & videos"
    }

/** A screen may provide its own selectable key without changing the shared enum. */
internal data class MediaSortOption(
    val key: String,
    val label: String,
    val directionSupported: Boolean = true,
    /** How the order line words this key's direction (SORT-UI #1797). */
    val direction: AtlasOrderDirection =
        if (directionSupported) AtlasOrderDirection.TIME else AtlasOrderDirection.FIXED
) {
    constructor(key: MediaSortKey, label: String) :
        this(key.name.lowercase(), label, direction = mediaSortDirection(key))
}

/** ONE-1 vocabulary: "Date taken" is the date the camera wrote (SORT-UI #1797). */
internal fun mediaSortOptionLabel(key: MediaSortKey): String = when (key) {
    MediaSortKey.DATE_CREATED -> "Date taken"
    MediaSortKey.DATE_MODIFIED -> "Date modified"
    MediaSortKey.FILE_NAME -> "File name"
    MediaSortKey.SIZE -> "Size"
    MediaSortKey.RANDOM -> "Random"
    MediaSortKey.ALBUM -> "Album"
}

internal fun mediaSortDirection(key: MediaSortKey): AtlasOrderDirection = when (key) {
    MediaSortKey.DATE_CREATED, MediaSortKey.DATE_MODIFIED -> AtlasOrderDirection.TIME
    MediaSortKey.FILE_NAME, MediaSortKey.ALBUM -> AtlasOrderDirection.NAME
    MediaSortKey.SIZE -> AtlasOrderDirection.SIZE
    MediaSortKey.RANDOM -> AtlasOrderDirection.SHUFFLE
}

/** The selection contract used by an extensible key list, including custom keys. */
internal data class MediaSortSelection(val key: String, val direction: SortDirection)
internal fun MediaSort.asSelection() = MediaSortSelection(key.name.lowercase(), direction)
internal fun MediaSortSelection.asStandardSort(): MediaSort? =
    MediaSortKey.entries.firstOrNull { it.name.lowercase() == key }
        ?.let { MediaSort(it, direction) }

/** Pictures' five keys; a screen with a key of its own puts it before these. */
internal val standardMediaSortOptions: List<MediaSortOption> =
    MediaSort.standardOptions.map { MediaSortOption(it, mediaSortOptionLabel(it)) }

/** The order line's keys for a media grid; tags keep the former sheet's row tags. */
internal fun mediaOrderKeys(
    options: List<MediaSortOption> = standardMediaSortOptions
): List<AtlasOrderKey> = options.map {
    AtlasOrderKey(it.key, it.label, it.direction, "atlas-media-sort-" + it.key)
}

/**
 * SORT-UI #1797: Pictures, album, folder and person grids sort on the shared
 * [AtlasOrderLine] under the headline. Picking a key keeps the direction;
 * tapping the direction flips it; on Random it reshuffles ([onShuffle]).
 */
@Composable
internal fun PhotosOrderLine(
    sort: MediaSort,
    onSort: (MediaSort) -> Unit,
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier,
    options: List<MediaSortOption> = standardMediaSortOptions
) {
    PhotosOrderLine(
        sort = sort.asSelection(),
        onSort = { chosen -> chosen.asStandardSort()?.let(onSort) },
        onShuffle = onShuffle,
        options = options,
        modifier = modifier
    )
}

/** The same line for a grid that adds a key of its own to [options] (Trash's "Days left", #2139). */
@Composable
internal fun PhotosOrderLine(
    sort: MediaSortSelection,
    onSort: (MediaSortSelection) -> Unit,
    onShuffle: () -> Unit,
    options: List<MediaSortOption>,
    modifier: Modifier = Modifier
) = AtlasOrderLine(
    keys = mediaOrderKeys(options),
    selectedId = sort.key,
    descending = sort.direction == SortDirection.DESCENDING,
    onSelectKey = { id -> onSort(sort.copy(key = id)) },
    onDirection = {
        if (sort.asStandardSort()?.key == MediaSortKey.RANDOM) onShuffle()
        else onSort(sort.copy(direction =
            if (sort.direction == SortDirection.DESCENDING) SortDirection.ASCENDING
            else SortDirection.DESCENDING))
    },
    modifier = modifier,
    keyTag = "atlas-photos-sort",
    directionTag = "atlas-photos-sort-direction",
    menuTag = "atlas-photos-sort-menu"
)
