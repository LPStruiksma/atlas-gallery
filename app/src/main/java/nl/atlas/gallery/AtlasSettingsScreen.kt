package nl.atlas.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch
import nl.atlas.gallery.featureaiedit.settings.AiEditSettingsPage
import nl.atlas.gallery.featureaiedit.settings.ProviderSettingsStore
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasViewChoice
import nl.atlas.gallery.featuredesign.AtlasViewSection
import nl.atlas.gallery.featuredesign.AtlasViewSheet
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState

/**
 * ONE-4 (#1213, ONE_ATLAS §6): Settings and its pages. Six groups in the order a person thinks of
 * them, four kinds of row ([SettingsPageRow], [SettingsSwitchRow], [SettingsChoiceRow],
 * [SettingsActionRow]); what is only for finding a fault is on Help and diagnostics.
 *
 * It owns no scan, photo or people data; what it changes goes through the same handlers of
 * MainActivity, or the same small store, as elsewhere in the app. A null handler or value takes
 * its row away.
 */
@Composable
internal fun AtlasSettingsScreen(
    scan: FaceDiscoveryUiState?,
    onPauseScan: (() -> Unit)?,
    onResumeScan: (() -> Unit)?,
    visualIndexOn: Boolean?,
    versionName: String,
    onVisualIndex: (Boolean) -> Unit,
    onDiagnostics: () -> Unit,
    state: AtlasSettingsState = rememberAtlasSettingsState(),
    /** Leaves Settings: the arrow of the first page. Android's Back there is the host's. */
    onClose: () -> Unit = {},
    /** System bars the host already keeps clear, so a page does not do it a second time. */
    hostPadding: PaddingValues = PaddingValues(),
    // Library
    photoAccess: String? = null,
    onPhotoAccess: () -> Unit = {},
    /** INSIGHT-1 (#587): opens Library insights. */
    onLibraryInsights: (() -> Unit)? = null,
    onHidden: (() -> Unit)? = null,
    // People and search
    onStartScan: (() -> Unit)? = null,
    scanLoading: Boolean = false,
    scanHasSavedOptIn: Boolean = false,
    scanPhotoAccess: Boolean = true,
    visualStatus: VisualIndexStatus? = null,
    onDeleteVisualIndex: () -> Unit = {},
    onScanNow: (() -> Unit)? = null,
    /** LIFE-2 (#1794): active user-initiated foreground Scan now state and Stop callback. */
    manualScanActive: Boolean = false,
    manualScanStopping: Boolean = false,
    manualScanProgress: String? = null,
    manualNotificationDenied: Boolean = false,
    /** Why the last Scan now could not run in the foreground, as Android said it. */
    manualScanError: String? = null,
    onStopManualScan: (() -> Unit)? = null,
    onExportNames: () -> Unit = {},
    onImportNames: () -> Unit = {},
    // Viewing
    /** The same dates switch as in the View sheet of Pictures. */
    showDates: Boolean? = null,
    onShowDates: (Boolean) -> Unit = {},
    onResetTips: () -> Unit = {},
    // Editing
    swapPerson: SwapPersonSetup? = null,
    // Search
    /** FIND-3a (#182): "Save recent searches" switch; null hides the Search group. */
    searchHistoryOn: Boolean? = null,
    onSearchHistoryOn: (Boolean) -> Unit = {},
    onClearSearchHistory: () -> Unit = {},
    // About, Help and diagnostics
    /** #675: release notes bundled by the signed release job; null in debug builds. */
    changelog: AtlasChangelog? = LocalContext.current.let { c -> remember(c) { AtlasChangelog.load(c) } },
    peopleNumbers: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    photoDetails: PhotoDetailsContent? = null,
    onReadLastCrash: () -> String? = { null },
    onCopyLastCrash: (String) -> Unit = {},
    onShareLastCrash: (String) -> Unit = {},
    onReadDiagnostics: suspend () -> String = { "ATLAS diagnostics unavailable" },
    onCopyDiagnostics: (String) -> Unit = {},
    onShareDiagnostics: (String) -> Unit = {},
    performance: PerformanceAggregates = PerformanceSession.aggregate,
    /** BENCH-PHONE-0: runs the speed test (progress: step, steps, label) and returns the report; null hides the row. */
    onRunSpeedTest: (suspend (progress: (Int, Int, String) -> Unit, stop: () -> Boolean) -> String)? = null,
    onCopySpeedTest: (String) -> Unit = {},
    /** USAGE-0 (#173): null hides the usage rows (previews and old call sites). */
    usageEnabled: Boolean? = null,
    usageHasData: Boolean = false,
    onUsageEnabled: (Boolean) -> Unit = {},
    onExportUsage: () -> UsageExportFile.Result = { UsageExportFile.Result.NOTHING_RECORDED },
    onClearUsage: () -> Unit = {},
    /** USAGE-2 (#2160): daily upload and own-process trace; null hides both. */
    usageSharing: nl.atlas.gallery.usageupload.UsageSharing? = null
) {
    KeepScreenOnForSpeedTest()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun message(text: String) {
        scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(text) }
    }
    BackHandler(enabled = state.place != SettingsPlace.MAIN, onBack = state::back)
    Box(Modifier.fillMaxSize().consumeWindowInsets(hostPadding)) {
        when (state.place) {
            SettingsPlace.MAIN -> SettingsPage("Settings", onClose, "atlas-settings-screen",
                headline = AtlasHeadline.Page, scroll = state.mainScroll,
                backDescription = "Close Settings") {
                LibraryRows(photoAccess, onPhotoAccess, onLibraryInsights, onHidden)
                SettingsGroup("People and search", "atlas-library-people-tools") {
                    FaceGroupingRow(scan, scanLoading, scanHasSavedOptIn, scanPhotoAccess,
                        onStartScan, onPauseScan, onResumeScan)
                    VisualSearchRows(visualIndexOn, visualStatus, scan?.phase, scanLoading,
                        scanPhotoAccess, onVisualIndex, onDeleteVisualIndex)
                    ScanNowRows(onScanNow, manualScanActive, manualScanStopping, manualScanProgress,
                        manualNotificationDenied, manualScanError, onStopManualScan)
                    SettingsPageRow("Back up names", "atlas-settings-backup-names",
                        { state.open(SettingsPlace.BACK_UP_NAMES) })
                }
                SettingsGroup("Viewing", "atlas-settings-display") {
                    ThemeRow()
                    if (showDates != null) SettingsSwitchRow("Show dates in Pictures",
                        "atlas-settings-show-dates", showDates, onShowDates)
                    VideoAutoplayRow()
                    SettingsPageRow("Gestures", "atlas-settings-gestures",
                        { state.open(SettingsPlace.GESTURES) })
                }
                SettingsGroup("Editing", "atlas-settings-ai-edit") {
                    // #430: the second line is the status (the default service), not a description.
                    val context = LocalContext.current
                    val service = remember(context) { ProviderSettingsStore(context).defaultProvider()?.name }
                    SettingsPageRow("AI edit services", "atlas-settings-ai-edit-open",
                        { state.open(SettingsPlace.AI_EDIT) }, service ?: "Not set up")
                    SwapPersonRow(swapPerson) { state.open(SettingsPlace.SWAP_PERSON) }
                }
                if (searchHistoryOn != null) SettingsGroup("Search", "atlas-settings-search") {
                    // Off stops saving and clears every scope (Undo on the snackbar).
                    SettingsSwitchRow("Save recent searches", "atlas-settings-search-history",
                        searchHistoryOn, onSearchHistoryOn, "Recent searches stay on this phone.")
                    SettingsActionRow("Clear recent searches", "atlas-settings-search-history-clear",
                        onClearSearchHistory)
                }
                SettingsGroup("About", "atlas-settings-about") {
                    SettingsPageRow("What's new", "atlas-settings-whats-new",
                        { state.open(SettingsPlace.WHATS_NEW) }, whatsNewRowValue(changelog, versionName))
                    SettingsPageRow("Help and diagnostics", "atlas-settings-help",
                        { state.open(SettingsPlace.HELP) })
                }
            }
            SettingsPlace.BACK_UP_NAMES -> SettingsPage("Back up names", state::back,
                "atlas-settings-backup-screen") {
                SettingsActionRow("Save to a file", "atlas-people-names-export", onExportNames)
                SettingsActionRow("Restore from a file", "atlas-people-names-import", onImportNames)
            }
            SettingsPlace.GESTURES -> AtlasGesturesScreen(state::back, onResetTips)
            SettingsPlace.AI_EDIT -> AiEditSettingsPage(state::back)
            SettingsPlace.SWAP_PERSON -> SwapPersonSettingsPage(swapPerson, state::back)
            SettingsPlace.WHATS_NEW -> AtlasWhatsNewScreen(changelog, versionName, state::back)
            SettingsPlace.HELP -> SettingsHelpPage(state, usageEnabled, usageHasData,
                onUsageEnabled, onExportUsage, onClearUsage, usageSharing,
                hasPeopleNumbers = peopleNumbers != null, hasPhotoDetails = photoDetails != null, ::message)
            SettingsPlace.REPORT -> SettingsReportPage(state::back, onDiagnostics, onReadDiagnostics,
                onCopyDiagnostics, onShareDiagnostics)
            SettingsPlace.LAST_CRASH -> SettingsLastCrashPage(state::back, onReadLastCrash,
                onCopyLastCrash, onShareLastCrash)
            SettingsPlace.SPEED -> SettingsSpeedPage(state::back, performance, onRunSpeedTest, onCopySpeedTest)
            SettingsPlace.UPLOAD_KEY -> UploadKeyPage(usageSharing, state::back,
                onTurnedOn = { if (usageEnabled == false) onUsageEnabled(true) })
            SettingsPlace.PEOPLE_NUMBERS -> peopleNumbers?.invoke(state::back)
            SettingsPlace.MISSING_DETAILS -> PhotoDetailsPage(photoDetails, state::back)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).testTag("atlas-settings-snackbar"))
    }
}

