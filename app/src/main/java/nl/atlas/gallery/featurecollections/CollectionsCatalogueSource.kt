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

internal fun mountedMediaVolumes(context: Context): Set<String> =
    runCatching { MediaStore.getExternalVolumeNames(context) }.getOrDefault(emptySet())
