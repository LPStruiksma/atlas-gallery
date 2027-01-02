package nl.atlas.gallery.featureorganization

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuregrid.SelectionCross
import nl.atlas.gallery.featuredesign.AtlasHeaderHeight
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTabPillHeight
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.LocalAtlasHeaderMotion
import nl.atlas.gallery.featuredesign.atlasCompactTitleStyle
import nl.atlas.gallery.featuredesign.atlasRuleColor

/** Samsung's selection blue for checked circles. */
val SelectionCheckBlue = nl.atlas.gallery.featuredesign.AtlasTokens.Colors.Selection.Accent

/**
 * Selection mark: an outlined ring while unchecked; when checked, the Lapis
 * held sphere (BRAND-L4), with [order] as its number when the selection is ordered. A photo tile retains its white overlay ring;
 * "All" and date headers instead use the theme's contrasting page ink.
 */
@Composable
fun SelectionCheckCircle(
    checked: Boolean,
    modifier: Modifier = Modifier,
    size: Int = 22,
    onPage: Boolean = false,
    order: Int? = null
) {
    val ring = modifier.size(size.dp).then(
        if (onPage && !checked) Modifier.testTag("atlas-selection-page-ring") else Modifier
    )
    if (checked) {
        // BRAND-L4 (#657): the held sphere marks what is chosen: a lapis
        // sphere with a 2 dp white halo, the pick number when ordered.
        nl.atlas.gallery.featuredesign.AtlasSelectionSphere(modifier, size.dp, order)
    } else {
        // A subdued image scrim keeps the white ring readable against bright thumbnails.
        Box(ring.clip(CircleShape).then(if (onPage) Modifier else
            Modifier.background(Color.Black.copy(alpha = .28f))),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.RadioButtonUnchecked, contentDescription = null,
                tint = if (onPage) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
                modifier = Modifier.fillMaxSize())
        }
    }
}

/**
 * The top of a page while items are being chosen (#556, ONE-9 #1226): a cross that leaves the
 * selection, the count as the page's headline, and "Select all".
 *
 * Over the photos of Pictures or an album the count stands where the page's name stood, at its size,
 * and leaves with the photos as that does; then it stands in the bar. [headline] is false where the
 * page keeps its own headline or the bar takes the place of one row: everything is in the bar there.
 */
