package nl.atlas.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurecuration.compare.CompareLayout
import nl.atlas.gallery.featurecuration.compare.CompareQualityHint
import nl.atlas.gallery.featurecuration.compare.CompareState
import nl.atlas.gallery.featurecuration.compare.SharedZoom

/**
 * TIDY-1C (#944): compare similar photos inside the review deck. The photos
 * take the screen; one shared zoom drives every pane; a tap selects. Keep all
 * and Keep selected are the only decisions, applied by the deck in its own
 * order. Back or Cancel returns to the same card with nothing decided.
 */
@Composable
internal fun DeclutterCompareBody(
    items: List<MediaRecord>,
    state: CompareState,
    hint: CompareQualityHint,
    canAddNext: Boolean,
    enabled: Boolean,
    onState: (CompareState) -> Unit,
    onAddNext: () -> Unit,
    onKeepAll: () -> Unit,
    onKeepSelected: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onCancel)
    val byUri = remember(items) { items.associateBy { it.uri } }
    val shown = state.uris.mapNotNull { byUri[it] }
    if (shown.size != state.uris.size) return
    val number = { uri: String -> state.uris.indexOf(uri) + 1 }
    val suggested = (hint as? CompareQualityHint.Suggest)?.uri
    val largeText = LocalDensity.current.fontScale >= 1.5f
    Column(modifier.testTag("atlas-declutter-compare"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Compare similar photos",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.testTag("atlas-declutter-compare-title")
        )
        // The photos: side by side (two columns, up to two rows) or one at a time.
        Box(Modifier.fillMaxWidth().weight(1f).heightIn(min = if (largeText) 160.dp else 240.dp)
            .testTag("atlas-declutter-compare-panes")) {
            if (state.layout == CompareLayout.SIDE_BY_SIDE) {
                val rows = shown.chunked(2)
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rows.forEach { row ->
                        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { media ->
                                ComparePane(media, number(media.uri), media.uri in state.selected,
                                    media.uri == suggested, state.zoom, enabled,
                                    onZoom = { onState(state.copy(zoom = it)) },
                                    onToggle = { onState(state.toggle(media.uri)) },
                                    modifier = Modifier.weight(1f).fillMaxHeight())
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            } else {
                val media = byUri.getValue(state.flipUri)
                ComparePane(media, number(media.uri), media.uri in state.selected,
                    media.uri == suggested, state.zoom, enabled,
                    onZoom = { onState(state.copy(zoom = it)) },
                    onToggle = { onState(state.toggle(media.uri)) },
                    modifier = Modifier.fillMaxSize())
            }
        }
        // Everything below the photos scrolls at large text; the photos keep their room.
        Column(
            Modifier.fillMaxWidth()
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * if (largeText) 0.5f else 0.42f).dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                when (hint) {
                    is CompareQualityHint.Suggest -> "Suggested: photo ${number(hint.uri)} · ${hint.reason}"
                    // The advisor's own reason, word for word (never a generic label).
                    is CompareQualityHint.NoSuggestion -> "No suggestion (${hint.reason}) · tap the photos you want to keep"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag(if (hint is CompareQualityHint.Suggest) "atlas-declutter-compare-suggestion"
                        else "atlas-declutter-compare-no-suggestion")
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                    SegmentedButton(
                        selected = state.layout == CompareLayout.SIDE_BY_SIDE,
                        onClick = { onState(state.withLayout(CompareLayout.SIDE_BY_SIDE)) },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                        // At large text the fill alone shows the choice; the tick would wrap.
                        icon = { if (!largeText) SegmentedButtonDefaults.Icon(state.layout == CompareLayout.SIDE_BY_SIDE) },
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-declutter-compare-side")
                    ) { Text("Side by side", maxLines = 2) }
                    SegmentedButton(
                        selected = state.layout == CompareLayout.FLIP,
                        onClick = { onState(state.withLayout(CompareLayout.FLIP)) },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                        icon = { if (!largeText) SegmentedButtonDefaults.Icon(state.layout == CompareLayout.FLIP) },
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-declutter-compare-flip-mode")
                    ) { Text("Flip", maxLines = 2) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.layout == CompareLayout.FLIP) {
                    OutlinedButton(
                        onClick = { onState(state.flipped()) },
                        enabled = enabled,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            .testTag("atlas-declutter-compare-flip")
                    ) { Text("Next · ${state.flipIndex + 1} of ${state.uris.size}") }
                } else if (canAddNext) {
                    OutlinedButton(
                        onClick = onAddNext,
                        enabled = enabled,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            .testTag("atlas-declutter-compare-add")
                    ) { Text("Add next photo") }
                }
                OutlinedButton(
                    onClick = { onState(state.resetZoom()) },
                    enabled = enabled && !state.zoom.isIdentity,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        .testTag("atlas-declutter-compare-reset")
                ) { Text("Reset zoom") }
            }
            val asideCount = state.notSelected.size
            if (state.canKeepSelected) {
                Text(
                    "Keeps ${state.selected.size} · sets aside $asideCount for your review. Nothing is deleted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("atlas-declutter-compare-outcome")
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onKeepSelected,
                    enabled = enabled && state.canKeepSelected,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                        .testTag("atlas-declutter-compare-keep-selected")
                ) { Text("Keep selected") }
                OutlinedButton(
                    onClick = onKeepAll,
                    enabled = enabled,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                        .testTag("atlas-declutter-compare-keep-all")
                ) { Text(if (state.uris.size == 2) "Keep both" else "Keep all ${state.uris.size}") }
            }
            TextButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("atlas-declutter-compare-cancel")
            ) { Text("Back to one by one") }
        }
    }
}

