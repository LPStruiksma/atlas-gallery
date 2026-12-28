package nl.atlas.gallery

import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import java.text.NumberFormat
import java.util.Locale

/**
 * #46: presentation only. All counts came from the grant-checked scanner
 * status; never infer a scan from an opt-in, a nonzero count or a stored row.
 */
internal fun peopleStatusLine(state: FaceDiscoveryUiState): String? {
    val label = when (state.phase) {
        FaceDiscoveryPhase.UNAVAILABLE, FaceDiscoveryPhase.READY -> null
        FaceDiscoveryPhase.QUEUED -> "Starting"
        FaceDiscoveryPhase.SCANNING -> "Finding people"
        FaceDiscoveryPhase.GROUPING -> "Grouping people"
        FaceDiscoveryPhase.PAUSED -> "Paused"
        FaceDiscoveryPhase.FINISHED, FaceDiscoveryPhase.REVIEW_AVAILABLE -> "Finished"
        FaceDiscoveryPhase.PERMISSION_REQUIRED -> "Permission required"
        FaceDiscoveryPhase.BATTERY_LOW -> "Battery low"
        FaceDiscoveryPhase.WAITING_FOR_CHARGER -> "Waiting for charger"
        FaceDiscoveryPhase.STORAGE_LOW -> "Storage low"
        FaceDiscoveryPhase.FAILED -> "Needs attention"
    } ?: return null
    val showCount = state.eligible > 0 && state.phase !in setOf(
        FaceDiscoveryPhase.PERMISSION_REQUIRED, FaceDiscoveryPhase.FAILED)
    return label + if (showCount) " · ${state.processed} of ${state.eligible}" else ""
}

/**
 * ONE-6A (#1806, ONE_ATLAS §6): the People page's one short scan line. Plain
 * words with at most one count and no middle dots (Quiet Frame), sized to
 * fit one line at 100% font: "Finding faces, 7.140 of 12.305", "Paused until
 * charging", "Up to date", "Grouping is off" (a separate Turn on button follows). A worker hold or foreground guard ([FaceDiscoveryUiState.statusNote])
 * wins, because it is the concrete reason the scan is not moving. Null where
 * the page has nothing true to say (no scanner, or not opted in with nobody
 * to show: the empty page carries its own button then).
 */
internal fun peopleScanLine(state: FaceDiscoveryUiState, locale: Locale = Locale.getDefault()): String? {
    state.statusNote?.let { return it }
    val numbers = NumberFormat.getIntegerInstance(locale)
    val count = if (state.eligible > 0)
        ", ${numbers.format(state.processed)} of ${numbers.format(state.eligible)}" else ""
    return when (state.phase) {
        FaceDiscoveryPhase.UNAVAILABLE -> null
        FaceDiscoveryPhase.READY -> PEOPLE_SCAN_OFF
        FaceDiscoveryPhase.QUEUED, FaceDiscoveryPhase.SCANNING -> "Finding faces$count"
        FaceDiscoveryPhase.GROUPING -> "Grouping faces"
        FaceDiscoveryPhase.PAUSED -> "Paused$count"
        FaceDiscoveryPhase.WAITING_FOR_CHARGER -> PEOPLE_SCAN_WAITING_FOR_CHARGER
        FaceDiscoveryPhase.BATTERY_LOW -> "Paused, battery low"
        FaceDiscoveryPhase.STORAGE_LOW -> "Paused, storage almost full"
        FaceDiscoveryPhase.FINISHED, FaceDiscoveryPhase.REVIEW_AVAILABLE -> "Up to date"
        FaceDiscoveryPhase.PERMISSION_REQUIRED -> "Needs photo access"
        FaceDiscoveryPhase.FAILED -> "Needs attention"
    }
}

/** The People scan line while grouping was never turned on; "Turn on" follows it. */
internal const val PEOPLE_SCAN_OFF = "Grouping is off"

/** The worker holds background scans for a charger (also the host's status note). */
internal const val PEOPLE_SCAN_WAITING_FOR_CHARGER = "Paused until charging"

/** The saved opt-in survives scope restoration; it never authorizes reading photos. */
internal fun faceScanSettingsValue(
    phase: FaceDiscoveryPhase?, loading: Boolean, savedOptIn: Boolean,
    photoAccess: Boolean = true
): String {
    if (!photoAccess && savedOptIn) return "Permission required"
    if (loading) return "Restoring…"
    return when (phase) {
        FaceDiscoveryPhase.SCANNING -> "Finding people · Pause"
        FaceDiscoveryPhase.GROUPING -> "Grouping people"
        FaceDiscoveryPhase.QUEUED -> "Starting"
        FaceDiscoveryPhase.PAUSED -> "Paused · Resume"
        FaceDiscoveryPhase.PERMISSION_REQUIRED -> "Permission required"
        FaceDiscoveryPhase.BATTERY_LOW -> "Battery low"
        FaceDiscoveryPhase.WAITING_FOR_CHARGER -> "Waiting for charger"
        FaceDiscoveryPhase.STORAGE_LOW -> "Storage low"
        FaceDiscoveryPhase.FAILED -> "Needs attention"
        FaceDiscoveryPhase.READY -> "Not started"
        FaceDiscoveryPhase.FINISHED, FaceDiscoveryPhase.REVIEW_AVAILABLE -> "Finished"
        FaceDiscoveryPhase.UNAVAILABLE, null -> if (savedOptIn) "Restoring…" else "Unavailable"
    }
}

/**
 * Visual indexing is a separate queue in the same worker. Do not claim it is
 * finding people or actively indexing before its own done counter advances.
 */
internal fun visualIndexStatusText(
    enabled: Boolean, status: VisualIndexStatus?, phase: FaceDiscoveryPhase?,
    loading: Boolean, photoAccess: Boolean = true
): String {
    if (!enabled) return "Off"
    if (!photoAccess || phase == FaceDiscoveryPhase.PERMISSION_REQUIRED) return "Permission required"
    if (status?.failure != null || phase == FaceDiscoveryPhase.FAILED) return "Needs attention"
    if (loading || phase == null || phase == FaceDiscoveryPhase.UNAVAILABLE) return "Restoring…"
    when (phase) {
        FaceDiscoveryPhase.PAUSED -> return "Paused"
        FaceDiscoveryPhase.WAITING_FOR_CHARGER -> return "Waiting for charger"
        FaceDiscoveryPhase.BATTERY_LOW -> return "Battery low"
        FaceDiscoveryPhase.STORAGE_LOW -> return "Storage low"
        FaceDiscoveryPhase.GROUPING -> return "Waiting for scan"
        else -> Unit
    }
    val done = status?.done
    val total = status?.total
    if (done != null && total != null) {
        if (done >= total) return "Finished"
        if (done > 0) return "Indexing photos"
    }
    return "Starting"
}