/** The run is a [SpeedTestSession] and goes on without Settings; Settings only keeps the screen on for it. */
@Composable
private fun KeepScreenOnForSpeedTest() {
    val speed by SpeedTestSession.state.collectAsState()
    val view = LocalView.current
    DisposableEffect(speed.running) {
        view.keepScreenOn = speed.running
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun LibraryRows(photoAccess: String?, onPhotoAccess: () -> Unit,
                        onLibraryInsights: (() -> Unit)?, onHidden: (() -> Unit)?) {
    // #1648: Android 12 and newer; null while the phone has no screen for it.
    val media = currentMediaManagement().takeIf { it.state != MediaManagementState.UNAVAILABLE }
    if (photoAccess == null && onLibraryInsights == null && onHidden == null && media == null) return
    SettingsGroup("Library", "atlas-settings-library") {
        if (photoAccess != null) SettingsPageRow("Photo access", "atlas-settings-photo-access",
            onPhotoAccess, photoAccess)
        if (onLibraryInsights != null) SettingsPageRow("Storage", "atlas-settings-library-insights",
            onLibraryInsights)
        if (onHidden != null) SettingsPageRow("Hidden albums and people", "atlas-settings-hidden", onHidden)
        if (media != null) {
            // A tap only opens Android's own screen for Atlas. The switch shows what Android says,
            // read again when Atlas is back in front, and never moves by itself.
            val context = LocalContext.current
            SettingsSwitchRow("Delete and move without asking each time", "atlas-settings-media-management",
                media.state == MediaManagementState.ON, { media.open(context) },
                "Android asks once. Deleted photos still go to the Trash.",
                media.problem?.let { "Android's screen did not open: $it" })
        }
    }
}

/** On starts or goes on, off pauses: names and groups that are there stay. */
@Composable
private fun FaceGroupingRow(
    scan: FaceDiscoveryUiState?, loading: Boolean, savedOptIn: Boolean, photoAccess: Boolean,
    onStart: (() -> Unit)?, onPause: (() -> Unit)?, onResume: (() -> Unit)?
) {
    val phase = scan?.phase
    val on = when (phase) {
        // The scanner drops the opt-in when it fails (PeopleDiscoveryHost.fail).
        FaceDiscoveryPhase.READY, FaceDiscoveryPhase.PAUSED, FaceDiscoveryPhase.FAILED -> false
        null, FaceDiscoveryPhase.UNAVAILABLE, FaceDiscoveryPhase.PERMISSION_REQUIRED -> savedOptIn
        else -> true
    }
    val change = when {
        loading || !photoAccess -> null
        phase == FaceDiscoveryPhase.READY || phase == FaceDiscoveryPhase.FAILED -> onStart
        phase == FaceDiscoveryPhase.PAUSED -> onResume
        phase?.groupingIsOn == true -> onPause
        else -> null
    }
    SettingsSwitchRow("Group faces into people", "atlas-settings-face-scanning", on,
        change?.let { act -> { _: Boolean -> act() } },
        faceScanSettingsValue(scan, loading, savedOptIn, photoAccess,
            LocalConfiguration.current.locales[0]))
}

/** VS-S1c: the search index is separate from the grouping, and off until someone turns it on. */
@Composable
private fun VisualSearchRows(
    on: Boolean?, status: VisualIndexStatus?, phase: FaceDiscoveryPhase?, loading: Boolean,
    photoAccess: Boolean, onChange: (Boolean) -> Unit, onDelete: () -> Unit
) {
    if (on == null) return
    SettingsSwitchRow("Search by what is in a photo", "atlas-people-visual-index", on,
        onChange.takeIf { status != null && (status.enabled || status.mayEnable) },
        visualIndexStatusText(on, status, phase, loading, photoAccess,
            LocalConfiguration.current.locales[0]))
    if (!on && status?.mayDelete == true) SettingsActionRow("Delete visual index",
        "atlas-visual-index-delete", onDelete)
}

@Composable
private fun ScanNowRows(
    onScanNow: (() -> Unit)?, active: Boolean, stopping: Boolean, progress: String?,
    notificationDenied: Boolean, error: String?, onStop: (() -> Unit)?
) {
    SettingsActionRow("Scan now", "atlas-settings-scan-now",
        onClick = if (active || stopping) null else onScanNow,
        value = when {
            stopping -> "Stopping face scan"
            active -> progress ?: "Preparing face scan"
            onScanNow == null -> "Needs photo access"
            else -> "Runs on battery too"
        },
        problem = error?.let(::scanNowProblem))
    if (active && !stopping && onStop != null) SettingsActionRow("Stop", "atlas-settings-scan-stop", onStop)
    if (active && notificationDenied) SettingsNote(
        "Notifications are off. Allow notifications so face scanning can stay active in the background.",
        "atlas-settings-scan-notification-denied")
}

/** Its first line; the whole record is in "Report a problem" ([captureAtlasDiagnostics]). */
internal fun scanNowProblem(error: String): String {
    val first = error.trim().lineSequence().first()
    return "Android did not let the scan go on in the background: $first" +
        if (first.length < error.trim().length) " (all of it is in Report a problem)" else ""
}

@Composable
private fun ThemeRow() {
    val preference = AtlasThemePreference.of(LocalContext.current)
    var choosing by rememberSaveable { mutableStateOf(false) }
    SettingsChoiceRow("Theme", "atlas-settings-theme", preference.choice.label) { choosing = true }
    if (choosing) AtlasViewSheet(themeSections(preference.choice) {
        preference.choose(it)
        choosing = false
    }, onDismiss = { choosing = false }, title = "Theme")
}

/** Tags: `atlas-theme-phone`, `atlas-theme-light`, `atlas-theme-dark`. */
internal fun themeSections(choice: AtlasTheme, onChoose: (AtlasTheme) -> Unit): List<AtlasViewSection> =
    listOf(AtlasViewSection(null, AtlasTheme.entries.map { theme ->
        AtlasViewChoice.Radio("atlas-theme-" + theme.name.lowercase(), theme.label,
            selected = theme == choice) { onChoose(theme) }
    }))

/** VIDEO-AUTO (#1652): the viewer reads it at each new video, so a change applies to the next one. */
@Composable
private fun VideoAutoplayRow() {
    val context = LocalContext.current
    var on by remember(context) { mutableStateOf(ViewerVideoAutoplay.isOn(context)) }
    SettingsSwitchRow("Play videos automatically", "atlas-settings-video-autoplay", on, { value ->
        on = value
        ViewerVideoAutoplay.setOn(context, value)
    })
}

/** What Android lets Atlas see, for the line under "Photo access". */
internal fun photoAccessWords(grant: GalleryMediaGrant): String = when {
    grant.images && grant.videos -> "All photos and videos"
    grant.selected -> "Selected photos and videos"
    grant.images -> "Photos, no videos"
    grant.videos -> "Videos, no photos"
    else -> "No access"
}
