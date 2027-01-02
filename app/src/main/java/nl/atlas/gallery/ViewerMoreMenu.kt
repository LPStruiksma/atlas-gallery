package nl.atlas.gallery

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.ViewerImageActionHandoff.Action
import nl.atlas.gallery.ViewerImageActionHandoff.Eligibility
import nl.atlas.gallery.ViewerImageActionHandoff.Outcome
import nl.atlas.gallery.ViewerImageActionHandoff.Selection

/*
 * SHARE-1BC (#1127): the viewer More menu and the two image actions it gained,
 * B "Set as wallpaper" and C "Copy image", on the dormant helper from #1153
 * (ViewerImageActionHandoff). Design: docs/design/share-584-bc-target (E3), r4
 * contract and Design PASS on #1127. The menu is an Atlas popup rather than a
 * plain DropdownMenu because the design pins an identity row above scrolling
 * rows at large text and draws a scroll track and thumb, neither of which a
 * DropdownMenu (one scrolling column, no scrollbar) can do.
 */

/** Atlas-owned error dialogs for B and C. Copy is fixed by the E3 design. */
internal enum class ViewerImageActionError(val title: String, val body: String) {
    WALLPAPER_NO_HANDLER("No app can set wallpaper", "An app that sets wallpaper has to be installed and turned on first."),
    WALLPAPER_UNSUPPORTED(
        "Can't use this file as wallpaper",
        "The format is not supported or the photo is no longer available."
    ),
    // No clipboard write was attempted, so "not changed" is known.
    COPY_REVOKED("Couldn't copy image", "The photo can't be read right now. The clipboard was not changed."),
    // A write may have been attempted, or the type changed: claim nothing about the clipboard.
    COPY_UNCONFIRMED("Couldn't copy image", "Atlas couldn't confirm the image was copied. Try again.")
}

/**
 * What the viewer shows after one activation. Null: nothing (a launch that
 * started, a clip that was set, or a stale selection that dismisses quietly).
 * A started launch is never reported as a wallpaper that was set.
 */
internal fun viewerImageActionError(action: Action, outcome: Outcome): ViewerImageActionError? =
    when (outcome) {
        Outcome.STARTED_UNCONFIRMED, Outcome.COPIED, Outcome.STALE -> null
        Outcome.MISSING_HANDLER ->
            if (action == Action.WALLPAPER) ViewerImageActionError.WALLPAPER_NO_HANDLER
            else ViewerImageActionError.COPY_UNCONFIRMED
        Outcome.UNSUPPORTED, Outcome.UNREADABLE -> when (action) {
            Action.WALLPAPER -> ViewerImageActionError.WALLPAPER_UNSUPPORTED
            // Revoked or unreadable before any write: the clipboard is known unchanged.
            // A changed or unsupported type at activation is the generic message.
            Action.CLIPBOARD -> if (outcome == Outcome.UNREADABLE) ViewerImageActionError.COPY_REVOKED
                else ViewerImageActionError.COPY_UNCONFIRMED
        }
        Outcome.CLIPBOARD_UNAVAILABLE, Outcome.CLIPBOARD_UNCONFIRMED ->
            if (action == Action.CLIPBOARD) ViewerImageActionError.COPY_UNCONFIRMED
            else ViewerImageActionError.WALLPAPER_UNSUPPORTED
    }

/** B and C for the current item, each decided on its own. Null: hidden. */
internal class ViewerImageActionSelections(val wallpaper: Selection?, val copy: Selection?) {
    val any: Boolean get() = wallpaper != null || copy != null
}

/**
 * Off main, once per shown item and access (and again each time More opens):
 * the helper's eligibility for B and for C. Anything but Eligible hides the
 * row, never greys it out. Video and EXTERNAL/SECURE are refused by the helper
 * without a provider call.
 *
 * Review #1795 (comment 7576340646): only a new item or access starts from
 * "none"; a re-read on [refresh] keeps the last result until it lands, so the
 * menu never opens short and More never drops out under the finger. A stale
 * "eligible" row is safe: activation re-validates through the helper.
 */
@Composable
internal fun rememberViewerImageActions(
    item: MediaRecord, access: ViewerAccess, refresh: Int
): State<ViewerImageActionSelections> {
    val context = LocalContext.current
    val state = remember(item, item.uri, access) { mutableStateOf(ViewerImageActionSelections(null, null)) }
    LaunchedEffect(item, item.uri, access, refresh) {
        if (access != ViewerAccess.LIBRARY || item.isVideo) {
            state.value = ViewerImageActionSelections(null, null)
            return@LaunchedEffect
        }
        state.value = withContext(Dispatchers.IO) {
            val provider = ViewerImageActionHandoff.ResolverProvider(context.contentResolver)
            fun pick(action: Action): Selection? =
                (ViewerImageActionHandoff.eligibility(action, access, item, provider) as? Eligibility.Eligible)
                    ?.selection
            ViewerImageActionSelections(pick(Action.WALLPAPER), pick(Action.CLIPBOARD))
        }
    }
    return state
}

