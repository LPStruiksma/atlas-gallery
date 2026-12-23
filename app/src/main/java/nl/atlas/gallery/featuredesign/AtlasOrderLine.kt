package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * SORT-UI #1797: how a sort key's direction reads on the order line.
 * The words follow the key (ONE_ATLAS.md §1 "View"), never "Ascending".
 */
enum class AtlasOrderDirection {
    /** Dates: "Newest first" / "Oldest first". */
    TIME,
    /** Sizes: "Largest first" / "Smallest first". */
    SIZE,
    /** Names: "A to Z" / "Z to A". */
    NAME,
    /** Counts: "Most first" / "Fewest first". */
    COUNT,
    /** Random: "Shuffled"; the tap reshuffles instead of flipping. */
    SHUFFLE,
    /** The key has one fixed order; the line shows the key only. */
    FIXED
}

/** One choice in an order line's dropdown. [id] is the caller's key; [testTag] keeps existing journeys. */
data class AtlasOrderKey(
    val id: String,
    val label: String,
    val direction: AtlasOrderDirection,
    val testTag: String,
    val labelTag: String = "$testTag-label"
)

/** The direction words for [direction]; null when the key has no direction part. */
fun atlasOrderDirectionLabel(direction: AtlasOrderDirection, descending: Boolean): String? =
    when (direction) {
        AtlasOrderDirection.TIME -> if (descending) "Newest first" else "Oldest first"
        AtlasOrderDirection.SIZE -> if (descending) "Largest first" else "Smallest first"
        AtlasOrderDirection.NAME -> if (descending) "Z to A" else "A to Z"
        AtlasOrderDirection.COUNT -> if (descending) "Most first" else "Fewest first"
        AtlasOrderDirection.SHUFFLE -> "Shuffled"
        AtlasOrderDirection.FIXED -> null
    }

/** A 1 dp hairline under a tappable phrase of the order line. */
private fun Modifier.orderRule(color: Color): Modifier = drawBehind {
    val y = size.height - 1.dp.toPx()
    drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
}

/** Mid-sentence form of a direction label: "newest first" (Quiet Frame: a comma, no middle dot). */
private fun String.inSentence(): String =
    if (startsWith("A to") || startsWith("Z to")) this else replaceFirstChar { it.lowercase() }

/** The line as one sentence: "Date taken, newest first", or the key alone when it has one order. */
fun atlasOrderLineText(key: AtlasOrderKey, descending: Boolean): String =
    key.label + (atlasOrderDirectionLabel(key.direction, descending)?.let { ", " + it.inSentence() } ?: "")

/** What TalkBack reads for the key part: "Sort: Date taken, newest first". */
fun atlasOrderDescription(key: AtlasOrderKey, descending: Boolean): String =
    "Sort: " + atlasOrderLineText(key, descending)

/** What TalkBack reads for the direction part, naming what a tap does. */
fun atlasOrderDirectionDescription(key: AtlasOrderKey, descending: Boolean): String? {
    val now = atlasOrderDirectionLabel(key.direction, descending) ?: return null
    return if (key.direction == AtlasOrderDirection.SHUFFLE) "$now. Shuffle again"
    else "$now. Change to " + atlasOrderDirectionLabel(key.direction, !descending)!!.inSentence()
}

/**
 * SORT-UI #1797: the one sort control of every grid and list. The current
 * order reads as one quiet line under the page headline ("Date taken,
 * newest first"). Tapping the key opens a compact dropdown anchored under it
 * (current key marked by weight and the lapis dot; a choice applies at once
 * and closes; Back closes). Tapping the direction flips it, or reshuffles
 * Random. It replaces the three sort sheets (Pictures and albums, Albums,
 * People): screens pass their keys and keep their own state and storage.
 *
 * Samsung's SortByDialog applies a choice without a confirm button and keeps
 * one order per view (`docs/research/samsung-rea/report/deep/grid-albums.md`
 * in atlas-native, rows A1 and P1s); Atlas does the same without a window.
 */
@Composable
fun AtlasOrderLine(
    keys: List<AtlasOrderKey>,
    selectedId: String,
    descending: Boolean,
    onSelectKey: (String) -> Unit,
    onDirection: () -> Unit,
    modifier: Modifier = Modifier,
    keyTag: String = "atlas-order-key",
    directionTag: String = "atlas-order-direction",
    menuTag: String = "atlas-order-menu"
) {
    val selected = keys.firstOrNull { it.id == selectedId } ?: keys.firstOrNull() ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    val ink = MaterialTheme.colorScheme.onSurface
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val textStyle = MaterialTheme.typography.labelLarge
    val rule = quiet.copy(alpha = 0.45f)
    Row(
        modifier.fillMaxWidth()
            // The key's own 8 dp inset lines its text up with the headline.
            .padding(start = AtlasSpace.Gutter - 8.dp, end = AtlasSpace.Gutter)
            .testTag("atlas-order-line"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f, fill = false)) {
            Row(
                Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClickLabel = "Choose sort") { open = true }
                    .semantics { contentDescription = atlasOrderDescription(selected, descending) }
                    .padding(start = 8.dp)
                    .testTag(keyTag),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Each tappable phrase sits on a hairline rule, like a link in a
                // printed caption; the chevron says the key opens a list.
                Text(selected.label, style = textStyle, color = ink, maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).orderRule(rule)
                        .clearAndSetSemantics { })
                Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = quiet,
                    modifier = Modifier.size(16.dp))
            }
            DropdownMenu(
                expanded = open,
                onDismissRequest = { open = false },
                shape = RoundedCornerShape(16.dp),
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
                shadowElevation = 6.dp,
                modifier = Modifier.widthIn(min = 220.dp).testTag(menuTag)
            ) {
                keys.forEach { key ->
                    val isSelected = key.id == selected.id
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget)
                            .selectable(selected = isSelected, role = Role.RadioButton) {
                                open = false
                                onSelectKey(key.id)
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag(key.testTag),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Lapis marks only what is active (EDITORIAL.md, Colour).
                        Box(Modifier.size(6.dp).clip(CircleShape)
                            .background(if (isSelected) MaterialTheme.colorScheme.primary
                                else Color.Transparent))
                        Text(key.label, style = MaterialTheme.typography.bodyLarge, color = ink,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            // Fill the row: a wrap-width label in the intrinsic-sized menu
                            // reports a paragraph wider than itself (overflow at 200%).
                            modifier = Modifier.weight(1f).testTag(key.labelTag))
                    }
                }
            }
        }
        val directionLabel = atlasOrderDirectionLabel(selected.direction, descending)
        if (directionLabel != null) {
            // One sentence, "Date taken, newest first": a comma, never a middle dot
            // (Quiet Frame; Strategy wording note on #1797, issuecomment-7571187986).
            Text(",", style = textStyle, color = quiet, modifier = Modifier.clearAndSetSemantics { })
            val description = atlasOrderDirectionDescription(selected, descending).orEmpty()
            Row(
                Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                    .widthIn(min = AtlasSpace.MinimumTarget)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onDirection)
                    // The tag goes on the same node as the description: a
                    // clearAndSetSemantics before it would drop the tag (#1810 CI).
                    .semantics { contentDescription = description }
                    .padding(start = 6.dp, end = 8.dp)
                    .testTag(directionTag),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(directionLabel.inSentence(), style = textStyle, color = quiet, maxLines = 1,
                    modifier = Modifier.orderRule(rule).clearAndSetSemantics { })
            }
        }
    }
}
