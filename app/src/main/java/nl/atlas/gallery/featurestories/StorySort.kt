package nl.atlas.gallery.featurestories

import nl.atlas.gallery.GridSort
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.MediaSortOption
import nl.atlas.gallery.MediaSortSelection
import nl.atlas.gallery.SortDirection

/**
 * SORT-1R (#177): the Stories overview. It opens as the planner lists it: suggestions, trips,
 * then the person's own stories. Date and name read what a card shows. A card holds no file
 * size or change date, so those two keys are left out.
 */
internal val storySort = GridSort("stories",
    options = listOf(
        MediaSortOption("suggested", "Suggested", directionSupported = false),
        MediaSortOption(MediaSortKey.DATE_CREATED, "Date taken"),
        MediaSortOption(MediaSortKey.FILE_NAME, "Name"),
        MediaSortOption(MediaSortKey.RANDOM, "Random")),
    default = MediaSortSelection("suggested", SortDirection.DESCENDING))

/** A card for the shared comparator: its title, and the date of its newest moment. */
internal fun StoryCard.asSortRecord() = MediaRecord(
    id = key.hashCode().toLong(), uri = key, name = title, relativePath = "", sizeBytes = 0L,
    takenAtMillis = items.maxOf { it.takenAtMillis }, isVideo = false)
