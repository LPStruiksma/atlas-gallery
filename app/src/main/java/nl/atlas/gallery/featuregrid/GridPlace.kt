package nl.atlas.gallery.featuregrid

import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** One photo that was on screen: its URI and where its tile's top was, in px from the grid's first row line. */
internal class PlaceMark(val uri: String, val topPx: Int)

/**
 * VIEW-R2 (#2241): where a grid was when it left the screen, as the photos the
 * user saw instead of a raw item index. A library that changes while a photo is
 * open renumbers every slot; the same photos can still be put back at the same
 * height.
 *
 * [scope] is the media access and order the host shows the photos under, [layout]
 * the tile size level. [marks] are in reading order, top row first, so a removed
 * photo falls back to the next one the user saw.
 */
internal class GridPlace(
    val scope: Any,
    val layout: Any?,
    val firstIndex: Int,
    val firstOffsetPx: Int,
    val marks: List<PlaceMark>,
    source: Any
) {
    private val leftSource = WeakReference(source)

    /** False once something else scrolled the grid (a tap on Pictures goes to the top): that wins. */
    fun stillAt(index: Int, offsetPx: Int): Boolean = index == firstIndex && offsetPx == firstOffsetPx

    /** The same photos, for a grid that opened on them and now stands at [index]. */
    fun movedTo(index: Int, offsetPx: Int, source: Any) = GridPlace(scope, layout, index, offsetPx, marks, source)

    /** The marks to look for in [items]; null on the very list the grid left, where the raw position is exact. */
    fun marksFor(items: Any): List<PlaceMark>? = marks.takeIf { leftSource.get() !== items }
}

/** The last place of each grid that is off screen. Main thread only, like the scroll state it is keyed by. */
internal object GridPlaces {
    private val places = WeakHashMap<Any, GridPlace>()

    // An activity recreated under an open photo (a rotation) restores the same raw position in a
    // new state object: the last place that left is then found by its scope, layout and position.
    private var last: GridPlace? = null

    /** Called when the grid leaves; null forgets an older place (at the top, or nothing measured). */
    fun leave(state: Any, place: GridPlace?) {
        val older = if (place == null) places.remove(state) else places.put(state, place)
        if (place != null) last = place else if (last === older) last = null
    }

    /**
     * Called once when the grid mounts. Null unless it is the same screen, access
     * and layout, and nothing scrolled the state in the meantime (a reset to the
     * top for a new order or a newly opened album always wins).
     */
    fun take(state: Any, scope: Any?, layout: Any?, firstIndex: Int, firstOffsetPx: Int): GridPlace? {
        val own = places.remove(state)
        val place = (own ?: last)?.takeIf {
            scope != null && it.scope == scope && it.layout == layout &&
                it.stillAt(firstIndex, firstOffsetPx) && it.marks.isNotEmpty()
        }
        if (last === own || last === place) last = null
        return place
    }
}

/** How far from its old position the plain grid looks for a photo, in items, on the main thread. */
internal const val PLACE_SEARCH_ITEMS = 4_000

/** A photo of the current list and the height its tile returns to. */
internal class PlaceAnchor(val mediaIndex: Int, val topPx: Int)

/**
 * The first of [marks] (reading order) that is still in the current list, or null
 * when none is left. One pass over [count] items comparing hashes, so a large
 * library costs no string per row; call off the main thread for a whole library.
 */
internal fun placeAnchorOrNull(
    marks: List<PlaceMark>,
    count: Int,
    uriHashAt: (Int) -> Int,
    uriAt: (Int) -> String,
    cancellationCheckpoint: () -> Unit = {}
): PlaceAnchor? {
    if (marks.isEmpty()) return null
    val byHash = HashMap<Int, MutableList<Int>>(marks.size * 2)
    marks.forEachIndexed { rank, mark -> byHash.getOrPut(mark.uri.hashCode()) { ArrayList(1) } += rank }
    var best = marks.size
    var bestIndex = -1
    for (index in 0 until count) {
        if ((index and 511) == 0) cancellationCheckpoint()
        val ranks = byHash[uriHashAt(index)] ?: continue
        val rank = ranks.firstOrNull { it < best && marks[it].uri == uriAt(index) } ?: continue
        best = rank
        bestIndex = index
        if (best == 0) break
    }
    return if (bestIndex < 0) null else PlaceAnchor(bestIndex, marks[best].topPx)
}
