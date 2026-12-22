package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTestReportTest {
    @Test fun statsUseMedianOfOddAndEvenRounds() {
        assertEquals(SpeedTestReport.Stats(1.0, 3.0, 9.0), SpeedTestReport.stats(listOf(9.0, 1.0, 3.0)))
        assertEquals(SpeedTestReport.Stats(1.0, 2.5, 4.0), SpeedTestReport.stats(listOf(4.0, 1.0, 3.0, 2.0)))
        assertNull(SpeedTestReport.stats(emptyList()))
    }

    @Test fun durationsSwitchToSecondsFromTenSeconds() {
        assertEquals("4.2 ms", SpeedTestReport.ms(4.24))
        assertEquals("812 ms", SpeedTestReport.ms(812.4))
        assertEquals("8412 ms", SpeedTestReport.ms(8412.0))
        assertEquals("12.3 s", SpeedTestReport.ms(12_340.0))
    }

    @Test fun lineCarriesMedianRangeRoundsAndItems() {
        val id = SpeedTestSteps.PEOPLE_MEMBERSHIP
        val r = SpeedTestReport.Result(id, SpeedTestSteps.labels.getValue(id),
            listOf(8000.0, 9100.0, 7900.0), items = 263_556)
        assertEquals("people_membership · Read published People counts (faces assigned to people): " +
            "median 8000 ms (min 7900 ms, max 9100 ms)" +
            " · 3 rounds · 263556 items", SpeedTestReport.line(r))
    }

    @Test fun unavailablePeopleIsSkippedWithRealScopeAndWorkerState() {
        val reason = SpeedTestReport.peopleSkipReason("People scope unavailable",
            "QUEUED", optedIn = true, scopePresent = false, backgroundAttempts = 3)
        val line = SpeedTestReport.line(SpeedTestReport.Result(SpeedTestSteps.PHOTO_PEOPLE,
            "Who is in 20 photos", emptyList(), skipped = reason))
        assertTrue(line, line.contains("photo_people · Who is in 20 photos: skipped"))
        assertTrue(line, line.contains("phase=QUEUED; opted_in=true; scope_present=false; background_attempts=3"))
        assertTrue(line, !line.contains("0 items"))
        assertEquals("People scope unavailable; phase=FAILED; opted_in=false; scope_present=false; background_attempts=unavailable",
            SpeedTestReport.peopleSkipReason("People scope unavailable", "FAILED", false, false, null))
    }

    @Test fun skipReasonCarriesTheLastPeopleStepWithAgeAndDuration() {
        val step = SpeedTestReport.peopleStep("restage", "DONE", atMs = 1_000L, nowMs = 47_801_000L,
            durationMs = 256_415L)
        assertEquals("restage/DONE age=47800 s took=256 s", step)
        assertEquals("restage/STARTED age=95 s",
            SpeedTestReport.peopleStep("restage", "STARTED", 5_000L, 100_000L, null))
        assertEquals("not ready after 300 s; phase=QUEUED; opted_in=true; scope_present=false; " +
            "background_attempts=1; last_step=restage/STARTED age=95 s",
            SpeedTestReport.peopleSkipReason("not ready after 300 s", "QUEUED", true, false, 1,
                lastStep = "restage/STARTED age=95 s"))
    }

    @Test fun peopleReadyRunsBeforeEveryOtherPeopleStep() {
        val ids = SpeedTestSteps.labels.keys.toList()
        assertTrue(SpeedTestSteps.PEOPLE_READY in SpeedTestSteps.peopleSteps)
        SpeedTestSteps.peopleSteps.filter { it != SpeedTestSteps.PEOPLE_READY }.forEach {
            assertTrue(it, ids.indexOf(SpeedTestSteps.PEOPLE_READY) < ids.indexOf(it))
        }
        assertEquals("people_ready · People ready to read (wait for the current catalogue): " +
            "median 42.0 s · 1 round", SpeedTestReport.line(SpeedTestReport.Result(SpeedTestSteps.PEOPLE_READY,
            SpeedTestSteps.labels.getValue(SpeedTestSteps.PEOPLE_READY), listOf(42_000.0))))
    }

    @Test fun publishedVsScannedIncludesMismatchAndUnavailableScan() {
        assertEquals("270026 published / 263331 scanned (difference -6695)",
            SpeedTestReport.inventoryComparison(270026, 263331))
        assertEquals("270026 published / unavailable scanned",
            SpeedTestReport.inventoryComparison(270026, null))
    }

    @Test fun skippedAndStoppedStepsKeepTheirReason() {
        assertEquals("person_open · Open the biggest person: skipped (People not ready)",
            SpeedTestReport.line(SpeedTestReport.Result("person_open", "Open the biggest person",
                emptyList(), skipped = "People not ready")))
        val stopped = SpeedTestReport.line(SpeedTestReport.Result("face_find", "Find faces in 3 photos",
            listOf(120.0), items = 2, failed = "FaceModelIntegrityFailure: pin mismatch\n\tat Model.load(Model.kt:1)"))
        assertTrue(stopped, stopped.endsWith(
            "1 round · 2 items · stopped: FaceModelIntegrityFailure: pin mismatch (see Problems)"))
    }

    @Test fun unreadPhotosAreCountedAndTheirWholeRecordIsKept() {
        val r = SpeedTestReport.Result("full_photo", "Open 3 photos at full size", listOf(50.0, 60.0, 55.0),
            items = 2, missed = 3, firstMiss = "java.io.IOException: decoder failed\n\tat Decoder.decode(D.kt:9)")
        assertTrue(SpeedTestReport.line(r).endsWith("3 rounds · 2 items · 3 not read (see Problems)"))
        assertEquals("Problems\nfull_photo first of 3 not read:\njava.io.IOException: decoder failed\n" +
            "\tat Decoder.decode(D.kt:9)", SpeedTestReport.problems(listOf(r)))
        val text = SpeedTestReport.format(emptyList(), listOf(r), cancelled = false, totalMs = 1.0)
        assertTrue(text.contains("\tat Decoder.decode(D.kt:9)"))
        assertNull(SpeedTestReport.problems(listOf(r.copy(missed = 0, firstMiss = null))))
    }

    @Test fun reportStartsWithHeaderAndAppendsPassiveRowsAndDiagnostics() {
        val text = SpeedTestReport.format(
            listOf("App" to "0.14.0", "Rounds" to "5"),
            listOf(SpeedTestReport.Result("library_read", "Read photo library (cold full scan)", listOf(1500.0))),
            cancelled = true, totalMs = 2500.0,
            passive = listOf(PerformanceReport.Row("t", "Open People", "p50 300 ms", true)),
            diagnostics = "ATLAS diagnostics v1 (aggregate-only)\nImages: 10\n")
        val lines = text.lines()
        assertEquals(SpeedTestReport.HEADER, lines[0])
        assertTrue(text.contains("Total: 2500 ms (cancelled)"))
        assertTrue(text.contains("library_read · Read photo library (cold full scan): median 1500 ms · 1 round"))
        assertTrue(text.contains("Recorded while using the app\nOpen People: p50 300 ms"))
        assertTrue(text.contains("ATLAS diagnostics v1 (aggregate-only)\nImages: 10"))
    }

    @Test fun everyStepHasAStableIdAndLabel() {
        assertEquals(25, SpeedTestSteps.labels.size)
        assertEquals("load with previous inventory (full scan)",
            SpeedTestSteps.labels.getValue(SpeedTestSteps.INCREMENTAL_RELOAD))
        SpeedTestSteps.labels.forEach { (id, label) ->
            assertTrue(id, id.matches(Regex("[a-z_]+")))
            assertTrue(label.isNotBlank())
        }
    }

    @Test fun timedStepsSayWhatRanBesideThem() {
        val r = SpeedTestReport.Result("people_status", "People status", listOf(100.0, 200.0, 300.0))
            .withBackground("people RUNNING", "people SUCCEEDED")
        assertEquals("people_status · People status: median 200 ms (min 100 ms, max 300 ms) · 3 rounds" +
            " · background: people RUNNING, then people SUCCEEDED", SpeedTestReport.line(r))
        val skipped = SpeedTestReport.Result("scene_search", "Scene search", emptyList(), skipped = "x")
        assertEquals(skipped, skipped.withBackground("people RUNNING", "people RUNNING"))
    }

    @Test fun spreadPicksEvenlyAcrossTheList() {
        assertEquals(listOf(0, 25, 50, 75), SpeedTestRunner.spread((0 until 100).toList(), 4))
        assertEquals(listOf(1, 2), SpeedTestRunner.spread(listOf(1, 2), 4))
    }

    @Test fun v4RowsAndMissingInputsCarryOnlyFixedLabels() {
        val missing = mapOf("people_tab_open" to "Collections unavailable",
            "person_page_scroll" to "no visible named person", "stories_open" to "stories category unavailable",
            "library_refresh" to "no stable scan checkpoint", "find_similar" to "INDEX_OFF",
            "video_first_frame" to "no videos available")
        assertEquals(missing.keys.take(3), SpeedTestSteps.journeys.drop(5))
        val rows = missing.map { (id, reason) ->
            SpeedTestReport.Result(id, SpeedTestSteps.labels.getValue(id), emptyList(), skipped = reason)
        }
        val text = SpeedTestReport.format(emptyList(), rows, false, 1.0)
        missing.forEach { (id, why) ->
            val line = text.lines().single { it.startsWith("$id · ") }
            assertTrue(line, "no samples" in line && why in line && "0 ms" !in line)
        }
        val how = SpeedTestRunner.COLD_START_HOW
        assertTrue("Force-stop Atlas" in how && "launcher" in how && "run the speed test again" in how)
    }

    @Test fun heapContributorsBelongToOnePeak() {
        val low = HeapSample(200, 900, 100, 21, 500)
        val high = HeapSample(300, 200, 20, null, 50)
        assertEquals(high, low.higher(high).higher(low))
        assertEquals("300 bytes, inventory 200 rows, thumbnail memory 20 bytes, " +
            "People cache no samples (home not cached), visual store 50 bytes on disk", high.describe())
    }
}
