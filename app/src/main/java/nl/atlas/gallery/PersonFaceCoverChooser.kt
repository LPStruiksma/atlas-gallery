package nl.atlas.gallery

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import nl.atlas.gallery.featuredesign.AtlasSelectionSphere
import nl.atlas.gallery.featuredesign.AtlasTaskPage
import nl.atlas.gallery.featuredesign.atlasEditorialColors
import nl.atlas.gallery.featureface.NativeFaceObservationId

/**
 * COVER-3 / ONE-14A (#1898): the person's "Cover photo" task page. The current cover
 * orients the choice, tapping a face only selects it (held sphere), and the cover changes
 * when the user presses "Use as cover photo"; Back and Cancel leave it as it was.
 * "Use automatic" keeps clearing the choice. The host provides only current
 * permission-gated faces. No URI, crop or identity is saveable.
 */
@Composable
internal fun PersonFaceCoverChooser(
    faces: List<NativeFaceObservationId>,
    selectedUid: String?,
    portrait: @Composable (NativeFaceObservationId) -> Unit,
    onChoose: (NativeFaceObservationId) -> Unit,
    onAutomatic: (() -> Unit)?,
    onDismiss: () -> Unit,
    personName: String? = null
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PersonCoverPage(faces, selectedUid, portrait, onChoose, onAutomatic, onDismiss, personName)
    }
}

/** The page itself, separate from its full-screen window so JVM renders can draw it. */
@Composable
internal fun PersonCoverPage(
    faces: List<NativeFaceObservationId>,
    selectedUid: String?,
    portrait: @Composable (NativeFaceObservationId) -> Unit,
    onChoose: (NativeFaceObservationId) -> Unit,
    onAutomatic: (() -> Unit)?,
    onDismiss: () -> Unit,
    personName: String? = null
) {
    val c = atlasEditorialColors()
    // The pending pick survives rotation; it restarts when the saved cover changes.
    var pendingUid by rememberSaveable(selectedUid) { mutableStateOf<String?>(null) }
    val shownUid = pendingUid ?: selectedUid
    val pending = faces.firstOrNull { it.localHex == pendingUid }
    run {
        AtlasTaskPage(
            title = "Cover photo",
            sub = if (personName.isNullOrBlank()) "Choose one face" else "$personName · choose one face",
            onBack = onDismiss,
            backTag = "atlas-person-cover-back",
            modifier = Modifier.testTag("atlas-person-cover-chooser"),
            bottomBar = {
                val save: @Composable (Modifier) -> Unit = { m ->
                    Button(onClick = { pending?.let(onChoose) }, enabled = pending != null,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = c.brandFill, contentColor = c.onBrand),
                        modifier = m.heightIn(min = 56.dp).testTag("atlas-person-cover-save")) {
                        Text("Use as cover photo")
                    }
                }
                val cancel: @Composable (Modifier) -> Unit = { m ->
                    OutlinedButton(onClick = onDismiss, shape = CircleShape,
                        modifier = m.heightIn(min = 56.dp).testTag("atlas-person-cover-cancel")) {
                        Text("Cancel", color = c.ink)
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
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize().testTag("atlas-person-cover-grid")) {
                // The current cover scrolls with the grid so a short (landscape) viewport
                // always leaves candidate faces reachable.
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).testTag("atlas-person-cover-current"),
                            contentAlignment = Alignment.Center) {
                            if (current != null) portrait(current)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(if (current != null) "Current cover" else "Automatic", color = c.inkSecondary,
                                style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
                            if (selectedUid != null && onAutomatic != null) {
                                TextButton(onClick = onAutomatic,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-person-cover-automatic")) {
                                    Text("Use automatic", color = c.brandText)
                                }
                            }
                        }
                    }
                }
                itemsIndexed(faces, key = { _, face -> face.localHex }) { index, face ->
                    val selected = face.localHex == shownUid
                    Box(Modifier.aspectRatio(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .then(if (selected) Modifier.border(2.dp, c.brandFill, RoundedCornerShape(8.dp)) else Modifier)
                        .clickable(role = Role.RadioButton, onClickLabel = "Choose as cover photo") {
                            pendingUid = face.localHex
                        }
                        .semantics {
                            contentDescription = if (selected) "Selected cover photo" else "Choose cover photo"
                        }
                        .testTag("atlas-person-cover-choice-$index"),
                        contentAlignment = Alignment.Center) {
                        portrait(face)
                        if (selected) {
                            Box(Modifier.align(Alignment.TopStart).padding(6.dp)
                                .testTag("atlas-person-cover-checked")) { AtlasSelectionSphere() }
                        }
                    }
                }
            }
        }
    }
}
