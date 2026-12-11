package nl.atlas.gallery

import nl.atlas.gallery.featurepersistence.HiddenMedia

/**
 * #1935: a face search owns a photo URI and its browsing context, not a result
 * list reference. A new (but equivalent) catalogue list may replace that source
 * while the search is open. Reopen only the same MediaStore row from the live
 * route, never the stale record/list captured at entry.
 *
 * The caller separately checks that the current Android grant, published
 * inventory, route and all async projections are current.
 */
internal fun resolveFaceOriginReturn(
    origin: Pair<List<MediaRecord>, String>?,
    source: List<MediaRecord>,
    hidden: Set<String>?,
    authorized: Boolean
): Pair<List<MediaRecord>, String>? {
    if (!authorized || hidden == null || origin == null) return null
    val original = origin.first.firstOrNull { it.uri == origin.second } ?: return null
    val current = source.firstOrNull { it.uri == origin.second } ?: return null
    if (!HiddenMedia.isVisibleToAtlas(current, hidden) ||
        original.id != current.id || original.volumeName != current.volumeName ||
        original.isVideo != current.isVideo || original.sizeBytes != current.sizeBytes ||
        original.modifiedAtSeconds != current.modifiedAtSeconds ||
        (original.generationModified != 0L && current.generationModified != 0L &&
            original.generationModified != current.generationModified)
    ) return null
    return source to current.uri
}
