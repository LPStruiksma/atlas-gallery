package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Caller owns option identity, legal transitions and persistence; these are presentation values only. */
sealed interface AtlasViewChoice {
    val id: String
    val label: String
    data class Radio(override val id: String, override val label: String, val selected: Boolean,
        val onSelect: () -> Unit) : AtlasViewChoice
    data class Toggle(override val id: String, override val label: String, val checked: Boolean,
        val onChange: (Boolean) -> Unit) : AtlasViewChoice
    data class Command(override val id: String, override val label: String,
        val onClick: () -> Unit) : AtlasViewChoice
}

data class AtlasViewSection(val title: String?, val choices: List<AtlasViewChoice>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AtlasViewSheet(sections: List<AtlasViewSection>, onDismiss: () -> Unit) {
    val height = LocalConfiguration.current.screenHeightDp.dp
    // The sheet window provides its own density and direction; keep the caller's (font scale, RTL).
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 600.dp,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface) {
      CompositionLocalProvider(LocalDensity provides density, LocalLayoutDirection provides direction) {
        Column(Modifier.fillMaxWidth().heightIn(max = height * 0.78f)
            .padding(horizontal = AtlasSpace.Gutter)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("View", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onDismiss, modifier = Modifier.size(AtlasSpace.MinimumTarget)
                    .testTag("one2-view-close")) { Icon(Icons.Filled.Close, "Close") }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sections.filter { it.choices.isNotEmpty() }.forEach { section ->
                    Column(Modifier.fillMaxWidth().then(
                        if (section.choices.all { it is AtlasViewChoice.Radio }) Modifier.selectableGroup() else Modifier
                    )) {
                        section.title?.let { Text(it, Modifier.padding(vertical = 8.dp),
                            style = MaterialTheme.typography.titleMedium) }
                        section.choices.forEach { AtlasViewRow(it) }
                    }
                }
            }
        }
      }
    }
}

@Composable
private fun AtlasViewRow(choice: AtlasViewChoice) {
    val interaction = when(choice) {
        is AtlasViewChoice.Radio -> Modifier.selectable(choice.selected, role = Role.RadioButton, onClick = choice.onSelect)
        is AtlasViewChoice.Toggle -> Modifier.toggleable(choice.checked, role = Role.Switch, onValueChange = choice.onChange)
        is AtlasViewChoice.Command -> Modifier.clickable(role = Role.Button, onClick = choice.onClick)
    }
    val selected = when(choice) {
        is AtlasViewChoice.Radio -> choice.selected
        is AtlasViewChoice.Toggle -> choice.checked
        is AtlasViewChoice.Command -> false
    }
    Row(Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget)
        .then(if (selected) Modifier.background(MaterialTheme.colorScheme.background, RoundedCornerShape(12.dp)) else Modifier)
        .then(interaction).testTag(choice.id).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(choice.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        when(choice) {
            is AtlasViewChoice.Radio -> if (choice.selected) AtlasSelectionSphere() else RadioButton(false, null)
            is AtlasViewChoice.Toggle -> Switch(choice.checked, onCheckedChange = null)
            is AtlasViewChoice.Command -> Unit
        }
    }
}
