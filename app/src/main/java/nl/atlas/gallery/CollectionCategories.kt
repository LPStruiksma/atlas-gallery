package nl.atlas.gallery

import java.text.NumberFormat
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featuredesign.AtlasCollectionsSection
import nl.atlas.gallery.featuredesign.COLLECTION_ROW_PHOTOS
import nl.atlas.gallery.featuredesign.CollectionCategoryFacts
import nl.atlas.gallery.featuredesign.recentCollectionMembers
import nl.atlas.gallery.featurepeopleui.NativePersonCollectionRow
import nl.atlas.gallery.featurepeopleui.ReviewedPersonCollectionRow

/**
 * ONE-5 (#1219): what the rows Albums and People and pets say on Collections: how many there are,
 * and the newest photo of each of the last three. Only from the lists the page already shows under
 * the present photo access; a list that is not there yet gives no number. Without a [grant] the
 * access is being read again: the lists are still those of the former one, so nothing is said.
 */
internal fun collectionCategories(
    grant: String?,
    folders: List<AlbumSummary>, ownAlbums: Int,
    native: List<NativePersonCollectionRow>?, reviewed: List<ReviewedPersonCollectionRow>?
): Map<AtlasCollectionsSection, CollectionCategoryFacts> = if (grant == null) emptyMap() else buildMap {
    val albums = folders.size + ownAlbums
    if (albums > 0) put(AtlasCollectionsSection.ALBUMS, CollectionCategoryFacts(
        countOf(albums, "album", "albums"),
        newestOfEach(folders, { it.latestAtMillis }) { it.recentPhotos }))
    val people = native.orEmpty().size + reviewed.orEmpty().size
    if (people > 0) put(AtlasCollectionsSection.PEOPLE, CollectionCategoryFacts(
        countOf(people, "person", "people"),
        newestOfEach(native.orEmpty().map { it.latestAtMillis to it.photos } +
            reviewed.orEmpty().map { it.latestAtMillis to it.photos }, { it.first }) { it.second }))
}

private fun countOf(count: Int, one: String, many: String) =
    NumberFormat.getIntegerInstance().format(count) + " " + if (count == 1) one else many

/** One photo each, and never the same photo twice: two people often stand on the last one. */
private fun <T> newestOfEach(rows: List<T>, latest: (T) -> Long?, photos: (T) -> List<MediaRecord>): List<MediaRecord> {
    val chosen = LinkedHashMap<String, MediaRecord>()
    for (row in recentCollectionMembers(rows, COLLECTION_ROW_PHOTOS, latest))
        photos(row).firstOrNull { it.uri !in chosen }?.let { chosen[it.uri] = it }
    return chosen.values.toList()
}
