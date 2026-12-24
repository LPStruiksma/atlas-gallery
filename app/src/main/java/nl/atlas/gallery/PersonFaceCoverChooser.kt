package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import nl.atlas.gallery.featuredesign.AtlasSelectionSphere
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTaskPage
import nl.atlas.gallery.featureface.NativeFaceObservationId

/**
 * COVER-3 / ONE-14A (#1898): the person's "Cover photo" task page. The current cover
 * orients the choice, tapping a face only selects it (held sphere), and the cover changes
 * when the user presses "Use as cover photo"; Back and Cancel leave it as it was.
 * "Use automatic" keeps clearing the choice. The host provides only current
 * permission-gated faces. No URI, crop or identity is saveable: rotation keeps the pick
 * as its place in the list ([pickedFaceSaver]).
 */
@Composable
internal fun PersonFaceCoverChooser(
    faces: List<NativeFaceObservationId>,
    selectedUid: String?,
    portrait: @Composable (NativeFaceObservationId) -> Unit,
    onChoose: (NativeFaceObservationId) -> Unit,
    onAutomatic: (() -> Unit)?,
    onDismiss: () -> Unit,
    opening: String,
    problem: String? = null,
    personName: String? = null
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PersonCoverPage(faces, selectedUid, portrait, onChoose, onAutomatic, onDismiss, personName, opening, problem)
    }
}

/**
 * Saves the picked face as its place in exactly this list, so the pick survives a rotation
 * and no face id reaches the saved-state Bundle. On another list, or in another opening of
 * the page (Android also hands saved state to a restarted app), nothing is picked.
 */
private fun pickedFaceSaver(faces: List<NativeFaceObservationId>, opening: String) =
    Saver<NativeFaceObservationId?, List<Any>>(
        save = { picked ->
            faces.indexOf(picked).takeIf { it >= 0 }?.let { listOf(it, faces.hashCode(), opening) }
        },
        restore = { (place, list, of) ->
            faces.getOrNull(place as Int)?.takeIf { list == faces.hashCode() && of == opening }
        }
    )

/** The page itself, separate from its full-screen window so JVM renders can draw it. */
@Composable
internal fun PersonCoverPage(
    faces: List<NativeFaceObservationId>,
    selectedUid: String?,
    portrait: @Composable (NativeFaceObservationId) -> Unit,
    onChoose: (NativeFaceObservationId) -> Unit,
    onAutomatic: (() -> Unit)?,
    onDismiss: () -> Unit,
    personName: String? = null,
    /** Names this opening of the page: a saved pick only comes back in it. */
    opening: String = "",
    /** Why the last save was refused; nothing was changed. */
    problem: String? = null
) {
    val c = MaterialTheme.colorScheme
    var picked by rememberSaveable(stateSaver = pickedFaceSaver(faces, opening)) {
        mutableStateOf<NativeFaceObservationId?>(null)
    }
    val pending = picked?.takeIf { it in faces }
    val shownUid = pending?.localHex ?: selectedUid
    AtlasTaskPage(
        title = "Cover photo",
        sub = if (personName.isNullOrBlank()) "Choose one face" else "$personName · choose one face",
        onBack = onDismiss,
        backTag = "atlas-person-cover-back",
        modifier = Modifier.testTag("atlas-person-cover-chooser"),
        bottomBar = {
            if (problem != null) Text(problem, color = c.error, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }.testTag("atlas-person-cover-problem"))
            val save: @Composable (Modifier) -> Unit = { m ->
                Button(onClick = { pending?.let(onChoose) }, enabled = pending != null,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(c.primaryContainer, c.onPrimaryContainer),
                    modifier = m.heightIn(min = 56.dp).testTag("atlas-person-cover-save")) {
                    Text("Use as cover photo")
                }
            }
            val cancel: @Composable (Modifier) -> Unit = { m ->
                OutlinedButton(onClick = onDismiss, shape = CircleShape,
                    modifier = m.heightIn(min = 56.dp).testTag("atlas-person-cover-cancel")) {
                    Text("Cancel", color = c.onBackground)
                }
            }
            if (LocalDensity.current.fontScale >= 1.5f) {
                // Large text: the actions stack so neither label wraps inside its pill.
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    save(Modifier.fillMaxWidth()); cancel(Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    cancel(Modifier); save(Modifier.weight(1f))
                }
            }
        }
    ) {
        val current = faces.firstOrNull { it.localHex == selectedUid }
        LazyVerticalGrid(columns = GridCells.Adaptive(96.dp),
            contentPadding = PaddingValues(horizontal = AtlasSpace.Gutter, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize().testTag("atlas-person-cover-grid")) {
            // The current cover scrolls with the grid so a short (landscape) viewport
            // always leaves candidate faces reachable.
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(c.surfaceContainer)
                        .testTag("atlas-person-cover-current"), contentAlignment = Alignment.Center) {
                        if (current != null) portrait(current)
                        // No cover chosen: the person's initial, as in the approved frame.
                        else personName?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
                            Text(name.substring(0, name.offsetByCodePoints(0, 1)).uppercase(), color = c.primary,
                                style = MaterialTheme.typography.headlineSmall,
                                modifier = Modifier.clearAndSetSemantics {})
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(if (current != null) "Current cover" else "Automatic", color = c.onSurfaceVariant,
                            style = MaterialTheme.typography.labelLarge)
                        if (selectedUid != null && onAutomatic != null) {
                            TextButton(onClick = onAutomatic, contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-person-cover-automatic")) {
                                Text("Use automatic", color = c.primary)
                            }
                        }
                    }
                }
            }
            itemsIndexed(faces, key = { _, face -> face.localHex }) { index, face ->
                val selected = face.localHex == shownUid
                Box(Modifier.aspectRatio(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .then(if (selected) Modifier.border(2.dp, c.primaryContainer, RoundedCornerShape(8.dp)) else Modifier)
                    .selectable(selected, role = Role.RadioButton) { picked = face }
                    .semantics { contentDescription = "Face ${index + 1} of ${faces.size}" }
                    .testTag("atlas-person-cover-choice-$index"),
                    contentAlignment = Alignment.Center) {
                    // The tile says which face it is; the picture inside has nothing to add.
                    Box(Modifier.fillMaxSize().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                        portrait(face)
                    }
                    if (selected) {
                        Box(Modifier.align(Alignment.TopStart).padding(6.dp)
                            .testTag("atlas-person-cover-checked")) { AtlasSelectionSphere() }
                    }
                }
            }
        }
    }
}
