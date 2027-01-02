package nl.atlas.gallery

import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #45: adversarial values must never leave the device in a diagnostics export. */
class AtlasDiagnosticsReportTest {
    /** #2610 */
    @Test fun theBackgroundScansArePrintedNewestFirst() {
        val snapshot = AtlasDiagnosticsSnapshot(version = "0.1.0", build = 1, androidApi = 36, deviceModel = "SM-TEST")
        assertTrue("Background scan: none since this record began" in formatAtlasDiagnostics(snapshot).lines())
        val lines = formatAtlasDiagnostics(snapshot.copy(backgroundScans = listOf(
            java.time.Instant.parse("2027-01-02T01:12:03Z") to "45 min", java.time.Instant.parse("2027-01-01T23:00:00Z") to "2 min"
        ))).lines().filter { it.startsWith("Background scan") }
        assertEquals(listOf("Background scan 2027-01-02T01:12:03Z: 45 min", "Background scan 2027-01-01T23:00:00Z: 2 min"), lines)
    }

    /** #2689 */
    @Test fun theWaitsOfNormalUseArePrinted() {
        val snapshot = AtlasDiagnosticsSnapshot(version = "0.1.0", build = 1, androidApi = 36, deviceModel = "SM-TEST")
        assertTrue("Waiting in normal use: none since this record began" in formatAtlasDiagnostics(snapshot).lines())
        val lines = formatAtlasDiagnostics(snapshot.copy(waits = listOf(
            "Waiting in normal use, 0.1.0" to "since 2027-01-02T09:00:00Z 34 moves",
            "Held 2027-01-02T10:00:00Z, 0.1.0" to "1640 ms on a photo, 120 ms after a swipe: 71 % in X.y:88"))).lines()
        assertEquals(listOf("Waiting in normal use, 0.1.0: since 2027-01-02T09:00:00Z 34 moves",
            "Held 2027-01-02T10:00:00Z, 0.1.0: 1640 ms on a photo, 120 ms after a swipe: 71 % in X.y:88"),
            lines.filter { it.startsWith("Waiting in") || it.startsWith("Held ") })
    }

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
            publicationWay = "3 new faces, next to 5 groups",
            visualModelPresent = true, visualModelVerified = false
        ))
        assertTrue(text.contains("People dirty: yes"))
        assertTrue(text.contains("People pending: 8"))
        assertTrue(text.contains("People opted in: yes"))
        assertTrue(text.contains("Last People publication epoch ms: 1799900123000"))
        assertTrue(text.contains("Last People publication duration ms: 754"))
        assertTrue(text.contains("Last People publication placed: 3 new faces, next to 5 groups"))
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

    @Test fun aLookForChangesThatGaveUpKeepsItsWholeRecord() {
        val broken = IllegalStateException("window 3/8 of content://media/external/images/media/42 is gone",
            java.io.IOException("/storage/emulated/0/DCIM/Jane at the beach.jpg: open failed: ENOENT (No such file)"))
        val report = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(scans = listOf(AtlasScanDiagnostic(
            1_200, null, null, 1L, 2L, "FAILED", asked = "notice", from = "every_photo",
            because = scanFailure(GalleryDeltaUnavailable("3/4 volumes")), deltaGaveUp = scanFailure(broken)))))
        assertTrue(report, "  Delta gave up: java.lang.IllegalStateException: window 3/8 of <address> is gone\n" in report)
        assertTrue("where it happened", "    at nl.atlas.gallery.AtlasDiagnosticsReportTest." in report)
        assertTrue(report, "    Caused by: java.io.IOException: <storage path>: open failed: ENOENT (No such file)\n" in report)
        assertTrue("Atlas' own refusal needs no trace", ("  Every photo because: nl.atlas.gallery.GalleryDeltaUnavailable: " +
            "Incremental provider query unavailable: 3/4 volumes\n") in report)
        for (secret in listOf("Jane", "content://", "/storage", "withheld")) assertFalse(secret, secret in report)
    }

    @Test fun swapPersonTimingsAreNumbersOnly() {
        // SWAP-L1 (#1531) & SPEED-TEST-4 (#2192): every Swap step has a line; numbers and sample counts only.
        val report = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(swapTimings = mapOf(
            "swap_refs_ms" to PerformanceAggregates.Summary(3, 1200.0, 2400.0, 2500.0, 2600.0))))
        assertTrue(report, report.startsWith("ATLAS diagnostics v2 (aggregate-only)\n"))
        assertTrue(report, report.contains("Swap person swap_refs_ms: p50 1200 · p90 2400 · max 2600 · 3 samples\n"))
        assertTrue(report, report.contains("Swap person swap_target_ms: no samples (phase not reached)\n"))
        PerformanceAggregates.SWAP_KEYS.forEach { assertTrue(it, report.contains("Swap person $it: ")) }
    }

    @Test fun swapPersonCoversEveryRecordedPhaseAndDistinguishesNotRunFromAbsent() {
        val expectedPhases = listOf(
            "swap_people_ms", "swap_refs_ms", "swap_target_ms",
            "swap_first_version_ms", "swap_version_ms"
        )
        assertEquals(expectedPhases, PerformanceAggregates.SWAP_KEYS)

        // Full run recorded through PerformanceAggregates
        val aggregates = PerformanceAggregates()
        assertTrue(aggregates.record("swap_people_ms", 42.0))
        assertTrue(aggregates.record("swap_refs_ms", 910.0))
        assertTrue(aggregates.record("swap_target_ms", 305.0))
        assertTrue(aggregates.record("swap_first_version_ms", 4_200.0))
        assertTrue(aggregates.record("swap_version_ms", 2_100.0))
        assertTrue(aggregates.record("swap_version_ms", 2_500.0))
        val full = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            swapTimings = PerformanceAggregates.SWAP_KEYS.associateWith { aggregates.snapshot(it) }
        ))
        assertTrue(full, full.contains("Swap person swap_people_ms: p50 42 · p90 42 · max 42 · 1 samples\n"))
        assertTrue(full, full.contains("Swap person swap_refs_ms: p50 910 · p90 910 · max 910 · 1 samples\n"))
        assertTrue(full, full.contains("Swap person swap_target_ms: p50 305 · p90 305 · max 305 · 1 samples\n"))
        assertTrue(full, full.contains("Swap person swap_first_version_ms: p50 4200 · p90 4200 · max 4200 · 1 samples\n"))
        assertTrue(full, full.contains("Swap person swap_version_ms: p50 2100 · p90 2500 · max 2500 · 2 samples\n"))

        // Empty run (Swap person never run in this version)
        val none = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot())
        for (phase in expectedPhases) {
            assertTrue(phase, none.contains("Swap person $phase: no samples (not run in this version)\n"))
        }

        // Invalid non-finite summary must not render as 0 ms
        val invalid = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(swapTimings = mapOf(
            "swap_people_ms" to PerformanceAggregates.Summary(1, Double.NaN, Double.POSITIVE_INFINITY, 1.0, 1.0)
        )))
        assertTrue(invalid, invalid.contains("Swap person swap_people_ms: unavailable (invalid timing summary)\n"))
        assertTrue(invalid, invalid.contains("Swap person swap_refs_ms: no samples (not run in this version)\n"))
    }

    @Test fun visualThroughputExportsPerModelRatesAndExplainsMissingSamples() {
        val modelA = "siglip2_b16_224.int8:74da3ac2b46e"
        val modelB = "siglip2_so400m_384.int8:abcdef123456"
        val report = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            photoAccess = "FULL",
            visualOptIn = true,
            visualModelPresent = true,
            visualModelVerified = true,
            visualThroughput = listOf(
                VisualModelThroughput(modelB, indexedItems = 0L, elapsedMs = 0L,
                    measuredBatches = 0, interruptedBatches = 2),
                VisualModelThroughput(modelA, indexedItems = 12L, elapsedMs = 6_000L,
                    measuredBatches = 2, interruptedBatches = 1)
            )
        ))
        assertTrue(report, report.startsWith("ATLAS diagnostics v2 (aggregate-only)\n"))
        assertTrue(report, report.contains(
            "Visual indexing throughput ($modelA): 120.0 items/min (12 items in 6000 ms, 500.0 ms/item, 2 batches, 1 interrupted)\n"
        ))
        assertTrue(report, report.contains(
            "Visual indexing throughput ($modelB): unmeasured (2 interrupted)\n"
        ))
        assertFalse(report.contains(": 0.0 items/min"))
        assertFalse(report.contains(": 0 items/min"))

        // Missing-sample reasons
        assertTrue(formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(photoAccess = "NONE"))
            .contains("Visual indexing throughput: unavailable (no photo access)\n"))
        assertTrue(formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            photoAccess = "FULL", visualOptIn = false,
            visualThroughput = listOf(VisualModelThroughput(modelA, 8L, 4_000L, 1))
        )).contains("Visual indexing throughput: unavailable (visual indexing opted out)\n"))
        assertTrue(formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            photoAccess = "FULL", visualOptIn = true, visualModelPresent = false
        )).contains("Visual indexing throughput: unavailable (visual model not present)\n"))
        assertTrue(formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            photoAccess = "FULL", visualOptIn = true, visualModelPresent = true, visualModelVerified = false
        )).contains("Visual indexing throughput: unavailable (visual model not verified)\n"))
        assertTrue(formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            photoAccess = "FULL", visualOptIn = true, visualModelPresent = true, visualModelVerified = true,
            visualDone = 100, visualTotal = 100
        )).contains("Visual indexing throughput: no samples (visual index complete; no batches ran this session)\n"))
        assertTrue(formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            photoAccess = "FULL", visualOptIn = true, visualModelPresent = true, visualModelVerified = true,
            visualDone = 10, visualTotal = 100
        )).contains("Visual indexing throughput: no samples (no visual indexing batches completed this session)\n"))
    }

    @Test fun injectedPrivateTextAndUrisInThroughputAndSwapAreWithheld() {
        val validModel = "siglip2_b16_224.int8:74da3ac2b46e"
        val report = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            photoAccess = "FULL",
            visualOptIn = true,
            visualThroughput = listOf(
                VisualModelThroughput("Jane Doe /sdcard/DCIM/secret.jpg", 10L, 5_000L, 1),
                VisualModelThroughput("content://media/external/images/media/42", 5L, 2_000L, 1),
                VisualModelThroughput(validModel, 6L, 3_000L, 1)
            ),
            swapTimings = mapOf(
                "Jane Doe content://media/42" to PerformanceAggregates.Summary(1, 10.0, 10.0, 10.0, 10.0),
                "/storage/emulated/0/DCIM" to PerformanceAggregates.Summary(2, 20.0, 20.0, 20.0, 20.0),
                "swap_people_ms" to PerformanceAggregates.Summary(1, 50.0, 50.0, 50.0, 50.0)
            )
        ))
        for (secret in listOf("Jane", "Doe", "/sdcard", "DCIM", "secret", "content://", "/storage")) {
            assertFalse("Leaked $secret", report.contains(secret, ignoreCase = true))
        }
        assertTrue(report, report.contains("Visual indexing throughput ($validModel): 120.0 items/min"))
        assertTrue(report, report.contains("Visual indexing throughput invalid entries withheld: 2\n"))
        assertTrue(report, report.contains("Swap person swap_people_ms: p50 50 · p90 50 · max 50 · 1 samples\n"))

        // All invalid model identifiers withheld cleanly without leaking text
        val allBad = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            photoAccess = "FULL",
            visualOptIn = true,
            visualThroughput = listOf(
                VisualModelThroughput("content://media/private/Jane.jpg", 4L, 2_000L, 1)
            )
        ))
        assertFalse(allBad.contains("content://"))
        assertFalse(allBad.contains("Jane"))
        assertTrue(allBad, allBad.contains(
            "Visual indexing throughput: unavailable (1 invalid model identifier withheld)\n"
        ))
    }
}
