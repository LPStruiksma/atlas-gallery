package nl.atlas.gallery.featureeditor.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasTokens

/** Every user action of the shell; the stateful host wires them to [EditorShellState]. */
internal interface EditorActions {
    fun cancel() {}
    fun undo() {}
    fun redo() {}
    fun revert() {}
    fun save() {}
    fun saveMenu(open: Boolean) {}
    fun saveCopy() {}
    fun compare(on: Boolean) {}
    fun retryOpen() {}
    fun keepEditing() {}
    fun discard() {}
    fun confirmRevert() {}
    fun confirmRevertChangedOutside() {}
    fun retrySave() {}
    fun dismissSave() {}
    fun retryRevert() {}
    fun finishInterrupted() {}
    /** A tool tab was tapped ([EditorShellState.selectTool]). */
    fun selectTool(tool: EditorTool) {}
}

/** Held this long without moving, a touch on the photo shows the original (Samsung's compare). */
internal const val COMPARE_HOLD_MS = 150L

/**
 * EDIT-4 (#634) Atlas Editor shell, stateless: top bar (Cancel, Undo, Redo, Revert when an
 * Atlas original exists, Save and a separate Save as copy menu), the photo with pinch zoom and
 * press-and-hold compare, and the tool tabs. Layout and copy follow the passed design preflight
 * (`docs/editor/EDIT4_SHELL.md`); colours, type and shapes come from the Atlas theme only.
 *
 * [toolPanel] draws the open tool's panel ([EditorShellState.tool]) between the photo and the
 * tool tabs: the one panel slot every tool unit (Filters, Adjust, Decorate, ...) fills.
 *
 * [onFirstPixel] runs once, in the draw pass of the first frame that shows the photo: the end
 * marker of the BUDGETS.md open measurement.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AtlasEditorScreen(
    state: EditorShellState,
    preview: ImageBitmap?,
    actions: EditorActions,
    modifier: Modifier = Modifier,
    onFirstPixel: () -> Unit = {},
    toolPanel: @Composable (EditorTool) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxSize().testTag("atlas-editor"), color = colors.background, contentColor = colors.onBackground) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            EditorTopBar(state, actions)
            val stageTool = state.tool?.takeIf { it.ownsStage && state.open == EditorOpen.Ready }
            // EDIT-16: a tool that draws on the photo (Decorate) shows the photo in its own stage,
            // in the preview's place, so there is one photo on screen and the Saving scrim stays on it.
            if (stageTool != null) Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()
                .testTag("atlas-editor-panel-${stageTool.tag}")) {
                // The shared press-and-hold Compare, drawn by the tool on its own photo stage.
                val compare: @Composable (Modifier) -> Unit = { m ->
                    if (state.showCompare) CompareButton(state.comparing, actions, m)
                }
                CompositionLocalProvider(LocalStageCompare provides compare) { toolPanel(stageTool) }
                if (state.isBusy) BusyScrim(if (state.save == EditorSave.Reverting) "Reverting…" else "Saving…")
            } else Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("atlas-editor-preview-area")) {
                when (state.open) {
                    EditorOpen.Opening -> OpeningIndicator()
                    EditorOpen.Ready -> if (preview != null) EditorPreview(state, preview, actions, onFirstPixel)
                    EditorOpen.Unavailable -> OpenProblem("Photo unavailable", actions, "atlas-editor-unavailable")
                    EditorOpen.DecodeFailed -> OpenProblem("Couldn't open photo", actions, "atlas-editor-decode-failed")
                    is EditorOpen.Interrupted -> InterruptedSave(state.open as EditorOpen.Interrupted, actions)
                }
                if (state.showCompare) CompareButton(state.comparing, actions, Modifier.align(Alignment.BottomStart).padding(16.dp))
                if (state.isBusy) BusyScrim(if (state.save == EditorSave.Reverting) "Reverting…" else "Saving…")
            }
            val tool = state.tool
            if (tool != null && !tool.ownsStage && state.open == EditorOpen.Ready) {
                Box(Modifier.fillMaxWidth().testTag("atlas-editor-panel-${tool.tag}")) { toolPanel(tool) }
            }
            ToolTabs(state, actions)
        }
    }
    EditorDialogs(state, actions)
}

/**
 * EDIT-16: a tool that owns the stage ([EditorTool.ownsStage]) draws the shell's Compare button on
 * its photo with this, so Compare works the same in every tool. Null outside such a tool.
 */
