package nl.atlas.gallery

import kotlin.math.ceil

/** Synthetic benchmark output only; not a replacement for raw failure diagnostics. */
enum class BenchmarkUnit { MS, COUNT, PERCENT }
enum class BenchmarkSource { HOST_A1, INSTRUMENTED }
enum class BenchmarkUnavailable { CATALOG_UNAVAILABLE, COUNTER_NOT_INSTRUMENTED }

enum class BenchmarkMetric(
    val unit: BenchmarkUnit = BenchmarkUnit.MS,
    val source: BenchmarkSource = BenchmarkSource.INSTRUMENTED
) {
    A1(source = BenchmarkSource.HOST_A1),
    A2, A3, A4, A5, A6, A7, A8, A9, A10, A11, A12, A13, A14, A15, A16, A17, A18, A19, A20, A21, A22,
    THUMBNAIL_DECODES_NO_CHANGE(BenchmarkUnit.COUNT),
    THUMBNAIL_DECODES_ONE_INSERT(BenchmarkUnit.COUNT),
    PEOPLE_PUBLICATION_ONE_INSERT,
    PEOPLE_ROWS_STAGED_ONE_INSERT(BenchmarkUnit.COUNT),
    GRID_4_FRAME,
    GRID_4_OVER_BUDGET(BenchmarkUnit.PERCENT),
    GRID_7_FRAME,
    GRID_7_OVER_BUDGET(BenchmarkUnit.PERCENT),
    PERSON_SCROLL_FRAME,
    PERSON_SCROLL_OVER_BUDGET(BenchmarkUnit.PERCENT),
    BODY_RECOMPOSITIONS_PEOPLE_TICK(BenchmarkUnit.COUNT),
    VIEWER_RECOMPOSITIONS_PINCH(BenchmarkUnit.COUNT)
}

data class BenchmarkFixture(val version: Int, val size: Int) {
    init { require(version > 0 && size > 0) }
}

class BenchmarkRow private constructor(
    val metric: BenchmarkMetric,
    val fixture: BenchmarkFixture?,
    val runs: Int,
    samples: List<Double>,
    val reason: BenchmarkUnavailable?
) {
    private val values = samples.toList()
    val samples: List<Double> get() = values.toList()

    init {
        if (reason == null) {
            require(fixture != null && runs > 0 && values.size >= runs)
            require(values.all { it.isFinite() && it >= 0.0 })
            if (metric.unit == BenchmarkUnit.COUNT) require(values.all { it % 1.0 == 0.0 })
            if (metric.unit == BenchmarkUnit.PERCENT) require(values.all { it <= 100.0 })
        } else {
            require(fixture == null && runs == 0 && values.isEmpty())
        }
    }

    /** Nearest rank, including small sample sets; no fabricated zero for absence. */
    fun percentile(percent: Int): Double {
        require(percent in 1..100 && values.isNotEmpty())
        val index = ceil(percent / 100.0 * values.size).toInt() - 1
        return values.sorted()[index]
    }

    internal fun json(): String {
        val prefix = """{"id":"${metric.name}","source":"${metric.source.name}","unit":"${metric.unit.name}","runs":$runs"""
        val missing = reason
        if (missing != null) return "$prefix,\"reason\":\"${missing.name}\"}"
        val f = requireNotNull(fixture)
        return "$prefix,\"fixture_version\":${f.version},\"fixture_size\":${f.size}," +
            "\"samples\":${values.joinToString(",", "[", "]")},\"p50\":${percentile(50)}," +
            "\"p90\":${percentile(90)},\"p95\":${percentile(95)}}"
    }

    internal fun pasteLine(): String {
        val prefix = "${metric.name} | ${metric.source.name} | ${metric.unit.name}"
        val missing = reason
        if (missing != null) return "$prefix | - | - | 0 | 0 | - | - | - | ${missing.name}"
        val f = requireNotNull(fixture)
        return "$prefix | ${f.version} | ${f.size} | $runs | ${values.size} | " +
            "${percentile(50)} | ${percentile(90)} | ${percentile(95)} | MEASURED"
    }

    companion object {
        fun measured(metric: BenchmarkMetric, fixture: BenchmarkFixture, runs: Int,
                     samples: List<Double>) = BenchmarkRow(metric, fixture, runs, samples, null)
        fun unavailable(metric: BenchmarkMetric, reason: BenchmarkUnavailable) =
            BenchmarkRow(metric, null, 0, emptyList(), reason)
    }
}

/**
 * Immutable complete synthetic suite report. The host must supply verified A1
 * samples from the process-cold completed-frame lane; this type does not itself
 * prove their origin. No arbitrary labels, search terms or media identifiers.
 */
