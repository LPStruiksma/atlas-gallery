package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Supply only a currently valid, generation-scoped operation. The existing host owns
 * lifetime, action invalidation, one-shot execution, restore and accessibility timeout. */
data class AtlasMessageAction(val label: String, val onClick: () -> Unit)

/** One presentation, no queue, no host, no timer. Place in the existing measured Scaffold slot. */
@Composable
fun AtlasMessage(text: String, action: AtlasMessageAction? = null, modifier: Modifier = Modifier) {
    Surface(modifier.widthIn(max = 600.dp), shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface, tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyLarge)
            action?.let {
                TextButton(onClick = it.onClick, modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                    .widthIn(min = AtlasSpace.MinimumTarget)) { Text(it.label) }
            }
        }
    }
}
