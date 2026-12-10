package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * #1777: honest first-run foundation. The catalogue does not expose a partial,
 * location-authorized scan yet: show neither made-up pins nor a completion
 * percentage. The illustration remains the existing Quiet Frame held sphere.
 * Browsing is never conditioned on grant, count, or scan completion.
 */
@Composable
fun AtlasWorldStart(
    onBrowse: () -> Unit,
    modifier: Modifier = Modifier,
    scanFailed: Boolean = false,
    onRetry: () -> Unit = {}
) {
    Column(
        modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .testTag("atlas-world-start"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("Atlas", style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.primary)
            Box(Modifier.padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                AtlasFirstScanLoading()
            }
            Text(
                if (scanFailed) "Couldn't load your photos."
                else "Reading your photos on this phone",
                style = MaterialTheme.typography.titleLarge,
                color = if (scanFailed) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            if (scanFailed) {
                TextButton(onClick = onRetry, modifier = Modifier.testTag("atlas-world-start-retry")) {
                    Text("Retry")
                }
            } else {
                Text("Places appear when photos with locations are found",
                    modifier = Modifier.padding(top = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center)
                Text("People discovery is not ready yet",
                    modifier = Modifier.padding(top = 8.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center)
            }
        }
        Button(onClick = onBrowse,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .testTag("atlas-world-start-browse")) {
            Text("Start browsing")
        }
    }
}
