package nl.atlas.gallery

import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #45: adversarial values must never leave the device in a diagnostics export. */
class AtlasDiagnosticsReportTest {
    @Test fun injectedNamesPathsUrisAndArbitraryCodesAreAbsent() {
        val text = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            version = "0.3 Jane Doe content://media/42",
            deviceModel = "Jane's S24 /storage/emulated/0/DCIM",
            photoAccess = "content://Jane/private.jpg",
            peoplePhase = "Jane Doe",
            lastCrash = "ATLAS last crash\nException: java.lang.IllegalStateException\n" +
                "Message: /sdcard/DCIM/Jane-Doe.jpg content://secret\n  at com.example.Jane:2",
            logLines = listOf(
                "ATLAS_SCAN rows=5 outcome=SNAPSHOT_CHANGED",
                "ATLAS_SCAN rows=5 name=Jane",
                "ATLAS_SCAN rows=5 uri=content://media/private",
                "ATLAS_SCAN rows=5 outcome=JANE",
                "ATLAS_SCAN rows=5 folder=/sdcard/DCIM"
            )
        ))
        for (secret in listOf("Jane", "Doe", "/sdcard", "content://", "DCIM",
            "com.example", "/storage", "secret")) {
            assertFalse("Leaked $secret", text.contains(secret, ignoreCase = true))
        }
        assertTrue(text.contains("Version: unknown"))
        assertTrue(text.contains("Device model: unknown"))
        assertTrue(text.contains("Crash exception: java.lang.IllegalStateException"))
        assertTrue(text.contains("ATLAS_SCAN rows=5 outcome=SNAPSHOT_CHANGED"))
        assertEquals(1, text.lines().count { it.startsWith("Log: ATLAS_") })
    }

    @Test fun everyPeoplePhaseSurvivesTheReportAndRing() {
        for (phase in FaceDiscoveryPhase.entries) {
            AtlasDiagnosticsRing.people(phase.name, 1, 2)
            val text = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
                peoplePhase = phase.name, logLines = AtlasDiagnosticsRing.logs().takeLast(1)))
            assertTrue(phase.name, "People phase: ${phase.name}\n" in text)
            assertTrue(phase.name, "Log: ATLAS_PEOPLE phase=${phase.name} processed=1 eligible=2" in text)
        }
    }

    @Test fun groupingWithoutProgressDoesNotReportAnEmptyLibrary() {
        AtlasDiagnosticsRing.people("GROUPING", 0, 0)
        val text = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            peoplePhase = "GROUPING", peopleEligible = 0, peopleProcessed = 0,
            logLines = AtlasDiagnosticsRing.logs().takeLast(1)))
        assertTrue("People eligible: unavailable\n" in text)
        assertTrue("People processed: unavailable\n" in text)
        assertTrue("Log: ATLAS_PEOPLE phase=GROUPING\n" in text)
    }

    @Test fun historicalCrashTimeAndVersionAreNotReportedAsCurrent() {
        val text = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            version = "0.15.0",
            lastCrash = "ATLAS last crash\nTime: 2026-11-22T10:10:07.560Z\n" +
                "Version: 0.9.2\nException: java.lang.OutOfMemoryError\n"
        ))
        assertTrue(text.contains("Version: 0.15.0"))
        assertTrue(text.contains("Crash time: 2026-11-22T10:10:07.560Z"))
        assertTrue(text.contains("Crash version: 0.9.2"))
        assertTrue(text.contains("Crash exception: java.lang.OutOfMemoryError"))
    }

    @Test fun invalidCrashMetadataIsNotExported() {
        val text = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            lastCrash = "Time: 2026-11-22T10:10:07.560Z /private/path\n" +
                "Version: 0.9.2 content://private\nException: OtherThrowable"
        ))
        assertTrue(text.contains("Crash time: unavailable"))
        assertTrue(text.contains("Crash version: unavailable"))
        assertFalse(text.contains("/private/path"))
        assertFalse(text.contains("content://private"))
    }

    @Test fun countersAreBoundedAndLogIsStrictlyAllowListed() {
        val text = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            images = 12, videos = 3, volumes = 2, folders = 6,
            peopleEligible = 20, peopleProcessed = 11,
            logLines = List(600) { "ATLAS_SCAN rows=$it outcome=SUCCESS" },
            scans = List(23) { AtlasScanDiagnostic(30, 12, null, 1_024, 4_096, "SUCCESS") }
        ))
        assertTrue(text.contains("Images: 12"))
        assertTrue(text.contains("People processed: 11"))
        assertEquals(20, text.lines().count { it.startsWith("Scan: ") })
        assertEquals(500, text.lines().count { it.startsWith("Log: ATLAS_") })
        assertFalse(text.contains("rows=0 outcome=SUCCESS")) // last 500, not first 500
        assertTrue(text.contains("rows=599 outcome=SUCCESS"))
    }

    @Test fun scannerFailuresUseTypedCodesAndRealFreshScanReuse() {
        assertEquals("SNAPSHOT_CHANGED",
            atlasScanFailureOutcome(GalleryProviderSnapshotChanged()))
        assertEquals("OUT_OF_MEMORY", atlasScanFailureOutcome(OutOfMemoryError("/DCIM/secret")))
        assertEquals("OUT_OF_MEMORY", atlasScanFailureOutcome(GalleryScanOutOfMemory()))
        assertEquals("PERMISSION_DENIED",
            atlasScanFailureOutcome(SecurityException("content://secret")))
        assertEquals("CANCELLED",
            atlasScanFailureOutcome(java.util.concurrent.CancellationException("secret")))
        assertEquals("FAILED", atlasScanFailureOutcome(IllegalStateException("secret")))
        AtlasDiagnosticsRing.scan(25, 42, "SUCCESS", reused = 0)
        val last = AtlasDiagnosticsRing.scans().last()
        assertEquals(42, last.rows)
        assertEquals(0, last.reused)
        assertEquals("SUCCESS", last.outcome)
        assertTrue(formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(scans = listOf(last)))
            .contains("rows=42 reused=0"))
    }

    @Test fun populatedPeopleSlotsRemainNumbersAndBooleans() {
        val text = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            peopleDirty = true, peoplePending = 8, peopleOptIn = true,
            lastPublicationMs = 1_799_900_123_000L, publicationDurationMs = 754,
            visualModelPresent = true, visualModelVerified = false
        ))
        assertTrue(text.contains("People dirty: yes"))
        assertTrue(text.contains("People pending: 8"))
        assertTrue(text.contains("People opted in: yes"))
        assertTrue(text.contains("Last People publication epoch ms: 1799900123000"))
        assertTrue(text.contains("Last People publication duration ms: 754"))
        assertTrue(text.contains("Visual model verified: no"))
    }

    @Test fun unknownOrUnmeasuredFieldsAreExplicitNotInvented() {
        val text = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            peoplePhase = "QUEUED", photoAccess = "SELECTED"))
        assertTrue(text.contains("Photo access: SELECTED"))
        assertTrue(text.contains("People phase: QUEUED"))
        assertTrue(text.contains("Scan history: unavailable"))
        assertTrue(text.contains("People clusters: unavailable"))
        assertTrue(text.contains("Background visual: unavailable"))
    }
    @Test fun freshnessDiagnosticsShowBothCountsAndSignedDrift() {
        val text = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            images = 263_331, videos = 6_695,
            mediaStoreImages = 264_805, mediaStoreVideos = 6_695
        ))
        assertTrue(text.contains("Published library items: 270026"))
        assertTrue(text.contains("MediaStore items: 271500"))
        assertTrue(text.contains("Library minus MediaStore: -1474"))
        val unavailable = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            images = 3, videos = 2))
        assertTrue(unavailable.contains("MediaStore items: unavailable"))
        assertTrue(unavailable.contains("Library minus MediaStore: unavailable"))
    }


    /** #1546: which long People step a kill cut off, with the raw failure. */
    @Test fun peopleLastStepIsReportedWithItsRawFailure() {
        val started = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            peopleStep = PeopleStepRecord("restage", PeopleStepRecord.STARTED, 1_799_900_000_000)))
        assertTrue(started.contains("People last step: restage"))
        assertTrue(started.contains("People last step state: STARTED"))
        assertTrue(started.contains("People last step epoch ms: 1799900000000"))
        assertTrue(started.contains("People last step duration ms: unavailable"))
        assertTrue(started.contains("People last step failure: none"))

        val failed = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            peopleStep = PeopleStepRecord("publication_part", PeopleStepRecord.FAILED,
                1_799_900_000_000, 61_234, "android.database.sqlite.SQLiteFullException: " +
                    "database or disk is full (code 13 SQLITE_FULL)")))
        assertTrue(failed.contains("People last step: publication_part"))
        assertTrue(failed.contains("People last step duration ms: 61234"))
        assertTrue(failed.contains("People last step failure: " +
            "android.database.sqlite.SQLiteFullException: database or disk is full " +
            "(code 13 SQLITE_FULL)"))
    }

    @Test fun peopleStepFailureNeverLeaksPathsOrInventedCodes() {
        val text = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            peopleStep = PeopleStepRecord("Jane Doe", "content://x", -5, null,
                "java.lang.IllegalStateException: open /sdcard/DCIM/Jane.jpg content://media/42")))
        for (secret in listOf("Jane", "/sdcard", "content://", "DCIM")) {
            assertFalse("Leaked $secret", text.contains(secret, ignoreCase = true))
        }
        assertTrue(text.contains("People last step: unknown"))
        assertTrue(text.contains("People last step state: unknown"))
        assertTrue(text.contains("People last step failure: java.lang.IllegalStateException: " +
            "message withheld (contains a path or URI)"))
        assertEquals("java.lang.Error: message withheld (not one printable line, 20 chars)",
            stepFailure("java.lang.Error: a\nb"))
        assertEquals("none", stepFailure(null))
        assertEquals("java.lang.IllegalStateException: Face catalogue permission or " +
            "provider revision changed", stepFailure(PeopleStepRecord.failureOf(
                IllegalStateException("Face catalogue permission or provider revision changed"))))
    }

    @Test fun swapPersonTimingsAreNumbersOnly() {
        // SWAP-L1 (#1531): every Swap step has a line; numbers and sample counts only.
        val report = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(swapTimings = mapOf(
            "swap_refs_ms" to PerformanceAggregates.Summary(3, 1200.0, 2400.0, 2500.0, 2600.0))))
        assertTrue(report, report.contains("Swap person swap_refs_ms: p50 1200 · p90 2400 · max 2600 · 3 samples\n"))
        assertTrue(report, report.contains("Swap person swap_target_ms: no samples\n"))
        PerformanceAggregates.SWAP_KEYS.forEach { assertTrue(it, report.contains("Swap person $it: ")) }
    }
}
