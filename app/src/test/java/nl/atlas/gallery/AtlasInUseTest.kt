package nl.atlas.gallery

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What counts as someone using Atlas. */
@OptIn(ExperimentalCoroutinesApi::class)
class AtlasInUseTest {
    @After fun leave() = AtlasInUse.left()

    @Test fun aTouchCountsForTenSecondsAndEachOneAnew() {
        assertFalse(AtlasInUse.now(nowMs = 0))
        AtlasInUse.touched(nowMs = 1_000)
        assertTrue(AtlasInUse.now(nowMs = 1_000))
        assertTrue(AtlasInUse.now(nowMs = 10_999))
        assertFalse(AtlasInUse.now(nowMs = 11_000))
        AtlasInUse.touched(nowMs = 10_500)
        assertTrue(AtlasInUse.now(nowMs = 20_499))
        assertFalse(AtlasInUse.now(nowMs = 20_500))
    }

    @Test fun leavingTheScreenEndsItAtOnce() {
        AtlasInUse.touched(nowMs = 1_000)
        AtlasInUse.left()
        assertFalse(AtlasInUse.now(nowMs = 1_001))
    }

    @Test fun somethingTheUserWaitsForCountsUntilItEndsAlsoWhenItFails() = runTest {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val a = launch { AtlasInUse.during { first.await() } }
        val b = launch { runCatching { AtlasInUse.during { second.await() } } }
        runCurrent()
        assertTrue(AtlasInUse.now(nowMs = 0))
        first.complete(Unit)
        a.join()
        assertTrue(AtlasInUse.now(nowMs = 0))
        second.completeExceptionally(IllegalStateException("synthetic"))
        b.join()
        assertFalse(AtlasInUse.now(nowMs = 0))
    }
}
