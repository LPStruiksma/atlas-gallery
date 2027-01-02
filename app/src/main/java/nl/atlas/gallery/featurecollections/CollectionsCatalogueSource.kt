package nl.atlas.gallery.featurecollections

import android.content.Context
import android.provider.MediaStore
import nl.atlas.gallery.GalleryPublishedInventory

/**
 * ORG-1 (#1567): which publications the collections runtime resolves against.
 * Only a real scan's catalogue, bound to the grant it was read under. The
 * cold-start disk cache is never used: its rows were not read under the
 * current grant and could mark a photo missing or attach a stale row.
 */
internal fun collectionsCatalogueOf(
    inventory: GalleryPublishedInventory,
    mountedVolumes: () -> Set<String>
): CollectionsCatalogue? {
    val grant = inventory.scanBoundGrant ?: return null
    if (!grant.hasAny) return null
    return CollectionsCatalogue(
        source = inventory,
        epoch = inventory.epoch,
        records = inventory.items,
        scope = MediaCatalogueScope(mountedVolumes(), fullAccess = grant.images && grant.videos)
    )
}

/**
 * #2312: while the albums are resolved against the [current] library, the ones
 * of the library before it still tell what is in an open album: a photo that is
 * gone is not in the current library, so it is not shown either. Only between
 * two real scans under the same access to all photos and videos.
 */
internal fun CollectionsSnapshot?.heldFor(current: GalleryPublishedInventory): Boolean {
    val grant = (this?.source as? GalleryPublishedInventory)?.scanBoundGrant ?: return false
    return grant == current.scanBoundGrant && grant.images && grant.videos
}

internal fun mountedMediaVolumes(context: Context): Set<String> =
    runCatching { MediaStore.getExternalVolumeNames(context) }.getOrDefault(emptySet())
