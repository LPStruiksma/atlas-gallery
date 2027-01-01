package nl.atlas.gallery.featureperf

import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import nl.atlas.gallery.PerformanceAggregates
import nl.atlas.gallery.PerformanceReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #603: the speed test says where the time of a cold start went. */
class StartStepsTest {
    private var now = 0L
    private val kept = Collections.synchronizedList(mutableListOf<Pair<String, Double>>())
    private val steps = StartSteps({ now }, { key, ms -> kept += key to ms })

    private fun at(ms: Int, step: StartStep) { now = ms * 1_000_000L; steps.reached(step) }

    @Test fun aStartThatCountsLeavesTheFirstTimeOfEachStep() {
        at(140, StartStep.ATLAS)
        at(260, StartStep.SCREEN)
        at(330, StartStep.LIBRARY)
        at(350, StartStep.HANDED)
        assertEquals("nothing before the start counts", 0, kept.size)
        steps.counted()
        assertEquals(listOf("start_atlas_ms" to 140.0, "start_screen_ms" to 260.0, "start_library_ms" to 330.0,
            "start_handed_ms" to 350.0), kept.toList())
        at(700, StartStep.PICTURE)
        at(900, StartStep.PICTURE)
        at(950, StartStep.SCREEN)
        steps.counted()
        assertEquals("the picture came after the first frame, once", "start_picture_ms" to 700.0, kept.last())
        assertEquals(5, kept.size)
    }

    @Test fun aProcessThatDidSomethingElseFirstLeavesNothing() {
        at(150, StartStep.ATLAS)
        at(60_000, StartStep.SCREEN)
        at(60_200, StartStep.PICTURE)
        assertEquals(0, kept.size)
        steps.counted()
        assertEquals(listOf("start_atlas_ms" to 150.0), kept.toList())
    }

    @Test fun manyTilesAndTheFirstFrameAtOnceKeepThePictureOnce() = repeat(200) {
        kept.clear()
        val together = StartSteps({ 5_000_000L }, { key, ms -> kept += key to ms })
        val go = CountDownLatch(1)
        val threads = List(3) { thread { go.await(); together.reached(StartStep.PICTURE) } } +
            thread { go.await(); together.counted() }
        go.countDown()
        threads.forEach(Thread::join)
        assertEquals(listOf("start_picture_ms" to 5.0), kept.toList())
    }

    @Test fun theReportShowsThemInOrder() {
        val samples = PerformanceAggregates()
        assertTrue(PerformanceReport.start(samples).none { it.hasData })
        assertTrue(samples.record("start_library_ms", 330.0))
        val rows = PerformanceReport.start(samples)
        assertEquals(listOf("Start: Atlas itself begins", "Start: its screen begins", "Start: saved photo list read",
            "Start: photo list given to the screen", "Start: first photo has its picture"), rows.map { it.label })
        assertEquals("p50 330 ms · p90 330 ms · p95 330 ms · 1 sample", rows[2].value)
        assertFalse(rows[3].hasData)
    }
}