internal val LocalStageCompare = compositionLocalOf<(@Composable (Modifier) -> Unit)?> { null }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorTopBar(state: EditorShellState, actions: EditorActions) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp).testTag("atlas-editor-top-bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = actions::cancel, modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-editor-cancel")) {
            Text("Cancel")
        }
        Spacer(Modifier.weight(1f))
        // Reflows into a second row at large font scales instead of shrinking any target.
        FlowRow(horizontalArrangement = Arrangement.End, verticalArrangement = Arrangement.Center) {
            IconButton(onClick = actions::undo, enabled = state.canUndo, modifier = Modifier.size(48.dp).testTag("atlas-editor-undo")) {
                Icon(Icons.AutoMirrored.Filled.Undo, "Undo")
            }
            IconButton(onClick = actions::redo, enabled = state.canRedo, modifier = Modifier.size(48.dp).testTag("atlas-editor-redo")) {
                Icon(Icons.AutoMirrored.Filled.Redo, "Redo")
            }
            if (state.showRevert) TextButton(
                onClick = actions::revert, enabled = !state.isBusy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-editor-revert"),
            ) { Text("Revert") }
            Button(
                onClick = actions::save, enabled = state.canSave,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                modifier = Modifier.padding(start = 4.dp).heightIn(min = 48.dp).testTag("atlas-editor-save"),
            ) { Text("Save") }
            Box {
                IconButton(
                    onClick = { actions.saveMenu(true) }, enabled = state.canSaveCopy,
                    modifier = Modifier.size(48.dp).testTag("atlas-editor-save-menu"),
                ) { Icon(Icons.Filled.MoreVert, "More save options") }
                DropdownMenu(expanded = state.saveMenuOpen, onDismissRequest = { actions.saveMenu(false) }) {
                    DropdownMenuItem(
                        text = { Text("Save as copy") },
                        onClick = actions::saveCopy,
                        modifier = Modifier.testTag("atlas-editor-save-copy"),
                    )
                }
            }
        }
    }
}

@Composable
private fun OpeningIndicator() {
    Column(Modifier.fillMaxWidth().testTag("atlas-editor-opening")) {
        LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = MaterialTheme.colorScheme.primary)
        // Photos shown of photos requested, never a made-up percentage.
        Text(
            "00 / 01", style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.End).padding(8.dp).semantics { contentDescription = "Opening photo" },
        )
    }
}

@Composable
private fun EditorPreview(state: EditorShellState, preview: ImageBitmap, actions: EditorActions, onFirstPixel: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var reported by remember { mutableStateOf(false) }
    val latestActions by rememberUpdatedState(actions)
    val canCompare = state.showCompare
    Image(
        preview,
        contentDescription = if (state.comparing) "Original photo" else "Photo being edited",
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize().testTag("atlas-editor-preview")
            .semantics { stateDescription = if (state.comparing) "Showing original" else "Showing edit" }
            .pointerInput(Unit) {
                // Zoom and pan change only the view, never the recipe.
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 8f)
                    offset = if (scale == 1f) Offset.Zero else offset + pan
                }
            }
            .pointerInput(canCompare) {
                if (!canCompare) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val slop = viewConfiguration.touchSlop
                    var travelled = Offset.Zero
                    val ended = withTimeoutOrNull(COMPARE_HOLD_MS) {
                        while (true) {
                            val e = awaitPointerEvent()
                            if (e.changes.size > 1 || e.changes.none { it.pressed }) return@withTimeoutOrNull true
                            travelled += e.changes.first().let { it.position - it.previousPosition }
                            if (travelled.getDistance() > slop) return@withTimeoutOrNull true
                        }
                        @Suppress("UNREACHABLE_CODE") true
                    }
                    if (ended == null) {
                        latestActions.compare(true)
                        try {
                            do {
                                val e = awaitPointerEvent()
                            } while (e.changes.size == 1 && e.changes.any { it.pressed })
                        } finally {
                            latestActions.compare(false)
                        }
                    }
                }
            }
            .graphicsLayer {
                scaleX = scale; scaleY = scale
                translationX = offset.x; translationY = offset.y
            }
            .drawBehind {
                if (!reported) {
                    reported = true
                    onFirstPixel()
                }
            },
    )
}

