package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector

enum class AtlasHeaderVariant { Place, Page, Task }
data class AtlasHeaderAction(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/** Caller supplies existing actions and destinations only. No navigation or overflow policy here. */
@Composable
fun AtlasPageHeader(title: String, variant: AtlasHeaderVariant, onNavigate: () -> Unit,
    actions: List<AtlasHeaderAction> = emptyList(), more: AtlasHeaderAction? = null,
    modifier: Modifier = Modifier, navigateModifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (variant != AtlasHeaderVariant.Place) {
                IconButton(onClick = onNavigate, modifier = Modifier.size(AtlasSpace.MinimumTarget).then(navigateModifier)) {
                    Icon(if (variant == AtlasHeaderVariant.Task) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
                        if (variant == AtlasHeaderVariant.Task) "Close" else "Back")
                }
            }
            Text(title, Modifier.weight(1f).padding(vertical = AtlasSpace.Gutter).then(titleModifier),
                style = if (variant == AtlasHeaderVariant.Place) MaterialTheme.typography.displaySmall
                    else MaterialTheme.typography.titleLarge)
            actions.forEach { HeaderAction(it) }
            more?.let { HeaderAction(it) }
        }
    }
}

@Composable
private fun HeaderAction(action: AtlasHeaderAction) {
    IconButton(onClick = action.onClick, modifier = Modifier.size(AtlasSpace.MinimumTarget)) {
        Icon(action.icon, action.label)
    }
}
