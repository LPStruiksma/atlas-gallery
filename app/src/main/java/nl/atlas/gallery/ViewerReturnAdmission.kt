package nl.atlas.gallery

import androidx.compose.foundation.lazy.grid.LazyGridState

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
    val scope: String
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
 * Resolve the ended-on URI in the currently published, already-authorized
 * list. When it was removed, search outward in the viewer's original traversal
 * order (next item first, then previous) and return the surviving neighbour.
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
    pending.source.forEachIndexed { index, item ->
        if ((index and 511) == 0) cancellationCheckpoint()
        if (item.uri == pending.uri) {
            originalIndex = index
            return@forEachIndexed
        }
    }
    if (originalIndex < 0) return null

    val currentUris = HashSet<String>(current.size)
    current.forEachIndexed { index, item ->
        if ((index and 511) == 0) cancellationCheckpoint()
        currentUris.add(item.uri)
    }

    var selectedUri: String? = pending.uri.takeIf { it in currentUris }
    if (selectedUri == null) {
        var index = originalIndex + 1
        while (index < pending.source.size && selectedUri == null) {
            if ((index and 511) == 0) cancellationCheckpoint()
            val candidate = pending.source[index].uri
            if (candidate in currentUris) selectedUri = candidate
            index++
        }
        index = originalIndex - 1
        while (index >= 0 && selectedUri == null) {
            if ((index and 511) == 0) cancellationCheckpoint()
            val candidate = pending.source[index].uri
            if (candidate in currentUris) selectedUri = candidate
            index--
        }
    }

    val uri = selectedUri ?: return null
    return current.indexOfFirst { it.uri == uri }.takeIf { it >= 0 }
}
