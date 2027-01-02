package nl.atlas.gallery

import org.junit.Assert.*
import org.junit.Test

class BenchmarkReportTest {
    private val head = "0123456789abcdef0123456789abcdef01234567"
    private val suite = BenchmarkFixture(1, 2000)
    private val cold = BenchmarkFixture(1, 6)

    private fun rows(): List<BenchmarkRow> = BenchmarkMetric.entries.map { metric ->
        val step = BenchmarkActionCatalog.steps.find { it.action.name == metric.name }
        when {
            step?.availability == BenchmarkAvailability.CONTRACT_READY ->
                BenchmarkRow.measured(metric, if (metric == BenchmarkMetric.A1) cold else suite,
                    5, listOf(50.0, 10.0, 40.0, 20.0, 30.0))
            step != null -> BenchmarkRow.unavailable(metric, BenchmarkUnavailable.CATALOG_UNAVAILABLE)
            else -> BenchmarkRow.unavailable(metric, BenchmarkUnavailable.COUNTER_NOT_INSTRUMENTED)
        }
    }

    private fun report(rows: List<BenchmarkRow> = rows(), commit: String = head) =
        BenchmarkReport(123, commit, 35, suite, 5, rows)

    private fun rejects(block: () -> Unit) {
        try {
            block()
            fail("Expected invalid report to be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun nearestRankIsComputedFromActualUnsortedSamples() {
        val row = rows().first { it.metric == BenchmarkMetric.A1 }
        assertEquals(5, row.samples.size)
        assertEquals(30.0, row.percentile(50), 0.0)
        assertEquals(50.0, row.percentile(90), 0.0)
        assertEquals(50.0, row.percentile(95), 0.0)
    }

    @Test fun completeReportIsDeterministicAndKeepsHostFixtureSeparate() {
        val result = report()
        assertEquals(result.json(), report(rows().reversed()).json())
        val json = result.json()
        assertTrue(json.contains("\"commit\":\"$head\""))
        assertTrue(json.contains("\"id\":\"A1\",\"source\":\"HOST_A1\",\"unit\":\"MS\""))
        assertTrue(json.contains("\"fixture_size\":6"))
        assertTrue(json.contains("\"fixture_size\":2000"))
        assertTrue(json.contains("\"reason\":\"COUNTER_NOT_INSTRUMENTED\""))
        assertTrue(result.pasteText().contains("A1 | HOST_A1 | MS | 1 | 6 | 5 | 5 | 30.0 | 50.0 | 50.0"))
        assertFalse(json.contains("Open app to cached grid"))
        assertFalse(result.pasteText().contains("Open app to cached grid"))
    }

    @Test fun incompleteOrInvalidReportsDoNotMasqueradeAsCompletedSuite() {
        rejects { report(rows().dropLast(1)) }
        rejects { report(rows() + rows().first()) }
        rejects { report(commit = "private/path") }
        rejects { report(rows().map {
            if (it.metric == BenchmarkMetric.A1)
                BenchmarkRow.unavailable(it.metric, BenchmarkUnavailable.COUNTER_NOT_INSTRUMENTED)
            else it
        }) }
        rejects { report(rows().map {
            if (it.metric == BenchmarkMetric.A1)
                BenchmarkRow.measured(it.metric, cold, 4, listOf(1.0, 2.0, 3.0, 4.0))
            else it
        }) }
        rejects { BenchmarkRow.measured(BenchmarkMetric.A1, cold, 5,
            listOf(1.0, 2.0, Double.NaN, 4.0, 5.0)) }
        rejects { BenchmarkRow.measured(BenchmarkMetric.A1, cold, 5,
            listOf(1.0, 2.0, -3.0, 4.0, 5.0)) }
    }

    @Test fun actionIdsMatchCatalogInBothDirections() {
        assertEquals(BenchmarkActionCatalog.steps.map { it.action.name }.toSet(),
            BenchmarkMetric.entries.filter { it.name.matches(Regex("A[0-9]+")) }.map { it.name }.toSet())
    }

    @Test fun reportCannotBeChangedByMutatingInputSamplesOrRows() {
        val samples = mutableListOf(1.0, 2.0, 3.0, 4.0, 5.0)
        val row = BenchmarkRow.measured(BenchmarkMetric.A1, cold, 5, samples)
        val source = rows().map { if (it.metric == BenchmarkMetric.A1) row else it }.toMutableList()
        val result = report(source)
        val before = result.json()
        samples.clear()
        source.clear()
        assertEquals(before, result.json())
    }
    @Test fun actualAndroidBindingsMatchCatalogInBothDirections() {
        val relative = "src/androidTest/java/nl/atlas/gallery/PerformanceSuiteTest.kt"
        val source = listOf(java.io.File(relative), java.io.File("app/$relative"))
            .firstOrNull { it.isFile } ?: error("Missing Android runner source: $relative")
        val ids = Regex("""(?m)^\s*UsageAction\.(A\d+) to \{\s*$""")
            .findAll(source.readText()).map { UsageAction.valueOf(it.groupValues[1]) }.toList()
        BenchmarkRunner.requireCoverage(ids)
    }

    @Test fun runnerCoverageRejectsMissingUnexpectedAndDuplicateBindings() {
        val ready = BenchmarkActionCatalog.steps
            .filter { it.availability == BenchmarkAvailability.CONTRACT_READY }
            .map { it.action }.filter { it != UsageAction.A1 }
        BenchmarkRunner.requireCoverage(ready)
        rejects { BenchmarkRunner.requireCoverage(ready.dropLast(1)) }
        rejects { BenchmarkRunner.requireCoverage(ready + UsageAction.A1) }
        rejects { BenchmarkRunner.requireCoverage(ready + UsageAction.A5) }
        rejects { BenchmarkRunner.requireCoverage(ready + ready.first()) }
    }

    @Test fun frameRowsKeepRawIntervalsAndPerRunBudgetPercentages() {
        val captures = listOf(
            BenchmarkFrameRun(listOf(10L, 10_000_010L, 40_000_010L, 50_000_010L), 60.0),
            BenchmarkFrameRun(listOf(10L, 20_000_010L, 40_000_010L, 60_000_010L), 60.0)
        )
        val (frames, over) = BenchmarkRunner.frameRows(
            BenchmarkMetric.GRID_4_FRAME, BenchmarkMetric.GRID_4_OVER_BUDGET, suite, captures)
        assertEquals(2, frames.runs)
        assertEquals(listOf(10.0, 30.0, 10.0, 20.0, 20.0, 20.0), frames.samples)
        assertEquals(listOf(100.0 / 3.0, 0.0), over.samples)
        rejects { BenchmarkFrameRun(listOf(1L, 2L), 60.0) }
        rejects { BenchmarkFrameRun(listOf(1L, 3L, 2L, 4L), 60.0) }
        rejects { BenchmarkFrameRun(listOf(1L, 2L, 3L, 4L), 0.0) }
        rejects { BenchmarkRunner.frameRows(BenchmarkMetric.GRID_4_FRAME,
            BenchmarkMetric.GRID_7_OVER_BUDGET, suite, captures) }
        rejects { BenchmarkRunner.frameRows(BenchmarkMetric.GRID_4_FRAME,
            BenchmarkMetric.GRID_4_OVER_BUDGET, suite, emptyList()) }
    }

    private fun fixturePhoto(id: Long, name: String, date: Long) =
        MediaRecord(id, "content://media/external/images/media/$id", name,
            "Pictures/ATLAS-Bench-1241-v1/", 100L, date, false)

    @Test fun fixtureOwnershipRejectsMissingInvalidAndDuplicateInsertIds() {
        assertEquals(setOf(7L, 8L, 9L), BenchmarkSelection.requireOwnedIds(listOf(7L, 8L, 9L), 3))
        rejects { BenchmarkSelection.requireOwnedIds(listOf(7L, 8L), 3) }
        rejects { BenchmarkSelection.requireOwnedIds(listOf(7L, 8L, 8L), 3) }
        rejects { BenchmarkSelection.requireOwnedIds(listOf(7L, 8L, 0L), 3) }
        rejects { BenchmarkSelection.requireOwnedIds(listOf(7L, 8L, -1L), 3) }
        rejects { BenchmarkSelection.requireOwnedIds(listOf(7L, 8L, 9L, 10L), 3) }
    }

    @Test fun fixtureSelectionUsesActualAdjacentPhotosInFullViewerOrder() {
        val a = fixturePhoto(1, "IMG_BENCH_1241_1.png", 50)
        val b = fixturePhoto(2, "IMG_BENCH_1241_2.png", 30)
        val c = fixturePhoto(3, "IMG_BENCH_1241_3.png", 20)
        val video = MediaRecord(4, "content://media/external/video/media/4",
            "VID_BENCH_1241.mp4", "Movies/ATLAS-Bench-1241-v1/", 100L, 40L, true)
        val other = fixturePhoto(5, "OTHER.png", 60)
        val result = BenchmarkSelection.fromNewestPublication(
            listOf(c, other, b, video, a), setOf(1L, 2L, 3L, 4L), 3)
        assertEquals(2L, result.first.id)
        assertEquals(3L, result.second.id)
        assertEquals(4L, result.video.id)
        assertEquals(setOf(1L, 2L, 3L), BenchmarkSelection.ownedPhotos(
            listOf(c, other, b, video, a), setOf(1L, 2L, 3L, 4L), 3).map { it.id }.toSet())
        rejects { BenchmarkSelection.ownedPhotos(
            listOf(a, b, c, video, other.copy(id = 1L)), setOf(1L, 2L, 3L, 4L), 3) }
        rejects { BenchmarkSelection.ownedPhotos(
            listOf(a, b, c, video.copy(name = "unowned.mp4")), setOf(1L, 2L, 3L, 4L), 3) }
        // Foreign rows between owned photos must not be filtered away before
        // checking adjacency; numeric IDs must not ambiguously identify tiles.
        rejects { BenchmarkSelection.fromNewestPublication(
            listOf(a, video, b, other.copy(takenAtMillis = 25), c), setOf(1L, 2L, 3L, 4L), 3) }
        rejects { BenchmarkSelection.fromNewestPublication(
            listOf(a, b, c, video, other.copy(id = 1L)), setOf(1L, 2L, 3L, 4L), 3) }
        rejects { BenchmarkSelection.fromNewestPublication(
            listOf(a, b, c, video.copy(name = "unowned.mp4")), setOf(1L, 2L, 3L, 4L), 3) }
        rejects { BenchmarkSelection.fromNewestPublication(
            listOf(a, b, video), setOf(1L, 2L, 3L, 4L), 3) }
    }

    @Test fun extraRowsRequireAllThreeFrameSeriesAndDoNotInventCounters() {
        val run = BenchmarkFrameRun(listOf(1L, 10_000_001L, 20_000_001L, 30_000_001L), 60.0)
        val series = listOf(
            BenchmarkMetric.GRID_4_FRAME to BenchmarkMetric.GRID_4_OVER_BUDGET,
            BenchmarkMetric.GRID_7_FRAME to BenchmarkMetric.GRID_7_OVER_BUDGET,
            BenchmarkMetric.PERSON_SCROLL_FRAME to BenchmarkMetric.PERSON_SCROLL_OVER_BUDGET
        ).flatMap { (frame, over) ->
            BenchmarkRunner.frameRows(frame, over, suite, List(5) { run }).toList()
        }
        val extras = BenchmarkRunner.extraRows(suite, 5, series)
        assertEquals(12, extras.size)
        assertEquals(6, extras.count { it.reason == BenchmarkUnavailable.COUNTER_NOT_INSTRUMENTED })
        assertEquals(6, extras.count { it.runs == 5 })
        rejects { BenchmarkRunner.extraRows(suite, 5, series.dropLast(1)) }
        rejects { BenchmarkRunner.extraRows(suite, 5, series + series.first()) }
        rejects { BenchmarkRunner.extraRows(suite, 4, series) }
        rejects { BenchmarkRunner.extraRows(suite, 5, series + rows().first()) }
    }

    @Test fun runnerKeepsActualRepetitionsAndRejectsFailedControls() {
        val events = mutableListOf<String>()
        val port = object : BenchmarkStepPort {
            override fun assertPrecondition(step: BenchmarkStep): Boolean {
                events += "before"
                return true
            }
            override fun executeSynthetic(step: BenchmarkStep): Long {
                events += "execute"
                return 1_000_000L * events.count { it == "execute" }
            }
            override fun assertResult(step: BenchmarkStep): Boolean {
                events += "after"
                return true
            }
        }
        val row = BenchmarkRunner.measure(UsageAction.A2, suite, 3) { port }
        assertEquals(listOf(1.0, 2.0, 3.0), row.samples)
        assertEquals(List(3) { listOf("before", "execute", "after") }.flatten(), events)
        rejects { BenchmarkRunner.measure(UsageAction.A1, suite, 3) { port } }
        rejects { BenchmarkRunner.measure(UsageAction.A2, suite, 0) { port } }
        try {
            BenchmarkRunner.measure(UsageAction.A2, suite, 1) {
                object : BenchmarkStepPort by port {
                    override fun assertResult(step: BenchmarkStep) = false
                }
            }
            fail("A failed result must never yield a row")
        } catch (_: IllegalStateException) { }
    }
}
