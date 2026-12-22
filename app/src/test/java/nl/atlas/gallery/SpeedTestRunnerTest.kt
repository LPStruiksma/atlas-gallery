package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTestRunnerTest {
    @Test fun missingRefreshPrerequisitesAreDistinct() {
        val grant = GalleryMediaGrant(true, true, false)
        val selected = GalleryMediaGrant(false, false, true)
        assertEquals("media grant changed since scan", SpeedTestRunner.refreshUnavailable(grant, selected, 36))
        assertEquals("full photo and video grant required", SpeedTestRunner.refreshUnavailable(selected, selected, 36))
        assertEquals("provider generations require Android 11", SpeedTestRunner.refreshUnavailable(grant, grant, 29))
        assertNull(SpeedTestRunner.refreshUnavailable(grant, grant, 30))
    }

    @Test fun perRoundConditionsDistinguishTheSharedWorkerFromVisualActivity() {
        val start = "people RUNNING, visual no batch observed (stages completed 1), charging, thermal 0"
        val end = "people RUNNING, visual batch active (stages completed 1), not charging, thermal 2"
        assertEquals("round 2 background: $start, then $end", SpeedTestReport.roundNote(2, start, end))
        assertEquals("round 3 background: $end", SpeedTestReport.roundNote(3, end, end))
    }

    @Test fun privateInputNeverEscapesThroughDecoderFailure() {
        val input = MediaRecord(1L, "content://media/1", "fixture.mp4", "Movies/Private/", 100L, 1L, true)
        val cause = IllegalStateException("decoder 42 failed on ${input.uri}")
        val error = java.io.IOException("read ${input.relativePath}${input.name}", cause)
        val trace = SpeedTestRunner.probeFailure(error, input)
        val report = SpeedTestReport.format(emptyList(), listOf(SpeedTestReport.Result(
            SpeedTestSteps.VIDEO, SpeedTestSteps.labels.getValue(SpeedTestSteps.VIDEO),
            emptyList(), failed = trace)), false, 1.0)
        listOf(input.uri, input.name, input.relativePath).forEach { assertFalse(it in report) }
        assertTrue("Caused by: java.lang.IllegalStateException: decoder 42 failed" in report)
        assertTrue("SpeedTestRunnerTest.kt:" in report)
        assertTrue("no samples (step failed)" in report)
    }
}
