package nl.atlas.gallery

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.LARGEST_FIRST
import nl.atlas.gallery.featurealbums.mediaTypeOf
import nl.atlas.gallery.featurecollections.collectionUidOfRoute
import nl.atlas.gallery.featuredesign.atlasShortWindow
import nl.atlas.gallery.featuresearch.UtilityType
import nl.atlas.gallery.featuresearch.scene.SceneTile
import nl.atlas.gallery.featuresearch.scene.mergeSceneResults

/*
 * SORT-1S (#177): the order of the pages that show a part of the library, and of a search inside
 * them or in all of it. The keys, the stored choice and the order line are GridSort's.
 *
 * An album, a folder, a day and an imported person follow Pictures' order until somebody picks
 * another one there. From then on that page keeps its own, as Samsung keeps a sort per album and
 * a named person's page already does (#1796). A search on a page only narrows it, so its results
 * stand in the page's order. The whole-library search ranks, so it opens on Relevance.
 */

/** Days share one choice: a day is looked at once, and nobody arranges it apart from the others. */
internal const val DAY_PAGE = "day"

/**
 * An album or folder, also when it is opened from a photo's Details: one album, one order. The key
 * is encoded: a character that XML cannot hold would make the whole sort file unreadable.
 */
internal fun albumPage(volume: String, path: String): String =
    collectionUidOfRoute(path, volume)?.let { "list:" + URLEncoder.encode(it, "UTF-8") }
        ?: ("album:" + URLEncoder.encode("$volume:$path", "UTF-8"))

/**
 * The live sorts: Pictures', and those of the pages opened so far, one per page: a folder opened
 * from Details above the same open album is the same page, and changes with it.
 *
 * One object for all of them on purpose. A lambda in AtlasApp becomes a method with a parameter
 * for everything it uses, and the JVM and Android stop at 255.
 */
@Stable
internal class PageSorts(private val prefs: SharedPreferences, seed: MutableLongState) {
    private class Following(val pictures: MediaSort, val seed: Long, val sort: GridSortState)
    private val pages = HashMap<String, Following>()
    private var searching: Pair<String, GridSortState>? = null

    /** Pictures' order, and its shuffle. */
    var pictures by mutableStateOf(prefs.readMediaSort("pictures"))
    var seed by seed

    /** Not to [keep] is for a grid from Library insights: its order is for that grid only. */
    fun choosePictures(chosen: MediaSort, keep: Boolean) {
        pictures = chosen
        if (keep) prefs.writeMediaSort("pictures", chosen)
    }

    /** [page]'s sort: its own choice, or Pictures' order, whose list it shows a part of. */
    fun of(page: String): GridSortState =
        of(page) { GridSort(page, standardMediaSortOptions, pictures.asSelection(), seed) }

    private inline fun of(page: String, opensOn: () -> GridSort): GridSortState {
        pages[page]?.takeIf { it.pictures == pictures && it.seed == seed }?.let { return it.sort }
        val sort = GridSortState(opensOn(), prefs, search = null)
        pages[page] = Following(pictures, seed, sort)
        return sort
    }

    /** The open album's; null on Pictures itself and on a grid from Library insights. */
    fun album(route: AlbumRoute?, insights: Boolean = false): GridSortState? =
        route?.takeIf { !insights }?.let {
            val page = albumPage(it.volumeName, it.relativePath)
            // #576: these two are about an order, so they open in it, whatever Pictures is in.
            when (mediaTypeOf(it)) {
                UtilityType.LARGE_FILE -> of(page) {
                    GridSort(page, standardMediaSortOptions, LARGEST_FIRST.asSelection())
                }
                UtilityType.RECENTLY_ADDED -> of(page) {
                    GridSort(page, listOf(MediaSortOption(ADDED, "Date added", directionSupported = false)) +
                        standardMediaSortOptions, MediaSortSelection(ADDED, SortDirection.DESCENDING))
                }
                else -> of(page)
            }
        }