@Composable
fun SamsungSelectionTopBar(
    count: Int,
    allSelected: Boolean,
    onToggleAll: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    headline: Boolean = true
) {
    // The cross is Back: the page's own rule for leaving a selection, in one place. Only a visit of "Select precisely" is not left by it.
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val leave = { back?.let(SelectionCross::press) ?: Unit }
    val tagged = modifier.testTag("atlas-selection-top-bar")
    if (headline && LocalAtlasHeaderMotion.current != null) AtlasGalleryHeader(
        title = selectionTitle(count), modifier = tagged, titleTag = COUNT_TAG, titleIsLive = true,
        headline = AtlasHeadline.Page, onBack = leave, backTag = CLOSE_TAG, backIcon = Icons.Filled.Close,
        backDescription = LEAVE_SELECTION) { SelectAll(allSelected, enabled, onToggleAll) }
    else Row(
        tagged.fillMaxWidth().heightIn(min = AtlasHeaderHeight).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(leave, Modifier.size(AtlasSpace.MinimumTarget).testTag(CLOSE_TAG)) {
            Icon(Icons.Filled.Close, contentDescription = LEAVE_SELECTION)
        }
        Spacer(Modifier.width(4.dp))
        Text(selectionTitle(count), Modifier.weight(1f)
            .semantics { heading(); liveRegion = LiveRegionMode.Polite }.testTag(COUNT_TAG),
            style = atlasCompactTitleStyle(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        SelectAll(allSelected, enabled, onToggleAll)
    }
}

private const val COUNT_TAG = "atlas-selection-count"
private const val CLOSE_TAG = "atlas-selection-close"
private const val LEAVE_SELECTION = "Cancel selection"

@Composable
private fun SelectAll(allSelected: Boolean, enabled: Boolean, onToggleAll: () -> Unit) {
    val name = if (allSelected) "Deselect all" else "Select all"
    // At a large text size the count keeps its room: the short word, with the whole name for TalkBack.
    val label = if (LocalDensity.current.fontScale <= 1.3f) name else if (allSelected) "None" else "All"
    TextButton(onToggleAll, Modifier.heightIn(min = AtlasSpace.MinimumTarget)
        .semantics { contentDescription = name }.testTag("atlas-selection-all"), enabled) {
        Text(label, maxLines = 1)
    }
}

/** One entry of the selection bar beside Share, Delete and Favourite; the policy says whether it is in the bar or in More. */
data class SelectionMoreAction(val label: String, val testTag: String, val onClick: () -> Unit)

/** ORG-2 (#1568): what the album on screen can do with the chosen items. */
const val SELECTION_ADD_TO_ALBUM_TAG = "atlas-selection-add-to-album"
const val SELECTION_REMOVE_FROM_ALBUM_TAG = "atlas-selection-remove-from-album"
/** HIDE-1 (#585): what people come to the Hidden page for, so it is in the bar there. */
const val SELECTION_UNHIDE_TAG = "atlas-hidden-unhide"
/** SELECT-P1 (#1747): a person page's extra action. It is there for some selections only, so it stays in More: the bar never moves. */
const val SELECTION_REMOVE_FROM_PERSON_TAG = "atlas-selection-remove-from-person"

/**
 * What can be done with the chosen items (#17, ONE-9 #1226): named actions on the page's own paper,
 * closed off from the photos by one rule, above Android's navigation bar. [mediaActionSet] says which
 * actions come first; the others are in More.
 *
 * Every visible action retains its real callback and stable test tag. In
 * particular, onTrash is supplied by MainActivity's Android consent request;
 * this presentation layer never mutates media itself.
 */
@Composable
fun SamsungSelectionBottomBar(
    count: Int,
    enabled: Boolean,
    allFavourite: Boolean,
    onShare: (() -> Unit)?,
    onTrash: (() -> Unit)?,
    onFavourite: (() -> Unit)?,
    modifier: Modifier = Modifier,
    moreActions: List<SelectionMoreAction> = emptyList(),
    /** #1196: why Share alone is off for this selection, shown before any tap; null when it is available. */
    shareLimit: String? = null
) {
    val active = enabled && count > 0
    var moreOpen by remember { mutableStateOf(false) }
    LaunchedEffect(active) { if (!active) moreOpen = false }
    // QUICK-1: no action is shown without a bound operation.
    val supplied = moreActions.mapNotNull { action -> POLICY_ACTIONS[action.testTag]?.let { it to action } }.toMap()
    val offered = buildSet {
        if (onShare != null) add(MediaAction.SHARE)
        if (onTrash != null) add(MediaAction.DELETE)
        if (onFavourite != null) add(MediaAction.FAVOURITE)
        addAll(supplied.keys)
    }
    val foreground = mediaActionSet(MediaActionContext(
        place = when {
            MediaAction.REMOVE_FROM_ALBUM in supplied -> MediaActionPlace.ALBUM
            MediaAction.UNHIDE in supplied -> MediaActionPlace.HIDDEN
            else -> MediaActionPlace.PICTURES
        },
        kind = MediaActionKind.MIXED, selectedCount = maxOf(count, 1), // an empty selection keeps the bar, dimmed
        ownAlbum = MediaAction.REMOVE_FROM_ALBUM in supplied), offered, visibleLimit = 4).visible

    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
        .testTag("atlas-selection-bottom-bar")) {
        HorizontalDivider(thickness = 1.dp, color = atlasRuleColor())
        if (shareLimit != null && onShare != null && active) Text(shareLimit,
            Modifier.padding(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, top = 8.dp)
                .testTag("atlas-selection-share-limit"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding()
            // As high as the tab bar it takes the place of: a grid that fits its rows to the page keeps them.
            .padding(start = 4.dp, end = 4.dp, top = 7.dp, bottom = 8.dp),
            contentAlignment = Alignment.Center) {
            // A tablet or a phone on its side keeps the actions together, under the thumbs.
            val room = minOf(maxWidth, 480.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))
            val widths = labelWidths()
            val restOfMore = moreActions.filter { action -> supplied.none { (at, it) -> it === action && at in foreground } }
            val direct = actionsThatFit(foreground, with(LocalDensity.current) { room.roundToPx() },
                more = restOfMore.isNotEmpty()) { action -> widths(action?.let(::longestLabel) ?: "More") }
            val dropped = foreground - direct.toSet()
            SelectionActions(Modifier.width(room).heightIn(min = AtlasTabPillHeight).testTag("atlas-selection-pill")) {
                for (action in direct) when (action) {
                    MediaAction.SHARE -> SelectionAction("Share", Icons.Outlined.Share, active && shareLimit == null,
                        "atlas-selection-share", onShare!!,
                        if (shareLimit == null) Modifier else Modifier.semantics { stateDescription = shareLimit })
                    MediaAction.DELETE -> SelectionAction("Delete", Icons.Outlined.Delete, active,
                        "atlas-selection-trash", onTrash!!)
                    MediaAction.FAVOURITE -> SelectionFavourite(allFavourite, active, onFavourite!!)
                    else -> supplied[action]?.let { bound ->
                        SelectionAction(shortLabel(action), moreIcon(bound.testTag), active,
                            // One place in the bar, whatever the album on screen can do there.
                            if (action != MediaAction.UNHIDE && action == direct.first { it in supplied })
                                "atlas-selection-transfer" else bound.testTag,
                            bound.onClick)
                    }
                }
                if (restOfMore.isNotEmpty() || dropped.isNotEmpty()) SelectionAction("More", Icons.Filled.MoreVert,
                    active, "atlas-selection-more", { moreOpen = true })
            }
            if (moreOpen && active) SelectionMoreSheet(count, buildList {
                for (action in dropped) when (action) {
                    MediaAction.SHARE -> add(MoreRow("Share", "atlas-selection-more-share", Icons.Outlined.Share,
                        shareLimit == null, onShare!!))
                    MediaAction.FAVOURITE -> add(MoreRow(if (allFavourite) "Unfavourite" else "Favourite",
                        "atlas-selection-more-favourite",
                        if (allFavourite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, true, onFavourite!!))
                    else -> supplied[action]?.let { add(MoreRow(it.label, it.testTag, moreIcon(it.testTag), true, it.onClick)) }
                }
                restOfMore.forEach { add(MoreRow(it.label, it.testTag, moreIcon(it.testTag), true, it.onClick)) }
            }) { moreOpen = false }
        }
    }
}

/** The supplied actions that [mediaActionSet] has an opinion about. */
private val POLICY_ACTIONS = mapOf(
    SELECTION_ADD_TO_ALBUM_TAG to MediaAction.ADD_TO_ALBUM,
    SELECTION_REMOVE_FROM_ALBUM_TAG to MediaAction.REMOVE_FROM_ALBUM,
    SELECTION_UNHIDE_TAG to MediaAction.UNHIDE,
    "atlas-selection-copy-to-album" to MediaAction.COPY_TO_FOLDER,
    "atlas-selection-move-to-album" to MediaAction.MOVE_TO_FOLDER
)

private fun shortLabel(action: MediaAction) = when (action) {
    MediaAction.ADD_TO_ALBUM -> "Add to album"
    MediaAction.REMOVE_FROM_ALBUM -> "Remove"
    MediaAction.UNHIDE -> "Unhide"
    MediaAction.MOVE_TO_FOLDER -> "Move"
    else -> "Copy"
}

/** The widest an action can become: a heart that changes its name may not change the bar. */
private fun longestLabel(action: MediaAction) = when (action) {
    MediaAction.SHARE -> "Share"
    MediaAction.DELETE -> "Delete"
    MediaAction.FAVOURITE -> "Unfavourite"
    else -> shortLabel(action)
}

private fun moreIcon(tag: String): ImageVector = when (tag) {
    SELECTION_ADD_TO_ALBUM_TAG -> Icons.Outlined.LibraryAdd
    SELECTION_REMOVE_FROM_ALBUM_TAG, SELECTION_REMOVE_FROM_PERSON_TAG -> Icons.Outlined.RemoveCircleOutline
    "atlas-selection-create" -> Icons.Outlined.AutoAwesomeMosaic
    "atlas-selection-ai-edit" -> Icons.Outlined.AutoAwesome
    "atlas-selection-swap-person" -> Icons.Outlined.SwapHoriz
    "atlas-selection-move-to-album" -> Icons.AutoMirrored.Outlined.DriveFileMove
    "atlas-selection-hide" -> Icons.Outlined.VisibilityOff
    SELECTION_UNHIDE_TAG -> Icons.Outlined.Visibility
    else -> Icons.Outlined.ContentCopy
}

/**
 * As many of [actions] as have room for every word of their names beside More; the last ones go first,
 * but never Delete: it is where the thumb knows it, at any text size. Null asks for the width of More.
 */
internal fun actionsThatFit(actions: List<MediaAction>, room: Int, more: Boolean, width: (MediaAction?) -> Int): List<MediaAction> {
    val kept = actions.toMutableList()
    while (kept.size > 1) {
        val withMore = more || kept.size < actions.size
        if (kept.sumOf(width) + (if (withMore) width(null) else 0) <= room) break
        kept.removeAt(kept.indexOfLast { it != MediaAction.DELETE })
    }
    return kept
}

/** How wide an action is at least: the longest word of its name, and never under 48 dp. */
@Composable
private fun labelWidths(): (String) -> Int {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(ACTION_LABEL)
    val density = LocalDensity.current
    val target = with(density) { AtlasSpace.MinimumTarget.roundToPx() }
    val padding = with(density) { 4.dp.roundToPx() }
    return { name -> maxOf(target, name.split(' ').maxOf { measurer.measure(it, style).size.width } + padding) }
}

private val ACTION_LABEL = TextStyle(fontSize = 11.sp, lineHeight = 14.sp)

/**
 * The actions side by side, equally wide as long as every label fits; else a long one takes room that
 * shorter ones leave, and at large text it is broken between its words (#2287). All are as tall as the tallest.
 */
@Composable
private fun SelectionActions(modifier: Modifier, actions: @Composable () -> Unit) =
    Layout(actions, modifier) { buttons, constraints ->
        val target = AtlasTokens.Spacing.MinimumTarget.roundToPx()
        // On one line only with room between the names, so that they never read as one sentence.
        val apart = 4.dp.roundToPx()
        val lines = buttons.map { (it.maxIntrinsicWidth(Constraints.Infinity) + apart).coerceAtLeast(target) }
        val widths = pillActionWidths(constraints.maxWidth, if (lines.sum() <= constraints.maxWidth) lines
            else buttons.map { it.minIntrinsicWidth(Constraints.Infinity).coerceAtLeast(target) })
        val height = buttons.indices.maxOfOrNull { buttons[it].minIntrinsicHeight(widths[it]) } ?: 0
        val placeables = buttons.mapIndexed { index, button ->
            button.measure(Constraints.fixed(widths[index], maxOf(height, constraints.minHeight, target)))
        }
        layout(constraints.maxWidth, maxOf(height, constraints.minHeight, target)) {
            var x = 0
            placeables.forEach { it.placeRelative(x, 0); x += it.width }
        }
    }

/** Shares [room] over actions whose labels need [needed]: evenly when that is enough for each. */
internal fun pillActionWidths(room: Int, needed: List<Int>): List<Int> {
    if (needed.isEmpty()) return emptyList()
    val spare = room - needed.sum()
    val exact = needed.map { word ->
        when {
            needed.all { it <= room / needed.size } -> room.toFloat() / needed.size
            spare >= 0 -> word + spare.toFloat() / needed.size
            // Narrower than their words: the last resort, all give up the same part.
            else -> word * room.toFloat() / needed.sum()
        }
    }
    // Whole pixels that add up to the room.
    var end = 0f
    return exact.map { width -> ((end + width).roundToInt() - end.roundToInt()).also { end += width } }
}

/** The icon over its label. At normal text exactly as high as the bar; larger text only adds below the icon. */
@Composable
private fun SelectionActionFace(icon: ImageVector, label: String, tint: Color) {
    Icon(icon, contentDescription = null, tint = tint,
        modifier = Modifier.padding(top = 6.dp).size(24.dp))
    Text(label, color = tint, style = LocalTextStyle.current.merge(ACTION_LABEL), textAlign = TextAlign.Center,
        maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 6.dp, bottom = 10.dp))
}

@Composable
private fun SelectionAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ink = MaterialTheme.colorScheme.onSurface
    Column(
        modifier.fillMaxHeight().clip(ActionShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally
    ) { SelectionActionFace(icon, label, if (enabled) ink else ink.copy(alpha = .38f)) }
}

/** A real toggleable favourite state for TalkBack (not a fake selected tab). */
@Composable
private fun SelectionFavourite(selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val tint = when {
        !enabled -> ink.copy(alpha = .38f)
        selected -> MaterialTheme.colorScheme.primary
        else -> ink
    }
    Column(
        Modifier.fillMaxHeight().clip(ActionShape)
            .toggleable(
                value = selected, enabled = enabled, role = Role.Checkbox,
                onValueChange = { onClick() })
            .testTag("atlas-selection-favourite"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SelectionActionFace(if (selected) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            if (selected) "Unfavourite" else "Favourite", tint)
    }
}

private val ActionShape = RoundedCornerShape(12.dp)

private class MoreRow(val label: String, val tag: String, val icon: ImageVector, val enabled: Boolean, val onClick: () -> Unit)

/** More: what else can be done with the same items, by name. It says how many they are, since the sheet lies over them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionMoreSheet(count: Int, rows: List<MoreRow>, onDismiss: () -> Unit) {
    // The sheet window provides its own density; keep the caller's (font scale).
    val density = LocalDensity.current
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("atlas-selection-more-menu"),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        CompositionLocalProvider(LocalDensity provides density) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, bottom = 16.dp)) {
                Text(selectionTitle(count), Modifier.padding(bottom = 12.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground)
                rows.forEach { row ->
                    HorizontalDivider(thickness = 1.dp, color = atlasRuleColor())
                    val ink = MaterialTheme.colorScheme.onSurface.copy(alpha = if (row.enabled) 1f else .38f)
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clickable(enabled = row.enabled, role = Role.Button) { onDismiss(); row.onClick() }
                        .testTag(row.tag).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(row.icon, contentDescription = null, tint = ink, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(16.dp))
                        Text(row.label, style = MaterialTheme.typography.bodyLarge, color = ink)
                    }
                }
            }
        }
    }
}
