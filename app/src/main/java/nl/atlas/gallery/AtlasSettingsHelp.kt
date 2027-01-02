package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.usageupload.UsageSharing

/** ONE-6A (#1806): the one short paragraph that replaces the People explainer lines. */
internal const val HOW_PEOPLE_WORKS =
    "Atlas finds faces on this phone and suggests groups of the same face. " +
        "It never recognises or names anyone: a group only gets a name when you give it one."

/** ONE-4 (#1213): everything that is for finding a fault, behind one row of Settings → About. */
@Composable
internal fun SettingsHelpPage(
    state: AtlasSettingsState,
    usageEnabled: Boolean?, usageHasData: Boolean, onUsageEnabled: (Boolean) -> Unit,
    onExportUsage: () -> UsageExportFile.Result, onClearUsage: () -> Unit, sharing: UsageSharing?,
    hasPeopleNumbers: Boolean, hasPhotoDetails: Boolean, message: (String) -> Unit
) = SettingsPage("Help and diagnostics", state::back, "atlas-settings-help-screen",
    headline = AtlasHeadline.Page, scroll = state.helpScroll) {
    SettingsGroup("Diagnostics", "atlas-settings-help-diagnostics") {
        SettingsPageRow("Report a problem", "atlas-settings-report", { state.open(SettingsPlace.REPORT) })
        SettingsPageRow("Last crash", "atlas-settings-last-crash", { state.open(SettingsPlace.LAST_CRASH) })
        SettingsPageRow("Speed", "atlas-settings-speed", { state.open(SettingsPlace.SPEED) })
    }
    if (usageEnabled != null) SettingsGroup("Usage", "atlas-settings-help-usage") {
        // USAGE-0 (#173): off by default. Daily counts and timings, closed IDs only.
        SettingsSwitchRow("Record usage", "atlas-settings-usage-record", usageEnabled, onUsageEnabled,
            "Daily counts, timings and scan speed. No photos, names or places.")
        SettingsActionRow("Export usage", "atlas-settings-usage-export", {
            when (onExportUsage()) {
                UsageExportFile.Result.WRITE_FAILED -> message("Couldn’t prepare usage file. Try again.")
                UsageExportFile.Result.SHARE_FAILED -> message("Couldn’t open sharing. Try again.")
                UsageExportFile.Result.NOTHING_RECORDED -> message("Nothing recorded yet")
                UsageExportFile.Result.SHEET_OPENED -> Unit
            }
        }.takeIf { usageHasData }, if (usageHasData) null else "Nothing recorded yet")
        SettingsActionRow("Clear usage", "atlas-settings-usage-clear", {
            onClearUsage()
            message("Usage cleared")
        }.takeIf { usageHasData })
        if (sharing != null) {
            UsageUploadRows(sharing, onTurnedOn = { if (!usageEnabled) onUsageEnabled(true) },
                onKey = { state.open(SettingsPlace.UPLOAD_KEY) })
            OwnTraceRows(sharing)
        }
    }
    if (hasPeopleNumbers || hasPhotoDetails) SettingsGroup("People", "atlas-settings-help-people") {
        if (hasPeopleNumbers) SettingsPageRow("People numbers", "atlas-people-numbers-open",
            { state.open(SettingsPlace.PEOPLE_NUMBERS) })
        if (hasPhotoDetails) SettingsPageRow("Missing photo details", "atlas-people-details",
            { state.open(SettingsPlace.MISSING_DETAILS) })
    }
    // ONE-6A (#1806, ONE_ATLAS §6): how People works is told once, here, instead of as
    // explainer lines on People and New faces to name.
    SettingsGroup("How People works", "atlas-settings-how-people-works") {
        SettingsText(HOW_PEOPLE_WORKS, "atlas-settings-how-people-works-text")
    }
}

/** The report is made when the page opens; it leaves the phone only through Copy or Share. */
@Composable
internal fun SettingsReportPage(onBack: () -> Unit, onDiagnostics: () -> Unit,
                                onRead: suspend () -> String, onCopy: (String) -> Unit, onShare: (String) -> Unit) {
    var report by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        report = null
        failure = null
        try {
            report = onRead()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = error.stackTraceToString().trim()
        }
    }
    SettingsPage("Report a problem", onBack, "atlas-settings-report-screen") {
        SettingsPageRow("Diagnostic status", "atlas-settings-diagnostics", onDiagnostics)
        SettingsGroup("Aggregate diagnostics", "atlas-settings-export-diagnostics") {
            val ready = report
            val problem = failure
            // Copy and Share stand above the text, which is many screens long.
            if (ready != null) {
                SettingsActionRow("Copy", "atlas-settings-export-diagnostics-copy", { onCopy(ready) })
                SettingsActionRow("Share text file", "atlas-settings-export-diagnostics-share", { onShare(ready) })
            }
            if (problem != null) {
                SettingsActionRow("Try again", "atlas-settings-export-diagnostics-retry", { attempt++ })
                SettingsNote("Could not prepare diagnostics\n$problem",
                    "atlas-settings-export-diagnostics-text", problem = true)
            } else SettingsNote(ready ?: "Preparing aggregate diagnostics…",
                "atlas-settings-export-diagnostics-text")
        }
    }
}