    /** A person from an imported list; a person named in Atlas has `person:*` (PersonPageSort.kt). */
    fun importedPerson(id: Long?): GridSortState = of("imported:$id")

    /** The whole-library search named [id]: it ranks, so it offers Relevance and opens on it. */
    fun search(id: String): GridSortState =
        searching?.takeIf { it.first == id }?.second
            ?: GridSortState(librarySearchSort, prefs, id).also { searching = id to it }
}

/** What Recently added opens on: Android's date added, the last one first. It has no direction. */
internal const val ADDED = "added"

private val librarySearchSort = resultsSort("search")

/** A search on a named person's page that found scenes too: ranked, so it has Relevance as well. */
internal val personSearchSort = resultsSort("person_search")

@Composable
internal fun rememberPageSorts(): PageSorts {
    val context = LocalContext.current
    val seed = rememberSaveable { mutableLongStateOf(12345L) }
    return remember(context, seed) {
        PageSorts(context.applicationContext.getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE), seed)
    }
}

/**
 * What the page shows its photos by: its own choice, or Pictures' order that it follows. "Date
 * added" is no key of the grid's: it stands there as Random does, in the order it comes, without
 * headers of the day it was taken.
 */
internal val GridSortState.shownSort: MediaSort get() = selection.asStandardSort()
    ?: if (selection.key == ADDED) MediaSort(MediaSortKey.RANDOM, SortDirection.DESCENDING) else MediaSort.default

internal val GridSortState.shuffled: Boolean get() = selection.asStandardSort()?.key == MediaSortKey.RANDOM

/** "SIZE:DESCENDING" or "RELEVANCE:DESCENDING": names the order a Declutter deck was opened in. */
internal val GridSortState.sourceSort: String get() = "${selection.key.uppercase()}:${selection.direction.name}"

/** Photos on screen: [source] in the order that was [asked] for. */
private class PageOrder(val source: List<MediaRecord>, val asked: Any?, val inputs: Any?, val photos: List<MediaRecord>)

/**
 * [source] as [arrange] puts it, worked out off Main and compared by identity: a page can hold the
 * whole library. Null while that isn't done. Without [inputs] it is [source] itself, at once.
 *
 * Other [inputs] for the same photos leave the last order on screen until the new one is ready.
 * When that is another order the user [asked] for, [toTop] runs in the same frame. Other photos
 * never leave the old ones on screen, and never move the grid.
 */
@Composable
private fun rememberPageOrder(
    source: List<MediaRecord>?, asked: Any?, inputs: Any?, toTop: () -> Unit,
    arrange: (List<MediaRecord>, checkpoint: () -> Unit) -> List<MediaRecord>
): List<MediaRecord>? {
    var ready by remember { mutableStateOf<PageOrder?>(null, referentialEqualityPolicy()) }
    LaunchedEffect(source?.let(::CatalogSourceKey), inputs) {
        ready = if (source == null || inputs == null) null else withContext(Dispatchers.Default) {
            PageOrder(source, asked, inputs, arrange(source) { ensureActive() })
        }
    }
    val last = remember { arrayOfNulls<PageOrder>(1) }
    val drawn = when {
        source == null -> null
        inputs == null -> PageOrder(source, asked, null, source)
        else -> ready?.takeIf { it.source === source && it.inputs == inputs } ?: last[0]?.takeIf { it.source === source }
    }
    SideEffect {
        if (drawn != null) {
            if (last[0]?.let { it.asked != drawn.asked } == true) toTop()
            last[0] = drawn
        }
    }
    return drawn?.photos
}

/** [photos], which come in Pictures' order, in this page's own; null while that is worked out. */
@Composable
internal fun GridSortState.orderPage(photos: List<MediaRecord>?, toTop: () -> Unit): List<MediaRecord>? {
    val own = mediaSort
    val shuffled = seed
    val asked = own?.let { it to shuffled }
    return rememberPageOrder(photos, asked, asked, toTop) { source, checkpoint ->
        sortMedia(source, checkNotNull(own), shuffled, cancellationCheckpoint = checkpoint)
    }
}

