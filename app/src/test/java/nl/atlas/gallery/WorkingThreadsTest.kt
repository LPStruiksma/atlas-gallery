package nl.atlas.gallery

import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #2689: what holds Atlas up for minutes shows its place in the speed test and the diagnostics. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkingThreadsTest {
    private val lock = Any()

    private fun waitsForThePeopleRead() = synchronized(lock) { }

    @Test fun aThreadThatWaitsForAnotherShowsWhereAndThatItWaits() {
        val started = CountDownLatch(1)
        val waiting = synchronized(lock) {
            thread { started.countDown(); waitsForThePeopleRead() }.also {
                started.await()
                while (it.state != Thread.State.BLOCKED) Thread.onSpinWait()
                val lines = WorkingThreads.now()
                val at = lines.indexOfFirst { line -> "WorkingThreadsTest.waitsForThePeopleRead:" in line }
                assertTrue("$lines", at > 0)
                assertEquals("Working thread, BLOCKED:", lines.subList(0, at).last { line -> line.endsWith(":") })
                assertTrue("only names of functions: $lines", lines.all { line ->
                    line.endsWith(":") || line.startsWith("  at ") || line.startsWith("  ... ") })
            }
        }
        waiting.join()
    }

    @Test fun onlyAStepThatGoesOnIsLookedAt() = runBlocking {
        var looked = 0
        val looks = LongStepLooks(listOf(30L, 60L)) { listOf("Working thread, BLOCKED:", "  at place ${++looked}") }
        assertEquals(7, looks.during("Search photos") { 7 })
        assertNull(looks.text())
        looks.during("People ready to read") { while ("place 2" !in looks.text().orEmpty()) delay(5) }
        assertEquals("Still busy after 0 s: People ready to read\nWorking thread, BLOCKED:\n  at place 1\n\n" +
            "Still busy after 0 s: People ready to read\nWorking thread, BLOCKED:\n  at place 2", looks.text())
    }
}
