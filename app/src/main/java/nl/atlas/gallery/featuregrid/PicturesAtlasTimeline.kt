package nl.atlas.gallery.featuregrid

import nl.atlas.gallery.MediaRecord

internal data class AtlasPullStep(val fraction: Float, val consumed: Float)

/** Track only the distance used to reveal the panel, not the remaining grid scroll. */
internal fun atlasPull(fraction: Float, delta: Float, height: Float): AtlasPullStep {
    if (!height.isFinite() || height <= 0f || !delta.isFinite()) return AtlasPullStep(fraction, 0f)
    val start = fraction.coerceIn(0f, 1f)
    val end = (start + delta / height).coerceIn(0f, 1f)
    return AtlasPullStep(end, (end - start) * height)
}

internal fun atlasPullOpens(fraction: Float): Boolean = fraction >= .5f

/** No URI searches or assumptions about headers: use the currently mounted plan. */
internal fun resolveAtlasTimelineSlot(
    target: AtlasJumpTarget,
    displayed: TimelineDisplayedSlots?,
    source: List<MediaRecord>,
    epoch: Long,
    authorized: Boolean,
    measuredSlots: Int
): Int? {
    if (displayed == null || displayed.source !== source || displayed.catalogueEpoch != epoch) return null
    val mediaIndex = target.resolve(source, epoch, authorized) ?: return null
    val timeline = displayed.timeline
    if (timeline.slotCount != measuredSlots || timeline.mediaCount != source.size) return null
    if (mediaIndex !in 0 until timeline.mediaCount) return null
    val slotIndex = timeline.entryForMedia(mediaIndex)
    val slot = timeline.slots.getOrNull(slotIndex) as? TimelineSlot.Media ?: return null
    return slotIndex.takeIf { slot.mediaIndex == mediaIndex }
}