/** B or C on an explicit tap, against the current access and item. */
internal fun runViewerImageAction(
    context: Context, selection: Selection, access: ViewerAccess, item: MediaRecord
): ViewerImageActionError? {
    val outcome = when (selection.action) {
        Action.WALLPAPER -> {
            val activity = context.findViewerActivity()
                ?: return ViewerImageActionError.WALLPAPER_NO_HANDLER
            ViewerImageActionHandoff.launchWallpaper(activity, selection, access, item)
        }
        Action.CLIPBOARD -> ViewerImageActionHandoff.copyToClipboard(context, selection, access, item)
    }
    return viewerImageActionError(selection.action, outcome)
}

private tailrec fun Context.findViewerActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findViewerActivity()
    else -> null
}

/** One viewer action: a row of the More menu, or a named button (ViewerActions.kt). */
internal class ViewerMoreRow(
    val tag: String, val label: String, val icon: ImageVector? = null, val onActivate: () -> Unit)

internal val VIEWER_MORE_MIN_WIDTH = 112.dp
internal val VIEWER_MORE_MAX_WIDTH = 280.dp
/** Vertical margin from the safe window (insets counted once). */
internal val VIEWER_MORE_VERTICAL_MARGIN = 48.dp
/** Minimum gap to each safe horizontal edge. */
internal val VIEWER_MORE_HORIZONTAL_MARGIN = 8.dp
/** Trailing gutter the rows give up to the scroll cue when they can scroll. */
internal val VIEWER_MORE_CUE_GUTTER = 14.dp
private val CUE_TRACK = 2.dp
private val CUE_THUMB = 6.dp
private val CUE_INSET = 8.dp
/** From this font scale the menu covers most of the photo, so it names it. */
internal const val VIEWER_MORE_IDENTITY_FONT_SCALE = 1.5f

/**
 * Places the menu under the More button, end-aligned to it, inside the safe
 * window: >= 8 dp from each safe horizontal edge and >= 48 dp from the safe
 * top and bottom. #142: More now sits low on the screen, so the menu opens
 * above the button when it fits there and not below. When it fits on neither
 * side it moves up, then (its height is capped by the caller) scrolls.
 */
internal class ViewerMorePosition(
    private val safe: IntRect,
    private val horizontalMarginPx: Int,
    private val verticalMarginPx: Int
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize
    ): IntOffset {
        val minX = safe.left + horizontalMarginPx
        val maxX = safe.right - horizontalMarginPx - popupContentSize.width
        val wanted = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - popupContentSize.width
            else anchorBounds.left
        val x = if (maxX < minX) minX else wanted.coerceIn(minX, maxX)
        val minY = safe.top + verticalMarginPx
        val maxY = safe.bottom - verticalMarginPx - popupContentSize.height
        val above = anchorBounds.top - popupContentSize.height
        val y = when {
            maxY < minY -> minY
            anchorBounds.bottom > maxY && above >= minY -> above
            else -> anchorBounds.bottom.coerceIn(minY, maxY)
        }
        return IntOffset(x, y)
    }
}

/**
 * The viewer More menu: an optional pinned identity row (font scale >= 1.5),
 * then the rows in a scrolling column with a persistent track and thumb when,
 * and only when, they can scroll. A row cut by the viewport edge never
 * activates: a tap or focus first brings it fully into view. Outside tap and
 * Back dismiss with no action.
 */
@Composable
internal fun ViewerMoreMenu(
    item: MediaRecord,
    rows: List<ViewerMoreRow>,
    safeWindow: IntRect,
    onDismiss: () -> Unit
) {
    val density = LocalDensity.current
    val windowHeight = LocalWindowInfo.current.containerSize.height
    val maxHeight = with(density) {
        (minOf(safeWindow.bottom, windowHeight) - safeWindow.top).toDp() - VIEWER_MORE_VERTICAL_MARGIN * 2
    }.coerceAtLeast(56.dp)
    val position = remember(safeWindow, density) {
        with(density) {
            ViewerMorePosition(safeWindow, VIEWER_MORE_HORIZONTAL_MARGIN.roundToPx(),
                VIEWER_MORE_VERTICAL_MARGIN.roundToPx())
        }
    }
    val showIdentity = density.fontScale >= VIEWER_MORE_IDENTITY_FONT_SCALE
    Popup(popupPositionProvider = position, onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shadowElevation = 3.dp,
            modifier = Modifier.widthIn(VIEWER_MORE_MIN_WIDTH, VIEWER_MORE_MAX_WIDTH)
                .heightIn(max = maxHeight)
                .testTag("atlas-viewer-more-menu")
        ) {
            Column(Modifier.width(IntrinsicSize.Max)) {
                if (showIdentity) ViewerMoreIdentity(item)
                ViewerMoreRows(rows, Modifier.weight(1f, fill = false))
            }
        }
    }
}

