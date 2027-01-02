package nl.atlas.gallery.featureorganization

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaManagementState
import nl.atlas.gallery.currentMediaManagement
import nl.atlas.gallery.featuredesign.AtlasHeldSphere
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasTokens

/** The running batch in the one message place above the bar; draws nothing without one. */
@Composable
fun BatchOperationPanelHost(operations: BatchOperations, modifier: Modifier = Modifier) {
    if (!operations.panelShown) return
    val progress by operations.progress.collectAsState()
    val now = progress ?: return
    BatchOperationPanel(now, operations.unchecked,
        onCancel = operations::cancelRemaining, onCheck = operations::checkResults,
        onClose = operations::closeUnchecked, modifier = modifier,
        // The permission says nothing about hearts.
        silent = now.action != BatchRoundAction.FAVOURITE &&
            currentMediaManagement().state == MediaManagementState.ON)
}

/**
 * #1196 (docs/design/limit1-preflight): how far a large Trash, Favourite, Copy
 * or Move is, and the way to stop the rest. The sphere and the line show items
 * with a known outcome; the number counts only confirmed changes. With
 * [unchecked] set, MediaStore could not say what happened: the panel then
 * offers only to read the results again, or to leave them.
 */
@Composable
fun BatchOperationPanel(
    progress: BatchProgress,
    unchecked: BatchOutcome?,
    onCancel: () -> Unit,
    onCheck: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    silent: Boolean = false
) {
    Box(modifier.fillMaxWidth().padding(start = AtlasTokens.Spacing.Gutter,
        end = AtlasTokens.Spacing.Gutter, bottom = SelectionResultBarClearance),
        contentAlignment = Alignment.BottomCenter) {
        // The same quiet surface as the result that takes its place.
        Surface(
            Modifier.widthIn(max = SelectionResultMaxWidth).fillMaxWidth().testTag("atlas-batch-panel"),
            shape = RoundedCornerShape(SelectionResultCornerRadius),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 3.dp
        ) {
            if (unchecked != null) UncheckedBatch(unchecked, onCheck, onClose)
            else RunningBatch(progress, silent, onCancel)
        }
    }
}

@Composable
private fun RunningBatch(progress: BatchProgress, silent: Boolean, onCancel: () -> Unit) {
    val fraction = batchProgressFraction(progress)
    // The panel has the colour of the usual track, so its own is the hairline one.
    val track = MaterialTheme.colorScheme.outlineVariant
    Column(Modifier.padding(top = 12.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            AtlasLoadingArc(progress = fraction, tag = "atlas-batch-arc", track = track)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(batchProgressTitle(progress), Modifier.testTag("atlas-batch-count"),
                    style = MaterialTheme.typography.bodyLarge)
                // TalkBack hears each step, not every single item.
                Text(batchProgressDetail(progress, silent), Modifier.testTag("atlas-batch-detail")
                    .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // The arc above already tells TalkBack how far it is, so the line is drawn only.
        Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp).fillMaxWidth().height(4.dp)
            .background(track, CircleShape)) {
            Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(AtlasHeldSphere.fill, CircleShape))
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.End) {
            BatchPanelButton("Cancel remaining", "atlas-batch-cancel", onCancel, enabled = progress.stop == null)
        }
    }
}

@Composable
private fun UncheckedBatch(outcome: BatchOutcome, onCheck: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.padding(top = 14.dp)) {
        // A long reason scrolls, so the two buttons always stay on screen.
        Column(Modifier.weight(1f, fill = false).heightIn(max = 400.dp).verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).testTag("atlas-batch-unchecked")
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            batchUnverifiedLines(outcome).forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
            // The real reason, whole.
            outcome.stop?.reason?.let {
                Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.End) {
            BatchPanelButton("Close", "atlas-batch-close", onClose)
            BatchPanelButton("Check results", "atlas-batch-check", onCheck)
        }
    }
}

@Composable
private fun BatchPanelButton(label: String, tag: String, onClick: () -> Unit, enabled: Boolean = true) {
    TextButton(onClick = onClick, enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
        modifier = Modifier.heightIn(min = AtlasTokens.Spacing.MinimumTarget)
            .widthIn(min = AtlasTokens.Spacing.MinimumTarget).testTag(tag)) { Text(label) }
}
