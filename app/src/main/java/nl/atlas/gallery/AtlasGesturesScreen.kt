package nl.atlas.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasSpace

/** Always-accessible reference independent of eligibility and app session state. */
@Composable
internal fun AtlasGesturesScreen(onBack: () -> Unit, onResetTips: () -> Unit) {
    BackHandler(onBack = onBack)
    SettingsPage("Gestures", onBack, "atlas-gestures-list", Modifier.testTag("atlas-gestures-screen"),
        backTag = "atlas-gestures-back") {
        atlasGestureHelp.forEachIndexed { index, entry ->
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("atlas-gesture-entry-$index")
                .padding(horizontal = AtlasSpace.Gutter, vertical = 10.dp)) {
                Text(entry.title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
                Text(entry.alternative, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SettingsActionRow("Show tips again", "atlas-gestures-reset", onResetTips)
    }
}
