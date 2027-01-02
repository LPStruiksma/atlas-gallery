package nl.atlas.gallery.featureaiedit.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.SettingsActionRow
import nl.atlas.gallery.SettingsGroup
import nl.atlas.gallery.SettingsMetricRow
import nl.atlas.gallery.SettingsNote
import nl.atlas.gallery.SettingsPage
import nl.atlas.gallery.SettingsPageRow
import nl.atlas.gallery.SettingsPickRow
import nl.atlas.gallery.SettingsSwitchRow
import nl.atlas.gallery.SettingsText
import nl.atlas.gallery.featureaiedit.engine.AiEditStateCopy
import nl.atlas.gallery.featureaiedit.provider.selfhost.RunPodWire
import nl.atlas.gallery.featureaiedit.provider.selfhost.RunPodWorkflowCatalog
import nl.atlas.gallery.featuredesign.AtlasConfirm
import nl.atlas.gallery.featuredesign.AtlasQuietAction
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens

/** Which kinds this build can use. Evidence tests provide a registry with every preset. */
val LocalProviderRegistry = staticCompositionLocalOf { ProviderRegistry.DEFAULT }

/** The key check. Evidence tests provide a fake, so no test ever reaches the network. */
val LocalKeyCheck = staticCompositionLocalOf<KeyCheck> { ProviderKeyChecker() }

/** AIE-19 copy (#430 brief rev 2). Words like endpoint, BYOK or provider stay out of it. */
internal object AiEditCopy {
    fun privacyLine(service: String) = "Sent to $service: the photo you choose to edit, " +
        "your instruction, and any mask or reference photo you add. Nothing else."

    fun costLine(preset: ProviderPreset, service: String): String = preset.cost
        ?.let { "${it.text} (checked ${it.checkedMonthYear})" }
        ?: "Charged by $service per edit."

    fun status(profile: ProviderProfile): String = when (profile.keyStatus) {
        KeyStatus.WORKS -> when {
            profile.kind == ProviderKind.RUNPOD -> "Connected"
            profile.authType == ProviderAuthType.NONE -> "Works"
            else -> "Key works"
        }
        KeyStatus.UNCHECKED -> "Not checked yet"
        KeyStatus.REJECTED -> "This key was not accepted"
        KeyStatus.NO_CHECK -> "Saved. Checked on your first edit."
    }

    fun outcome(outcome: KeyCheckOutcome, service: String, kind: ProviderKind? = null): String = when (outcome) {
        KeyCheckOutcome.WORKS -> if (kind == ProviderKind.RUNPOD) "Connected" else "Key works"
        KeyCheckOutcome.REJECTED -> "This key was not accepted"
        KeyCheckOutcome.NO_CONNECTION -> "Couldn't check. No connection."
        KeyCheckOutcome.NOT_RESPONDING -> "Couldn't check. $service didn't respond."
        KeyCheckOutcome.NO_CHECK -> "Saved. Checked on your first edit."
    }

    fun removed(service: String, newDefault: String?) =
        if (newDefault == null) "$service removed." else "$service removed. $newDefault is now the default."

    const val UNAVAILABLE = "Not available in this version"

    /** #1472: the new key is stored but its check result could not be; status stays unverified. */
    const val KEY_CHANGED_STATUS_NOT_SAVED = "Key changed, but its check result couldn't be saved. Not checked yet."
}

/**
 * Display order for the services list: the default pinned first, then the rest in the order
 * they were added. Kinds this build cannot use follow, disabled.
 */
internal fun orderedServices(profiles: List<ProviderProfile>, defaultId: String?): List<ProviderProfile> =
    profiles.filter { it.id == defaultId } + profiles.filter { it.id != defaultId }

/**
 * ONE-14B (#1899): AI Edit settings as a page of the screen that opens it (Settings, or over the
 * editor), with its own header and insets.
 */
@Composable
fun AiEditSettingsPage(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { ProviderSettingsStore(context) }
    val vault = remember(context) { ProviderCredentialVault(context) }
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground) {
        AiEditSettingsScreen(onClose, store, vault)
    }
}

private const val SERVICES = "services"
private const val ADD = "add"
private const val CUSTOM = "custom"
private const val SENT = "sent"
private const val NEW = "new:"
private const val SERVICE = "service:"
private const val CHANGE = "change:"

