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

/** Faces are being grouped or wait for their turn: the switch is on and can be turned off. */
internal val FaceDiscoveryPhase.groupingIsOn: Boolean
    get() = this != FaceDiscoveryPhase.UNAVAILABLE && this != FaceDiscoveryPhase.READY &&
        this != FaceDiscoveryPhase.PAUSED && this != FaceDiscoveryPhase.PERMISSION_REQUIRED &&
        this != FaceDiscoveryPhase.FAILED

/**
 * ONE-4 (#1213): the line under "Group faces into people", in the words of the People page
 * ([peopleScanLine]). The saved opt-in survives scope restoration; it never authorizes reading photos.
 */
internal fun faceScanSettingsValue(
    scan: FaceDiscoveryUiState?, loading: Boolean, savedOptIn: Boolean,
    photoAccess: Boolean = true, locale: Locale = Locale.getDefault()
): String {
    if (!photoAccess) return NEEDS_PHOTO_ACCESS
    if (loading) return RESTORING
    return when (scan?.phase) {
        null, FaceDiscoveryPhase.UNAVAILABLE -> if (savedOptIn) RESTORING else "Unavailable"
        FaceDiscoveryPhase.READY -> "Runs on this phone while charging."
        // A queue without counts of its own yet is not a scan (#46).
        FaceDiscoveryPhase.QUEUED -> if (scan.eligible > 0) peopleScanLine(scan, locale)!! else STARTING
        // A failure turned the grouping off: what went wrong, and the switch tries again.
        FaceDiscoveryPhase.FAILED -> scan.errorMessage?.let { "$it Turn it on to try again." }
            ?: peopleScanLine(scan, locale)!!
        else -> peopleScanLine(scan, locale)!!
    }
}

/**
 * The line under "Search by what is in a photo". Visual indexing is a separate queue in the same
 * worker. Do not claim it is finding people or actively indexing before its own done counter advances.
 */
internal fun visualIndexStatusText(
    enabled: Boolean, status: VisualIndexStatus?, phase: FaceDiscoveryPhase?,
    loading: Boolean, photoAccess: Boolean = true, locale: Locale = Locale.getDefault()
): String {
    // The host's own words for what went wrong, never a general one.
    status?.failure?.let { return it }
    if (!enabled) return if (status?.mayEnable == false && (phase == null ||
            phase == FaceDiscoveryPhase.UNAVAILABLE || phase == FaceDiscoveryPhase.READY))
        "Turn on Group faces into people first."
    else "Runs on this phone while charging. Uses about 100 MB."
    if (!photoAccess || phase == FaceDiscoveryPhase.PERMISSION_REQUIRED) return NEEDS_PHOTO_ACCESS
    if (phase == FaceDiscoveryPhase.FAILED) return "Needs attention"
    if (loading || phase == null || phase == FaceDiscoveryPhase.UNAVAILABLE) return RESTORING
    val numbers = NumberFormat.getIntegerInstance(locale)
    val done = status?.done
    val total = status?.total
    val count = if (done != null && total != null && total > 0)
        ", ${numbers.format(done)} of ${numbers.format(total)}" else ""
    val line = when {
        phase == FaceDiscoveryPhase.PAUSED -> "Paused$count"
        phase == FaceDiscoveryPhase.WAITING_FOR_CHARGER -> PEOPLE_SCAN_WAITING_FOR_CHARGER
        phase == FaceDiscoveryPhase.BATTERY_LOW -> "Paused, battery low"
        phase == FaceDiscoveryPhase.STORAGE_LOW -> "Paused, storage almost full"
        phase == FaceDiscoveryPhase.GROUPING -> "Waits until faces are grouped"
        done == null || total == null -> STARTING
        done >= total -> "Up to date"
        done > 0 -> "Building$count"
        else -> STARTING
    }
    val unreadable = status?.skipped?.takeIf { it > 0 }
        ?.let { ". ${numbers.format(it)} unreadable, skipped" }.orEmpty()
    return line + unreadable + visualIndexLeftOutText(status?.leftOut ?: 0)
}

private const val NEEDS_PHOTO_ACCESS = "Needs photo access"
private const val RESTORING = "Restoring…"
private const val STARTING = "Starting"
