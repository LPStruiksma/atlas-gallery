package nl.atlas.gallery.featureorganization

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/** #1460: first Copy with photos asks once whether copies may keep their location. */
@Composable
fun MediaLocationConsentDialog(onAllow: () -> Unit, onNotNow: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text("Keep photo locations?") },
        text = { Text("Let ATLAS read where photos were taken, so copies keep their location.") },
        confirmButton = {
            TextButton(onClick = onAllow,
                modifier = Modifier.testTag("atlas-copy-location-allow")) { Text("Allow") }
        },
        dismissButton = {
            TextButton(onClick = onNotNow,
                modifier = Modifier.testTag("atlas-copy-location-not-now")) { Text("Not now") }
        }
    )
}

/**
 * The "Retry location access" snackbar action's dialog. It only changes the
 * grant for future copies; a completed copy is never replayed. [settings] is
 * true when Android will no longer show its own request.
 */
@Composable
fun MediaLocationRetryDialog(settings: Boolean, onAllow: () -> Unit, onNotNow: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text("Keep photo locations?") },
        text = { Text("Let ATLAS read where photos were taken, so future copies keep their location." +
            if (settings) " You can check photo permissions in Android Settings." else "") },
        confirmButton = {
            TextButton(onClick = onAllow, modifier = Modifier.testTag("atlas-copy-location-retry-allow")) {
                Text(if (settings) "Open Settings" else "Allow")
            }
        },
        dismissButton = {
            TextButton(onClick = onNotNow,
                modifier = Modifier.testTag("atlas-copy-location-retry-not-now")) { Text("Not now") }
        }
    )
}

/** After a retry Android refused without a rationale: only Settings can grant it now. */
@Composable
fun MediaLocationSettingsDialog(onOpenSettings: () -> Unit, onNotNow: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text("Photo location access") },
        text = { Text("Location access was not granted. You can check photo permissions in Android Settings for future copies.") },
        confirmButton = {
            TextButton(onClick = onOpenSettings,
                modifier = Modifier.testTag("atlas-copy-location-settings-open")) { Text("Open Settings") }
        },
        dismissButton = {
            TextButton(onClick = onNotNow,
                modifier = Modifier.testTag("atlas-copy-location-settings-not-now")) { Text("Not now") }
        }
    )
}
