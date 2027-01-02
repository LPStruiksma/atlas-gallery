package nl.atlas.gallery

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featurepeople.identity.PeopleNumbers

/**
 * #580, Help and diagnostics → People numbers: how the faces are grouped and how often the
 * owner had to correct a group, as counts. "Copy" puts [PeopleNumbers.line]
 * on the clipboard: one line of numbers, no names, no photos, nothing sent
 * anywhere by the app.
 */
@Composable
internal fun PeopleNumbersRoute(host: PeopleDiscoveryHost, galleryGrant: String?, onBack: () -> Unit) {
    val version by host.changes.collectAsState()
    var loaded by remember { mutableStateOf(false) }
    var numbers by remember { mutableStateOf<PeopleNumbers?>(null) }
    LaunchedEffect(galleryGrant, version) {
        numbers = withContext(Dispatchers.Default) { host.peopleNumbers(galleryGrant) }
        loaded = true
    }
    PeopleNumbersPage(numbers, loaded, onBack)
}

@Composable
internal fun PeopleNumbersPage(numbers: PeopleNumbers?, loaded: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    SettingsPage("People numbers", onBack, "atlas-people-numbers", backTag = "atlas-people-numbers-close") {
        when {
            numbers != null -> {
                numbers.summary().forEachIndexed { index, line ->
                    SettingsText(line, "atlas-people-numbers-line-$index")
                }
                SettingsActionRow("Copy", "atlas-people-numbers-copy", {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                        ClipData.newPlainText("Atlas People numbers", numbers.line()))
                }, "One line of numbers. No names or photos.")
            }
            !loaded -> CircularProgressIndicator(Modifier.padding(AtlasSpace.Gutter).size(28.dp)
                .testTag("atlas-people-numbers-loading"))
            else -> SettingsText("No numbers yet. They appear once faces have been grouped.",
                "atlas-people-numbers-empty")
        }
    }
}