class BenchmarkReport(
    private val appVersionCode: Long,
    private val commit: String,
    private val api: Int,
    private val fixture: BenchmarkFixture,
    private val repetitions: Int,
    rows: List<BenchmarkRow>
) {
    private val ordered = rows.sortedBy { it.metric.ordinal }

    init {
        require(appVersionCode > 0 && commit.matches(Regex("[0-9a-f]{40}")))
        require(api > 0 && repetitions > 0)
        require(ordered.map { it.metric } == BenchmarkMetric.entries.toList()) {
            "Missing or duplicate benchmark rows"
        }
        BenchmarkActionCatalog.validate()
        val byMetric = ordered.associateBy { it.metric }
        for (step in BenchmarkActionCatalog.steps) {
            val row = byMetric.getValue(BenchmarkMetric.valueOf(step.action.name))
            if (step.availability == BenchmarkAvailability.CONTRACT_READY) {
                require(row.reason == null && row.runs == repetitions)
                require(row.samples.size == repetitions)
                if (row.metric != BenchmarkMetric.A1) require(row.fixture == fixture)
            } else {
                require(row.reason == BenchmarkUnavailable.CATALOG_UNAVAILABLE)
            }
        }
        ordered.filter { row -> BenchmarkActionCatalog.steps.none { it.action.name == row.metric.name } }
            .forEach { row ->
                require(row.reason != BenchmarkUnavailable.CATALOG_UNAVAILABLE)
                if (row.reason == null) require(row.runs == repetitions && row.fixture == fixture)
            }
    }

    fun json(): String =
        """{"schema":1,"app_version_code":$appVersionCode,"commit":"$commit","catalog_version":${BenchmarkActionCatalog.VERSION},"api":$api,"fixture_version":${fixture.version},"fixture_size":${fixture.size},"repetitions":$repetitions,"rows":""" +
            ordered.joinToString(",", "[", "]") { it.json() } + "}\n"

    fun pasteText(): String = buildString {
        appendLine("ATLAS_BENCHMARK | schema=1 | app_version_code=$appVersionCode | commit=$commit | catalog_version=${BenchmarkActionCatalog.VERSION} | api=$api | fixture_version=${fixture.version} | fixture_size=${fixture.size} | repetitions=$repetitions")
        appendLine("ID | SOURCE | UNIT | FIXTURE_VERSION | FIXTURE_SIZE | RUNS | SAMPLES | P50 | P90 | P95 | STATUS")
        ordered.forEach { appendLine(it.pasteLine()) }
    }
}

/**
 * Actual Choreographer frame-to-frame timestamps, not Compose virtual time.
 * The 1.5-period threshold matches the existing PERF-A2A skipped-vsync
 * witness and tolerates timestamp rounding; it is not render duration.
 */
class BenchmarkFrameRun(stamps: List<Long>, refreshHz: Double) {
    val intervalsMs: List<Double>
    val overBudgetPercent: Double
    init {
        require(refreshHz.isFinite() && refreshHz > 0.0)
        require(stamps.size >= 4 && stamps.first() > 0L) { "Insufficient real frame timestamps: $stamps" }
        require(stamps.zipWithNext().all { (a, b) -> b > a }) { "Non-increasing frame timestamps: $stamps" }
        intervalsMs = stamps.zipWithNext().map { (a, b) -> (b - a) / 1_000_000.0 }
        val thresholdMs = 1500.0 / refreshHz
        overBudgetPercent = 100.0 * intervalsMs.count { it > thresholdMs } / intervalsMs.size
    }
}

/** Choose two adjacent owned photos from the *full* newest-sorted publication.
 * The caller must restore NEWEST Pictures ordering and unhidden fixtures.
 * Numeric IDs are only used by current grid tags; ambiguous IDs fail rather
 * than targeting a different photo/video. This is not a report field.
 */
