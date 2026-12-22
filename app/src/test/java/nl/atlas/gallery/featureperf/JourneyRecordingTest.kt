package nl.atlas.gallery.featureperf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JourneyRecordingTest {
    @Test fun skippedJourneyDoesNotDoubleTheNextJourneysGridSpans() {
        val recording = FrameBudgetJourneys.JourneyRecording()
        try {
            val skipped = recording.run {
                recording.begin()
                throw FrameBudgetJourneys.Skip("People did not open")
            }
            assertEquals("People did not open", skipped.skipped)
            assertFalse(AppTraceSpans.recording)
            assertNull(GridFramePath.sink)

            recording.begin()
            val parts = listOf(GridFramePath.TILE, GridFramePath.HEADER)
            for (part in parts) GridFramePath.measure(part) {}
            val (spans, _) = recording.end()
            assertEquals(parts, spans.map { it.name })
            assertNull(GridFramePath.sink)
        } finally {
            recording.abort()
        }
    }

    @Test fun failureRestoresAnExistingSinkEvenAfterRepeatedCleanup() {
        val previous: (String, Long) -> Unit = { _, _ -> }
        GridFramePath.sink = previous
        try {
            val recording = FrameBudgetJourneys.JourneyRecording()
            val failed = recording.run {
                recording.begin()
                error("gesture failed")
            }
            assertTrue(failed.failed!!.contains("gesture failed"))
            assertFalse(AppTraceSpans.recording)
            recording.abort()
            assertTrue(GridFramePath.sink === previous)
        } finally {
            GridFramePath.sink = null
            AppTraceSpans.stop()
        }
    }
}
