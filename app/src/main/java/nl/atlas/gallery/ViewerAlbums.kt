package nl.atlas.gallery

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featurecollections.AlbumEntry
import nl.atlas.gallery.featurecollections.LivingAlbumState
import nl.atlas.gallery.featurecollections.MediaKey
import nl.atlas.gallery.featurecollections.OwnPhotoWrites
import nl.atlas.gallery.featurenotes.PhotoMemories
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import nl.atlas.gallery.featureorganization.AlbumTransferPlan
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import nl.atlas.gallery.featuresearch.searchWithFacets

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
    /** Move and Copy to folder of the item on screen (#1966). */
    val folders: ViewerFolders? = null,
    /** Told when the editor replaces a photo's bytes, so the photo stays in its albums (#1584). */
    val ownWrites: OwnPhotoWrites? = null,
    /** NOTE-1 (#2414): what the person wrote about the item on screen; null hides it. */
    val memories: PhotoMemories? = null
)

/** The item with the folder and name it has now: the viewer's list is older than a move or a new name. */
internal fun ViewerAlbums?.placed(record: MediaRecord): MediaRecord = this?.folders?.placed(record) ?: record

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
    /** The folder and name that a move or a new name from this viewer gave its items, by uri. */
    var moved by mutableStateOf(emptyMap<String, DeclutterFiledLocation>())
        private set
    /** The folders a moved item came from, by uri, while the library may not have seen the move yet. */
    private var left = emptyMap<String, Set<String>>()
    /** Another object each time a picker closes, until the late tap of a double tap is past. */
    var lateTap by mutableStateOf<Any?>(null)
        private set

    fun pick(mode: AlbumTransferMode, uri: String) {
        sheetUri = null
        picking = Picking(mode, uri)
    }

    /** True when a picker was open: Back closes it and nothing else. */
    fun closePicker(): Boolean = (picking != null).also {
        if (it) lateTap = Any()
        picking = null
    }

    fun lateTapPast(tap: Any) { if (lateTap === tap) lateTap = null }

    /** Another viewer opened, or none is open any more. */
    fun reset() {
        sheetUri = null
        picking = null
        lateTap = null
        moved = emptyMap()
        left = emptyMap()
    }

    fun onMoved(plan: AlbumTransferPlan) {
        val to = plan.target.relativePath
        left = left + plan.steps.associate {
            it.source.uri to left[it.source.uri].orEmpty() + it.source.relativePath - to
        }
        moved = moved + plan.steps.associate {
            it.source.uri to DeclutterFiledLocation(plan.target.relativePath, it.targetName)
        }
    }

    /** Details gave this file a new name. */
    fun onRenamed(file: MediaRecord, name: String) {
        moved = moved + (file.uri to DeclutterFiledLocation(file.relativePath, name))
    }

    /**
     * The library was read again. It is the newer one as soon as it has an item anywhere but in a folder
     * the item was moved out of here: then also a later move, by the grid or another app, counts.
     */
    suspend fun follow(library: List<MediaRecord>) {
        val known = moved
        if (known.isEmpty()) return
        val read = withContext(Dispatchers.Default) {
            library.filter { it.uri in known }
        }.filter { moved[it.uri] == known[it.uri] && it.relativePath !in left[it.uri].orEmpty() }
        left = left - read.mapTo(HashSet()) { it.uri }
        moved = moved + read.associate { it.uri to DeclutterFiledLocation(it.relativePath, it.name) }
    }

    fun placed(record: MediaRecord): MediaRecord = record.atFiledLocation(moved)

    /** The one item the picker was opened for, as [library] has it now; null when it is gone. */
    fun selectionOf(uri: String, library: List<MediaRecord>, epoch: Long): GalleryBatchSelection? =
        library.firstOrNull { it.uri == uri }
            ?.let { GalleryBatchSelection.of(listOf(placed(it)), epoch, setOf(uri)) }

    /**
     * [items] without what was moved out of [page], and the item to show: [focused] while it is
     * still there, else the next one, else the one before it. Null when nothing is left; the same
     * list when nothing moved out of it.
     */
    fun remaining(items: List<MediaRecord>, focused: String, page: ViewerPage): Pair<List<MediaRecord>, String>? {
        if (moved.isEmpty()) return items to focused
        fun stays(item: MediaRecord): Boolean {
            val now = placed(item)
            return now.relativePath == item.relativePath || !page.holds(item) || page.holds(now)
        }
        val rest = items.filter(::stays)
        if (rest.isEmpty()) return null
        if (rest.size == items.size) return items to focused
        val at = items.indexOfFirst { it.uri == focused }.coerceAtLeast(0)
        return rest to (items.subList(at, items.size).firstOrNull(::stays) ?: rest.last()).uri
    }
}