@Composable
private fun CompareButton(comparing: Boolean, actions: EditorActions, modifier: Modifier) {
    val latestActions by rememberUpdatedState(actions)
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = if (comparing) colors.primaryContainer else colors.surface.copy(alpha = 0.92f),
        contentColor = if (comparing) colors.onPrimaryContainer else colors.onSurface,
        border = BorderStroke(1.dp, colors.outline),
        modifier = modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("atlas-editor-compare")
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    latestActions.compare(true)
                    tryAwaitRelease()
                    latestActions.compare(false)
                })
            }
            // TalkBack and keyboards have no press-and-hold: a click toggles the original.
            .semantics {
                role = Role.Button
                stateDescription = if (comparing) "Showing original" else "Showing edit"
                onClick(label = if (comparing) "Show edit" else "Show original") {
                    latestActions.compare(!comparing); true
                }
            },
    ) {
        Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
            Text(if (comparing) "Original" else "Compare", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun OpenProblem(title: String, actions: EditorActions, tag: String) {
    Column(
        Modifier.fillMaxSize().padding(24.dp).testTag(tag),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Spacer(Modifier.height(12.dp))
        FlowRowActions(actions)
    }
}

/**
 * EDIT-3 could not settle an interrupted Save on its own. Nothing is written until the user
 * chooses Finish saving; Leave as is closes the editor and keeps the photo as it is now.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InterruptedSave(open: EditorOpen.Interrupted, actions: EditorActions) {
    Column(
        Modifier.fillMaxSize().padding(24.dp).testTag("atlas-editor-interrupted"),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Last save didn't finish", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Spacer(Modifier.height(8.dp))
        Text(
            if (open.observedSha != null) "Finish writing your edit to this photo, or leave the photo as it is now."
            else "This photo can't be read right now.",
            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.Center) {
            if (open.observedSha != null) {
                TextButton(onClick = actions::finishInterrupted, enabled = open.canFinish,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-editor-finish-save")) { Text("Finish saving") }
                TextButton(onClick = actions::cancel, enabled = !open.resolving,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-editor-leave-as-is")) { Text("Leave as is") }
            } else {
                TextButton(onClick = actions::retryOpen, modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-editor-retry-open")) {
                    Text("Try again")
                }
                TextButton(onClick = actions::cancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowActions(actions: EditorActions) {
    FlowRow(horizontalArrangement = Arrangement.Center) {
        TextButton(onClick = actions::retryOpen, modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-editor-retry-open")) {
            Text("Try again")
        }
        TextButton(onClick = actions::cancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
    }
}

@Composable
private fun BusyScrim(label: String) {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.6f))
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }
            .testTag("atlas-editor-busy"),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            Text(label, style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

/**
 * M2 to M5 tool categories (and AI per EDIT-5): visible, disabled until their panels merge. An
 * available tool is a tab; the open one carries the lapis slab (Quiet Frame "selected category").
 */
@Composable
private fun ToolTabs(state: EditorShellState, actions: EditorActions) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("atlas-editor-tools"),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EditorTool.entries.forEach { tool ->
            val enabled = tool.available && state.open == EditorOpen.Ready && !state.isBusy
            val selected = state.tool == tool
            Box(
                Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
                    .background(if (selected) colors.primaryContainer else Color.Transparent, RoundedCornerShape(AtlasTokens.Radii.Slab))
                    .selectable(selected = selected, enabled = enabled, role = Role.Tab, onClick = { actions.selectTool(tool) })
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("atlas-editor-tool-${tool.tag}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(tool.label, style = MaterialTheme.typography.labelLarge,
                    color = when {
                        selected -> colors.onPrimaryContainer
                        enabled -> colors.onSurface
                        else -> colors.onSurfaceVariant.copy(alpha = 0.55f)
                    })
            }
        }
    }
}