/**
 * Settings → AI Edit (#430 brief rev 2): services as rows, "Add service" with presets, and a
 * screen per service. Keys never enter saved-instance state, logs or exports: the key field
 * uses a plain remembered [TextFieldState], and a saved key is only ever shown as "••••".
 */
@Composable
fun AiEditSettingsScreen(
    onClose: () -> Unit,
    store: ProviderSettingsStore,
    vault: ProviderCredentialVault
) {
    val registry = LocalProviderRegistry.current
    var version by remember { mutableIntStateOf(0) }
    val profiles = remember(version) { store.profiles() }
    val unknown = remember(version) { store.unavailableProfiles() }
    val defaultId = remember(version) { store.defaultProviderId() }
    val keepLocation = remember(version) { store.keepLocationInUploads }
    var page by rememberSaveable { mutableStateOf(SERVICES) }
    var lastMessage by remember { mutableStateOf<Pair<String, String>?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // #1472: true while a Change key commit writes. Back waits for it (milliseconds), so no
    // other page can edit or remove the service in the middle of the replacement.
    var committing by remember { mutableStateOf(false) }

    fun back() {
        if (committing) return
        page = when {
            page == SERVICES -> { onClose(); SERVICES }
            page.startsWith(NEW) || page == CUSTOM -> ADD
            page.startsWith(CHANGE) -> SERVICE + page.removePrefix(CHANGE)
            else -> SERVICES
        }
    }
    BackHandler { back() }
    val changed: () -> Unit = { version++ }
    val onRemoved: (String, String?) -> Unit = { name, next ->
        page = SERVICES
        changed()
        scope.launch { snackbar.showSnackbar(AiEditCopy.removed(name, next)) }
    }

    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
        .testTag("aie-settings-screen")) {
        when {
            page == SENT -> SentPage(acknowledged = store.firstUseAcknowledged, onBack = ::back) {
                store.firstUseAcknowledged = true
                page = SERVICES
            }
            page == ADD -> AddServicePage(registry, onBack = ::back) { preset ->
                page = if (preset.kind == ProviderKind.ATLAS_PROTOCOL) CUSTOM else NEW + preset.kind.name
            }
            page == CUSTOM -> NewServicePage(registry.preset(ProviderKind.ATLAS_PROTOCOL),
                store, vault, onBack = ::back) { id, message ->
                changed()
                lastMessage = message?.let { id to it }
                page = if (message == null) SERVICES else SERVICE + id
            }
            page.startsWith(NEW) -> {
                val kind = ProviderKind.entries.firstOrNull { it.name == page.removePrefix(NEW) }
                if (kind == null || !registry.supports(kind)) { page = ADD } else {
                    NewServicePage(registry.preset(kind), store, vault, onBack = ::back) { id, message ->
                        changed()
                        lastMessage = message?.let { id to it }
                        page = if (message == null) SERVICES else SERVICE + id
                    }
                }
            }
            page.startsWith(SERVICE) -> {
                val id = page.removePrefix(SERVICE)
                val profile = profiles.firstOrNull { it.id == id }
                val stranger = unknown.firstOrNull { it.id == id }
                when {
                    profile != null && registry.supports(profile.kind) -> ServicePage(
                        profile, registry.preset(profile.kind), isDefault = profile.id == defaultId,
                        message = lastMessage?.takeIf { it.first == id }?.second,
                        store = store, vault = vault, onBack = ::back, onChanged = changed,
                        onMessage = { lastMessage = id to it },
                        onChangeKey = { page = CHANGE + id },
                        onRemove = { next -> onRemoved(profile.name, next) },
                        eligible = { registry.supports(it.kind) })
                    profile != null || stranger != null -> UnavailablePage(
                        id, profile?.name ?: stranger!!.name, store, onBack = ::back,
                        onRemove = { next -> onRemoved(profile?.name ?: stranger!!.name, next) },
                        eligible = { registry.supports(it.kind) })
                    else -> LaunchedEffect(id) { page = SERVICES }
                }
            }
            page.startsWith(CHANGE) -> {
                val id = page.removePrefix(CHANGE)
                val profile = profiles.firstOrNull { it.id == id }
                if (profile != null && registry.supports(profile.kind) &&
                    profile.authType != ProviderAuthType.NONE) {
                    ChangeKeyPage(profile, registry.preset(profile.kind), store, vault,
                        onBack = ::back, isOpen = { page == CHANGE + id },
                        onCommitting = { committing = it }) { message ->
                        // The check result for the new key replaces any earlier message.
                        lastMessage = id to message
                        changed()
                        if (page == CHANGE + id) page = SERVICE + id
                    }
                } else LaunchedEffect(id) { page = SERVICE + id }
            }
            else -> ServicesPage(
                services = orderedServices(profiles.filter { registry.supports(it.kind) }, defaultId),
                unavailable = profiles.filterNot { registry.supports(it.kind) }
                    .map { UnavailableProfile(it.id, it.name) } + unknown,
                defaultId = defaultId,
                keepLocation = keepLocation,
                onKeepLocation = { store.keepLocationInUploads = it; changed() },
                onOpen = { page = SERVICE + it },
                onAdd = { page = ADD },
                onWhatIsSent = { page = SENT },
                onBack = ::back
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

/** #795: one page of the services, in the look of Settings. Back keeps its own tag. */
@Composable
private fun ServicesPaper(
    title: String, onBack: () -> Unit, listTag: String, modifier: Modifier = Modifier,
    foot: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit
) = SettingsPage(title, onBack, listTag, modifier, backTag = "aie-back", foot = foot, content = content)

@Composable
private fun ServicesPage(
    services: List<ProviderProfile>,
    unavailable: List<UnavailableProfile>,
    defaultId: String?,
    keepLocation: Boolean,
    onKeepLocation: (Boolean) -> Unit,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
    onWhatIsSent: () -> Unit,
    onBack: () -> Unit
) = ServicesPaper("AI edit services", onBack, "aie-services") {
    if (services.isEmpty() && unavailable.isEmpty()) {
        Column(Modifier.testTag("aie-services-empty")) {
            SettingsText("Edit with AI needs a service to make edits. You pay the service per edit. " +
                "There is no subscription.", "aie-services-none")
        }
        AtlasQuietAction("Add service", onAdd, Modifier.fillMaxWidth()
            .padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp), tag = "aie-add-service")
    } else {
        for (profile in services) SettingsPageRow(profile.name, "aie-service-row-" + profile.id,
            { onOpen(profile.id) }, AiEditCopy.status(profile),
            mark = if (profile.id == defaultId) { { DefaultMark() } } else null)
        for (item in unavailable) SettingsPageRow(item.name, "aie-unavailable-" + item.id,
            { onOpen(item.id) }, AiEditCopy.UNAVAILABLE)
        SettingsActionRow("Add service", "aie-add-service", onAdd)
    }
    SettingsGroup("Privacy", "aie-privacy") {
        SettingsSwitchRow("Keep location in photos you send", "aie-keep-location", keepLocation, onKeepLocation,
            if (keepLocation) "The service also gets the location and other details in the photo."
            else "The photo goes without its location and other details.")
        SettingsPageRow("What is sent", "aie-what-is-sent", onWhatIsSent)
    }
}

/** Lapis marks the service that edits unless another one is chosen. */
@Composable
private fun DefaultMark() = Text("Default", Modifier.testTag("aie-default-badge"),
    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)

/** The same words as the question before the first edit; agreeing here answers that question. */
@Composable
private fun SentPage(acknowledged: Boolean, onBack: () -> Unit, onAcknowledge: () -> Unit) =
    ServicesPaper("What is sent", onBack, "aie-sent") {
        SettingsText(AiEditStateCopy.FIRST_USE_TEXT, "aie-sent-words")
        if (!acknowledged) AtlasQuietAction("I understand", onAcknowledge, Modifier.fillMaxWidth()
            .padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp), tag = "aie-consent-acknowledge")
    }

@Composable
private fun AddServicePage(
    registry: ProviderRegistry,
    onBack: () -> Unit,
    onPick: (ProviderPreset) -> Unit
) {
    val (advanced, hosted) = registry.offeredPresets().partition { it.advanced }
    ServicesPaper("Add service", onBack, "aie-add") {
        for (preset in hosted) PresetRow(preset, onPick)
        if (advanced.isNotEmpty()) SettingsGroup("Advanced", "aie-add-advanced") {
            for (preset in advanced) PresetRow(preset, onPick)
        }
    }
}

@Composable
private fun PresetRow(preset: ProviderPreset, onPick: (ProviderPreset) -> Unit) = SettingsPageRow(
    preset.title, "aie-preset-" + preset.kind.name, { onPick(preset) }, preset.summary)

/** What an edit costs, and where the service gives out its keys. */
@Composable
private fun GetKeyRow(preset: ProviderPreset, service: String) {
    val context = LocalContext.current
    val cost = AiEditCopy.costLine(preset, service)
    val url = preset.getKeyUrl ?: return SettingsNote(cost, "aie-cost-line")
    SettingsActionRow("Get a key", "aie-get-key", {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (failure: ActivityNotFoundException) {
            Log.w(TAG, "Get a key: no app opens the page of ${preset.kind}", failure)
        }
    }, cost)
}

@Composable
private fun SaveButton(checking: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = !checking,
        modifier = Modifier.fillMaxWidth().padding(AtlasSpace.Gutter).heightIn(min = AtlasSpace.MinimumTarget)
            .testTag("aie-save"),
        shape = RoundedCornerShape(AtlasTokens.Radii.Slab),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) {
        if (checking) CircularProgressIndicator(Modifier.size(20.dp).testTag("aie-checking"),
            strokeWidth = 2.dp)
        else Text("Save", style = MaterialTheme.typography.labelLarge)
    }
}

/** A field as wide as the rows. */
private val Field = Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 4.dp)

