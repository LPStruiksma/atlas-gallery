package nl.atlas.gallery

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * SORT-1R (#177): the sort of a screen that opens in an order of its own: Trash, Find similar,
 * face results, Stories, Hidden. It names the keys the screen offers and its slot ([prefix]) in
 * the `atlas_media_sort` file, beside Pictures' own `pictures.*`. In the [default] order the
 * screen shows its list exactly as it comes.
 */
internal class GridSort(
    val prefix: String,
    val options: List<MediaSortOption>,
    val default: MediaSortSelection,
    /** The shuffle a screen starts on; its list comes in this one when [default] is Random. */
    val defaultSeed: Long = 12345L
) {
    /** An unknown or missing stored key falls back to [default]. */
    fun decode(key: String?, direction: String?): MediaSortSelection {
        val option = options.firstOrNull { it.key.uppercase() == key } ?: return default
        return MediaSortSelection(option.key, decodeMediaSort(key, direction).direction)
    }

    /**
     * The kept choice. A results screen passes the [search] its results belong to: a choice made
     * in another search does not count, so a new search always opens on [default].
     */
    fun read(prefs: SharedPreferences, search: String? = null): MediaSortSelection =
        if (search != null && prefs.getString("$prefix.search", null) != search) default
        else decode(prefs.getString("$prefix.key", null), prefs.getString("$prefix.direction", null))

    fun write(prefs: SharedPreferences, sort: MediaSortSelection, search: String? = null) {
        prefs.edit().putString("$prefix.key", sort.key.uppercase())
            .putString("$prefix.direction", sort.direction.name)
            .apply { if (search != null) putString("$prefix.search", search) }
            .apply()
    }

    /** Kept too: these screens leave the screen under the viewer, and Back must find the same shuffle. */
    fun readSeed(prefs: SharedPreferences): Long = prefs.getLong("$prefix.seed", defaultSeed)

    fun writeSeed(prefs: SharedPreferences, seed: Long) = prefs.edit().putLong("$prefix.seed", seed).apply()
}

/** What a results screen opens on: the order its search ranked them in. It has no direction. */
internal const val RELEVANCE = "relevance"

/** Relevance first, then Pictures' five keys, for a screen that shows search results. */
internal fun resultsSort(prefix: String) = GridSort(prefix,
    options = listOf(MediaSortOption(RELEVANCE, "Relevance", directionSupported = false)) +
        standardMediaSortOptions,
    default = MediaSortSelection(RELEVANCE, SortDirection.DESCENDING))

/** The order of the page that a search stayed inside (FIND-2 #181). */
internal const val PAGE_ORDER = "page"

/** [results]' keys for a search inside a page, and that page's own order, which the line calls [name]. */
internal fun insideSort(results: GridSort, name: String): GridSort = GridSort(results.prefix,
    options = results.options.take(1) + MediaSortOption(PAGE_ORDER, name, directionSupported = false) +
        results.options.drop(1),
    default = results.default)

/** A screen's live sort: what its order line shows and its grid follows. Every change is kept at once. */
@Stable
class GridSortState internal constructor(
    private val sort: GridSort, private val prefs: SharedPreferences, private val search: String?
) {
    internal var selection by mutableStateOf(sort.read(prefs, search))
        private set
    internal var seed by mutableLongStateOf(sort.readSeed(prefs))
        private set
    internal val options get() = sort.options

    /** The media key to sort by; null while the screen shows its own order. */
    internal val mediaSort: MediaSort?
        get() = selection.asStandardSort()?.takeIf { chosen ->
            selection != sort.default || chosen.key == MediaSortKey.RANDOM && seed != sort.defaultSeed
        }

    internal fun choose(chosen: MediaSortSelection) {
        selection = chosen
        sort.write(prefs, chosen, search)
        // The shuffle picked here stays, also when the one this page started on moves (PageSort.kt).
        if (chosen.asStandardSort()?.key == MediaSortKey.RANDOM) sort.writeSeed(prefs, seed)
    }

    /** Also a choice: a page that followed Pictures' shuffle (PageSort.kt) keeps this one from now on. */
    internal fun shuffle() {
        seed++
        sort.writeSeed(prefs, seed)
        sort.write(prefs, selection, search)
    }
}

@Composable
internal fun rememberGridSort(sort: GridSort, search: String? = null): GridSortState {
    val context = LocalContext.current
    return remember(context, sort, search) {
        GridSortState(sort,
            context.applicationContext.getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE), search)
    }
}

