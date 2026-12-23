package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featuresearch.face.FaceSearchState

/**
 * The face boxes the viewer draws over [items], per address: those of [result] while it pages
 * through nothing else. [visible] is the list on the results page, in the order shown there.
 *
 * After a photo is deleted or hidden the viewer has a shorter list of its own. That one is
 * compared once, by address, not again on every frame: it can hold thousands of photos.
 */
@Composable
internal fun rememberFaceHighlights(
    result: FaceSearchState.Results?, items: List<MediaRecord>, visible: List<MediaRecord>
): Map<String, List<IndexedFaceBox>> {
    if (result == null) return emptyMap()
    if (items === result.records || items === visible) return result.boxesByUri
    return remember(CatalogSourceKey(result), CatalogSourceKey(items)) {
        // Every result has an entry here, also one without a box to draw.
        val boxes = result.boxesByUri
        if (items.isNotEmpty() && items.size <= boxes.size && items.all { it.uri in boxes }) boxes else emptyMap()
    }
}
