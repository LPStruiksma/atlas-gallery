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
        val r = SpeedTestReport.Result("people_rebuild", "People grouping, full rebuild",
            listOf(8000.0, 9100.0, 7900.0), items = 263_556)
        assertEquals("people_rebuild · People grouping, full rebuild: median 8000 ms (min 7900 ms, max 9100 ms)" +
            " · 3 rounds · 263556 items", SpeedTestReport.line(r))
    }

    @Test fun skippedAndStoppedStepsKeepTheirReason() {
        assertEquals("person_open · Open the biggest person: skipped (People not ready)",
            SpeedTestReport.line(SpeedTestReport.Result("person_open", "Open the biggest person",
                emptyList(), skipped = "People not ready")))
        val stopped = SpeedTestReport.line(SpeedTestReport.Result("face_find", "Find faces in 3 photos",
            listOf(120.0), items = 2, failed = "FaceModelIntegrityFailure: pin mismatch"))
        assertTrue(stopped, stopped.endsWith("1 round · 2 items · stopped: FaceModelIntegrityFailure: pin mismatch"))
    }

    @Test fun reportStartsWithHeaderAndAppendsPassiveRowsAndDiagnostics() {
        val text = SpeedTestReport.format(
            listOf("App" to "0.14.0", "Rounds" to "5"),
            listOf(SpeedTestReport.Result("library_read", "Read photo library (full MediaStore scan)", listOf(1500.0))),
            cancelled = true, totalMs = 2500.0,
            passive = listOf(PerformanceReport.Row("t", "Open People", "p50 300 ms", true)),
            diagnostics = "ATLAS diagnostics v1 (aggregate-only)\nImages: 10\n")
        val lines = text.lines()
        assertEquals(SpeedTestReport.HEADER, lines[0])
        assertTrue(text.contains("Total: 2500 ms (cancelled)"))
        assertTrue(text.contains("library_read · Read photo library (full MediaStore scan): median 1500 ms · 1 round"))
        assertTrue(text.contains("Recorded while using the app\nOpen People: p50 300 ms"))
        assertTrue(text.contains("ATLAS diagnostics v1 (aggregate-only)\nImages: 10"))
    }

    @Test fun everyStepHasAStableIdAndLabel() {
        assertEquals(10, SpeedTestSteps.labels.size)
        SpeedTestSteps.labels.forEach { (id, label) ->
            assertTrue(id, id.matches(Regex("[a-z_]+")))
            assertTrue(label.isNotBlank())
        }
    }

    @Test fun spreadPicksEvenlyAcrossTheList() {
        assertEquals(listOf(0, 25, 50, 75), SpeedTestRunner.spread((0 until 100).toList(), 4))
        assertEquals(listOf(1, 2), SpeedTestRunner.spread(listOf(1, 2), 4))
    }
}
