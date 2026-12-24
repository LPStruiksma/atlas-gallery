package nl.atlas.gallery

import nl.atlas.gallery.featurecollections.AlbumEntry
import nl.atlas.gallery.featurecollections.MediaKey
import nl.atlas.gallery.featurecollections.OwnPhotoWrites

/**
 * ORG-2 (#1568): the viewer's album hooks. Albums are lists of references,
 * so nothing here reads, copies, moves or deletes a file.
 *
 * - More → Add to album opens the shared Add to album sheet for the item on screen.
 * - Details shows "In albums" with each album's name; a tap opens that album
 *   as a layer above the viewer, so Back returns to the same photo.
 */
internal class ViewerAlbums(
    /** The albums [MediaRecord] is in, most recently used first; empty hides the row. */
    val inAlbums: (MediaRecord) -> List<ViewerAlbumLink>,
    val onAddToAlbum: (MediaRecord) -> Unit,
    val onOpenAlbum: (ViewerAlbumLink) -> Unit,
    /** Told when the editor replaces a photo's bytes, so the photo stays in its albums (#1584). */
    val ownWrites: OwnPhotoWrites? = null
)

/** One album name in Details. [uid] is the stable album id, never a row id. */
internal data class ViewerAlbumLink(val uid: String, val title: String)

/**
 * The albums (lists, never folders) that hold [record] on this phone now, in
 * the order the Albums home shows them. Matching is by MediaStore volume and
 * id, the same key the album page resolves its members to.
 */
internal fun viewerAlbumLinks(albums: List<AlbumEntry>, record: MediaRecord): List<ViewerAlbumLink> {
    if (albums.isEmpty()) return emptyList()
    val key = MediaKey(record.volumeName, record.id)
    return albums.filter { key in it.memberKeys }.map { ViewerAlbumLink(it.uid, it.title) }
}
