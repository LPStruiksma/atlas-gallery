package nl.atlas.gallery

import android.os.Build
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurecollections.AlbumEntry
import nl.atlas.gallery.featurecollections.MediaKey
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import nl.atlas.gallery.featureorganization.AlbumTransferPlan
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import nl.atlas.gallery.featureorganization.sameStorageVolume
import nl.atlas.gallery.featuresearch.SearchAlbumLocation

/**
 * ORG-2 (#1568): the viewer's album hooks. Albums are lists of references, so these
 * read, copy, move or delete no file; the sheet's two folder rows are [ViewerFolders].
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
    /** The item with the folder and name it has now: the viewer's list is older than a move out of it. */
    val placed: (MediaRecord) -> MediaRecord = { it }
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

/**
 * ALBUM-M1e (#1966): Move to folder and Copy to folder for the item open in the viewer. It only
 * remembers which item the sheet and the folder picker are for, and where a finished move put it;
 * the files are changed by the selection's own transfer, with its checks and Android's question.
 *
 * Kept by the Activity-retained [RotationRoutes]: turning the phone keeps them open, a restart of
 * the app does not. Nothing here is written to a Bundle, to disk or to a log.
 */
@Stable
internal class ViewerFolders {
    /** The open folder picker, for exactly the item the sheet was open for. */
    class Picking(val mode: AlbumTransferMode, val uri: String)

    /** The item the open Add to album sheet is for: the one on screen at the tap. */
    var sheetUri by mutableStateOf<String?>(null)
    var picking by mutableStateOf<Picking?>(null)
        private set
    /** Where moves from this viewer put their items, by uri. */
    var moved by mutableStateOf(emptyMap<String, DeclutterFiledLocation>())
        private set

    fun pick(mode: AlbumTransferMode, uri: String) {
        sheetUri = null
        picking = Picking(mode, uri)
    }

    /** True when a picker was open: Back closes it and nothing else. */
    fun closePicker(): Boolean = (picking != null).also { picking = null }

    /** Another viewer opened, or none is open any more. */
    fun reset() {
        sheetUri = null
        picking = null
        moved = emptyMap()
    }

    fun onMoved(plan: AlbumTransferPlan) {
        moved = moved + plan.steps.associate {
            it.source.uri to DeclutterFiledLocation(plan.target.relativePath, it.targetName)
        }
    }

    fun placed(record: MediaRecord): MediaRecord = record.atFiledLocation(moved)

    /** The one item the picker was opened for, as [library] has it now; null when it is gone. */
    fun selectionOf(uri: String, library: List<MediaRecord>, epoch: Long): GalleryBatchSelection? =
        library.firstOrNull { it.uri == uri }
            ?.let { GalleryBatchSelection.of(listOf(placed(it)), epoch, setOf(uri)) }

    /**
     * [items] without what was moved to a folder this list does not hold, and the item to show:
     * [focused] while it is still there, else the next one, else the one before it. Null when
     * nothing is left; the same list when nothing moved out of it.
     */
    fun remaining(
        items: List<MediaRecord>, focused: String, holds: (AlbumBucketKey) -> Boolean
    ): Pair<List<MediaRecord>, String>? {
        if (moved.isEmpty()) return items to focused
        fun stays(item: MediaRecord) = item.uri !in moved ||
            placed(item).let { holds(AlbumBucketKey(it.volumeName, it.relativePath)) }
        val rest = items.filter(::stays)
        if (rest.isEmpty()) return null
        if (rest.size == items.size) return items to focused
        val at = items.indexOfFirst { it.uri == focused }.coerceAtLeast(0)
        return rest to (items.subList(at, items.size).firstOrNull(::stays) ?: rest.last()).uri
    }
}

/** Android 10 has no question for a change to another app's file, so it gets no folder rows, as in the grid. */
internal fun folderRowsShown(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= Build.VERSION_CODES.R

/**
 * Whether a list still holds an item that now lives in [folder]: a folder page holds only [page], a
 * search with folder chips only [chips], and Pictures leaves out the [hidden] folders.
 */
internal fun listHoldsFolder(
    folder: AlbumBucketKey, page: AlbumBucketKey?, chips: Set<SearchAlbumLocation>, hidden: Set<AlbumBucketKey>
): Boolean {
    fun same(volumeName: String, relativePath: String) =
        relativePath == folder.relativePath && sameStorageVolume(volumeName, folder.volumeName)
    return (page == null || same(page.volumeName, page.relativePath)) &&
        (chips.isEmpty() || chips.any { same(it.volumeName, it.relativePath) }) &&
        hidden.none { same(it.volumeName, it.relativePath) }
}
