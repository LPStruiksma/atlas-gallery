package nl.atlas.gallery

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import nl.atlas.gallery.featuregrid.RatioLayout
import nl.atlas.gallery.featuregrid.TimelineDisplayedSlots

/**
 * True when the grid item at [index] is already on screen, so returning from
 * the viewer must keep the user's exact scroll offset instead of pulling the
 * opened photo to the top row. Items that overlap the viewport count.
 */
internal fun LazyGridState.isItemOnScreen(index: Int): Boolean {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return false
    return viewerReturnOverlapsViewport(
        item.offset.y, item.size.height, info.viewportStartOffset, info.viewportEndOffset)
}

/**
 * The same for the original-proportion rows, where one photo can fill the screen:
 * a strip of the next photo, its day heading or a part behind the bottom bar is
 * not "on screen". [headerPx] is the height of the row's day heading. The photo
 * the user [opened] here was on screen, however little of it: that one stays put.
 */
internal fun LazyListState.showsRow(index: Int, headerPx: Int, opened: Boolean): Boolean {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return false
    val top = item.offset + headerPx
    val height = item.size - headerPx
    return if (opened) viewerReturnOverlapsViewport(top, height, info.viewportStartOffset, info.viewportEndOffset)
        else viewerReturnShowsPhoto(top, height, info.viewportStartOffset,
            info.viewportEndOffset - info.afterContentPadding)
}

/** True when at least half of the photo, or of the screen if the photo is taller, is in view. */
internal fun viewerReturnShowsPhoto(
    photoTop: Int, photoHeight: Int, viewportStart: Int, viewportEnd: Int
): Boolean {
    val shown = minOf(photoTop + photoHeight, viewportEnd) - maxOf(photoTop, viewportStart)
    return shown > 0 && shown * 2 >= minOf(photoHeight, viewportEnd - viewportStart)
}

/**
 * VIEW-R2 (#2241): waits until the current library's [rows] are laid out, then
 * tells whether the photo at [mediaIndex] is on screen ([opened]: it is the photo
 * the user tapped here, not one they swiped to). The rows of the first screens come
 * before all others: a photo further on waits for its own row. False when they never
 * come: the caller then seeks as soon as they do.
 */
internal suspend fun LazyListState.showsMediaOnceLaidOut(
    mediaIndex: Int, opened: Boolean, rows: () -> RatioLayout?
): Boolean =
    withTimeoutOrNull(5_000L) {
        val ready = snapshotFlow {
            rows()?.takeIf { it.holds(mediaIndex) && it.rows.size == layoutInfo.totalItemsCount }
        }.filterNotNull().first()
        // The position restored together with new rows is measured in the next frame.
        withFrameNanos { }
        val row = ready.rowIndexOf(mediaIndex)
        showsRow(row, ready.rows[row].headerPx, opened)
    } ?: false

/**
 * Waits until the grid of the current list can be scrolled: true once [matches]. While it is
 * not [shown] it is still being laid out, so the user sees no photos and cannot have scrolled:
 * that takes as long as it takes (#2301, a slow phone or a large library used to lose the
 * place after five seconds). Once shown, a grid that still does not match within [limitMs]
 * is left alone rather than moved under the user's hands later.
 */
internal suspend fun awaitReturnGrid(
    limitMs: Long = 5_000L, shown: () -> Boolean, matches: () -> Boolean
): Boolean {
    snapshotFlow { shown() || matches() }.first { it }
    return withTimeoutOrNull(limitMs) { snapshotFlow(matches).first { it } } != null
}

/** One line per return from the viewer or a layout switch: how it ended. Counts and epochs only. */
internal fun logViewerReturn(
    outcome: String, request: PendingViewerReturn, route: Int, scope: String, live: Boolean,
    current: List<MediaRecord>, epoch: Long, displayed: TimelineDisplayedSlots?, mounted: Int
) {
    android.util.Log.i("ATLAS_RETURN", "outcome=$outcome route=${request.route}/$route " +
        "same_scope=${request.scope == scope} live=$live epoch=${request.accessEpoch}/$epoch " +
        "same_list=${request.source === current} items=${request.source.size}/${current.size} " +
        "displayed=${displayed?.let { "${it.catalogueEpoch}:${it.source === current}:${it.timeline.slots.size}" }} " +
        "mounted=$mounted")
}

internal fun viewerReturnOverlapsViewport(
    itemTop: Int, itemHeight: Int, viewportStart: Int, viewportEnd: Int
): Boolean = itemTop + itemHeight > viewportStart && itemTop < viewportEnd

/**
 * A URI-based return intent captured by the fullscreen viewer before its
 * destination grid is remounted. [source] is retained only as the viewer's
 * traversal order; it is never required to be the currently published list.
 *
 * The publication epoch is deliberately absent: ordinary inventory updates
 * must not invalidate an otherwise unchanged route and media grant.
 */
