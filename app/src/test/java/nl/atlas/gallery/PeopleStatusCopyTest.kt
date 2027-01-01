package nl.atlas.gallery

import nl.atlas.gallery.featureface.FaceScanConditions
import nl.atlas.gallery.featureface.FaceScanPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

/** #46: no visual status may imply work that the worker has not done. */
class PeopleStatusCopyTest {
    private fun state(phase: FaceDiscoveryPhase, processed: Int = 3, eligible: Int = 10) =
        FaceDiscoveryUiState(phase = phase, processed = processed, eligible = eligible,
            observedPermissionEpoch = "synthetic-grant")

    @Test fun chargerAndGenuinelyLowBatteryAreDifferentWorkerHolds() {
        val idle = FaceScanConditions(
            optedIn = true, photosPermissionGranted = true,
            permissionSnapshotCurrent = true, batteryNotLow = true,
            storageNotLow = true, charging = false,
            pausedByUser = false, backgroundMaintenance = true)
        assertEquals(FaceScanPhase.CHARGER_REQUIRED, idle.holdReason())
        assertEquals(FaceScanPhase.BATTERY_LOW, idle.copy(batteryNotLow = false).holdReason())
        assertEquals(null, idle.copy(charging = true).holdReason())
        assertEquals(null, idle.copy(backgroundMaintenance = false).holdReason())
        assertEquals(FaceScanPhase.PERMISSION_REQUIRED,
            idle.copy(photosPermissionGranted = false).holdReason())
        assertEquals(FaceScanPhase.PAUSED, idle.copy(pausedByUser = true).holdReason())
    }

    @Test fun allSixPeopleStatesHaveHonestVisibleCopy() {
        assertEquals("Waiting for charger · 3 of 10",
            peopleStatusLine(state(FaceDiscoveryPhase.WAITING_FOR_CHARGER)))
        assertEquals("Starting · 0 of 10",
            peopleStatusLine(state(FaceDiscoveryPhase.QUEUED, 0)))
        assertEquals("Finding people · 3 of 10",
            peopleStatusLine(state(FaceDiscoveryPhase.SCANNING)))
        assertEquals("Grouping people · 3 of 10",
            peopleStatusLine(state(FaceDiscoveryPhase.GROUPING)))
        assertEquals("Paused · 3 of 10",
            peopleStatusLine(state(FaceDiscoveryPhase.PAUSED)))
        assertEquals("Finished · 10 of 10",
            peopleStatusLine(state(FaceDiscoveryPhase.FINISHED, 10)))
        assertNull(peopleStatusLine(state(FaceDiscoveryPhase.READY, 0)))
        assertNull(peopleStatusLine(state(FaceDiscoveryPhase.UNAVAILABLE, 0)))
        assertEquals("Permission required",
            peopleStatusLine(state(FaceDiscoveryPhase.PERMISSION_REQUIRED)))
    }

    /** ONE-6A (#1806, ONE_ATLAS §6): one short line, no middle dots, local digit grouping. */
    @Test fun peopleScanLineIsOneShortPlainLine() {
        val nl = java.util.Locale.forLanguageTag("nl-NL")
        val us = java.util.Locale.US
        assertEquals("Finding faces, 7.140 of 12.305", peopleScanLine(
            state(FaceDiscoveryPhase.SCANNING, 7140, 12305), nl))
        assertEquals("Finding faces, 7,140 of 12,305", peopleScanLine(
            state(FaceDiscoveryPhase.SCANNING, 7140, 12305), us))
        assertEquals("Finding faces, 0 of 10", peopleScanLine(state(FaceDiscoveryPhase.QUEUED, 0), us))
        assertEquals("Grouping faces", peopleScanLine(state(FaceDiscoveryPhase.GROUPING), us))
        assertEquals("Paused, 3 of 10", peopleScanLine(state(FaceDiscoveryPhase.PAUSED), us))
        assertEquals("Paused until charging",
            peopleScanLine(state(FaceDiscoveryPhase.WAITING_FOR_CHARGER), us))
        assertEquals("Up to date", peopleScanLine(state(FaceDiscoveryPhase.FINISHED, 10), us))
        assertEquals("Up to date", peopleScanLine(state(FaceDiscoveryPhase.REVIEW_AVAILABLE, 10), us))
        assertEquals("Grouping is off", peopleScanLine(state(FaceDiscoveryPhase.READY, 0, 0), us))
        assertEquals("Needs photo access",
            peopleScanLine(state(FaceDiscoveryPhase.PERMISSION_REQUIRED), us))
        assertNull(peopleScanLine(state(FaceDiscoveryPhase.UNAVAILABLE, 0, 0), us))
        // A concrete hold the host reports wins, and the host's charging hold is short.
        assertEquals("Paused until charging", peopleScanLine(
            state(FaceDiscoveryPhase.SCANNING).copy(statusNote = PEOPLE_SCAN_WAITING_FOR_CHARGER), us))
        for (phase in FaceDiscoveryPhase.entries) {
            val line = peopleScanLine(state(phase, 123456, 987654), nl) ?: continue
            assertFalse("no middle dot: $line", line.contains("·"))
            assertTrue("fits one line at 100%: $line", line.length <= 34)
        }
    }

