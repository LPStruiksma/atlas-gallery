package nl.atlas.gallery.featurepeopleui

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.SearchAlbumLocation

/**
 * Exact People-chip membership on the currently authorized photo projections.
 * Imported V4 ids and native PersonKeys never share an identity namespace.
 * Albums are OR alternatives, matching the photo search engine's album facet.
 * No names, URIs or media paths are saved by this reducer.
 */
internal fun peopleAlbumChipMembership(
    imported: Map<Long, List<MediaRecord>>,
    native: Map<PersonKey, List<MediaRecord>>,
    chosen: Set<SearchAlbumLocation>
): Pair<Set<Long>, Set<PersonKey>> {
    if (chosen.isEmpty()) return emptySet<Long>() to emptySet()
    fun matches(rows: List<MediaRecord>): Boolean = rows.any { item ->
        item.volumeName.isNotBlank() && item.relativePath.isNotBlank() &&
            SearchAlbumLocation(item.volumeName, item.relativePath) in chosen
    }
    return imported.filterValues { matches(it) }.keys to native.filterValues { matches(it) }.keys
}
