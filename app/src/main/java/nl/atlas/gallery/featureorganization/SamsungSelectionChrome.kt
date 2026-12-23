package nl.atlas.gallery.featureorganization

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import nl.atlas.gallery.featuredesign.AtlasPillColor
import nl.atlas.gallery.featuredesign.AtlasTabPillHeight
import nl.atlas.gallery.featuredesign.LocalAtlasDark
import androidx.compose.ui.unit.dp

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
 * Samsung selection top bar (#556): "All" check circle on the left with its
 * small label underneath, then "N selected" (or "Select items"). Nothing else:
 * no close button, no help text. Back exits selection.
 */
@Composable
fun SamsungSelectionTopBar(
    count: Int,
    allSelected: Boolean,
    onToggleAll: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 12.dp, end = 18.dp)
            .testTag("atlas-selection-top-bar"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            Modifier.heightIn(min = 48.dp)
                .clickable(enabled = enabled, role = Role.Checkbox,
                    onClickLabel = if (allSelected) "Deselect all" else "Select all",
                    onClick = onToggleAll)
                .semantics { stateDescription = if (allSelected) "All selected" else "Not all selected" }
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .testTag("atlas-selection-all"),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SelectionCheckCircle(allSelected, size = 24, onPage = true)
            Text("All", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(14.dp))
        Text(selectionTitle(count), style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            modifier = Modifier.semantics { heading() }.testTag("atlas-selection-count"))
    }
}

/** One entry of the selection bar's More menu, in Samsung's wording. */
data class SelectionMoreAction(val label: String, val testTag: String, val onClick: () -> Unit)

/** ORG-2 (#1568): list actions that take the pill's direct place and never sit in More. */
const val SELECTION_ADD_TO_ALBUM_TAG = "atlas-selection-add-to-album"
const val SELECTION_REMOVE_FROM_ALBUM_TAG = "atlas-selection-remove-from-album"
/** SELECT-P1 (#1747): a person page's extra action, first in More. */
const val SELECTION_REMOVE_FROM_PERSON_TAG = "atlas-selection-remove-from-person"
private val DIRECT_ONLY_TAGS = setOf(SELECTION_ADD_TO_ALBUM_TAG, SELECTION_REMOVE_FROM_ALBUM_TAG)

