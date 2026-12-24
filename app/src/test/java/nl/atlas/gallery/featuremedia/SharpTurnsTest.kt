package nl.atlas.gallery.featuremedia

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

/** #2323: tiles that waited out a fast fling ask for their sharp photo over a few frames, in order. */
class SharpTurnsTest {
    private fun frames(tiles: Int, cancelled: Set<Int> = emptySet()): List<List<Int>> = runBlocking {
        val clock = BroadcastFrameClock()
        val now = ArrayList<Int>()
        val jobs = (0 until tiles).map { tile ->
            launch(clock, start = CoroutineStart.UNDISPATCHED) { SharpTurns.await(); now += tile }
        }
        cancelled.forEach { jobs[it].cancel() }
        yield()
        val out = ArrayList<List<Int>>()
        var at = System.nanoTime()
        while (jobs.any { it.isActive }) {
            now.clear()
            at += 8_333_333L
            clock.sendFrame(at)
            repeat(4) { yield() }
            out += now.toList()
            check(out.size < 200) { "Tiles still waiting: ${jobs.count { it.isActive }}" }
        }
        out
    }

    @Test fun aScreenOfTilesTurnsSharpAFewPerFrame() {
        val four = frames(36)
        assertEquals((0 until 36).toList(), four.flatten())
        assertEquals(5, four.maxOf { it.size })
        assertEquals(9, four.size)
        // A dense grid takes more per frame instead of more time.
        val dense = frames(112)
        assertEquals(14, dense.maxOf { it.size })
        assertEquals(112, dense.flatten().size)
        assertEquals(true, dense.size <= 20)
    }

    @Test fun aTileThatScrolledAwayTakesNoTurn() {
        assertEquals(listOf(listOf(1, 3, 4, 5)), frames(6, cancelled = setOf(0, 2)))
    }
}
