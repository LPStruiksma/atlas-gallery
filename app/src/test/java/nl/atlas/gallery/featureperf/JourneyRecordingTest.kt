package nl.atlas.gallery.featureperf

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JourneyRecordingTest {
    private suspend fun openPeople(readyAtMs: Long?, restoring: Boolean = true): String {
        var now = 1_000L
        return FrameBudgetJourneys { null }.openPeople(
            tapCategory = { now += 310L },
            tags = {
                when {
                    readyAtMs != null && now - 1_000L >= readyAtMs -> listOf("atlas-people-home")
                    restoring -> listOf("atlas-people-restoring")
                    else -> emptyList()
                }
            },
            clockMs = { now },
            sleep = { now += it }
        )
    }

    @Test fun immediateHomeIncludesTheTap() = runBlocking {
        assertEquals("People shown after 310 ms", openPeople(0L))
    }

    @Test fun restorationBeyondTenSecondsStillReachesContent() = runBlocking {
        assertEquals("People shown after 12660 ms", openPeople(12_660L))
    }

    @Test fun missingHomeDoesNotImplyRestoration() = runBlocking {
        val outcome = FrameBudgetJourneys.JourneyRecording().run {
            FrameBudgetJourneys.Outcome(note = openPeople(null, restoring = false))
        }
        assertEquals("People did not open (no atlas-people-home) after 30000 ms (restoring=false)", outcome.skipped)
    }

    @Test fun skippedJourneyDoesNotDoubleTheNextJourneysGridSpans() = runBlocking {
        val recording = FrameBudgetJourneys.JourneyRecording()
        try {
            val skipped = recording.run {
                recording.begin()
                FrameBudgetJourneys.Outcome(note = openPeople(null))
            }
            assertEquals("People did not open (no atlas-people-home) after 30000 ms (restoring=true)", skipped.skipped)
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
