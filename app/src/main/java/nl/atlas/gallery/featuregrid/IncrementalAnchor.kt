package nl.atlas.gallery.featuregrid

import nl.atlas.gallery.MediaRecord

/**
 * FAV-1 (#1189): which photo keeps its place when the list changes under the timeline. [shown] are
 * the photos that were on screen, top first. The first one [items] still holds is the anchor, so
 * removing the top photo (Unfavourite inside Favourites, a deletion) leaves the nearest photo that
 * stays where it was. One pass; a uri string is only built for a likely match.
 *
 * Returns the position in [shown] and the index in [items], or null when none is left.
 */
internal fun firstSurvivingAnchor(
    shown: List<String>, items: List<MediaRecord>, checkActive: () -> Unit = {}
): Pair<Int, Int>? {
    if (shown.isEmpty()) return null
    val ranks = HashMap<String, Int>(shown.size * 2)
    shown.forEachIndexed { rank, uri -> ranks.putIfAbsent(uri, rank) }
    val hashes = IntArray(shown.size) { shown[it].hashCode() }.apply { sort() }
    var best: Pair<Int, Int>? = null
    for (index in items.indices) {
        if ((index and 511) == 0) checkActive()
        val media = items[index]
        if (hashes.binarySearch(media.uriHashCodeWithoutAllocation()) < 0) continue
        val rank = ranks[media.uri] ?: continue
        if (rank < (best?.first ?: Int.MAX_VALUE)) best = rank to index
        if (rank == 0) return best
    }
    return best
}