@Composable
private fun EditorDialogs(state: EditorShellState, actions: EditorActions) {
    when (state.dialog) {
        EditorDialog.Discard -> AlertDialog(
            onDismissRequest = actions::keepEditing,
            title = { Text("Discard changes?") },
            confirmButton = { TextButton(actions::discard, Modifier.testTag("atlas-editor-discard")) { Text("Discard") } },
            dismissButton = { TextButton(actions::keepEditing, Modifier.testTag("atlas-editor-keep-editing")) { Text("Keep editing") } },
            modifier = Modifier.testTag("atlas-editor-discard-dialog"),
        )
        EditorDialog.Revert -> AlertDialog(
            onDismissRequest = actions::keepEditing,
            title = { Text("Revert to original?") },
            text = { Text("Your saved edits to this photo are removed.") },
            confirmButton = { TextButton(actions::confirmRevert, Modifier.testTag("atlas-editor-confirm-revert")) { Text("Revert") } },
            dismissButton = { TextButton(actions::keepEditing) { Text("Cancel") } },
            modifier = Modifier.testTag("atlas-editor-revert-dialog"),
        )
        EditorDialog.RevertChangedOutside -> AlertDialog(
            onDismissRequest = actions::keepEditing,
            title = { Text("Photo changed since your save") },
            text = { Text("Another app changed this photo after you saved it. Reverting replaces that version with your original.") },
            confirmButton = { TextButton(actions::confirmRevertChangedOutside, Modifier.testTag("atlas-editor-confirm-revert-changed")) { Text("Revert anyway") } },
            dismissButton = { TextButton(actions::keepEditing) { Text("Cancel") } },
            modifier = Modifier.testTag("atlas-editor-revert-changed-dialog"),
        )
        EditorDialog.None -> Unit
    }
    when (state.save) {
        EditorSave.CopyUnresolved -> AlertDialog(
            onDismissRequest = actions::dismissSave,
            title = { Text("Copy not confirmed") },
            text = { Text("A copy may already have been saved. Try again to check, or stop. Stopping keeps any copy that was made.") },
            confirmButton = { TextButton(actions::retrySave, Modifier.testTag("atlas-editor-retry-save")) { Text("Try again") } },
            dismissButton = { TextButton(actions::dismissSave, Modifier.testTag("atlas-editor-stop-copy")) { Text("Stop") } },
            modifier = Modifier.testTag("atlas-editor-copy-unresolved"),
        )
        is EditorSave.Failed -> AlertDialog(
            onDismissRequest = actions::dismissSave,
            title = { Text(if ((state.save as EditorSave.Failed).why == SaveProblem.SOURCE_CHANGED) "Photo changed" else "Couldn't save photo") },
            text = when ((state.save as EditorSave.Failed).why) {
                SaveProblem.SOURCE_CHANGED -> { { Text("Another app changed this photo while you were editing. Your edits now show on the new version.") } }
                SaveProblem.CONSENT_DECLINED -> { { Text("Android didn't allow Atlas to change this photo. Save as copy keeps the original.") } }
                SaveProblem.FAILED -> null
            },
            confirmButton = { TextButton(actions::retrySave, Modifier.testTag("atlas-editor-retry-save")) { Text("Try again") } },
            dismissButton = { TextButton(actions::dismissSave) { Text("Cancel") } },
            modifier = Modifier.testTag("atlas-editor-save-failed"),
        )
        EditorSave.CopyOffered -> AlertDialog(
            onDismissRequest = actions::dismissSave,
            title = { Text("Save as copy?") },
            text = { Text("This format can only be saved as a new copy.") },
            confirmButton = { TextButton(actions::saveCopy, Modifier.testTag("atlas-editor-offer-copy")) { Text("Save as copy") } },
            dismissButton = { TextButton(actions::dismissSave) { Text("Cancel") } },
            modifier = Modifier.testTag("atlas-editor-copy-offered"),
        )
        EditorSave.RevertFailed -> AlertDialog(
            onDismissRequest = actions::dismissSave,
            title = { Text("Couldn't revert photo") },
            confirmButton = { TextButton(actions::retryRevert) { Text("Try again") } },
            dismissButton = { TextButton(actions::dismissSave) { Text("Cancel") } },
            modifier = Modifier.testTag("atlas-editor-revert-failed"),
        )
        else -> Unit
    }
}
