package nl.atlas.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasSpace

/** Help and diagnostics → Missing photo details: read-only. */
@Composable
internal fun PhotoDetailsPage(content: PhotoDetailsContent?, onBack: () -> Unit) {
    SettingsPage("Missing photo details", onBack, "atlas-people-details-screen") {
        SettingsText("How many of your photos are missing details Android normally stores. " +
            "Missing details don't change your photos.", "atlas-people-details-about")
        // The scan is restoring, or the last missing detail was filled in while the page was open.
        if (content == null) return@SettingsPage
        SettingsText(content.summary, "atlas-people-details-summary")
        content.rows.forEach { row ->
            Column(Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 10.dp)) {
                Text(row.label,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
                Text(row.countText, style = MaterialTheme.typography.bodyLarge)
                Text(row.note, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        content.skippedNote?.let { SettingsNote(it, "atlas-people-details-skipped") }
    }
}
