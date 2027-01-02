package nl.atlas.gallery.featurestories

import nl.atlas.gallery.GridSort
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.MediaSortOption
import nl.atlas.gallery.MediaSortSelection
import nl.atlas.gallery.SortDirection
import nl.atlas.gallery.resultsSort

/**
 * SORT-1R (#177): the Stories overview. It opens as [arrangeStories] lists it: what fits today
 * first, then the kinds in turn, then the person's own stories. Date and name read what a card shows. A card holds no file
 * size or change date, so those two keys are left out.
 */
internal val storySort = GridSort("stories",
    options = listOf(
        MediaSortOption(SUGGESTED, "Suggested", directionSupported = false),
        MediaSortOption(MediaSortKey.DATE_CREATED, "Date taken"),
        MediaSortOption(MediaSortKey.FILE_NAME, "Name"),
        MediaSortOption(MediaSortKey.RANDOM, "Random")),
    default = MediaSortSelection(SUGGESTED, SortDirection.DESCENDING))

/** A search that found scenes in the stories (FIND-1 #180) ranks them, so it opens on Relevance. */
internal val storySearchSort = GridSort("stories_search",
    options = resultsSort("stories_search").options.take(1) + storySort.options,
    default = resultsSort("stories_search").default)

/** The planner's order: no media key, so the cards stand as they come. */
internal const val SUGGESTED = "suggested"

/** A card for the shared comparator: its title, and the date of its newest moment. */
internal fun StoryCard.asSortRecord() = MediaRecord(
    id = key.hashCode().toLong(), uri = key, name = title, relativePath = "", sizeBytes = 0L,
    takenAtMillis = items.maxOf { it.takenAtMillis }, isVideo = false)
