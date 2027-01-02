package nl.atlas.gallery.featurecollections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.FavouritesScope
import nl.atlas.gallery.featurealbums.RowTally
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasQuietAction
import nl.atlas.gallery.featuredesign.AtlasQuietState
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionMixedRow
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome

/*
 * SAVED-1C (#2401): the photos and videos that Pictures may show and that are in no album of yours. The
 * folder of the file does not matter; a living album is an album. The row stands in Albums after your own
 * albums, and its page is an ordinary album page with a route no folder can have, as Favourites has.
 */
internal object UnsortedRoute {
    /** No MediaStore path or volume holds a NUL. */
    private const val PLACE = "\u0000unsorted"
    const val TITLE = "Unsorted"
    val album = AlbumRoute(PLACE, AlbumMediaFilter.ALL, PLACE)
}

/** Whether every album is known for the library on screen. */
internal enum class AlbumsRead { READING, KNOWN, FAILED }

/**
 * What can be said about [shown], the albums on screen, which come from [stored] once every living album has
 * filled itself from [library]. An album of the library before this one, or one that is still being worked
 * out, is not known: its photos would look unsorted. A living album whose rule cannot be checked here holds
 * what its own page shows. [current] is false while [stored] itself belongs to another library.
 */
internal fun albumsRead(
    stored: List<AlbumEntry>, shown: List<AlbumEntry>, library: List<MediaRecord>?, current: Boolean
): AlbumsRead {
    if (!current || library == null || stored.size != shown.size) return AlbumsRead.READING
    var failed = false
    for (index in stored.indices) {
        val entry = shown[index]
        val living = entry.living
        if (entry.collection !== stored[index].collection) return AlbumsRead.READING
        if (living?.rule == null) {
            if (entry !== stored[index]) return AlbumsRead.READING
        } else if (living.phase == LivingAlbumState.Phase.UPDATING || living.library !== library) {
            return AlbumsRead.READING
        } else if (living.phase == LivingAlbumState.Phase.FAILED) failed = true
    }
    return if (failed) AlbumsRead.FAILED else AlbumsRead.KNOWN
}

/**
 * Who is in [albums]. A living album is published a second time with what was added lately and the same
 * photos in it: that is the same membership, and nothing is counted again for it.
 */
internal class AlbumMembership(val albums: List<AlbumEntry>) {
    override fun equals(other: Any?): Boolean = other is AlbumMembership && (other.albums === albums ||
        other.albums.size == albums.size && albums.indices.all { albums[it].shown === other.albums[it].shown })
    override fun hashCode(): Int = albums.fold(albums.size) { hash, album -> hash * 31 + System.identityHashCode(album.shown) }
}

/** What is in an album. Compared by identity: it can hold the whole library. */
internal class PhotosInAlbums(albums: List<AlbumEntry>, checkActive: () -> Unit = {}) {
    private val keys = HashSet<MediaKey>()
    init {
        albums.forEach { album ->
            checkActive()
            keys.addAll(album.memberKeys)
        }
    }

    fun isUnsorted(record: MediaRecord) = MediaKey(record.volumeName, record.id) !in keys
}

/** One pass over [source], which is what Pictures may show. */
internal fun tallyUnsorted(source: List<MediaRecord>, inAlbums: PhotosInAlbums, checkActive: () -> Unit = {}): RowTally {
    val row = RowTally()
    source.forEachIndexed { index, media ->
        if ((index and 511) == 0) checkActive()
        if (inAlbums.isUnsorted(media)) row.add(media)
    }
    checkActive()
    return row
}

/** "1,204 photos not in any album"; at zero "0 photos not in any album". */
internal fun unsortedCountWords(photos: Int, videos: Int): String =
    (if (photos + videos == 0) "0 photos" else albumCountWords(photos, videos)) + " not in any album"