/**
 * The second tap of a quick double tap on a folder ends here (#1966): the picker is gone by then, and
 * the tap would press whatever button of the viewer stands at that place.
 */
@Composable
internal fun LateTapShield(folders: ViewerFolders) {
    val tap = folders.lateTap ?: return
    val doubleTapMillis = LocalViewConfiguration.current.doubleTapTimeoutMillis
    LaunchedEffect(tap) {
        delay(doubleTapMillis)
        folders.lateTapPast(tap)
    }
    Box(Modifier.fillMaxSize().testTag("atlas-viewer-late-tap").pointerInput(tap) {
        awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
    })
}

/** Android 10 has no question for a change to another app's file, so it gets no folder rows, as in the grid. */
internal fun folderRowsShown(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= Build.VERSION_CODES.R

/**
 * What makes the list of the page under the viewer, as far as a folder or a file name counts in it: its
 * folder or Storage list, the folders kept out of Pictures, a search, a living album's rule. [holds] asks
 * those same filters about one item. A person, a date or a favourite does not change with a move, so
 * these are left out: a list that goes by them keeps its items.
 */
internal class ViewerPage(
    private val route: AlbumRoute? = null,
    private val hiddenFolders: Set<AlbumBucketKey> = emptySet(),
    private val living: LivingAlbumState? = null,
    private val searches: List<LocalSearchFacets> = emptyList()
) {
    fun holds(item: MediaRecord): Boolean = (route == null || matchesAlbumRoute(item, route)) &&
        HiddenAlbums.filterPhotos(listOf(item), hiddenFolders).isNotEmpty() &&
        searches.all { finds(it, item) } &&
        // A photo added by hand is in the album whatever its rule says.
        (living?.rule == null || MediaKey(item.volumeName, item.id) in living.pinnedKeys ||
            finds(living.rule.toSearchFacets(), item))

    private fun finds(search: LocalSearchFacets, item: MediaRecord): Boolean = searchWithFacets(listOf(item), emptyList(),
        LocalSearchFacets(text = search.text, albumPaths = search.albumPaths, albumLocations = search.albumLocations,
            excludedAlbumLocations = search.excludedAlbumLocations,
            quickFacet = search.quickFacet?.takeIf { it == SearchQuickFacet.SCREENSHOTS }),
        mediaVolumeOf = { it.volumeName }).isNotEmpty()
}

/**
 * The full-screen folder picker hides the viewer (#1966): a video that plays waits under it, and goes
 * on after it. One that was paused stays paused.
 */
internal class ViewerPickerPause(private val folders: ViewerFolders?) {
    /** A video plays on when the picker closes. */
    var waiting = false
    val open: Boolean get() = folders?.picking != null

    /** For a video that is about to start by itself: under the picker its start waits too. */
    fun mayStart(): Boolean {
        if (open) waiting = true
        return !open
    }
}

@Composable
internal fun rememberViewerPickerPause(folders: ViewerFolders?, player: ViewerVideoPlayerHost<*>): ViewerPickerPause {
    val pause = remember(folders, player) { ViewerPickerPause(folders) }
    LaunchedEffect(pause, pause.open) {
        if (pause.open) {
            if (player.isPlayRequested()) pause.waiting = true
            player.pauseIfActive()
        } else if (pause.waiting) {
            pause.waiting = false
            player.playIfActive()
        }
    }
    return pause
}
