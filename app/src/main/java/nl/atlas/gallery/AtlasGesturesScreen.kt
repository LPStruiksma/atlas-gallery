package nl.atlas.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Always-accessible reference independent of eligibility and app session state. */
@Composable
internal fun AtlasGesturesScreen(onBack: () -> Unit, onResetTips: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().testTag("atlas-gestures-screen")) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("atlas-gestures-back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Gestures", Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp).testTag("atlas-gestures-list"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            atlasGestureHelp.forEachIndexed { index, entry ->
                Column(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("atlas-gesture-entry-$index"),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleMedium)
                    Text(entry.alternative, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (index != atlasGestureHelp.lastIndex) HorizontalDivider()
            }
            TextButton(
                onClick = onResetTips,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("atlas-gestures-reset")
            ) { Text("Show tips again") }
        }
    }
}
