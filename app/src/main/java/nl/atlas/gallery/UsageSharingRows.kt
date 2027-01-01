package nl.atlas.gallery

import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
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
import nl.atlas.gallery.featuredesign.AtlasSpace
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
 * USAGE-2 (#2160): Help and diagnostics, below "Clear usage": the daily upload with its key and
 * status. [onTurnedOn] lets the caller start recording usage too, since an upload without it would
 * hold no daily counts. Without a key the switch opens the key page; Cancel there leaves it off.
 */
@Composable
internal fun UsageUploadRows(sharing: UsageSharing, onTurnedOn: () -> Unit, onKey: () -> Unit) {
    val upload by sharing.upload.collectAsState()
    SettingsSwitchRow("Upload usage daily", "atlas-settings-usage-upload", upload.on, { on ->
        when {
            !on -> sharing.setUploadOn(false)
            upload.keySet -> { sharing.setUploadOn(true); onTurnedOn() }
            else -> onKey()
        }
    }, "Once a day on Wi-Fi while charging, to your private atlas-usage repo. No photos, names or places.")
    if (upload.on) {
        SettingsPageRow("Upload key", "atlas-settings-usage-upload-key", onKey,
            if (upload.keySet) "Set" else "Not set")
        SettingsNote(usageUploadStatus(upload, ZoneId.systemDefault(),
            LocalConfiguration.current.locales[0]), "atlas-settings-usage-upload-status",
            problem = upload.keySet && upload.lastFailure != null)
    }
}

/** The upload key: saving one turns the daily upload on. */
@Composable
internal fun UploadKeyPage(sharing: UsageSharing?, onBack: () -> Unit, onTurnedOn: () -> Unit) {
    if (sharing == null) return
    val upload by sharing.upload.collectAsState()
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
    SettingsPage("Upload key", onBack, "atlas-usage-key-screen") {
        OutlinedSecureTextField(state = key,
            modifier = Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter)
                .padding(top = 20.dp, bottom = 8.dp).testTag("atlas-usage-key-field")
                .semantics { contentDescription = "Upload key" },
            enabled = !saving, isError = error != null,
            supportingText = {
                Text(error ?: "Stored encrypted on this phone. Only used for the daily upload.",
                    Modifier.testTag("atlas-usage-key-message"))
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password,
                autoCorrectEnabled = false))
        SettingsActionRow("Save", "atlas-usage-key-save", {
            commit({
                // A new key for an upload that is already on changes nothing else (#1213 review).
                if (!upload.on) { sharing.setUploadOn(true); onTurnedOn() }
                onBack()
            }) { sharing.saveKey(key.text.toString()) }
        }.takeIf { !saving })
        if (upload.keySet) SettingsActionRow("Remove saved key", "atlas-usage-key-remove",
            { commit(onBack) { sharing.removeKey() } }.takeIf { !saving })
        SettingsActionRow("Cancel", "atlas-usage-key-cancel", onBack)
    }
}

/** "Record a trace": this app only, for finding out why something is slow. */
@Composable
internal fun OwnTraceRows(sharing: UsageSharing) {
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
        valueMaxLines = Int.MAX_VALUE)
    if (recording != null) SettingsActionRow("Stop", "atlas-settings-trace-stop", sharing.stopTrace)
    (state as? OwnTraceState.Ready)?.let { ready ->
        SettingsActionRow("Share trace", "atlas-settings-trace-share", onClick = { share(ready) },
            value = shareError?.let { "Couldn’t open sharing: $it" } ?: ready.note ?: "Ready",
            valueMaxLines = Int.MAX_VALUE)
    }
}
