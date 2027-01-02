package nl.atlas.gallery

import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featuregrid.GridTimelineIndex
import nl.atlas.gallery.featuregrid.TimelineDisplayedSlots
import nl.atlas.gallery.featuregrid.TimelineSlot
import nl.atlas.gallery.featuregrid.TimelineSort

/**
 * G's timeline LazyGrid counts full-span date headers as slots. Returning to
 * mediaIndex directly is wrong whenever a group header precedes the photo.
 * Resolve a current-list media index against G's exact pure index and fail
 * closed until those exact slots are mounted.
 */
internal fun admittedTimelineReturnSlotOrNull(
    request: PendingViewerReturn,
    source: List<MediaRecord>,
    route: Int,
    authorized: Boolean,
    currentGrant: GalleryMediaGrant,
    currentScope: String,
    returnUri: String,
    mediaIndex: Int,
    timeline: GridTimelineIndex,
    mountedItemCount: Int
): Int? {
    if (!viewerReturnMatchesCurrentRoute(
            request, route, currentGrant, authorized, currentScope)
    ) return null
    if (mediaIndex !in source.indices || timeline.mediaCount != source.size) return null
    if (source[mediaIndex].uri != returnUri) return null
    val slotIndex = timeline.entryForMedia(mediaIndex)
    val slot = timeline.slots.getOrNull(slotIndex) as? TimelineSlot.Media ?: return null
    if (slot.mediaIndex != mediaIndex || slot.stableKey != "media:" + returnUri) return null
    if (mountedItemCount != timeline.slots.size) return null
    return slotIndex
}

/** Whether the grid on screen stands on [source] in the library of [epoch]. */
internal fun TimelineDisplayedSlots?.standsOn(source: List<MediaRecord>, epoch: Long): Boolean =
    this != null && this.source === source && catalogueEpoch == epoch

/** The slots the grid on screen has for [source]; null while it still stands on another list, size or sort. */
internal fun TimelineDisplayedSlots?.slotsOf(
    source: List<MediaRecord>, epoch: Long, density: GridDensity, sort: TimelineSort
): GridTimelineIndex? = this?.takeIf { standsOn(source, epoch) && it.density == density && it.sort == sort }?.timeline