/** One compared photo. The shared [zoom] is drawn here and changed by pinch, pan or double tap. */
@Composable
private fun ComparePane(
    media: MediaRecord,
    number: Int,
    selected: Boolean,
    suggested: Boolean,
    zoom: SharedZoom,
    enabled: Boolean,
    onZoom: (SharedZoom) -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier
) {
    val currentZoom by rememberUpdatedState(zoom)
    val currentOnZoom by rememberUpdatedState(onZoom)
    val currentOnToggle by rememberUpdatedState(onToggle)
    val ring = MaterialTheme.colorScheme.primary
    Box(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .then(if (selected) Modifier.border(3.dp, ring, RoundedCornerShape(18.dp)) else Modifier)
            .semantics {
                role = Role.Checkbox
                this.selected = selected
                contentDescription = "Photo $number, ${media.name}"
                stateDescription = if (selected) "Selected to keep" else "Not selected"
                // TalkBack: one action selects; pinch zoom stays a visual aid only.
                if (enabled) onClick(label = if (selected) "Unselect" else "Select to keep") {
                    currentOnToggle(); true
                }
            }
            .pointerInput(media.uri, enabled) {
                if (enabled) detectTapGestures(
                    onTap = { currentOnToggle() },
                    onDoubleTap = { currentOnZoom(currentZoom.toggled()) }
                )
            }
            .pointerInput(media.uri, enabled) {
                if (enabled) detectTransformGestures { _, pan, gestureZoom, _ ->
                    currentOnZoom(currentZoom.transformed(gestureZoom, pan.x, pan.y,
                        size.width.toFloat(), size.height.toFloat()))
                }
            }
            .testTag("atlas-declutter-compare-pane-$number")
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            scaleX = zoom.scale
            scaleY = zoom.scale
            translationX = zoom.offsetX
            translationY = zoom.offsetY
        }) {
            // A video compares on its poster; no player is created here.
            MediaPreview(media, Modifier.fillMaxSize(), ContentScale.Fit, 1600)
        }
        Row(Modifier.align(Alignment.TopStart).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier.size(28.dp).clip(CircleShape)
                    .background(if (selected) ring else MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center
            ) {
                if (selected) Icon(Icons.Filled.Check, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
                else Text("$number", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface)
            }
            if (suggested) {
                Text("Suggested", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                        .testTag("atlas-declutter-compare-suggested-badge"))
            }
        }
    }
}