/**
 * #17 floating selection action pill, replacing Material's full-width NavigationBar.
 * Match the main gallery pill: centered rounded surface, 12 dp edge minimum,
 * 8 dp vertical clearance and explicit navigation-bar inset handling.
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

    BoxWithConstraints(
        modifier.fillMaxWidth()
            // Tag the full-width outer region, not its inset/padded content.
            .testTag("atlas-selection-bottom-bar")
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        // Tablet layouts stay compact; narrow phones divide available width
        // equally among the actual actions rather than overflowing the edge.
        val pillWidth = minOf(maxWidth, 360.dp)
        // QUICK-1: the shared policy decides foreground and More for this host's
        // actual callbacks. No action is shown without a bound operation.
        val supplied = buildMap<MediaAction, SelectionMoreAction> {
            moreActions.forEach { action ->
                when (action.testTag) {
                    SELECTION_ADD_TO_ALBUM_TAG -> put(MediaAction.ADD_TO_ALBUM, action)
                    SELECTION_REMOVE_FROM_ALBUM_TAG -> put(MediaAction.REMOVE_FROM_ALBUM, action)
                    "atlas-selection-copy-to-album" -> put(MediaAction.COPY_TO_FOLDER, action)
                    "atlas-selection-move-to-album" -> put(MediaAction.MOVE_TO_FOLDER, action)
                    SELECTION_REMOVE_FROM_PERSON_TAG -> put(MediaAction.NOT_THIS_PERSON, action)
                }
            }
        }
        val context = MediaActionContext(
            place = when {
                supplied.containsKey(MediaAction.NOT_THIS_PERSON) -> MediaActionPlace.PERSON
                supplied.containsKey(MediaAction.REMOVE_FROM_ALBUM) -> MediaActionPlace.ALBUM
                else -> MediaActionPlace.PICTURES
            }, kind = MediaActionKind.MIXED, selectedCount = maxOf(count, 1), // empty selection keeps the disabled layout
            ownAlbum = supplied.containsKey(MediaAction.REMOVE_FROM_ALBUM)
        )
        val available = buildSet {
            if (onShare != null) add(MediaAction.SHARE)
            if (onTrash != null) add(MediaAction.DELETE)
            if (onFavourite != null) add(MediaAction.FAVOURITE)
            addAll(supplied.keys)
        }
        val actionSet = mediaActionSet(context, available, visibleLimit = 4)
        // Share and Delete keep their direct slots; the list action takes the next; More holds the rest;
        // transfer is the most useful bound album operation when one exists.
        val foreground = actionSet.visible
        // ORG-2 (#1568): a list action (Add/Remove) the policy puts first takes the
        // direct place and leaves More; without one, Copy/Move stay in More and the
        // common Copy path is also offered directly.
        val listAction = foreground.mapNotNull { supplied[it] }
            .firstOrNull { it.testTag in DIRECT_ONLY_TAGS }
        val directTransfer = listAction
            ?: moreActions.firstOrNull { it.testTag == "atlas-selection-copy-to-album" }
            ?: moreActions.firstOrNull { it.testTag == "atlas-selection-move-to-album" }
        val showShareDirect = MediaAction.SHARE in foreground
        val showTrashDirect = MediaAction.DELETE in foreground
        val showFavouriteDirect = onFavourite != null && directTransfer == null
        val overflowActions = moreActions.filter { it !== listAction }
        val overflowFavourite = onFavourite != null && !showFavouriteDirect
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shareLimit != null && showShareDirect && active) Surface(
                shape = RoundedCornerShape(SelectionResultCornerRadius),
                color = AtlasPillColor,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                shadowElevation = if (LocalAtlasDark.current) 0.dp else 4.dp
            ) {
                Text(shareLimit, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("atlas-selection-share-limit"),
                    style = MaterialTheme.typography.bodySmall)
            }
            Surface(
                // As high as the tab bar, and higher only when large text needs it.
                modifier = Modifier.width(pillWidth).heightIn(min = AtlasTabPillHeight)
                    .height(IntrinsicSize.Min).testTag("atlas-selection-pill"),
                shape = CircleShape,
                color = AtlasPillColor,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = if (LocalAtlasDark.current) 0.dp else 4.dp
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showShareDirect && onShare != null) SelectionPillAction(
                        "Share", Icons.Outlined.Share, active && shareLimit == null, "atlas-selection-share",
                        onShare, Modifier.weight(1f).then(if (shareLimit == null) Modifier
                            else Modifier.semantics { stateDescription = shareLimit }))
                    if (showTrashDirect && onTrash != null) SelectionPillAction(
                        "Delete", Icons.Outlined.Delete, active, "atlas-selection-trash",
                        onTrash, Modifier.weight(1f))
                    if (directTransfer != null) SelectionPillAction(
                        when (directTransfer.testTag) {
                            SELECTION_ADD_TO_ALBUM_TAG -> "Add to album"
                            SELECTION_REMOVE_FROM_ALBUM_TAG -> "Remove"
                            "atlas-selection-move-to-album" -> "Move"
                            else -> "Copy"
                        },
                        when (directTransfer.testTag) {
                            SELECTION_ADD_TO_ALBUM_TAG -> Icons.Outlined.LibraryAdd
                            SELECTION_REMOVE_FROM_ALBUM_TAG -> Icons.Outlined.RemoveCircleOutline
                            else -> Icons.Outlined.ContentCopy
                        },
                        active, "atlas-selection-transfer",
                        directTransfer.onClick, Modifier.weight(1f))
                    if (showFavouriteDirect && onFavourite != null) SelectionPillFavourite(
                        allFavourite, active, onFavourite, Modifier.weight(1f))
                    if (overflowActions.isNotEmpty() || overflowFavourite) {
                        Box(Modifier.weight(1f)) {
                            SelectionPillAction(
                                "More", Icons.Filled.MoreVert, active, "atlas-selection-more",
                                { moreOpen = true }, Modifier.fillMaxWidth())
                            DropdownMenu(
                                expanded = moreOpen && active,
                                onDismissRequest = { moreOpen = false },
                                modifier = Modifier.testTag("atlas-selection-more-menu")
                            ) {
                                if (overflowFavourite) {
                                    DropdownMenuItem(
                                        text = { Text(if (allFavourite) "Unfavourite" else "Favourite") },
                                        onClick = { moreOpen = false; onFavourite() },
                                        modifier = Modifier.testTag("atlas-selection-more-favourite")
                                    )
                                }
                                overflowActions.forEach { action ->
                                    DropdownMenuItem(
                                        text = { Text(action.label) },
                                        onClick = { moreOpen = false; action.onClick() },
                                        modifier = Modifier.testTag(action.testTag)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Large touch targets but no Material NavigationBar selection indicator. */
@Composable
private fun SelectionPillAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val tint = if (enabled) ink else ink.copy(alpha = .38f)
    Column(
        modifier.fillMaxHeight().clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(tag).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, color = tint, fontSize = 11.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/** A real toggleable favourite state for TalkBack (not a fake selected tab). */
@Composable
private fun SelectionPillFavourite(
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val tint = when {
        !enabled -> ink.copy(alpha = .38f)
        selected -> MaterialTheme.colorScheme.primary
        else -> ink
    }
    Column(
        modifier.fillMaxHeight().clip(CircleShape)
            .toggleable(
                value = selected, enabled = enabled, role = Role.Checkbox,
                onValueChange = { onClick() })
            .testTag("atlas-selection-favourite").padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(if (selected) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(2.dp))
        Text(if (selected) "Unfavourite" else "Favourite",
            color = tint, fontSize = 11.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}