/** The row and the page Unsorted. */
internal class UnsortedCollection(
    /** What the page leaves out; null while an album is still being read. */
    val inAlbums: PhotosInAlbums?,
    /** Null for as long as [inAlbums] is. */
    val countLabel: String?,
    /** Its newest, also of a moment ago while it is counted again. */
    private val recent: List<MediaRecord>,
    /** An album could not be read, so nothing can be said to be in none. */
    val failed: Boolean
) {
    /**
     * Whether the page at [route] waits for the albums or for its photos. [selected] are the photos it
     * would show now, which leave out [without]. Photos of a moment ago may stay meanwhile, as in a living
     * album that is updating, under a header that says Loading; that nothing is left may not.
     */
    fun isPending(route: AlbumRoute?, selected: List<MediaRecord>?, without: PhotosInAlbums?): Boolean =
        route == UnsortedRoute.album && !failed && (selected == null || inAlbums == null || without !== inAlbums)

    @Composable
    fun Row(onOpen: () -> Unit, preview: @Composable (MediaRecord, Modifier) -> Unit) = CollectionMixedRow(
        CollectionLandingMember(name = UnsortedRoute.TITLE, countLabel = countLabel.orEmpty(), latestDateLabel = null,
            photos = recent, onOpen = onOpen),
        Modifier.testTag("atlas-albums-unsorted"), preview)
}

private class CountedUnsorted(
    val source: List<MediaRecord>, val members: AlbumMembership, val scope: FavouritesScope?,
    val inAlbums: PhotosInAlbums, val countLabel: String, val recent: List<MediaRecord>
)

/**
 * Counts [source] (what Pictures may show; null while that is not known) off the main thread: once per
 * library, and once more when what is in an album changed. Without a [scope] nothing counted before may stay on screen.
 */
@Composable
internal fun rememberUnsorted(
    source: List<MediaRecord>?, albums: List<AlbumEntry>, read: AlbumsRead, scope: FavouritesScope?
): UnsortedCollection {
    var counted by remember { mutableStateOf<CountedUnsorted?>(null, referentialEqualityPolicy()) }
    val members = remember(CatalogSourceKey(albums)) { AlbumMembership(albums) }
    val ready = source != null && read == AlbumsRead.KNOWN
    LaunchedEffect(source?.let { CatalogSourceKey(it) }, members, ready) {
        if (!ready || source == null ||
            counted?.let { it.source === source && it.members == members } == true) return@LaunchedEffect
        counted = withContext(Dispatchers.Default) {
            val inAlbums = PhotosInAlbums(albums) { ensureActive() }
            val row = tallyUnsorted(source, inAlbums) { ensureActive() }
            CountedUnsorted(source, members, scope, inAlbums,
                unsortedCountWords(row.photoCount, row.videoCount), row.recent.toList())
        }
    }
    val now = counted?.takeIf { ready && it.source === source && it.members == members }
    return UnsortedCollection(now?.inAlbums, now?.countLabel,
        (now ?: counted?.takeIf { scope != null && it.scope == scope })?.recent.orEmpty(),
        failed = read == AlbumsRead.FAILED)
}

/** The page when there is nothing in it, or when that cannot be said. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UnsortedEmptyPage(failed: Boolean, onRetry: () -> Unit, onBack: () -> Unit, onPictures: () -> Unit) {
    if (failed) {
        AtlasEmptyState(title = "Unsorted could not load", explanation = "An album could not be read.",
            actionLabel = "Try again", onAction = onRetry, titleTag = "atlas-unsorted-failed")
        return
    }
    Column(Modifier.fillMaxSize().padding(bottom = LocalAtlasBottomChrome.current)
        .padding(horizontal = AtlasQuietState.SideMargin),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("All your available photos are in albums.",
            Modifier.semantics { heading() }.testTag("atlas-unsorted-empty"),
            style = AtlasQuietState.titleStyle(), color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center)
        FlowRow(Modifier.padding(top = AtlasQuietState.ActionGap),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AtlasQuietAction("Back", onBack, tag = "atlas-unsorted-back", primary = false)
            AtlasQuietAction("Browse Pictures", onPictures, tag = "atlas-unsorted-pictures")
        }
    }
}
