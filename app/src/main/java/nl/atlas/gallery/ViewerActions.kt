package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.atlas.gallery.featuredesign.AtlasTokens

/*
 * DESIGN-8 (#142) on ONE-8 (#1224): the viewer's named actions. GalleryViewer
 * builds one list from the shared MediaActionSet; the details sheet and the
 * full-screen lapis slab only draw it, so the two can never disagree.
 */

/** The named actions, then More, whose menu opens on its own button. */
internal class ViewerActionBar(
    val actions: List<ViewerMoreRow>,
    /** False only for a viewer with nothing at all in More (a lock-screen review). */
    val hasMore: Boolean,
    /** Spoken with the button: its menu is open or not. */
    val moreOpen: Boolean,
    val moreFocus: FocusRequester,
    val onMore: () -> Unit,
    val moreMenu: @Composable () -> Unit,
    /** #580: every row of More, for the sheet a video shows instead of the menu. */
    val moreRows: List<ViewerMoreRow> = emptyList(),
    /** #580: a screen reader is on, so its focus can be put back here after that sheet. */
    val moreTakesFocus: Boolean = false
) {
    val isEmpty: Boolean get() = actions.isEmpty() && !hasMore
    val count: Int get() = actions.size + if (hasMore) 1 else 0
    val labels: List<String> get() = actions.map { it.label } + if (hasMore) listOf(MORE_LABEL) else emptyList()
}

private const val MORE_LABEL = "More"
/** From this text size names need a line of their own (sheet) or give way to icons (landscape band). */
internal const val VIEWER_LARGE_TEXT = 1.3f
private val ACTION_ICON = 24.dp
private val ACTION_ROW = 56.dp
private val SLAB_CELL = 56.dp
private val SLAB_ICON_CELL = 52.dp
private val SLAB_PADDING = 4.dp

/**
 * The sheet's actions in ink on the page: five equal cells with the name under
 * the icon, or one 56 dp row for each at large text and in a window too narrow
 * for five cells, so no name is cut and every target stays full size.
 */
@Composable
internal fun ViewerSheetActions(bar: ViewerActionBar, modifier: Modifier = Modifier) {
    if (bar.isEmpty) return
    BoxWithConstraints(modifier.fillMaxWidth()) {
        ViewerSheetActionCells(bar, rows = LocalDensity.current.fontScale > VIEWER_LARGE_TEXT ||
            maxWidth < SLAB_CELL * bar.count)
    }
}

@Composable
private fun ViewerSheetActionCells(bar: ViewerActionBar, rows: Boolean) {
    if (rows) Column(Modifier.fillMaxWidth().testTag("atlas-viewer-sheet-actions")) {
        bar.cells().forEachIndexed { index, cell ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(cell.modifier.fillMaxWidth().heightIn(min = ACTION_ROW).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(cell.icon, null, Modifier.size(ACTION_ICON), tint = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.width(16.dp))
                Text(cell.label, style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface)
                cell.menu()
            }
        }
    } else Row(Modifier.fillMaxWidth().testTag("atlas-viewer-sheet-actions")) {
        bar.cells().forEach { cell ->
            ViewerActionCell(cell, MaterialTheme.colorScheme.onSurface,
                MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 17.sp),
                cell.modifier.weight(1f).heightIn(min = 64.dp).padding(vertical = 6.dp))
        }
    }
}

/**
 * The full-screen slab: opaque lapis, white icons with their names. [named]
 * false keeps the icons only (the names stay for TalkBack), for a landscape
 * band whose photo strip or seek bar needs the width.
 */
@Composable
internal fun ViewerActionSlab(
    bar: ViewerActionBar, named: Boolean, modifier: Modifier = Modifier, equalCells: Boolean = true
) {
    Row(modifier.clip(RoundedCornerShape(AtlasTokens.Radii.Slab))
        .background(AtlasTokens.Colors.Viewer.ActionPill)
        .padding(horizontal = SLAB_PADDING)
        .testTag("atlas-viewer-action-slab")) {
        bar.cells().forEach { cell ->
            if (named) ViewerActionCell(cell, Color.White, slabLabelStyle(),
                (if (equalCells) cell.modifier.weight(1f)
                    else cell.modifier.widthIn(min = SLAB_CELL).padding(horizontal = 4.dp))
                    .heightIn(min = 60.dp).padding(vertical = 8.dp))
            else Box(cell.modifier.size(SLAB_ICON_CELL, ACTION_ROW)
                .semantics { contentDescription = cell.label }, contentAlignment = Alignment.Center) {
                Icon(cell.icon, null, Modifier.size(ACTION_ICON), tint = Color.White)
                cell.menu()
            }
        }
    }
}

/** Slab names stop growing at 130 % text: five of them share one phone width. */
@Composable
private fun slabLabelStyle(): TextStyle {
    val cap = (VIEWER_LARGE_TEXT / LocalDensity.current.fontScale).coerceAtMost(1f)
    return MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp * cap, lineHeight = 15.sp * cap)
}

@Composable
private fun ViewerActionCell(cell: ActionCell, ink: Color, style: TextStyle, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(cell.icon, null, Modifier.size(ACTION_ICON), tint = ink)
        Spacer(Modifier.size(4.dp))
        Text(cell.label, style = style, color = ink, textAlign = TextAlign.Center, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
        cell.menu()
    }
}

/** One drawn button. [menu] opens on the button it belongs to; only More has one. */
private class ActionCell(
    val icon: ImageVector, val label: String, val modifier: Modifier, val menu: @Composable () -> Unit = {})

private fun ViewerActionBar.cells(): List<ActionCell> {
    fun button(tag: String, onClick: () -> Unit) = Modifier.testTag(tag)
        .clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)
    return actions.map { ActionCell(it.icon ?: Icons.Filled.MoreHoriz, it.label, button(it.tag, it.onActivate)) } +
        if (hasMore) listOf(ActionCell(Icons.Filled.MoreHoriz, MORE_LABEL,
            Modifier.focusRequester(moreFocus).focusable(enabled = moreTakesFocus)
                .semantics { stateDescription = if (moreOpen) "Expanded" else "Collapsed" }
                .then(button("atlas-viewer-more", onMore)), moreMenu))
        else emptyList()
}

/** Slab widths the landscape band shares out: with names on one line, and with icons only. */
@Composable
internal fun viewerSlabNamedWidth(bar: ViewerActionBar): Dp {
    val measurer = rememberTextMeasurer()
    val style = slabLabelStyle()
    val density = LocalDensity.current
    return SLAB_PADDING * 2 + bar.labels.fold(0.dp) { sum, label ->
        sum + maxOf(SLAB_CELL, with(density) {
            measurer.measure(label, style, maxLines = 1).size.width.toDp() } + 9.dp)
    }
}

internal fun viewerSlabIconWidth(count: Int): Dp = SLAB_PADDING * 2 + SLAB_ICON_CELL * count

/** How many equal named cells an upright slab this wide holds; a small split-screen window has fewer than five. */
internal fun viewerSlabEqualCells(slabWidth: Dp): Int =
    ((slabWidth - SLAB_PADDING * 2) / SLAB_CELL).toInt().coerceAtLeast(1)