    @Test fun restoredChoiceDoesNotBecomeUnavailableOrLeakCounts() {
        assertEquals("Restoring…",
            faceScanSettingsValue(null, loading = false, savedOptIn = true))
        assertEquals("Restoring…",
            faceScanSettingsValue(FaceDiscoveryUiState(FaceDiscoveryPhase.UNAVAILABLE),
                loading = true, savedOptIn = true))
        assertEquals("Needs photo access",
            faceScanSettingsValue(null, loading = false, savedOptIn = true,
                photoAccess = false))
        assertEquals("Unavailable",
            faceScanSettingsValue(null, loading = false, savedOptIn = false))
        assertEquals("Paused until charging",
            faceScanSettingsValue(FaceDiscoveryUiState(FaceDiscoveryPhase.WAITING_FOR_CHARGER), false, true))
        assertEquals("Grouping faces",
            faceScanSettingsValue(FaceDiscoveryUiState(FaceDiscoveryPhase.GROUPING), false, true))
        assertEquals("Starting",
            faceScanSettingsValue(FaceDiscoveryUiState(FaceDiscoveryPhase.QUEUED), false, true))
        assertEquals("Finding faces",
            faceScanSettingsValue(FaceDiscoveryUiState(FaceDiscoveryPhase.SCANNING), false, true))
        assertEquals("Paused",
            faceScanSettingsValue(FaceDiscoveryUiState(FaceDiscoveryPhase.PAUSED), false, true))
        assertEquals("Up to date",
            faceScanSettingsValue(FaceDiscoveryUiState(FaceDiscoveryPhase.FINISHED), false, true))
        assertEquals("The on-device face model could not be loaded. No photo was changed. Turn it on to try again.",
            faceScanSettingsValue(FaceDiscoveryUiState(FaceDiscoveryPhase.FAILED,
                errorMessage = "The on-device face model could not be loaded. No photo was changed."), false, true))
    }

    @Test fun visualProgressRequiresItsOwnProgressAndRespectsHolds() {
        val start = VisualIndexStatus(enabled = true, mayEnable = true, done = 0, total = 10)
        val partial = start.copy(done = 4)
        assertEquals("Starting",
            visualIndexStatusText(true, start, FaceDiscoveryPhase.QUEUED, false))
        assertEquals("Starting",
            visualIndexStatusText(true, start, FaceDiscoveryPhase.SCANNING, false))
        assertEquals("Building, 4 of 10",
            visualIndexStatusText(true, partial, FaceDiscoveryPhase.FINISHED, false))
        assertEquals("Up to date",
            visualIndexStatusText(true, start.copy(done = 10),
                FaceDiscoveryPhase.FINISHED, false))
        assertEquals("Waits until faces are grouped",
            visualIndexStatusText(true, partial, FaceDiscoveryPhase.GROUPING, false))
        assertEquals("Paused until charging",
            visualIndexStatusText(true, partial, FaceDiscoveryPhase.WAITING_FOR_CHARGER, false))
        assertEquals("Paused, 4 of 10",
            visualIndexStatusText(true, partial, FaceDiscoveryPhase.PAUSED, false))
        assertEquals("Needs photo access",
            visualIndexStatusText(true, partial, null, false, photoAccess = false))
        assertEquals("Restoring…", visualIndexStatusText(true, null, null, true))
        assertEquals("Runs on this phone while charging. Uses about 100 MB.",
            visualIndexStatusText(false, start, FaceDiscoveryPhase.SCANNING, false))
        assertEquals("Turn on Group faces into people first.", visualIndexStatusText(false,
            start.copy(enabled = false, mayEnable = false), FaceDiscoveryPhase.READY, false))
        // The reason itself, never a general word.
        assertEquals("test",
            visualIndexStatusText(true, start.copy(failure = "test"),
                FaceDiscoveryPhase.SCANNING, false))
    }

    @Test fun groupingOnlyClaimsActivityWhenNotHeldOrPaused() {
        assertEquals(FaceScanPhase.GROUPING,
            startedScanPhase(false, 0, 0, 0, null, grouping = true))
        assertEquals(FaceScanPhase.PAUSED,
            startedScanPhase(true, 3, 0, 0, null, grouping = true))
        assertEquals(FaceScanPhase.CHARGER_REQUIRED,
            startedScanPhase(false, 3, 0, 0,
                FaceScanPhase.CHARGER_REQUIRED, grouping = true))
        assertEquals(FaceScanPhase.PERMISSION_REQUIRED,
            startedScanPhase(false, 3, 0, 0,
                FaceScanPhase.PERMISSION_REQUIRED, grouping = true))
    }
}