@Composable
private fun ViewerMoreIdentity(item: MediaRecord) {
    val context = LocalContext.current
    val epoch = LocalGalleryPublicationEpoch.current
    val request = remember(item, epoch) { mediaPreviewRequest(context, item, 144, epoch) }
    // Non-interactive, outside the scrolling rows: it stays whole at every scroll
    // position. Focusable so focus lands on it first and it is read as one line.
    Row(
        // testTag before clearAndSetSemantics: a tag after it would be cleared too.
        Modifier.testTag("atlas-viewer-more-identity")
            .fillMaxWidth().heightIn(min = 56.dp)
            .focusable()
            .clearAndSetSemantics { contentDescription = "Actions for ${item.name}" }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Fit,
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(4.dp)))
        Spacer(Modifier.width(12.dp))
        Text(if (item.isVideo) "This video" else "This photo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ViewerMoreRows(rows: List<ViewerMoreRow>, modifier: Modifier) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val canScroll = scroll.maxValue > 0
    val viewport = remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(modifier.onGloballyPositioned { viewport.value = it }.testTag("atlas-viewer-more-rows")) {
        Column(Modifier.verticalScroll(scroll).padding(vertical = 8.dp)) {
            rows.forEach { row ->
                val reveal = remember { BringIntoViewRequester() }
                val coords = remember { mutableStateOf<LayoutCoordinates?>(null) }
                Box(Modifier.fillMaxWidth()
                    .padding(end = if (canScroll) VIEWER_MORE_CUE_GUTTER else 0.dp)
                    .bringIntoViewRequester(reveal)
                    .onGloballyPositioned { coords.value = it }) {
                    DropdownMenuItem(
                        text = { Text(row.label) },
                        leadingIcon = row.icon?.let { { Icon(it, null) } },
                        modifier = Modifier.heightIn(min = 56.dp).testTag(row.tag),
                        onClick = {
                            if (viewerRowFullyShown(viewport.value, coords.value)) row.onActivate()
                            else scope.launch { reveal.bringIntoView() }
                        })
                }
            }
        }
        if (canScroll) ViewerMoreScrollCue(scroll, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

/** True when the row lies wholly inside the rows viewport (1 px tolerance). */
private fun viewerRowFullyShown(viewport: LayoutCoordinates?, row: LayoutCoordinates?): Boolean {
    if (viewport == null || row == null || !viewport.isAttached || !row.isAttached) return false
    val bounds = viewport.localBoundingBoxOf(row, clipBounds = false)
    return bounds.top >= -1f && bounds.bottom <= viewport.size.height + 1f
}

/**
 * E3 scroll cue: a 2 dp track and a 6 dp thumb in the rows' trailing gutter.
 * Thumb length is viewport / content and its position offset / range, so the
 * space around it says where more rows are. Decorative: no semantics, not
 * focusable, no touch target; the rows container exposes scrolling itself.
 */
@Composable
private fun ViewerMoreScrollCue(scroll: ScrollState, modifier: Modifier) {
    val track = MaterialTheme.colorScheme.onSurfaceVariant
    val thumb = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.width(VIEWER_MORE_CUE_GUTTER)) {
        val inset = CUE_INSET.toPx()
        val length = size.height - inset * 2
        if (length <= 0f || scroll.maxValue <= 0) return@Canvas
        val cx = size.width / 2f
        val trackW = CUE_TRACK.toPx()
        val thumbW = CUE_THUMB.toPx()
        drawRoundRect(track, Offset(cx - trackW / 2f, inset), Size(trackW, length), CornerRadius(trackW / 2f))
        val viewportPx = scroll.viewportSize.toFloat().takeIf { it > 0f } ?: size.height
        val content = viewportPx + scroll.maxValue
        val thumbLen = (length * viewportPx / content).coerceIn(thumbW * 4f, length)
        val top = inset + (length - thumbLen) * (scroll.value.toFloat() / scroll.maxValue)
        drawRoundRect(thumb, Offset(cx - thumbW / 2f, top), Size(thumbW, thumbLen), CornerRadius(thumbW / 2f))
    }
}

/**
 * One Atlas-owned B/C error. Title and body are one message that takes focus
 * first and scrolls (with a position bar) when it does not fit; OK stays
 * pinned. OK or Back returns to the same viewer item. No automatic retry.
 */
@Composable
internal fun ViewerImageActionErrorDialog(error: ViewerImageActionError, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("atlas-viewer-image-action-ok")) { Text("OK") }
        },
        text = {
            Box(Modifier.testTag("atlas-viewer-image-action-error")) {
                Column(Modifier.verticalScroll(scroll)
                    .padding(end = if (scroll.maxValue > 0) VIEWER_MORE_CUE_GUTTER else 0.dp)
                    .focusRequester(focus).focusable()
                    .semantics(mergeDescendants = true) {}
                    .testTag("atlas-viewer-image-action-message")) {
                    Text(error.title, style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.size(8.dp))
                    Text(error.body, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (scroll.maxValue > 0) ViewerMoreScrollCue(scroll, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        },
        modifier = Modifier.testTag("atlas-viewer-image-action-dialog")
    )
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
