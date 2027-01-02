package nl.atlas.gallery.featureperf

import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PERF-STALL-NAMES-1 (#2606): a step with a long stop names the code that the main thread stood in. */
class MainThreadWatchTest {
    /** Stands in for Android's main thread: one thread that does what it is handed, in order. */
    private val work = LinkedBlockingQueue<Runnable>()
    private val main = Thread({
        try { while (true) work.take().run() } catch (_: InterruptedException) { }
    }, "a main thread").apply { isDaemon = true; start() }
    private val watch = MainThreadWatch(main, ask = work::put)

    @After fun tearDown() {
        watch.stop()
        main.interrupt()
    }

    private fun onMain(block: () -> Unit) {
        val done = CountDownLatch(1)
        work.put { block(); done.countDown() }
        assertTrue("the main thread is done", done.await(20, TimeUnit.SECONDS))
    }

    /** Holds the main thread until the watch has looked at it a few times. */
    private fun aSlowRead() = Thread.sleep(600)

    @Test fun aLongHoldNamesOurFunctionAndWhatItWaitedIn() {
        watch.start()
        onMain { aSlowRead() }
        val holds = watch.stop()
        assertEquals("$holds", 1, holds.size)
        assertTrue("$holds", holds[0].ms in 400.0..20_000.0)
        val said = MainThreadWatch.describe(holds)!!
        assertTrue(said, said.startsWith("main thread held 1 time over 100 ms: "))
        assertTrue(said, Regex("""\(\d+ % in MainThreadWatchTest\.aSlowRead:\d+: Thread\.sleep\S* \d+ %""").containsMatchIn(said))
    }

    @Test fun aWaitForALockIsCalledOne() {
        val lock = Any()
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val owner = Thread { synchronized(lock) { held.countDown(); release.await(20, TimeUnit.SECONDS) } }.apply { start() }
        assertTrue(held.await(20, TimeUnit.SECONDS))
        watch.start()
        val done = CountDownLatch(1)
        work.put { synchronized(lock) { }; done.countDown() }
        Thread.sleep(600)
        release.countDown()
        assertTrue(done.await(20, TimeUnit.SECONDS))
        owner.join()
        val said = MainThreadWatch.describe(watch.stop())!!
        assertTrue(said, said.contains(" waiting for a lock "))
    }

    @Test fun aHoldThatOutlivesTheStepIsStillToldAndAStepWithoutOneSaysNothing() {
        watch.start()
        work.put { aSlowRead() }
        Thread.sleep(400)
        assertEquals(1, watch.stop().size)
        onMain { }

        watch.start()
        repeat(20) { onMain { Thread.sleep(5) } }
        assertNull(MainThreadWatch.describe(watch.stop().filter { it.ms > 400 }))
        assertEquals("none was running", emptyList<MainThreadWatch.Hold>(), watch.stop())
    }

    /** #2689: the watch over normal use tells each hold once, when it is over, and rests while nobody uses Atlas. */
    @Test fun aWatchThatFollowsTellsEveryHoldOnceAndKeepsNone() {
        val told = LinkedBlockingQueue<String>()
        var inUse = false
        watch.follow({ inUse }) { told.put("noticed"); { hold -> told.put(MainThreadWatch.places(hold)) } }
        onMain { aSlowRead() }
        assertNull("nobody uses Atlas", told.poll())
        inUse = true
        // It looks up from its rest twice a second.
        Thread.sleep(700)
        repeat(2) {
            onMain { aSlowRead() }
            assertEquals("noticed", told.poll(20, TimeUnit.SECONDS))
            val said = told.poll(20, TimeUnit.SECONDS)!!
            assertTrue(said, "MainThreadWatchTest.aSlowRead" in said)
        }
        assertEquals(emptyList<MainThreadWatch.Hold>(), watch.stop())
    }

    private fun at(function: String, line: Int = -1) =
        StackTraceElement(function.substringBeforeLast('.'), function.substringAfterLast('.'), "X.kt", line)

    private fun place(vararg own: StackTraceElement, top: String) = MainThreadWatch.Place(own.toList(), at(top), false)

    @Test fun theInnermostFunctionThatMostLooksShareIsNamed() {
        val app = at("nl.atlas.gallery.MainActivityKt.AtlasApp", 7)
        val viewer = at("nl.atlas.gallery.GalleryViewerKt.Snapshot", 90)
        val holds = listOf(
            MainThreadWatch.Hold(204.4, mapOf(MainThreadWatch.Place(emptyList(), at("android.os.BinderProxy.transactNative"), false) to 4)),
            MainThreadWatch.Hold(946.2, linkedMapOf(
                place(app, viewer, at("nl.atlas.gallery.A.one"), top = "x.Y.a") to 3,
                place(app, viewer, at("nl.atlas.gallery.B.two"), top = "x.Y.b") to 3,
                place(app, viewer, at("nl.atlas.gallery.C.three"), top = "x.Y.c") to 2,
                place(app, at("nl.atlas.gallery.GalleryViewerKt.Snapshot", 91), top = "x.Y.d") to 1,
                place(app, at("nl.atlas.gallery.D.four"), top = "x.Y.e") to 1)),
            MainThreadWatch.Hold(120.0, mapOf(place(app, top = "x.Y.a") to 1)))
        assertEquals("main thread held 3 times over 100 ms: " +
            "946 ms (90 % in GalleryViewerKt.Snapshot:90: Y.a 30 %, Y.b 30 %, Y.c 20 %, 1 other functions), " +
            "204 ms (BinderProxy.transactNative 100 %), 1 shorter", MainThreadWatch.describe(holds))
    }

    @Test fun theSlowestFrameSaysWhenItCameAndWhatItWas() {
        fun frame(atMs: Long, total: Double, vararg stages: Double) =
            FrameSample(atMs * 1_000_000, total, 16.7, stages)
        val frames = listOf(frame(1_000, 12.0), frame(1_300, 945.8, 0.0, 612.4, 3.0, 2.0, 0.0, 0.0, 0.4, 0.0, 320.0), frame(2_400, 30.0))
        assertEquals("slowest frame 946 ms, 0.3 s into the step: animation 612 ms, delay 320 ms",
            FrameAttribution.slowest(frames, 1_000_000_000))
        assertEquals("slowest frame 150 ms, 0.0 s into the step", FrameAttribution.slowest(listOf(frame(0, 150.0)), 0))
        assertNull("no stop of the screen", FrameAttribution.slowest(listOf(frame(0, 99.0)), 0))
    }

    @Test fun onlyWaitsForTheMemoryCleanerInsideTheStepCount() {
        assertEquals("waited for the memory cleaner 2 times, 640 ms (all threads)",
            BlockingGc(7, 900).since(BlockingGc(5, 260))!!.describe())
        assertNull(BlockingGc(5, 260).since(BlockingGc(5, 260)))
        assertNull("the runtime has no counter", BlockingGc(5, 260).since(null))
    }
}
