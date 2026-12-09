package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceReportTest {
    @Test fun emptyAggregatesSayNoDataYetNeverZero() {
        val rows = PerformanceReport.overview(PerformanceAggregates())
        assertEquals(listOf("Cold start to cached photos", "Grid frame time",
            "Face scanning", "Visual indexing", "Java heap / maximum"), rows.map { it.label })
        rows.forEach {
            assertEquals(PerformanceReport.NO_DATA, it.value)
            assertFalse(it.hasData)
        }
    }

    @Test fun instrumentedActionsSayNoDataYetAndUnhookedSayNotMeasured() {
        val rows = PerformanceReport.actions(PerformanceAggregates())
        assertEquals(22, PerformanceReport.actionLabels.size)
        assertEquals(19, rows.size)
        assertEquals((1..22).filterNot { it in setOf(1, 2, 5, 8) }.map { "atlas-perf-action_a${it}_ms" }, rows.dropLast(1).map { it.tag })
        rows.take(7).forEach { assertEquals(PerformanceReport.NO_DATA, it.value) }
        rows.drop(7).dropLast(1).forEach { assertEquals(PerformanceReport.NOT_MEASURED, it.value) }
        assertEquals("atlas-perf-action_a3_ms", rows.first().tag)
        assertEquals("atlas-perf-action_a22_ms", rows[17].tag)
        assertEquals("atlas-perf-warm_resume_ms", rows.last().tag)
        assertEquals(PerformanceReport.NO_DATA, rows.last().value)
    }

    @Test fun warmResumeShowsCountMedianAndP90WithoutDuplicatingCold() {
        val p = PerformanceAggregates()
        listOf(20.0, 10.0, 40.0).forEach { p.record("warm_resume_ms", it) }
        val row = PerformanceReport.actions(p).single { it.tag == "atlas-perf-warm_resume_ms" }
        assertEquals("p50 20 ms · p90 40 ms · p95 40 ms · 3 samples", row.value)
        assertTrue(row.hasData)
        assertFalse(PerformanceReport.overview(p).first().hasData)
    }

    @Test fun labelsAreHumanWithoutInternalKeys() {
        val p = PerformanceAggregates()
        val labels = (PerformanceReport.overview(p) + PerformanceReport.actions(p)).map { it.label }
        labels.forEach {
            assertFalse("internal id in label: $it", Regex("""\bA\d{1,2}\b""").containsMatchIn(it))
            assertFalse("snake_case in label: $it", it.contains('_'))
        }
    }

    @Test fun populatedValuesShowUnitsPercentilesAndSampleCounts() {
        val p = PerformanceAggregates()
        listOf(412.0, 380.0, 690.0).forEach { p.record("cold_start_ms", it) }
        p.record("action_a3_ms", 8.25)
        listOf(9.0, 18.0, 30.0, 12.0).forEach { p.record("grid_frame_ms", it) }
        listOf(0.0, 1.0, 0.0, 0.0).forEach { p.record("grid_frame_over_budget", it) }
        p.record("face_photos_min", 45.4)
        listOf(0.2, 0.41, 0.33).forEach { p.record("heap_fraction", it) }
        val rows = PerformanceReport.overview(p).associateBy { it.tag }
        assertEquals("p50 412 ms · p90 690 ms · p95 690 ms · 3 samples",
            rows.getValue("atlas-perf-cold_start_ms").value)
        assertEquals("p50 8.3 ms · p90 8.3 ms · p95 8.3 ms · 1 sample",
            PerformanceReport.actions(p).first().value)
        assertEquals("p50 12 ms · p90 30 ms · p95 30 ms · 4 samples · 25.0% over frame budget",
            rows.getValue("atlas-perf-grid_frame_ms").value)
        assertEquals("p50 45 photos/min · p90 45 photos/min · p95 45 photos/min · 1 sample",
            rows.getValue("atlas-perf-face_photos_min").value)
        assertEquals("Peak 41% of maximum · 3 samples",
            rows.getValue("atlas-perf-heap_fraction").value)
        assertEquals(PerformanceReport.NO_DATA, rows.getValue("atlas-perf-visual_photos_min").value)
        assertTrue(rows.getValue("atlas-perf-cold_start_ms").hasData)
    }

    @Test fun swapPersonRowsAreHumanInFlowOrderAndShowTheirSamples() {
        // SWAP-L1 (#1531).
        val p = PerformanceAggregates()
        val empty = PerformanceReport.swap(p)
        assertEquals(listOf("Swap person: list people", "Swap person: get the person's photos",
            "Swap person: find the face", "Swap person: first version",
            "Swap person: each later version"), empty.map { it.label })
        assertEquals(PerformanceAggregates.SWAP_KEYS.map { "atlas-perf-$it" }, empty.map { it.tag })
        empty.forEach { assertEquals(PerformanceReport.NO_DATA, it.value); assertFalse(it.hasData) }
        empty.forEach { assertFalse("snake_case in label: ${it.label}", it.label.contains('_')) }
        assertTrue(p.record("swap_refs_ms", 1_250.0))
        val refs = PerformanceReport.swap(p)[1]
        assertTrue(refs.hasData)
        assertTrue(refs.value, refs.value.contains("1250 ms") && refs.value.contains("1 sample"))
        // Only the fixed keys are accepted.
        assertFalse(p.record("swap_person_name_ms", 1.0))
    }
}