@Composable
private fun KeyField(state: TextFieldState, service: String, error: String?, enabled: Boolean) {
    OutlinedSecureTextField(
        state = state,
        modifier = Field.testTag("aie-key-field").semantics { contentDescription = "Key for $service" },
        enabled = enabled,
        placeholder = { Text("Paste your key") },
        isError = error != null,
        supportingText = if (error == null) null else {
            { Text(error, Modifier.testTag("aie-key-message")) }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false)
    )
}

/**
 * Wireframe 3 for a hosted preset (one secure field, Save above the keyboard), and the
 * Advanced form for a custom ATLAS-protocol server. Save checks the key first: a rejected
 * key saves nothing; "couldn't check" keeps the key as "Not checked yet".
 * [onSaved] gets the new id and, when the user must see the outcome, its message.
 */
@Composable
private fun NewServicePage(
    preset: ProviderPreset,
    store: ProviderSettingsStore,
    vault: ProviderCredentialVault,
    onBack: () -> Unit,
    onSaved: (String, String?) -> Unit
) {
    val checker = LocalKeyCheck.current
    val scope = rememberCoroutineScope()
    val custom = preset.kind == ProviderKind.ATLAS_PROTOCOL
    val runpod = preset.kind == ProviderKind.RUNPOD
    // Not rememberSaveable: a key must never reach saved-instance state.
    val keyState = remember { TextFieldState() }
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var endpointId by rememberSaveable { mutableStateOf("") }
    var authType by rememberSaveable { mutableStateOf(ProviderAuthType.BEARER) }
    var headerName by rememberSaveable { mutableStateOf("X-Atlas-Token") }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val service = if (custom) name.trim().ifBlank { preset.title } else preset.title

    fun save() {
        error = null
        val needsKey = !custom || authType != ProviderAuthType.NONE
        val resolvedBaseUrl = when {
            custom -> url.trim()
            runpod -> {
                val base = RunPodWire.baseUrl(endpointId.trim())
                if (base == null) {
                    error = "Check the Endpoint ID."
                    return
                }
                base
            }
            else -> requireNotNull(preset.baseUrl)
        }
        val key = if (needsKey) ProviderKeyChecker.normalizeKey(keyState.text.toString()) else null
        if (needsKey && key == null) {
            error = "This key was not accepted"
            return
        }
        val profile = ProviderProfile(
            id = UUID.randomUUID().toString(),
            name = if (custom) name.trim() else preset.title,
            baseUrl = resolvedBaseUrl,
            authType = if (custom) authType else preset.authType,
            headerName = if (custom) headerName.trim() else preset.headerName,
            kind = preset.kind,
            modelId = preset.models.firstOrNull()?.id
        )
        if (!ProviderSettingsStore.valid(profile)) {
            error = "Check the name, server address and header name."
            return
        }
        checking = true
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                try { checker.check(profile, key, preset.keyCheck) }
                catch (_: Exception) { KeyCheckOutcome.NOT_RESPONDING }
            }
            if (outcome == KeyCheckOutcome.REJECTED) {
                checking = false
                error = AiEditCopy.outcome(outcome, service, preset.kind)
                return@launch
            }
            val saved = withContext(Dispatchers.IO) {
                try {
                    if (key != null) vault.put(profile.id, key)
                    try { store.save(profile.copy(keyStatus = outcome.toStatus())) }
                    catch (failure: Exception) { vault.delete(profile.id); throw failure }
                    if (store.defaultProviderId() == null) store.setDefault(profile.id)
                    true
                } catch (_: Exception) { false }
            }
            checking = false
            if (!saved) {
                error = "Couldn't save. Try again."
                return@launch
            }
            keyState.clearText()
            val showOutcome = outcome == KeyCheckOutcome.NO_CONNECTION ||
                outcome == KeyCheckOutcome.NOT_RESPONDING ||
                (runpod && outcome == KeyCheckOutcome.WORKS)
            onSaved(profile.id, if (showOutcome) AiEditCopy.outcome(outcome, service, preset.kind) else null)
        }
    }

    ServicesPaper(preset.title, onBack, "aie-new", foot = { SaveButton(checking, ::save) }) {
        SettingsText(AiEditCopy.privacyLine(service), "aie-privacy-line")
        if (runpod) OutlinedTextField(endpointId, { endpointId = it },
            modifier = Field.testTag("aie-runpod-endpoint-id"), singleLine = true,
            enabled = !checking, label = { Text("Endpoint ID") },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
        if (custom) {
            OutlinedTextField(name, { name = it }, modifier = Field.testTag("aie-custom-name"),
                singleLine = true, enabled = !checking, label = { Text("Name") })
            OutlinedTextField(url, { url = it }, modifier = Field.testTag("aie-custom-url"),
                singleLine = true, enabled = !checking, label = { Text("Address") },
                supportingText = { Text("Starts with https:// and ends with /") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
            SettingsGroup("Key", "aie-custom-auth") {
                for (type in ProviderAuthType.CUSTOM_SERVER) SettingsPickRow(when (type) {
                    ProviderAuthType.NONE -> "No key"
                    ProviderAuthType.BEARER -> "Bearer key"
                    ProviderAuthType.CUSTOM_HEADER -> "Key in header"
                    ProviderAuthType.KEY_SCHEME -> "fal key"
                }, "aie-custom-auth-" + type.name, type == authType, { authType = type }, enabled = !checking)
            }
            if (authType == ProviderAuthType.CUSTOM_HEADER) OutlinedTextField(headerName, { headerName = it },
                modifier = Field.testTag("aie-custom-header"), singleLine = true, enabled = !checking,
                label = { Text("Header name") })
        }
        if (!custom || authType != ProviderAuthType.NONE) KeyField(keyState, service, error, enabled = !checking)
        else error?.let { SettingsNote(it, "aie-key-message", problem = true) }
        if (!custom) GetKeyRow(preset, service)
    }
}

/**
 * Change key (#1472, brief rev 1): the Add form's secure field for one saved service. It starts
 * blank (the old key is never read back or shown). Save checks the candidate with the preset's
 * own rule first; a refused, rejected or cancelled candidate writes nothing, so the old key and
 * its status stay. Once the check passes, [ProviderSettingsStore.replaceKey] commits the key and
 * the new status (never the old key's result). Back during the check cancels it before any
 * write; during the commit itself Back waits until it ends (see `committing`).
 */
@Composable
private fun ChangeKeyPage(
    profile: ProviderProfile,
    preset: ProviderPreset,
    store: ProviderSettingsStore,
    vault: ProviderCredentialVault,
    onBack: () -> Unit,
    isOpen: () -> Boolean,
    onCommitting: (Boolean) -> Unit,
    onChanged: (String) -> Unit
) {
    val checker = LocalKeyCheck.current
    val scope = rememberCoroutineScope()
    // Not rememberSaveable: a key must never reach saved-instance state.
    val keyState = remember { TextFieldState() }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }

    fun save() {
        if (checking) return
        error = null
        val key = ProviderKeyChecker.normalizeKey(keyState.text.toString())
        if (key == null) {
            error = "This key was not accepted"
            return
        }
        checking = true
        scope.launch {
            // The latest stored copy, so a model chosen meanwhile is kept.
            val current = store.profiles().firstOrNull { it.id == profile.id } ?: profile
            val outcome = withContext(Dispatchers.IO) {
                try { checker.check(current, key, preset.keyCheck) }
                catch (failure: Exception) {
                    Log.w(TAG, "Change key: check failed for ${current.kind} service " +
                        current.id, failure)
                    KeyCheckOutcome.NOT_RESPONDING
                }
            }
            if (outcome == KeyCheckOutcome.REJECTED) {
                checking = false
                error = AiEditCopy.outcome(outcome, current.name, current.kind)
                return@launch
            }
            // Back during the check: the page may not have left composition yet, so check on the
            // main thread (where Back also runs) and write nothing if it was left.
            if (!isOpen()) {
                checking = false
                return@launch
            }
            // From here the change commits to the end; Back waits for it (no half-written state).
            onCommitting(true)
            withContext(NonCancellable) {
                var keyCommitted = false
                val failure = try { withContext(Dispatchers.IO) {
                    try {
                        store.replaceKey(current.id, outcome.toStatus()) {
                            vault.put(current.id, key)
                            keyCommitted = true
                        }
                        null
                    } catch (failure: Exception) {
                        Log.w(TAG, "Change key: save failed for ${current.kind} service " +
                            "${current.id} keyCommitted=$keyCommitted", failure)
                        failure
                    }
                } } finally { onCommitting(false) }
                checking = false
                when {
                    failure == null -> {
                        keyState.clearText()
                        onChanged(AiEditCopy.outcome(outcome, current.name, current.kind))
                    }
                    // The new key is stored; its result could not be: say so, never "works".
                    keyCommitted -> {
                        keyState.clearText()
                        onChanged(AiEditCopy.KEY_CHANGED_STATUS_NOT_SAVED)
                    }
                    else -> error = "Couldn't save. Your old key is still saved. Try again."
                }
                Unit
            }
        }
    }

    ServicesPaper("Change key", onBack, "aie-change-key-list", Modifier.testTag("aie-change-key-form"),
        foot = { SaveButton(checking, ::save) }) {
        SettingsText(profile.name, "aie-change-key-service")
        KeyField(keyState, profile.name, error, enabled = !checking)
        if (profile.kind != ProviderKind.ATLAS_PROTOCOL) GetKeyRow(preset, profile.name)
    }
}

private const val TAG = "AtlasAiEditSettings"
private const val WORKFLOW_SAVED = "Workflow saved"

/** An existing service: "Key saved ••••" (never the key), Change key, Check key, Make default, Remove. */
@Composable
private fun ServicePage(
    profile: ProviderProfile,
    preset: ProviderPreset,
    isDefault: Boolean,
    message: String?,
    store: ProviderSettingsStore,
    vault: ProviderCredentialVault,
    onBack: () -> Unit,
    onChanged: () -> Unit,
    onMessage: (String) -> Unit,
    onChangeKey: () -> Unit,
    onRemove: (String?) -> Unit,
    eligible: (ProviderProfile) -> Boolean
) {
    val checker = LocalKeyCheck.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var customWorkflowText by remember(profile.id) {
        mutableStateOf(if (profile.kind == ProviderKind.RUNPOD) store.customWorkflow(profile.id) ?: "" else "")
    }
    var workflowStatus by remember(profile.id) { mutableStateOf<String?>(null) }
    val rule = preset.keyCheck

    ServicesPaper(profile.name, onBack, "aie-service") {
        SettingsText(AiEditCopy.privacyLine(profile.name), "aie-privacy-line")
        SettingsGroup("Key", "aie-service-key") {
            if (profile.kind == ProviderKind.RUNPOD) RunPodWire.endpointFromBase(profile.baseUrl)?.let {
                SettingsMetricRow("Endpoint ID", it, "aie-runpod-endpoint-saved")
            }
            SettingsMetricRow(if (profile.authType == ProviderAuthType.NONE) "No key needed"
                else "Key saved ••••", message ?: AiEditCopy.status(profile), "aie-key-saved")
            if (rule != null) SettingsActionRow(if (checking) "Checking…" else "Check key", "aie-check-key",
                onClick = if (checking) null else ({
                    checking = true
                    scope.launch {
                        val outcome = withContext(Dispatchers.IO) {
                            try { checker.check(profile, vault.get(profile.id), rule) }
                            catch (failure: Exception) {
                                Log.w(TAG, "Check key: check failed for ${profile.kind} service ${profile.id}", failure)
                                KeyCheckOutcome.NOT_RESPONDING
                            }
                        }
                        withContext(Dispatchers.IO) {
                            store.setKeyStatus(profile.id, outcome.toStatus())
                        }
                        checking = false
                        onMessage(AiEditCopy.outcome(outcome, profile.name, profile.kind))
                        onChanged()
                    }
                }))
            // #1472: replace the key in place. Not while "Check key" runs on the old key.
            if (profile.authType != ProviderAuthType.NONE) SettingsPageRow("Change key", "aie-change-key",
                onChangeKey, enabled = !checking)
            if (profile.kind != ProviderKind.ATLAS_PROTOCOL) GetKeyRow(preset, profile.name)
        }
        if (preset.models.size > 1) SettingsGroup("Model", "aie-models") {
            val selected = profile.modelId ?: preset.models.first().id
            for (model in preset.models) SettingsPickRow(model.label, "aie-model-" + model.id, model.id == selected, {
                store.save(profile.copy(modelId = model.id)); onChanged()
            })
            if (profile.kind == ProviderKind.RUNPOD && selected == RunPodWorkflowCatalog.CUSTOM_WORKFLOW.id) {
                OutlinedTextField(
                    value = customWorkflowText,
                    onValueChange = { customWorkflowText = it; workflowStatus = null },
                    modifier = Field.testTag("aie-runpod-custom-workflow"),
                    minLines = 3, maxLines = 8,
                    label = { Text("ComfyUI API JSON") },
                    supportingText = { Text("With {{image}} and {{prompt}}") },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false)
                )
                workflowStatus?.let {
                    SettingsNote(it, "aie-runpod-custom-workflow-status", problem = it != WORKFLOW_SAVED)
                }
                AtlasQuietAction("Save workflow", {
                    val problem = RunPodWire.validateWorkflowTemplate(customWorkflowText.trim())
                    if (problem != null) {
                        workflowStatus = problem
                    } else {
                        try {
                            store.saveCustomWorkflow(profile.id, customWorkflowText.trim())
                            workflowStatus = WORKFLOW_SAVED
                            onChanged()
                        } catch (failure: Exception) {
                            Log.w(TAG, "Save workflow failed for service ${profile.id}", failure)
                            workflowStatus = failure.message ?: "Couldn't save workflow. $failure"
                        }
                    }
                }, Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp),
                    tag = "aie-runpod-save-workflow")
            }
        }
        SettingsGroup("This service", "aie-service-this") {
            SettingsActionRow(if (isDefault) "Default service" else "Make default", "aie-make-default",
                if (isDefault) null else ({ store.setDefault(profile.id); onChanged() }))
            SettingsActionRow("Remove", "aie-remove", { confirmRemove = true })
        }
    }
    if (confirmRemove) RemoveDialog(profile.name, onDismiss = { confirmRemove = false }) {
        confirmRemove = false
        val next = store.delete(profile.id, eligible)
        onRemove(next?.name)
    }
}

@Composable
private fun UnavailablePage(
    id: String,
    name: String,
    store: ProviderSettingsStore,
    onBack: () -> Unit,
    onRemove: (String?) -> Unit,
    eligible: (ProviderProfile) -> Boolean
) {
    var confirmRemove by remember { mutableStateOf(false) }
    ServicesPaper(name, onBack, "aie-unavailable") {
        SettingsText("${AiEditCopy.UNAVAILABLE}. It is kept on this phone and never used. " +
            "Remove it, or update Atlas to use it again.", "aie-unavailable-words")
        SettingsActionRow("Remove", "aie-remove", { confirmRemove = true })
    }
    if (confirmRemove) RemoveDialog(name, onDismiss = { confirmRemove = false }) {
        confirmRemove = false
        onRemove(store.delete(id, eligible)?.name)
    }
}

@Composable
private fun RemoveDialog(service: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AtlasConfirm(
    question = "Remove $service?",
    consequence = "Its key is deleted from this phone.",
    actionLabel = "Remove",
    onConfirm = onConfirm, onDismiss = onDismiss, confirmTag = "aie-remove-confirm")