/**
 * An open album's photos in the album's order, or null while that is worked out. Never the old
 * order meanwhile: the page then waits for the new list and puts its timeline at the top itself,
 * as it does for Pictures.
 */
@Composable
internal fun GridSortState.orderAlbum(photos: List<MediaRecord>?): List<MediaRecord>? {
    val own = mediaSort ?: return photos
    if (photos == null) return null
    return currentSortedCatalogOrNull(rememberAsyncSortedCatalog(photos, own, seed), photos, own, seed)
}

/**
 * The results of the whole-library search in the order its line shows; null while there are none
 * to show yet. [words] match the search exactly and come in [pictures]' order; [alike] are photos
 * that look like it, best first.
 *
 * Relevance: exact matches first, newest first whatever order Pictures is in, then the photos
 * that look like the search. A media key sorts all of them together.
 */
@Composable
internal fun GridSortState.orderSearch(
    words: List<MediaRecord>?, alike: List<SceneTile>, pictures: MediaSort, toTop: () -> Unit
): List<MediaRecord>? {
    val own = mediaSort
    val shuffled = seed
    val newestFirst = own == null && pictures != MediaSort.default
    val asked = own?.let { it to shuffled }
    val inputs = if (asked == null && !newestFirst && alike.isEmpty()) null
        else Triple(asked, newestFirst, CatalogSourceKey(alike))
    return rememberPageOrder(words, asked, inputs, toTop) { source, checkpoint ->
        val exact = if (newestFirst) sortMedia(source, MediaSort.default, 0L, cancellationCheckpoint = checkpoint)
            else source
        val all = mergeSceneResults(exact, alike)
        if (own == null) all else sortMedia(all, own, shuffled, cancellationCheckpoint = checkpoint)
    }
}

/**
 * Puts [grid] at the top when it gets to show another [place] (another search, another person).
 * Turning the phone is not another place: the last one is remembered in memory, with the search
 * itself, so the two are kept and forgotten together.
 */
@Composable
internal fun RotationRoutes.TopOfEachPlace(name: String, grid: LazyGridState, place: Any) {
    LaunchedEffect(place) { if (gridPlaces.put(name, place) != place) grid.scrollToItem(0) }
}

/** [value] as it was when the page last was [settled]: what depends on it does not blink while typing. */
@Composable
internal fun rememberWhileSettled(settled: Boolean, value: Boolean): Boolean {
    val last = remember { booleanArrayOf(false) }
    if (settled) last[0] = value
    return last[0]
}

/**
 * What stands between Search's controls and its results: the order line, the scene search's [panel]
 * and the button to [declutter] these results. In a short window (a landscape phone) the button
 * stands beside the line, so the line takes no height from the photos.
 */
@Composable
internal fun PhotosOrderLine(
    sort: GridSortState, panel: @Composable () -> Unit, declutter: (@Composable (Modifier) -> Unit)?
) {
    if (atlasShortWindow(LocalConfiguration.current.screenHeightDp)) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            PhotosOrderLine(sort, Modifier.weight(1f))
            declutter?.invoke(Modifier)
        }
        panel()
    } else {
        PhotosOrderLine(sort)
        panel()
        declutter?.invoke(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

/** The order line of a Pictures-shaped page: the open [album]'s own order, else Pictures'. */
@Composable
internal fun PhotosOrderLine(sorts: PageSorts, album: AlbumRoute?, insights: Boolean) {
    val own = sorts.album(album, insights)
    if (own != null) PhotosOrderLine(own)
    else PhotosOrderLine(sort = sorts.pictures,
        onSort = { sorts.choosePictures(it, keep = !insights) }, onShuffle = { sorts.seed++ })
}