internal class PendingViewerReturn(
    val source: List<MediaRecord>,
    val uri: String,
    /** 0 Photos, 1 Search, 2 a human-reviewed Person album. */
    val route: Int,
    val grant: GalleryMediaGrant,
    /** Stable screen/scope identity, independent of catalogue publication. */
    val scope: String,
    /**
     * FLOW-3 (#1605) only: the publication a measured shared-element return was
     * prepared on. -1 for a plain return, which never animates toward a tile.
     */
    val accessEpoch: Long = -1L,
    /**
     * VIEW-R4 (#2310): the list of the grid a measured return was prepared on: [source] itself,
     * or that of a later publication. [source] still finds the neighbour of a photo that left.
     */
    val grid: List<MediaRecord> = source
) {
    /** This return, prepared on the grid that shows [current]. */
    fun on(current: List<MediaRecord>): PendingViewerReturn = if (current === grid) this else
        PendingViewerReturn(source, uri, route, grant, scope, accessEpoch, current)
}

internal fun viewerReturnMatchesCurrentRoute(
    pending: PendingViewerReturn,
    route: Int,
    currentGrant: GalleryMediaGrant,
    grantAuthorized: Boolean,
    currentScope: String
): Boolean = grantAuthorized && currentGrant.hasAny &&
    pending.grant == currentGrant &&
    pending.route == route &&
    pending.scope == currentScope

/**
 * FLOW-3's measured tile return animates toward a tile of the exact list and
 * publication it was prepared on. A republished catalogue ends it; VIEW-R4 (#2310)
 * then prepares it again on the new one, or the plain URI return above remains.
 */
internal fun viewerReturnMatchesSamePublication(
    pending: PendingViewerReturn,
    current: List<MediaRecord>,
    route: Int,
    currentGrant: GalleryMediaGrant,
    grantAuthorized: Boolean,
    currentScope: String,
    currentAccessEpoch: Long
): Boolean = currentAccessEpoch >= 0L && pending.accessEpoch == currentAccessEpoch &&
    pending.grid === current &&
    viewerReturnMatchesCurrentRoute(pending, route, currentGrant, grantAuthorized, currentScope)

/**
 * VIEW-R4 (#2310): what an open viewer's return remembers while the library is published again
 * under it. Main thread only; nothing is drawn from it.
 */
internal class ViewerReturnMemory {
    /** VIEW-R2 (#2241): the photo that was tapped; unlike one swiped to, it was on screen. */
    var openedUri: String? = null
        private set
    /** The viewer pages the very list its grid showed, not a story, results, Hidden or the Trash. */
    private var openedFromGrid = false
    /** The photo the viewer last came to rest on. */
    var settledUri: String? = null
    private var withoutTile: PendingViewerReturn? = null

    fun opened(uri: String, fromGrid: Boolean) {
        openedUri = uri
        openedFromGrid = fromGrid
        settledUri = null
        withoutTile = null
    }

    /**
     * Whether [plain] may be prepared again as a measured return on the grid that shows [current]
     * now. Only Pictures and its albums, once that grid stands ([gridReady]), on the access and in
     * the place the photo was opened. Everything else keeps VIEW-R1's plain return.
     */
    fun follows(
        plain: PendingViewerReturn, current: List<MediaRecord>, gridReady: Boolean, route: Int,
        currentGrant: GalleryMediaGrant, grantAuthorized: Boolean, currentScope: String
    ): Boolean = openedFromGrid && gridReady && current.isNotEmpty() && route == 0 &&
        withoutTile?.let { it.uri == plain.uri && it.grid === current } != true &&
        viewerReturnMatchesCurrentRoute(plain, route, currentGrant, grantAuthorized, currentScope)

    /**
     * True when the grid under the open viewer has no tile for [request]: [index] is where the
     * photo, or the neighbour that took its place, is in [current]. A photo that left the library
     * and a video keep the plain return, also when the viewer asks again on this same list.
     */
    fun lacksTile(
        request: PendingViewerReturn, current: List<MediaRecord>, index: Int?,
        preparation: MeasuredViewerReturn?
    ): Boolean {
        if (preparation?.request !== request || request.grid === request.source) return false
        val media = index?.let(current::getOrNull)
        if (media != null && media.uri == request.uri && !media.isVideo) return false
        withoutTile = request
        preparation.lacksTile = true
        return true
    }
}

/**
 * VIEW-R4 (#2310): the committed return has ended, but the photo's place in the grid is still to be
 * found, as a plain return does: a newer library [waits] for it, or it has not [travelled], because no
 * tile came in time or it is a video. The grid may then still have been on its way there.
 */
internal fun viewerReturnPlaceIsOpen(waits: Boolean, travelled: Boolean): Boolean = waits || !travelled

/**
 * VIEW-R4 (#2310): the library as the app shows it. News waits while the open photo is being
 * dragged away or travels to its tile, so that the grid under it stays; when that ends, the
 * latest library is shown. News under another photo access never waits.
 */
