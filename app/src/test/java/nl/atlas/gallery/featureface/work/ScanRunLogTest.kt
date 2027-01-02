package nl.atlas.gallery.featureface.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/** #2610: what the background scan did with a night, as the diagnostics print it. */
class ScanRunLogTest {
    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "log") }
    private var now = Instant.parse("2027-01-01T01:12:03Z").toEpochMilli()
    private val ms = LongArray(ScanWork.entries.size)
    private val items = LongArray(ScanWork.entries.size)
    private val charging = ScanPower(61, true, 2, 1)

    private var model: String? = null

    private fun log() = ScanRunLog(file, { now }, { now }, { ScanTally.Reading(ms.toList(), items.toList()) }, { model })

    private fun work(work: ScanWork, tookMs: Long, done: Int) {
        now += tookMs
        ms[work.ordinal] += tookMs
        items[work.ordinal] += done.toLong()
    }

    /** Eight minutes of scene batches, as one execution does. */
    private fun execution(log: ScanRunLog, end: ScanEnd, power: ScanPower = charging, why: String? = null) {
        log.begin(charging)
        repeat(160) {
            work(ScanWork.SCENES, 2_000, 4)
            work(ScanWork.COVERS, 500, 1)
            work(ScanWork.GROUPS, 200, 0)
            now += 300
            log.batch { power }
        }
        log.end(end, power, why)
    }

    @Test fun aNightIsOneStretchWithWhatEndedIt() {
        val log = log()
        repeat(3) { execution(log, ScanEnd.TIME_USED); now += 1_000 }
        execution(log, ScanEnd.HEAT, charging.copy(heat = 2))
        now += 5 * 60_000
        execution(log, ScanEnd.STOPPED, ScanPower(80, true, 4, 1), "code 6")
        val (at, line) = log.lines().single()
        assertEquals(Instant.parse("2027-01-01T01:12:03Z"), at)
        assertEquals("45 min, at work 40 min in 5 runs and 800 batches · scenes 3200 in 26 min · covers 800 in 6 min · " +
            "people groups 0 in 2 min · other 4 min · battery 61 % to 80 % · " +
            "went on after its time was used 3x, heat 1x · " +
            "ended: stopped by Android (code 6), plugged in, battery status 4, heat 1", line)
        assertEquals("another process reads the same", log.lines(), log().lines())
    }

    @Test fun aStretchThatItsProcessDidNotOutliveStaysVisible() {
        val first = log()
        first.begin(charging)
        repeat(50) { work(ScanWork.FACES, 1_000, 2); first.batch { charging } }
        assertTrue(first.lines().single().second.contains("ended: still running"))
        now += 2 * 60_000
        // Another process: the file says what the first one had done half a minute before its end.
        val second = log()
        assertTrue(second.lines().single().second, second.lines().single().second
            .startsWith("30 s, at work 30 s in 1 run and 30 batches · faces 60 in 30 s") )
        assertTrue(second.lines().single().second.contains("ended: no record, the process ended first"))
        execution(second, ScanEnd.NOTHING_LEFT)
        assertEquals("a new stretch: nobody knows how the first one ended", 2, second.lines().size)
        assertTrue(second.lines().first().second.endsWith("ended: nothing left to do, plugged in, battery status 2, heat 1"))
    }

    /** #2613: which cores the scene model had, and what it took there. */
    @Test fun aStretchSaysOnWhichCoresTheSceneModelRan() {
        val log = log()
        execution(log, ScanEnd.TIME_USED)
        assertTrue(log.lines().single().second.contains(" · other 48 s · battery "))
        model = "cores 0-3: 2 threads 402 ms, 3 threads 290 ms, 4 threads 231 ms, kept 4"
        execution(log, ScanEnd.TIME_USED)
        // A later process has not found anything yet: what this stretch knew stays.
        model = null
        val next = log()
        execution(next, ScanEnd.TIME_USED)
        val line = next.lines().single().second
        assertTrue(line, line.contains(" · scene model on cores 0-3: 2 threads 402 ms, 3 threads 290 ms, 4 threads 231 ms, kept 4 · battery "))
        assertEquals(next.lines(), log().lines())
    }

    @Test fun theNewestFortyAreKept() {
        val log = log()
        repeat(45) {
            log.begin(charging)
            log.end(ScanEnd.HELD, charging)
            now += 60 * 60_000
        }
        assertEquals(ScanRunLog.KEPT, log.lines().size)
        assertEquals(Instant.ofEpochMilli(now - 60 * 60_000).epochSecond, log.lines().first().first.epochSecond)
        assertEquals(ScanRunLog.KEPT, file.readLines().size)
    }

    /** #2539: a run that waits for the user says so, and a record from before that is still read. */
    @Test fun theTimeItWaitedForTheUserIsNamed() {
        val log = log()
        log.begin(charging)
        work(ScanWork.SCENES, 60_000, 90)
        work(ScanWork.WAITS, 180_000, 2)
        log.end(ScanEnd.TIME_USED, charging)
        val line = log.lines().single().second
        assertTrue(line, line.contains("scenes 90 in 60 s · waits while Atlas was used 2 in 3 min · other 0 s"))
        file.writeText(file.readText().replace(" WAITS=180000/2", ""))
        val older = log().lines().single().second
        assertTrue(older, older.contains("scenes 90 in 60 s · other 3 min"))
    }

    /** #2344: the closer looks for Stories are named, and a record from before them is still read. */
    @Test fun theLooksAtEyesAreNamed() {
        val log = log()
        log.begin(charging)
        work(ScanWork.SCENES, 60_000, 90)
        work(ScanWork.EYES, 120_000, 300)
        log.end(ScanEnd.NOTHING_LEFT, charging)
        val line = log.lines().single().second
        assertTrue(line, line.contains("scenes 90 in 60 s · eyes for Stories 300 in 2 min · other 0 s"))
        file.writeText(file.readText().replace(" EYES=120000/300", ""))
        val older = log().lines().single().second
        assertTrue(older, older.contains("scenes 90 in 60 s · other 2 min"))
    }

    @Test fun aDamagedLineIsLeftOut() {
        execution(log(), ScanEnd.TIME_USED)
        val good = file.readText()
        file.writeText("v1 start=x\n\nsomething else\n$good")
        assertEquals(1, log().lines().size)
        assertNull(ScanStretch.decode("v1 start=1 last=2"))
        // A file that cannot be written costs the scan nothing.
        val nowhere = ScanRunLog(File(folder.root, "no/such/log"), { now }, { now }, { ScanTally.Reading(ms.toList(), items.toList()) })
        execution(nowhere, ScanEnd.TIME_USED)
        assertEquals(1, nowhere.lines().size)
    }
}
