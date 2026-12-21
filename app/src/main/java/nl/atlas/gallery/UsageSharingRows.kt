package nl.atlas.gallery

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.atlas.gallery.usageupload.UsageSharing
import nl.atlas.gallery.usageupload.UsageUploadState

/** The one status line under the upload rows: the real reason of a failure, never a general one. */
internal fun usageUploadStatus(state: UsageUploadState, zone: ZoneId, locale: Locale): String = when {
    !state.keySet -> "Waiting for an upload key"
    state.lastFailure != null -> "Upload failed: ${state.lastFailure}"
    state.lastOkMs != null -> "Last upload: " + DateTimeFormatter.ofPattern("d MMM, HH:mm", locale)
        .format(Instant.ofEpochMilli(state.lastOkMs).atZone(zone))
    else -> "Waiting for Wi-Fi and charging"
}

/**
 * USAGE-2 (#2160): Settings, Advanced options, below "Clear usage": the daily upload with its key
 * and status, then "Record a trace". [onTurnedOn] lets the caller start recording usage too, since
 * an upload without it would hold no daily counts.
 */
@Composable
internal fun UsageSharingRows(sharing: UsageSharing, onTurnedOn: () -> Unit) {
    val upload by sharing.upload.collectAsState()
    var keyDialog by rememberSaveable { mutableStateOf(false) }
    fun turnOn() { sharing.setUploadOn(true); onTurnedOn() }

    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .toggleable(value = upload.on, role = Role.Switch, onValueChange = { on ->
                when {
                    !on -> sharing.setUploadOn(false)
                    upload.keySet -> turnOn()
                    else -> keyDialog = true // Cancel leaves the upload off.
                }
            })
            .testTag("atlas-settings-usage-upload"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text("Upload usage daily", style = MaterialTheme.typography.bodyLarge)
            Text("Once a day on Wi-Fi while charging, to your private atlas-usage repo. No photos, names or places.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = upload.on, onCheckedChange = null)
    }
    if (upload.on) {
        SettingsActionRow("Upload key", "atlas-settings-usage-upload-key",
            onClick = { keyDialog = true }, value = if (upload.keySet) "Set" else "Not set")
        val locale = LocalConfiguration.current.locales[0]
        Text(usageUploadStatus(upload, ZoneId.systemDefault(), locale),
            Modifier.fillMaxWidth().padding(vertical = 8.dp)
                .testTag("atlas-settings-usage-upload-status"),
            style = MaterialTheme.typography.bodyMedium,
            color = if (upload.keySet && upload.lastFailure != null) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (keyDialog) UploadKeyDialog(sharing, upload.keySet, onDismiss = { keyDialog = false },
        onSaved = { keyDialog = false; if (!upload.on) turnOn() })
    OwnTraceRows(sharing)
}

@Composable
private fun UploadKeyDialog(sharing: UsageSharing, keySet: Boolean,
                            onDismiss: () -> Unit, onSaved: () -> Unit) {
    // Not rememberSaveable: a key must never reach saved-instance state.
    val key = remember { TextFieldState() }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun commit(done: () -> Unit, action: suspend () -> String?) {
        saving = true
        scope.launch {
            error = action()
            saving = false
            if (error == null) done()
        }
    }
    AlertDialog(onDismissRequest = onDismiss,
        modifier = Modifier.testTag("atlas-usage-key-dialog"),
        title = { Text("Paste upload key") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedSecureTextField(state = key,
                    modifier = Modifier.fillMaxWidth().testTag("atlas-usage-key-field")
                        .semantics { contentDescription = "Upload key" },
                    enabled = !saving, isError = error != null,
                    supportingText = {
                        Text(error ?: "Stored encrypted on this phone. Only used for the daily upload.",
                            Modifier.testTag("atlas-usage-key-message"))
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false))
                if (keySet) TextButton(enabled = !saving,
                    onClick = { commit(onDismiss) { sharing.removeKey() } },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-usage-key-remove")
                ) { Text("Remove saved key") }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving,
                onClick = { commit(onSaved) { sharing.saveKey(key.text.toString()) } },
                modifier = Modifier.testTag("atlas-usage-key-save")) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("atlas-usage-key-cancel")) {
                Text("Cancel")
            }
        })
}

@Composable
private fun OwnTraceRows(sharing: UsageSharing) {
    val context = LocalContext.current
    val state by sharing.trace.collectAsState()
    var shareError by remember { mutableStateOf<String?>(null) }
    var elapsedS by remember { mutableLongStateOf(0L) }
    val recording = state as? OwnTraceState.Recording
    LaunchedEffect(recording) {
        while (recording != null) {
            elapsedS = ((SystemClock.elapsedRealtime() - recording.startedAtMs) / 1000).coerceAtLeast(0)
            delay(250)
        }
    }
    fun share(ready: OwnTraceState.Ready) { shareError = sharing.shareTrace(context, ready.file) }
    // Opens the sheet when the recording ends in front of the owner; a trace that finished while
    // Settings was closed waits on its own row instead of a sheet over another screen.
    var watched by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        when (val s = state) {
            is OwnTraceState.Recording, OwnTraceState.Finishing -> { watched = true; shareError = null }
            is OwnTraceState.Ready -> if (watched) { watched = false; share(s) }
            else -> watched = false
        }
    }
    val busy = recording != null || state == OwnTraceState.Finishing
    val unsupported = state == OwnTraceState.Unsupported
    SettingsActionRow("Record a trace", "atlas-settings-trace",
        onClick = if (busy || unsupported) null else sharing.startTrace,
        value = when (val s = state) {
            is OwnTraceState.Recording -> "Recording trace… $elapsedS s"
            OwnTraceState.Finishing -> "Saving trace…"
            OwnTraceState.Unsupported -> "Needs Android 15"
            is OwnTraceState.Failed -> "Couldn’t record trace: ${s.reason}"
            else -> "10-30 s of Atlas only"
        },
        enabled = !unsupported, valueMaxLines = Int.MAX_VALUE)
    if (recording != null) TextButton(onClick = sharing.stopTrace,
        modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-settings-trace-stop")) { Text("Stop") }
    (state as? OwnTraceState.Ready)?.let { ready ->
        SettingsActionRow("Share trace", "atlas-settings-trace-share", onClick = { share(ready) },
            value = shareError?.let { "Couldn’t open sharing: $it" } ?: ready.note ?: "Ready",
            valueMaxLines = Int.MAX_VALUE)
    }
}
