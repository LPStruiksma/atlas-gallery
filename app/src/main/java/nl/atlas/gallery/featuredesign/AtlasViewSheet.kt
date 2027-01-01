package nl.atlas.gallery.featuredesign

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Caller owns option identity, legal transitions and persistence; these are presentation values only. */
sealed interface AtlasViewChoice {
    val id: String
    val label: String
    data class Radio(override val id: String, override val label: String, val selected: Boolean,
        /** PINCH-ALL (#1643): one quiet line under the label. */
        val hint: String? = null, val onSelect: () -> Unit) : AtlasViewChoice
    data class Toggle(override val id: String, override val label: String, val checked: Boolean,
        val onChange: (Boolean) -> Unit) : AtlasViewChoice
    data class Command(override val id: String, override val label: String,
        /** One quiet line under the label, and false for what can't be done now. */
        val hint: String? = null, val enabled: Boolean = true,
        val onClick: () -> Unit) : AtlasViewChoice
}

data class AtlasViewSection(val title: String?, val choices: List<AtlasViewChoice>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AtlasViewSheet(sections: List<AtlasViewSection>, onDismiss: () -> Unit, title: String = "View") {
    val height = LocalConfiguration.current.screenHeightDp.dp
    // The sheet window provides its own density and direction; keep the caller's (font scale, RTL).
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 600.dp,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        // Editorial (C): the sheet is paper, type and rules, not a tinted card.
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface) {
      CompositionLocalProvider(LocalDensity provides density, LocalLayoutDirection provides direction) {
        AtlasViewSheetContent(sections, onDismiss, Modifier.heightIn(max = height * 0.78f), title)
      }
    }
}

/**
 * The sheet's body without its window (ONE-2 Phase B), so JVM renders and
 * previews can draw it; [AtlasViewSheet] is the only production caller.
 */
@Composable
fun AtlasViewSheetContent(sections: List<AtlasViewSection>, onDismiss: () -> Unit,
    modifier: Modifier = Modifier, title: String = "View") {
    Column(modifier.fillMaxWidth()
        .padding(horizontal = AtlasSpace.Gutter)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // EDITORIAL.md: sheets use the 32 / 36 sp headline in ink.
            Text(title, Modifier.weight(1f).semantics { heading() }, style = AtlasSheetTitle)
            IconButton(onClick = onDismiss, modifier = Modifier.size(AtlasSpace.MinimumTarget)
                .testTag("one2-view-close")) { Icon(Icons.Filled.Close, "Close") }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            sections.filter { it.choices.isNotEmpty() }.forEachIndexed { index, section ->
                // One 1 dp rule between sections (EDITORIAL.md `rule`).
                if (index > 0) HorizontalDivider(thickness = 1.dp, color = atlasRuleColor())
                Column(Modifier.fillMaxWidth().then(
                    if (section.choices.all { it is AtlasViewChoice.Radio }) Modifier.selectableGroup() else Modifier
                )) {
                    section.title?.let { Text(it, Modifier.padding(vertical = 8.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    section.choices.forEach { AtlasViewRow(it) }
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
        is AtlasViewChoice.Command -> Modifier.clickable(choice.enabled, role = Role.Button, onClick = choice.onClick)
    }
    val selected = when(choice) {
        is AtlasViewChoice.Radio -> choice.selected
        is AtlasViewChoice.Toggle -> choice.checked
        is AtlasViewChoice.Command -> false
    }
    Row(Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget)
        .then(interaction).testTag(choice.id).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // The current choice reads by weight and the lapis sphere, never by a tinted card.
        val hint = (choice as? AtlasViewChoice.Radio)?.hint ?: (choice as? AtlasViewChoice.Command)?.hint
        val off = choice is AtlasViewChoice.Command && !choice.enabled
        Column(Modifier.weight(1f)) {
            Text(choice.label, style = MaterialTheme.typography.bodyLarge,
                color = if (off) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when(choice) {
            is AtlasViewChoice.Radio -> if (choice.selected) AtlasSelectionSphere() else RadioButton(false, null)
            is AtlasViewChoice.Toggle -> Switch(choice.checked, onCheckedChange = null)
            is AtlasViewChoice.Command -> Unit
        }
    }
}

/** EDITORIAL.md: sheet headline, 32 / 36 sp, weight 700, tracking −0.045em, in ink. */
private val AtlasSheetTitle @Composable get() = MaterialTheme.typography.displaySmall.merge(
    TextStyle(fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold,
        letterSpacing = (-0.045).em, color = MaterialTheme.colorScheme.onBackground))

