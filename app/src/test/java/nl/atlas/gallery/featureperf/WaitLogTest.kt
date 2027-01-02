package nl.atlas.gallery.featureperf

import java.io.File
import java.time.Instant
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** #2689: what a day of use says in the diagnostics. */
class WaitLogTest {
    @get:Rule val folder = TemporaryFolder()
    private val own = Executors.newSingleThreadExecutor()
    private var now = Instant.parse("2027-01-02T09:00:00Z").toEpochMilli()
    private val file by lazy { File(folder.root, "waits") }

    @After fun tearDown() { own.shutdownNow() }

    private fun log(version: String = "0.63.1") = WaitLog(file, version, own) { now }

    @Test fun aDayIsCountedByScreenWithItsHolds() {
        val log = log()
        repeat(30) { log.answered("Pictures", 20) }
        for (ms in listOf(18L, 120L, 260L, 1_640L)) log.answered("a photo", ms)
        now += 3_600_000
        log.held(1_640, "on a photo, 120 ms after a swipe: 71 % in X.y:88: Object.wait 71 %")
        log.held(300, "on Pictures: BinderProxy.transactNative 100 %")
        log.leftOut()
        val lines = log.lines()
        assertEquals(listOf(
            "Waiting in normal use, 0.63.1" to "since 2027-01-02T09:00:00Z 34 moves, answered after more than 100 ms: 3, " +
                "250 ms: 2, 1 s: 1, longest 1640 ms; main thread held 250 ms or longer 2 times, 1.9 s together, " +
                "longest 1640 ms; 1 move made in a hold left out",
            "Waiting in normal use, 0.63.1, a photo" to
                "4 moves, answered after more than 100 ms: 3, 250 ms: 2, 1 s: 1, longest 1640 ms",
            "Waiting in normal use, 0.63.1, Pictures" to
                "30 moves, answered after more than 100 ms: 0, 250 ms: 0, 1 s: 0, longest 20 ms",
            "Held 2027-01-02T10:00:00Z, 0.63.1" to "300 ms on Pictures: BinderProxy.transactNative 100 %",
            "Held 2027-01-02T10:00:00Z, 0.63.1" to
                "1640 ms on a photo, 120 ms after a swipe: 71 % in X.y:88: Object.wait 71 %"), lines)
        assertEquals(lines[0].second, log.summary())
    }

    @Test fun theRecordOutlivesTheProcessAndAnUpdateStartsItsOwn() {
        log().apply { answered("a photo", 400); held(400, "on a photo: X.y 100 %"); save() }.lines()
        now += 60_000
        val updated = log("0.64.0")
        assertNull("nothing yet in the new version", updated.summary())
        updated.answered("a photo", 30)
        val lines = updated.lines()
        assertEquals(listOf("Waiting in normal use, 0.64.0", "Waiting in normal use, 0.64.0, a photo",
            "Waiting in normal use, 0.63.1", "Waiting in normal use, 0.63.1, a photo", "Held 2027-01-02T09:00:00Z, 0.63.1"),
            lines.map { it.first })
        assertTrue("$lines", "400 ms" in lines[3].second && "30 ms" in lines[1].second)
    }

    @Test fun ofManyHoldsTheNewestAndTheLongestStay() {
        val log = log()
        log.held(5_000, "the longest, long ago")
        repeat(100) { n -> now += 1_000; log.held(300L + n % 7, "number $n") }
        val held = log.lines().filter { it.first.startsWith("Held ") }.map { it.second.substringAfter(" ms ") }
        assertEquals(40, held.size)
        assertEquals("the newest first", List(15) { "number ${99 - it}" }, held.take(15))
        assertEquals("the longest, long ago", held.last())
    }
}
