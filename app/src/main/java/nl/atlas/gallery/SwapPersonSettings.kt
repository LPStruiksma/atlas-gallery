package nl.atlas.gallery

import android.text.format.Formatter
import android.util.Log
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featureidentity.install.IdentityModelInstallWorker
import nl.atlas.gallery.featureidentity.install.IdentityModelInstaller
import nl.atlas.gallery.featureidentity.install.InstallFailure
import nl.atlas.gallery.featureidentity.install.InstallState

/** The one-time download of Swap person: its state now and the two things to do about it. */
internal class SwapPersonSetup(
    val state: InstallState, val downloadBytes: Long, val onDownload: () -> Unit, val onCancel: () -> Unit
)

/** Null, and in the log why, when Android has no background work for Atlas: Settings opens all the same. */
@Composable
internal fun rememberSwapPersonSetup(): SwapPersonSetup? {
    val context = LocalContext.current
    val installer = remember(context) {
        runCatching { IdentityModelInstaller.get(context) }
            .onFailure { Log.w("AtlasSettings", "Swap person has no row in Settings", it) }.getOrNull()
    } ?: return null
    val state by installer.state.collectAsState()
    return SwapPersonSetup(state, installer.downloadBytes, installer::start, installer::cancel)
}

/** The line under "Swap person" in Settings; null while this build does not offer the download. */
internal fun swapPersonWords(state: InstallState): String? = when (state) {
    InstallState.NotInstalled -> "Not downloaded"
    is InstallState.Downloading ->
        "Downloading, " + IdentityModelInstallWorker.progressText(state.bytes, state.total)
    InstallState.Verifying -> "Checking the download"
    InstallState.Installed -> "Ready"
    is InstallState.Failed -> "Not downloaded"
    InstallState.Blocked -> null
}

/** Why the download did not finish; a part that arrived is kept, so trying again goes on from there. */
internal fun swapPersonProblem(reason: InstallFailure): String = when (reason) {
    InstallFailure.NO_NETWORK -> "The connection was lost. Trying again goes on where it stopped."
    InstallFailure.NOT_ENOUGH_SPACE -> "Not enough free space on this phone."
    InstallFailure.FILE_CHECK_FAILED -> "The downloaded file was not the right one."
    InstallFailure.HOST_REFUSED -> "The server refused the download."
}

@Composable
internal fun SwapPersonRow(setup: SwapPersonSetup?, onOpen: () -> Unit) {
    val words = setup?.let { swapPersonWords(it.state) } ?: return
    SettingsPageRow("Swap person", "atlas-settings-swap-person", onOpen, words)
}

@Composable
internal fun SwapPersonSettingsPage(setup: SwapPersonSetup?, onBack: () -> Unit) {
    val context = LocalContext.current
    SettingsPage("Swap person", onBack, "atlas-settings-swap-screen") {
        when (val state = setup?.state) {
            null, InstallState.Blocked -> SettingsText("Swap person is not in this version of Atlas.",
                "atlas-settings-swap-state")
            InstallState.Installed -> SettingsText("Ready to use. Your photos never leave this phone.",
                "atlas-settings-swap-state")
            InstallState.NotInstalled, is InstallState.Failed -> {
                val failure = (state as? InstallState.Failed)?.reason
                SettingsActionRow(if (failure == null) "Download" else "Try again",
                    "atlas-settings-swap-download", setup.onDownload,
                    "One time, ${Formatter.formatShortFileSize(context, setup.downloadBytes)}. " +
                        "Your photos never leave this phone.",
                    problem = failure?.let(::swapPersonProblem))
            }
            is InstallState.Downloading, InstallState.Verifying -> {
                val part = (state as? InstallState.Downloading)?.takeIf { it.total > 0 }
                    ?.let { it.bytes.toFloat() / it.total }
                SettingsText(swapPersonWords(state).orEmpty(), "atlas-settings-swap-state")
                val bar = Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp)
                    .testTag("atlas-settings-swap-progress")
                if (part != null) LinearProgressIndicator(progress = { part }, bar) else LinearProgressIndicator(bar)
                SettingsActionRow("Cancel", "atlas-settings-swap-cancel", setup.onCancel)
            }
        }
    }
}