/**
 * The shared order line on a screen's own [sort]. [toTop] runs when another order is picked, for a
 * list that is empty until the new order is there (the others go to the top with the new order).
 */
@Composable
internal fun PhotosOrderLine(
    sort: GridSortState, modifier: Modifier = Modifier, toTop: () -> Unit = {}
) = PhotosOrderLine(
    sort = sort.selection, onSort = { chosen ->
        val other = chosen != sort.selection
        sort.choose(chosen)
        if (other) toTop()
    }, onShuffle = { sort.shuffle(); toTop() },
    options = sort.options, modifier = modifier)

/** [items] by a media key, with the comparator Pictures uses on each item's [record]. */
internal fun <T : Any> sortedByMedia(
    items: List<T>, sort: MediaSort, seed: Long,
    cancellationCheckpoint: (() -> Unit)? = null, record: (T) -> MediaRecord
): List<T> {
    val records = items.map(record)
    val byUri = HashMap<String, T>(records.size * 2)
    records.forEachIndexed { index, row -> byUri[row.uri] = items[index] }
    return sortMedia(records, sort, seed, cancellationCheckpoint = cancellationCheckpoint)
        .map { byUri.getValue(it.uri) }
}

/** What the grid draws: [items] in the order of [selection]. [flat] when that is not the screen's own order. */
internal class GridOrder<T>(val items: List<T>, val selection: MediaSortSelection, val flat: Boolean)

/** One order that is ready to draw; [uris] is null for the screen's own order. */
private class ReadyOrder(val selection: MediaSortSelection, val seed: Long, val uris: List<String>?)

/**
 * [items] in the chosen order. A media key is worked out off Main, as on the person page:
 * thousands of names take too long for one frame. Until it is ready the grid keeps the order it
 * has, without the rows [items] no longer has.
 *
 * Null while there are [items] but no order for any of them yet, as on a reopened or rotated
 * screen. The caller then draws no grid at all: laid out without its items, a grid with a header
 * (Trash) or one whose state outlives the screen (face results) forgets its place.
 *
 * [toTop] runs when a newly chosen order is drawn, in the same frame. Items that arrive, change
 * or go under the same choice never call it, so the grid stays where the finger left it.
 *
 * [pageOrder] is an item's place in the page the search stayed inside, for [PAGE_ORDER].
 */
@Composable
internal fun <T : Any> GridSortState.order(
    items: List<T>, toTop: () -> Unit, pageOrder: ((T) -> Int)? = null, record: (T) -> MediaRecord
): GridOrder<T>? {
    val chosen = selection
    val chosenSort = mediaSort
    val byPlace = pageOrder?.takeIf { chosen.key == PAGE_ORDER }
    val chosenSeed = seed
    var ready by remember(this) { mutableStateOf<ReadyOrder?>(null) }
    LaunchedEffect(this, items, chosen, chosenSeed) {
        ready = ReadyOrder(chosen, chosenSeed, if (chosenSort == null && byPlace == null) null else
            withContext(Dispatchers.Default) {
                val arranged = if (chosenSort == null) items.sortedBy(checkNotNull(byPlace))
                    else sortedByMedia(items, chosenSort, chosenSeed, { ensureActive() }, record)
                arranged.map { record(it).uri }
            })
    }
    val last = remember(this) { arrayOfNulls<Any>(1) }
    val drawn = (if (chosenSort == null && byPlace == null) ReadyOrder(chosen, chosenSeed, null) else ready)
        ?: return null
    val rows = remember(items, drawn.uris) {
        drawn.uris?.let { uris ->
            val live = items.associateBy { record(it).uri }
            uris.mapNotNull(live::get)
        } ?: items
    }
    // Also the order of a list that was still loading: it holds none of the items that came.
    if (rows.isEmpty() && items.isNotEmpty()) return null
    val order = if (drawn.uris == null) listOf(drawn.selection) else listOf(drawn.selection, drawn.seed)
    SideEffect {
        if (last[0] != null && last[0] != order) toTop()
        last[0] = order
    }
    return GridOrder(rows, drawn.selection, flat = drawn.uris != null)
}
