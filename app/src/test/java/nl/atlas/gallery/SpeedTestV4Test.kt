package nl.atlas.gallery

import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featuresearch.visual.FindSimilarProblem
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SPEED-TEST-4 (#2156): the rest of the v4 rows, pinned without a device. */
class SpeedTestV4Test {
    private fun record(id: Long, name: String = "IMG_$id.jpg") =
        MediaRecord(id, "content://media/external/images/media/$id", name, "DCIM/Camera/", 1L, 1L, false)

    @Test fun newStepsHaveStableIdsAndTheFullScanSaysWhatItIs() {
        val labels = SpeedTestSteps.labels
        assertEquals("library_refresh", SpeedTestSteps.LIBRARY_REFRESH)
        assertEquals("find_similar", SpeedTestSteps.FIND_SIMILAR)
        assertEquals("video_first_frame", SpeedTestSteps.VIDEO_FIRST_FRAME)
        assertEquals("people_tab_open", SpeedTestSteps.FEEL_PEOPLE_TAB)
        assertEquals("person_page_scroll", SpeedTestSteps.FEEL_PERSON_PAGE)
        assertEquals("stories_open", SpeedTestSteps.FEEL_STORIES)
        assertEquals("Load with previous inventory (full scan)", labels.getValue(SpeedTestSteps.INCREMENTAL_RELOAD))
        val order = labels.keys.toList()
        // The real refresh follows the full scans it is compared with.
        assertEquals(order.indexOf(SpeedTestSteps.INCREMENTAL_RELOAD) + 1, order.indexOf(SpeedTestSteps.LIBRARY_REFRESH))
        assertEquals(listOf(SpeedTestSteps.FIND_SIMILAR, SpeedTestSteps.VIDEO_FIRST_FRAME), order.takeLast(2))
    }

    @Test fun refreshRoundsSayWhetherTheDeltaRanOrTheFullScanFellBack() {
        val all = LibraryRefreshRounds()
        repeat(3) { all.round(delta = { 10 }, fullScan = { error("not called") }) }
        val r = all.annotate(SpeedTestReport.Result("library_refresh", "Refresh", listOf(1.0, 2.0, 3.0)))
        assertEquals("generation delta in every round", r.note)
        assertNull(r.fallback)

        val mixed = LibraryRefreshRounds()
        var first = true
        repeat(3) {
            mixed.round(delta = { if (first) { first = false; throw GalleryDeltaUnavailable() } else 10 },
                fullScan = { 11 })
        }
        val m = mixed.annotate(SpeedTestReport.Result("library_refresh", "Refresh", listOf(900.0, 2.0, 3.0)))
        assertEquals("delta in 2 rounds, full-scan fallback in 1", m.note)
        assertTrue(m.fallback!!.startsWith("nl.atlas.gallery.GalleryDeltaUnavailable: Incremental provider query unavailable"))
        assertTrue(SpeedTestReport.problems(listOf(m))!!.contains("library_refresh first fallback:\n" +
            "nl.atlas.gallery.GalleryDeltaUnavailable"))

        val none = LibraryRefreshRounds()
        none.round(delta = { throw GalleryDeltaUnavailable() }, fullScan = { 11 })
        assertEquals("delta refused, full-scan fallback in every round",
            none.annotate(SpeedTestReport.Result("library_refresh", "Refresh", listOf(9.0))).note)
    }

    @Test fun aRefreshFailureOtherThanTheRefusalIsNotHiddenAsAFallback() = runBlocking {
        val rounds = LibraryRefreshRounds()
        val result = measureSpeedRounds("library_refresh", "Refresh", 3, { false }, { 0L }) {
            rounds.round(delta = { throw IllegalStateException("provider gone") }, fullScan = { 1 })
        }
        assertEquals(0, rounds.fallbackRounds)
        assertTrue(result.failed!!.startsWith("java.lang.IllegalStateException: provider gone"))
    }

    @Test fun findSimilarStatesBecomeSkipsOrFailuresNeverZeros() {
        assertEquals("find similar unavailable: INDEX_OFF" to null,
            findSimilarOutcome(FindSimilarState.NotSearchable(FindSimilarProblem.INDEX_OFF)))
        assertEquals("find similar unavailable: INDEX_NOT_READY",
            findSimilarOutcome(FindSimilarState.NotSearchable(FindSimilarProblem.INDEX_NOT_READY))!!.first)
        assertNull(findSimilarOutcome(FindSimilarState.VersionMismatch)!!.second)
        assertNull(findSimilarOutcome(FindSimilarState.Revoked)!!.second)
        assertTrue(findSimilarOutcome(FindSimilarState.Failed)!!.second!!.contains("FindSimilarState.Failed"))
        assertTrue(findSimilarOutcome(FindSimilarState.Searching)!!.second!!.contains("Searching"))
    }

    @Test fun roundsKeepTheirContextInOrderAndTheLineMergesRuns() = runBlocking {
        var n = 0
        val contexts = listOf("people RUNNING (visual), thermal 0, charging", "people RUNNING (visual), thermal 0, charging",
            "people ENQUEUED (idle), thermal 1, charging")
        val result = measureSpeedRounds("people_status", "People status", 3, { false }, { 0L },
            roundContext = { contexts[n - 1] }) { n++; null }
        assertEquals(contexts, result.roundContexts)
        assertEquals("rounds 1-2: people RUNNING (visual), thermal 0, charging; " +
            "round 3: people ENQUEUED (idle), thermal 1, charging", SpeedTestReport.perRound(result.roundContexts))
        assertTrue(SpeedTestReport.line(result).endsWith("· rounds 1-2: people RUNNING (visual), thermal 0, charging; " +
            "round 3: people ENQUEUED (idle), thermal 1, charging"))
        assertEquals("each round: x", SpeedTestReport.perRound(listOf("x", "x")))
        assertNull(SpeedTestReport.perRound(emptyList()))
    }

    @Test fun aFailedRoundAddsNoContext() = runBlocking {
        var n = 0
        val result = measureSpeedRounds("x", "X", 3, { false }, { 0L }, roundContext = { "c$n" }) {
            n++
            if (n == 2) throw IllegalStateException("boom")
            1
        }
        assertEquals(listOf("c1"), result.roundContexts)
    }

    @Test fun heapPeakNamesTheSampleAndEveryStoreWithANumberOrAReason() {
        val mib = 1024L * 1024L
        val peak = SpeedTestReport.HeapPeak("people_status", 300 * mib, 512 * mib, 40 * mib, listOf(
            SpeedTestReport.HeapPart("thumbnails in memory", 96 * mib, "measured"),
            SpeedTestReport.HeapPart("People cache", null, "not measured: no byte count")))
        assertEquals("59 % of maximum (300.0 MB of 512.0 MB) after people_status · native 40.0 MB · " +
            "thumbnails in memory 96.0 MB (measured) · People cache no number (not measured: no byte count)",
            SpeedTestReport.heapPeak(peak))
        assertTrue(SpeedTestReport.heapPeak(peak.copy(parts = listOf(
            SpeedTestReport.HeapPart("inventory", 16_000, "estimate")))).endsWith("inventory 16 KB (estimate)"))
        // #2349: what a full scan leaves behind as garbage is told apart from what Atlas holds.
        assertTrue(SpeedTestReport.heapPeak(peak.copy(heldBytes = 200 * mib)).startsWith(
            "59 % of maximum (300.0 MB of 512.0 MB) after people_status · still in use after a collection 200.0 MB (39 %) · "))
        // A store without a number never reads as 0 MB.
        assertFalse(SpeedTestReport.heapPeak(peak).contains("People cache 0"))
    }

    @Test fun inventoryEstimateGrowsWithRowsAndNames() {
        val one = HeapEstimate.inventoryBytes(listOf(record(1, "a.jpg")))
        assertEquals(HeapEstimate.RECORD_BYTES + HeapEstimate.STRING_BYTES + 5, one)
        assertEquals(2 * (HeapEstimate.RECORD_BYTES + HeapEstimate.STRING_BYTES) + 5 + 6,
            HeapEstimate.inventoryBytes(listOf(record(1, "a.jpg"), record(2, "bb.jpg"))))
        assertEquals(0L, HeapEstimate.inventoryBytes(emptyList()))
    }

    @Test fun coldStartTellsHowToGetTheMissingNumber() {
        val how = SpeedTestRunner.COLD_START_HOW
        assertTrue(how.startsWith("No data yet."))
        assertTrue("force stop" in how && "home screen" in how && "run the speed test again" in how)
    }

    /**
     * The privacy invariant of UsageAggregatesTest.exportHasNoFreeText, for
     * the new v4 lines: built from photos with personal-looking names, a
     * fallback record and the per-round words, the report carries none of
     * the names, and every new line is fixed words, ids and numbers.
     */
    @Test fun v4LinesCarryNoNamesOrFreeText() {
        val media = listOf(record(1, "Anna at the beach.jpg"), record(2, "Passport scan.png"))
        val rounds = LibraryRefreshRounds()
        rounds.round(delta = { throw GalleryDeltaUnavailable() }, fullScan = { media.size })
        val results = listOf(
            rounds.annotate(SpeedTestReport.Result(SpeedTestSteps.LIBRARY_REFRESH,
                SpeedTestSteps.labels.getValue(SpeedTestSteps.LIBRARY_REFRESH), listOf(12.0), media.size,
                roundContexts = listOf("people RUNNING (visual), thermal 0, charging"))),
            SpeedTestReport.Result(SpeedTestSteps.FIND_SIMILAR, SpeedTestSteps.labels.getValue(SpeedTestSteps.FIND_SIMILAR),
                emptyList(), skipped = findSimilarOutcome(FindSimilarState.NotSearchable(FindSimilarProblem.INDEX_OFF))!!.first),
            SpeedTestReport.Result(SpeedTestSteps.VIDEO_FIRST_FRAME,
                SpeedTestSteps.labels.getValue(SpeedTestSteps.VIDEO_FIRST_FRAME), emptyList(), skipped = "no videos available"))
        val heap = PerformanceReport.Row("atlas-perf-heap-peak-parts", "Heap peak during this run",
            SpeedTestReport.heapPeak(SpeedTestReport.HeapPeak("find_similar", 10, 100, null, listOf(
                SpeedTestReport.HeapPart("inventory", HeapEstimate.inventoryBytes(media), "estimate: 2 rows")))), true)
        val text = SpeedTestReport.format(emptyList(), results, false, 1.0, listOf(heap))
        for (r in media) {
            assertFalse(r.name, text.contains(r.name.substringBefore('.')))
            assertFalse(r.uri, text.contains(r.uri))
        }
        val newLines = text.lines().filter { line ->
            listOf(SpeedTestSteps.LIBRARY_REFRESH, SpeedTestSteps.FIND_SIMILAR, SpeedTestSteps.VIDEO_FIRST_FRAME)
                .any { line.startsWith("$it · ") } || line.startsWith("Heap peak during this run")
        }
        assertEquals(4, newLines.size)
        // Letters, digits, spaces and a fixed set of punctuation; no quotes, paths or URIs.
        newLines.forEach { assertTrue(it, it.matches(Regex("[A-Za-z0-9 _·:;,.%()'-]*"))) }
    }
}
