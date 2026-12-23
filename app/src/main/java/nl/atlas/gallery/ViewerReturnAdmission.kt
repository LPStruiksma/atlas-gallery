package nl.atlas.gallery

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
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
 * the user tapped here, not one they swiped to). False when they never come: the
 * caller then seeks as soon as they do.
 */
internal suspend fun LazyListState.showsMediaOnceLaidOut(
    mediaIndex: Int, opened: Boolean, rows: () -> RatioLayout?
): Boolean =
    withTimeoutOrNull(5_000L) {
        val ready = snapshotFlow {
            rows()?.takeIf { it.rows.isNotEmpty() && it.rows.size == layoutInfo.totalItemsCount }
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
    val accessEpoch: Long = -1L
)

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
 * publication the viewer was opened on. A republished catalogue still gets the
 * plain URI return above, but never a shared-element contraction.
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
    pending.source === current &&
    viewerReturnMatchesCurrentRoute(pending, route, currentGrant, grantAuthorized, currentScope)

/**
 * Resolve the ended-on URI in the currently published, already-authorized
 * list. When it was removed, search outward by distance in the viewer's original
 * traversal order, preferring the next item only when candidates are equally near.
 *
 * The URI set is built once, so a large catalogue is O(n), not repeated
 * List.equals/index scans. Call on a worker dispatcher; [cancellationCheckpoint]
 * keeps the one linear pass cancellable for large libraries.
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

    var originalIndex = -1
    for (index in pending.source.indices) {
        if ((index and 511) == 0) cancellationCheckpoint()
        if (pending.source[index].uri == pending.uri) {
            originalIndex = index
            break
        }
    }
    if (originalIndex < 0) return null

    val currentIndexByUri = HashMap<String, Int>(current.size)
    current.forEachIndexed { index, item ->
        if ((index and 511) == 0) cancellationCheckpoint()
        if (!currentIndexByUri.containsKey(item.uri)) currentIndexByUri[item.uri] = index
    }

    var selectedUri: String? = pending.uri.takeIf { it in currentIndexByUri }
    if (selectedUri == null) {
        // Search outward by distance. On equal distance prefer the next item
        // in the viewer's traversal order, then the previous item.
        var distance = 1
        while (distance < pending.source.size && selectedUri == null) {
            cancellationCheckpoint()
            val next = originalIndex + distance
            if (next < pending.source.size) {
                val candidate = pending.source[next].uri
                if (candidate in currentIndexByUri) selectedUri = candidate
            }
            if (selectedUri == null) {
                val previous = originalIndex - distance
                if (previous >= 0) {
                    val candidate = pending.source[previous].uri
                    if (candidate in currentIndexByUri) selectedUri = candidate
                }
            }
            distance++
        }
    }

    val uri = selectedUri ?: return null
    return currentIndexByUri[uri]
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
    val positions = HashMap<String, Int>(shown.size * 2)
    shown.forEachIndexed { index, media -> positions.putIfAbsent(media.uri, index) }
    positions[request.uri]?.let { return it }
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