/** Read only when someone opens the page; never uploaded by itself. */
@Composable
internal fun SettingsLastCrashPage(onBack: () -> Unit, onRead: () -> String?,
                                   onCopy: (String) -> Unit, onShare: (String) -> Unit) {
    val last = remember { onRead() }
    SettingsPage("Last crash", onBack, "atlas-settings-last-crash-screen") {
        if (last == null) SettingsText("No crash recorded yet", "atlas-settings-last-crash-text")
        else {
            SettingsActionRow("Copy", "atlas-settings-last-crash-copy", { onCopy(last) })
            SettingsActionRow("Share", "atlas-settings-last-crash-share", { onShare(last) })
            SettingsNote(last, "atlas-settings-last-crash-text")
        }
    }
}

@Composable
internal fun SettingsSpeedPage(
    onBack: () -> Unit, performance: PerformanceAggregates,
    onRunSpeedTest: (suspend (progress: (Int, Int, String) -> Unit, stop: () -> Boolean) -> String)?,
    onCopySpeedTest: (String) -> Unit
) {
    // Aggregate is not Compose state: read once when the page opens, after its latest
    // preview and heap samples have been forwarded. No polling, no MediaStore query.
    var readVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        PerformanceSession.updateViewer()
        PerformanceSession.sampleHeap()
        readVersion++
    }
    SettingsPage("Speed", onBack, "atlas-settings-speed-screen") {
        if (onRunSpeedTest != null) SpeedTestRows(onRunSpeedTest, onCopySpeedTest)
        SettingsGroup("Performance", "atlas-settings-performance") {
            remember(readVersion) { PerformanceReport.overview(performance) }.forEach { PerformanceRow(it) }
        }
        SettingsGroup("Action details", "atlas-perf-actions-heading") {
            remember(readVersion) {
                PerformanceReport.actions(performance) + PerformanceReport.swap(performance) +
                    PerformanceReport.gridScroll(performance)
            }.forEach { PerformanceRow(it) }
        }
    }
}

@Composable
private fun PerformanceRow(row: PerformanceReport.Row) = SettingsMetricRow(row.label, row.value, row.tag)

/** The run lives in [SpeedTestSession] (foreground SpeedTestWorker): leaving Settings or Atlas does not stop it. */
@Composable
private fun SpeedTestRows(
    onRun: suspend (progress: (Int, Int, String) -> Unit, stop: () -> Boolean) -> String,
    onCopy: (String) -> Unit
) {
    val speed by SpeedTestSession.state.collectAsState()
    val lastTestTime = speed.completedAtMs?.let { time ->
        "Last speed test, " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(time))
    }
    val running = speed.running
    SettingsActionRow("Run speed test", "atlas-settings-speed-test",
        onClick = if (running) null else ({ SpeedTestSession.start(onRun) }),
        valueMaxLines = Int.MAX_VALUE,
        value = speed.progress ?: if (speed.report != null) lastTestTime ?: "Speed test complete"
            else "Keep Atlas open while it scrolls through photos first. Large libraries take longer.")
    if (running) {
        LinearProgressIndicator(Modifier.fillMaxWidth()
            .padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp)
            .testTag("atlas-settings-speed-test-progress"))
        SettingsActionRow(if (speed.stopping) "Stopping…" else "Stop", "atlas-settings-speed-test-cancel",
            { SpeedTestSession.requestStop() }.takeIf { !speed.stopping })
        if (speed.notificationDenied) SettingsNote(
            "Notifications are off. Allow notifications so the speed test can stay active in the background.",
            "atlas-settings-speed-test-notification-denied")
    }
    speed.failed?.let {
        SettingsNote("Speed test stopped: $it", "atlas-settings-speed-test-failed", problem = true)
    }
    speed.report?.let { report ->
        SettingsActionRow("Copy result", "atlas-settings-speed-test-copy", { onCopy(report) })
        SettingsNote(report, "atlas-settings-speed-test-report")
    }
}
