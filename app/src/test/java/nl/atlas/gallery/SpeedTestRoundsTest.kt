package nl.atlas.gallery

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SpeedTestRoundsTest {
    private val full = GalleryMediaGrant(true, true, false)

    @Test fun aChangingCatalogueIsRetriedWithoutContaminatingSuccessfulRounds() = runBlocking {
        var clock = 0L
        var calls = 0
        val result = measureSpeedRounds(SpeedTestSteps.LIBRARY, "Scan", 3, { false },
            { clock }, { full }, wait = { ms ->
                assertEquals(GALLERY_SNAPSHOT_SETTLE_MILLIS, ms)
                clock += ms * 1_000_000
            }) {
            calls++
            clock += calls * 1_000_000L
            if (calls == 2) throw GalleryProviderSnapshotChanged()
            20 + calls
        }
        assertEquals(4, calls)
        assertEquals(listOf(1.0, 3.0, 4.0), result.roundsMs)
        assertEquals(24, result.items)
        assertNull(result.failed)
        assertTrue(SpeedTestReport.line(result).contains("retried"))
        val trace = requireNotNull(SpeedTestReport.problems(listOf(result)))
        assertTrue(trace.contains("GalleryProviderSnapshotChanged"))
        assertTrue(trace.contains("SpeedTestRoundsTest.kt:"))
    }

    @Test fun repeatedChangesStopTheStepWithBothRecordsAndPriorSuccessIntact() = runBlocking {
        var calls = 0
        val result = measureSpeedRounds(SpeedTestSteps.INCREMENTAL_RELOAD, "Reload", 3,
            { false }, System::nanoTime, { full }, wait = {}) {
            if (++calls > 1) throw GalleryProviderSnapshotChanged()
            60
        }
        assertEquals(3, calls)
        assertEquals(1, result.roundsMs.size)
        assertEquals(60, result.items)
        assertNotNull(result.retried)
        assertNotNull(result.failed)
        assertTrue(SpeedTestReport.line(result).contains("stopped"))
    }

    @Test fun stopRevocationAndUnrelatedErrorsNeverRestartAScan() = runBlocking {
        for (case in listOf("stop", "changed", "revoked", "denied", "unrelated")) {
            var grant = full
            var stop = false
            var calls = 0
            val result = measureSpeedRounds(SpeedTestSteps.LIBRARY, "Scan", 1, { stop },
                System::nanoTime, { grant }, wait = {
                    when (case) {
                        "stop" -> stop = true
                        "changed" -> grant = GalleryMediaGrant(false, false, true)
                        else -> fail("Unexpected retry delay for $case")
                    }
                }) {
                calls++
                when (case) {
                    "denied" -> throw SecurityException("permission lost")
                    "unrelated" -> error("invalid row")
                    "revoked" -> grant = GalleryMediaGrant(false, false, false)
                }
                throw GalleryProviderSnapshotChanged()
            }
            assertEquals(case, 1, calls)
            assertNull(case, result.retried)
            assertNotNull(case, result.failed)
            assertNull(case, result.items)
            assertTrue(case, result.roundsMs.isEmpty())
        }
    }

    @Test fun theProductionSettleDelayCanBeCancelledBeforeARetry() = runBlocking {
        var calls = 0
        val worker = launch(start = CoroutineStart.UNDISPATCHED) {
            measureSpeedRounds(SpeedTestSteps.LIBRARY, "Scan", 1, { false }, System::nanoTime,
                { full }) {
                calls++
                throw GalleryProviderSnapshotChanged()
            }
        }
        assertTrue(worker.isActive)
        worker.cancel()
        worker.join()
        assertTrue(worker.isCancelled)
        assertEquals(1, calls)
    }

    @Test(expected = CancellationException::class)
    fun coroutineCancellationPropagates() {
        runBlocking {
            measureSpeedRounds(SpeedTestSteps.LIBRARY, "Scan", 1, { false }, System::nanoTime,
                { full }, wait = { throw CancellationException("stopped") }) {
                throw GalleryProviderSnapshotChanged()
            }
        }
    }

    @Test fun everyRoundSamplesContextOutsideTheTimer() = runBlocking {
        var clock = 0L
        val samples = mutableListOf<Long>()
        val result = measureSpeedRounds("test", "test", 2, { false }, { clock },
            beforeRound = { samples += clock; clock += 100_000_000L },
            afterRound = { samples += clock; clock += 100_000_000L }) {
            clock += 2_000_000L
            1
        }
        assertEquals(listOf(2.0, 2.0), result.roundsMs)
        assertEquals(listOf(0L, 102_000_000L, 202_000_000L, 304_000_000L), samples)
    }

    @Test fun refreshOnlyFallsBackOnUnavailableDeltaWithTheSameGrant() {
        assertEquals(7 to null, benchmarkRefresh(full, { full }, { 7 }, { error("full") }))
        val failure = GalleryDeltaUnavailable()
        val fallback = benchmarkRefresh(full, { full }, { throw failure }, { 9 })
        assertEquals(9, fallback.first)
        assertEquals(failure.stackTraceToString(), fallback.second)
        assertThrows(GalleryProviderSnapshotChanged::class.java) {
            benchmarkRefresh(full, { full }, { throw GalleryProviderSnapshotChanged() }, { error("full") })
        }
        var grant = full
        assertThrows(IllegalStateException::class.java) {
            benchmarkRefresh(full, { grant }, {
                grant = full.copy(images = false)
                throw GalleryDeltaUnavailable()
            }, { error("full") })
        }
    }
}