@Stable
internal class ShownInventory(
    private val live: StateFlow<GalleryPublishedInventory>
) : State<GalleryPublishedInventory> {
    private val shown = mutableStateOf(live.value, referentialEqualityPolicy())
    override val value: GalleryPublishedInventory get() = shown.value

    /** A newer library than the one on screen has been published. */
    val behind: Boolean get() = live.value !== shown.value

    /** The photo hangs from the finger, or springs back from it. */
    var dragged = false
        set(value) { field = value; update() }

    /** Back is committed. */
    var returning = false
        set(value) { field = value; update() }

    fun release() {
        dragged = false
        returning = false
    }

    suspend fun follow() {
        live.collect { update() }
    }

    private fun update() {
        val next = live.value
        if (!dragged && !returning || next.observedGrant != shown.value.observedGrant) shown.value = next
    }
}

@Composable
internal fun rememberShownInventory(live: StateFlow<GalleryPublishedInventory>): ShownInventory {
    val inventory = remember(live) { ShownInventory(live) }
    LaunchedEffect(inventory) { inventory.follow() }
    return inventory
}

/**
 * Resolve the ended-on URI in the currently published, already-authorized
 * list. When it was removed, search outward by distance in the viewer's original
 * traversal order, preferring the next item only when candidates are equally near.
 *
 * For a removed photo the URI set is built once, so a large catalogue is O(n), not repeated
 * List.equals/index scans. Call on a worker dispatcher; [cancellationCheckpoint]
 * keeps the linear passes cancellable for large libraries.
 */
internal fun resolveViewerReturnIndexOrNull(
    pending: PendingViewerReturn,
    current: List<MediaRecord>,
    route: Int,
    currentGrant: GalleryMediaGrant,
    grantAuthorized: Boolean,
    currentScope: String,
    cancellationCheckpoint: () -> Unit = {}
): Int? {
    if (!viewerReturnMatchesCurrentRoute(
            pending, route, currentGrant, grantAuthorized, currentScope)
    ) return null

    val address = MediaAddress(pending.uri)
    fun placeIn(list: List<MediaRecord>): Int {
        for (index in list.indices) {
            if ((index and 511) == 0) cancellationCheckpoint()
            if (list[index].hasUri(address)) return index
        }
        return -1
    }
    val originalIndex = placeIn(pending.source)
    if (originalIndex < 0) return null
    // #2592: the viewer asks after every swipe, and the photo is nearly always there: found without an address or
    // a table entry for every photo of the library.
    (if (current === pending.source) originalIndex else placeIn(current)).let { if (it >= 0) return it }

    val currentIndexByUri = HashMap<String, Int>(current.size)
    current.forEachIndexed { index, item ->
        if ((index and 511) == 0) cancellationCheckpoint()
        if (!currentIndexByUri.containsKey(item.uri)) currentIndexByUri[item.uri] = index
    }

    // Search outward by distance. On equal distance prefer the next item
    // in the viewer's traversal order, then the previous item.
    for (distance in 1 until pending.source.size) {
        cancellationCheckpoint()
        pending.source.getOrNull(originalIndex + distance)?.let { currentIndexByUri[it.uri] }?.let { return it }
        pending.source.getOrNull(originalIndex - distance)?.let { currentIndexByUri[it.uri] }?.let { return it }
    }
    return null
}


/**
 * VIEW-R1 (review on #1840): the viewer was opened from a native person album,
 * whose ordered list is the page's own projection, never the Photos `visible`
 * list. Its return restores the album's own grid; it never selects a Photos
 * route. [source] is the list the viewer paged through, for the neighbour
 * fallback when the photo the user ended on is gone.
 */
internal class NativePersonViewerReturn(val uri: String, val source: List<MediaRecord>)

/**
 * The media index in [shown] to restore for [request]: the photo the user ended
 * on, else its nearest surviving neighbour in the order the viewer paged
 * (at equal distance the later one first), else null (keep the grid where it is).
 */
internal fun nativePersonReturnIndex(request: NativePersonViewerReturn, shown: List<MediaRecord>): Int? {
    shown.indexOfUri(request.uri).let { if (it >= 0) return it }
    val positions = HashMap<String, Int>(shown.size * 2)
    shown.forEachIndexed { index, media -> positions.putIfAbsent(media.uri, index) }
    val at = request.source.indexOfFirst { it.uri == request.uri }
    if (at < 0) return null
    var step = 1
    while (at + step < request.source.size || at - step >= 0) {
        request.source.getOrNull(at + step)?.let { positions[it.uri] }?.let { return it }
        request.source.getOrNull(at - step)?.let { positions[it.uri] }?.let { return it }
        step++
    }
    return null
}

/**
 * The page a photo was opened from stays composed under it. Taking it away and building it again cost
 * a long frame just after the photo opened, when the first swipe comes, and another one on Back.
 * Written only while AtlasApp composes: a page that returned early before the scaffold does not stay.
 */
internal class PageUnderPhoto {
    var stays = false
}