internal data class BenchmarkSelection(val first: MediaRecord, val second: MediaRecord,
                                       val video: MediaRecord) {
    companion object {
        const val FOLDER = "ATLAS-Bench-1241-v1"
        const val VIDEO = "VID_BENCH_1241.mp4"

        /** Preserve the raw insert count before converting to the tile-ID set. */
        fun requireOwnedIds(inserted: List<Long>, expected: Int): Set<Long> {
            require(expected > 0 && inserted.size == expected &&
                inserted.all { it > 0 } && inserted.toSet().size == expected) {
                "Missing, invalid or ambiguous inserted benchmark IDs"
            }
            return inserted.toSet()
        }

        /** Only validated owned photos may be seeded into the named person. */
        fun ownedPhotos(items: List<MediaRecord>, ownedIds: Set<Long>,
                        photoCount: Int): List<MediaRecord> {
            fromNewestPublication(items, ownedIds, photoCount)
            return items.filter { it.id in ownedIds && !it.isVideo }
        }

        fun fromNewestPublication(items: List<MediaRecord>, ownedIds: Set<Long>,
                                  photoCount: Int): BenchmarkSelection {
            require(photoCount >= 2 && ownedIds.size == photoCount + 1)
            val owned = items.filter { it.id in ownedIds }
            require(owned.size == ownedIds.size && owned.map { it.id }.toSet() == ownedIds) {
                "Missing or ambiguous benchmark IDs in current publication"
            }
            val photos = owned.filterNot { it.isVideo }
            require(photos.size == photoCount)
            require(photos.all { it.relativePath == "Pictures/$FOLDER/" } &&
                photos.map { it.name }.toSet() == (1..photoCount).map { "IMG_BENCH_1241_$it.png" }.toSet()) {
                "Benchmark photo fixture names or paths differ"
            }
            val video = owned.singleOrNull { it.isVideo }
            require(video != null && video.name == VIDEO && video.relativePath == "Movies/$FOLDER/") {
                "Benchmark video fixture differs"
            }
            val pair = sortMedia(items, SortOrder.NEWEST, 0L).zipWithNext().firstOrNull { (a, b) ->
                a.id in ownedIds && b.id in ownedIds && !a.isVideo && !b.isVideo
            }
            require(pair != null) { "No adjacent owned photos in the full Pictures ordering" }
            return BenchmarkSelection(pair.first, pair.second, video)
        }
    }
}

/** Instrumented runner orchestration. A1 is exclusively supplied by the host. */
object BenchmarkRunner {
    fun frameRows(frame: BenchmarkMetric, over: BenchmarkMetric, fixture: BenchmarkFixture,
                  captures: List<BenchmarkFrameRun>): Pair<BenchmarkRow, BenchmarkRow> {
        require((frame to over) in setOf(
            BenchmarkMetric.GRID_4_FRAME to BenchmarkMetric.GRID_4_OVER_BUDGET,
            BenchmarkMetric.GRID_7_FRAME to BenchmarkMetric.GRID_7_OVER_BUDGET,
            BenchmarkMetric.PERSON_SCROLL_FRAME to BenchmarkMetric.PERSON_SCROLL_OVER_BUDGET))
        require(captures.isNotEmpty())
        return BenchmarkRow.measured(frame, fixture, captures.size, captures.flatMap { it.intervalsMs }) to
            BenchmarkRow.measured(over, fixture, captures.size, captures.map { it.overBudgetPercent })
    }

    /** Complete the extra rows only after all required scroll series have
     * actually completed. Optional counters have explicit unavailable IDs.
     * This is still not the canonical report: A1 must be supplied by the host.
     */
    fun extraRows(fixture: BenchmarkFixture, repetitions: Int,
                  frames: List<BenchmarkRow>): List<BenchmarkRow> {
        val required = setOf(BenchmarkMetric.GRID_4_FRAME, BenchmarkMetric.GRID_4_OVER_BUDGET,
            BenchmarkMetric.GRID_7_FRAME, BenchmarkMetric.GRID_7_OVER_BUDGET,
            BenchmarkMetric.PERSON_SCROLL_FRAME, BenchmarkMetric.PERSON_SCROLL_OVER_BUDGET)
        require(repetitions > 0 && frames.size == required.size &&
            frames.map { it.metric }.toSet() == required)
        require(frames.all { it.reason == null && it.fixture == fixture && it.runs == repetitions })
        val catalog = BenchmarkActionCatalog.steps.map { BenchmarkMetric.valueOf(it.action.name) }.toSet()
        return BenchmarkMetric.entries.filterNot { it in catalog }.map { metric ->
            frames.firstOrNull { it.metric == metric } ?:
                BenchmarkRow.unavailable(metric, BenchmarkUnavailable.COUNTER_NOT_INSTRUMENTED)
        }
    }

    fun requireCoverage(bindings: Collection<UsageAction>) {
        val expected = BenchmarkActionCatalog.steps
            .filter { it.availability == BenchmarkAvailability.CONTRACT_READY }
            .map { it.action }.filter { it != UsageAction.A1 }.toSet()
        require(bindings.size == bindings.toSet().size) { "Duplicate runner binding" }
        require(bindings.toSet() == expected) {
            "Runner coverage: missing=${expected - bindings.toSet()}, unexpected=${bindings.toSet() - expected}"
        }
    }

    /** The factory restores the action's starting state outside the timed interval. */
    fun measure(action: UsageAction, fixture: BenchmarkFixture, repetitions: Int,
                prepare: () -> BenchmarkStepPort): BenchmarkRow {
        require(action != UsageAction.A1) { "A1 requires host process-cold evidence" }
        require(repetitions > 0)
        val samples = List(repetitions) {
            BenchmarkActionCatalog.runOne(action, prepare()) / 1_000_000.0
        }
        return BenchmarkRow.measured(BenchmarkMetric.valueOf(action.name), fixture, repetitions, samples)
    }
}
