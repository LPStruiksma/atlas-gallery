package nl.atlas.gallery

import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import nl.atlas.gallery.featuregrid.GridTimelineIndex
import nl.atlas.gallery.featuregrid.TimelineDisplayedSlots
import nl.atlas.gallery.featuregrid.TimelineSlot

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

/** Save only visible media, keyed independently of date headers and row wrapping. */
internal fun captureViewerReturnPlace(
    displayed: TimelineDisplayedSlots?,
    source: List<MediaRecord>,
    epoch: Long,
    layout: LazyGridLayoutInfo
): Map<String, Int> {
    if (displayed == null || displayed.source !== source || displayed.catalogueEpoch != epoch ||
        displayed.timeline.slots.size != layout.totalItemsCount) return emptyMap()
    return buildMap {
        for (item in layout.visibleItemsInfo) {
            val slot = displayed.timeline.slots.getOrNull(item.index) as? TimelineSlot.Media ?: continue
            if (viewerReturnOverlapsViewport(item.offset.y, item.size.height,
                    layout.viewportStartOffset, layout.viewportEndOffset)) {
                put(source[slot.mediaIndex].uri, item.offset.y)
            }
        }
    }
}

/** A positive scrollToItem offset moves a tile up. Null keeps the current scroll. */
internal fun PendingViewerReturn.timelineScrollOffset(returnUri: String, onScreen: Boolean): Int? =
    place[returnUri]?.let { -it } ?: if (onScreen) null else 0
