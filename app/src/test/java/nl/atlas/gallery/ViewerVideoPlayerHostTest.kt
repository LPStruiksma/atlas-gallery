package nl.atlas.gallery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * PERF-VIDEO-1 (#1223): JVM unit tests for viewer-lifetime lazy player
 * ownership and gesture-scoped serialized seek-preview retriever lifecycle.
 */
class ViewerVideoPlayerHostTest {

    private class FakePlayer(val id: Int) {
        val events = mutableListOf<String>()
        var released = false
    }

    @Test fun lazyCreationAllocatesZeroPlayersUntilFirstAcquire() {
        var creates = 0
        val host = ViewerVideoPlayerHost(
            createPlayer = { FakePlayer(++creates) },
            loadMedia = { p, uri, pos -> p.events += "load:$uri@$pos" },
            pausePlayer = { p -> p.events += "pause" },
            stopAndClearPlayer = { p -> p.events += "stopClear" },
            releasePlayer = { p -> p.released = true; p.events += "release" }
        )
        assertFalse(host.hasPlayer())
        host.pauseIfActive()
        host.release()
        assertEquals("Never created when no video page settled", 0, creates)
    }

    @Test fun tenVideoLandingsReuseOnePlayerAndReleaseOnViewerClose() {
        var creates = 0
        var releases = 0
        val events = mutableListOf<String>()
        val host = ViewerVideoPlayerHost(
            createPlayer = { FakePlayer(++creates) },
            loadMedia = { p, uri, pos ->
                events += "load:${p.id}:$uri@$pos"
                p.events += "load:$uri@$pos"
            },
            pausePlayer = { p -> events += "pause:${p.id}" },
            stopAndClearPlayer = { p -> events += "stopClear:${p.id}" },
            releasePlayer = { p ->
                releases++
                p.released = true
                events += "release:${p.id}"
            }
        )

        var firstPlayer: FakePlayer? = null
        for (i in 0 until 10) {
            val res = requireNotNull(host.acquireAndLoad(
                uri = "content://synthetic/video/$i",
                startPositionMs = i * 500L,
                beforePrepare = { p, token ->
                    assertTrue(host.isOwner(token))
                    events += "listener:${p.id}:$i"
                }
            ))
            if (i == 0) {
                assertTrue(res.created)
                firstPlayer = res.player
            } else {
                assertFalse("Landing $i must reuse existing player", res.created)
                assertSame(firstPlayer, res.player)
            }
            // Listener must be attached strictly before loadMedia/prepare.
            val listenerIdx = events.indexOf("listener:${res.player.id}:$i")
            val loadIdx = events.indexOf("load:${res.player.id}:content://synthetic/video/$i@${i * 500L}")
            assertTrue("beforePrepare must precede loadMedia", listenerIdx in 0 until loadIdx)

            host.detach(res.token) { p -> events += "checkpoint:${p.id}:$i" }
            assertFalse(host.isOwner(res.token))
        }

        assertEquals("Exactly one player created across 10 video landings", 1, creates)
        assertEquals("Player stays alive while viewer is open", 0, releases)
        assertTrue(host.hasPlayer())

        host.release()
        host.release() // idempotent
        assertEquals("Viewer close releases player once", 1, releases)
        assertFalse(host.hasPlayer())
        assertTrue(firstPlayer!!.released)
    }

    @Test fun takeoverDetachesPreviousOwnerAndIgnoresStaleDetach() {
        var creates = 0
        val log = mutableListOf<String>()
        val host = ViewerVideoPlayerHost(
            createPlayer = { FakePlayer(++creates) },
            loadMedia = { _, uri, _ -> log += "load:$uri" },
            pausePlayer = { log += "pause" },
            stopAndClearPlayer = { log += "stopClear" },
            releasePlayer = { log += "release" }
        )

        val a = requireNotNull(host.acquireAndLoad(
            uri = "vA",
            startPositionMs = 0L,
            onForceDetach = { log += "forceDetach:A" }
        ))
        val b = requireNotNull(host.acquireAndLoad(
            uri = "vB",
            startPositionMs = 1200L,
            onForceDetach = { log += "forceDetach:B" }
        ))

        assertFalse(host.isOwner(a.token))
        assertTrue(host.isOwner(b.token))
        assertEquals(listOf("load:vA", "forceDetach:A", "stopClear", "load:vB"), log)

        // Late disposal from page A must be a no-op and leave page B active.
        host.detach(a.token) { log += "staleDetach:A" }
        assertTrue(host.isOwner(b.token))
        assertEquals(listOf("load:vA", "forceDetach:A", "stopClear", "load:vB"), log)

        host.release()
        assertEquals(
            listOf("load:vA", "forceDetach:A", "stopClear", "load:vB", "forceDetach:B", "release"),
            log
        )
    }

    @Test fun pauseKeepsPlayerWhileBackgroundStopReleasesAndForegroundRecreatesLazily() {
        var creates = 0
        var pauses = 0
        var releases = 0
        var forcedDetaches = 0
        val host = ViewerVideoPlayerHost(
            createPlayer = { FakePlayer(++creates) },
            loadMedia = { _, _, _ -> },
            pausePlayer = { pauses++ },
            stopAndClearPlayer = { },
            releasePlayer = { releases++ }
        )

        val first = requireNotNull(host.acquireAndLoad(
            uri = "v1",
            startPositionMs = 0L,
            onForceDetach = { forcedDetaches++ }
        ))
        assertEquals(1, creates)

        // ON_PAUSE pauses without releasing.
        host.pauseIfActive()
        assertEquals(1, pauses)
        assertEquals(0, releases)
        assertTrue(host.isOwner(first.token))

        // ON_STOP releases and force-detaches active page.
        val epochBefore = host.foregroundEpoch
        host.releaseForBackground()
        assertTrue(host.isBackgrounded)
        assertEquals(1, forcedDetaches)
        assertEquals(1, releases)
        assertFalse(host.hasPlayer())
        assertNull("Acquire while backgrounded must not allocate", host.acquireAndLoad("v1", 500L))
        assertEquals(1, creates)

        // ON_START returns to foreground, bumps epoch, and allows lazy re-acquire.
        host.onForeground()
        assertFalse(host.isBackgrounded)
        assertEquals(epochBefore + 1, host.foregroundEpoch)
        val second = requireNotNull(host.acquireAndLoad("v1", 500L))
        assertTrue(second.created)
        assertEquals(2, creates)
        assertTrue(host.isOwner(second.token))

        host.release()
        assertEquals(2, releases)
    }

    @Test fun mainThreadGuardRejectsOffMainCalls() {
        var onMain = true
        val host = ViewerVideoPlayerHost(
            createPlayer = { FakePlayer(1) },
            loadMedia = { _, _, _ -> },
            pausePlayer = { },
            stopAndClearPlayer = { },
            releasePlayer = { },
            checkMainThread = { check(onMain) { "not on main" } }
        )
        onMain = false
        val failure = runCatching { host.acquireAndLoad("v1", 0L) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertFalse(host.hasPlayer())
    }

    @Test fun seekPreviewSessionOpensOnceAcrossTwentyPositionsAndReleasesOnce() {
        var opens = 0
        var decodes = 0
        var closes = 0
        val session = ViewerSeekPreviewSession(
            open = { opens++; "retriever-$opens" },
            decode = { handle, timeMs -> decodes++; "$handle@$timeMs" },
            close = { closes++ }
        )

        val early = session.ensureOpen()
        assertTrue(early.openedNow)
        assertEquals(1, opens)
        assertFalse(session.ensureOpen().openedNow)

        for (step in 0 until 20) {
            val out = session.fetchFrame(step * 500L)
            assertFalse(out.openedNow)
            assertEquals("retriever-1@${step * 500L}", out.frame)
            assertNull(out.error)
        }
        assertEquals(1, opens)
        assertEquals(20, decodes)
        assertEquals(0, closes)

        assertTrue(session.closeSession())
        assertFalse("Double close is a no-op", session.closeSession())
        assertEquals(1, closes)

        val afterClose = session.fetchFrame(1_000L)
        assertNull(afterClose.frame)
        assertEquals(1, opens)
        assertEquals(20, decodes)
    }

    @Test fun seekPreviewSessionHandlesCorruptOpenAndDecodeErrorsWithoutRetryingOpen() {
        var opens = 0
        val failedOpen = ViewerSeekPreviewSession<String, String>(
            open = { opens++; throw IllegalArgumentException("corrupt header") },
            decode = { _, _ -> "never" },
            close = { }
        )
        val first = failedOpen.fetchFrame(100L)
        val second = failedOpen.fetchFrame(200L)
        assertNull(first.frame)
        assertNull(second.frame)
        assertNotNull(failedOpen.lastError)
        assertEquals("Failed open should not retry every scrub step", 1, opens)
        assertFalse(failedOpen.closeSession())

        var closes = 0
        val badDecode = ViewerSeekPreviewSession<String, String>(
            open = { "ok" },
            decode = { _, t -> if (t == 100L) throw RuntimeException("bad frame") else "frame:$t" },
            close = { closes++ }
        )
        val errOut = badDecode.fetchFrame(100L)
        assertNull(errOut.frame)
        assertNotNull(errOut.error)
        assertEquals("frame:200", badDecode.fetchFrame(200L).frame)
        assertTrue(badDecode.closeSession())
        assertEquals(1, closes)
    }

    @Test fun serializedSeekSessionNeverOverlapsDecodeAndCloseOnCancel() = runBlocking {
        val decodeEntered = CountDownLatch(1)
        val allowDecodeExit = CountDownLatch(1)
        val inNativeCall = AtomicBoolean(false)
        val overlapDetected = AtomicBoolean(false)
        val closedCount = AtomicInteger(0)

        val dispatcher = Dispatchers.IO.limitedParallelism(1)
        val session = ViewerSeekPreviewSession(
            open = { "native-handle" },
            decode = { _, t ->
                assertTrue(inNativeCall.compareAndSet(false, true))
                try {
                    decodeEntered.countDown()
                    allowDecodeExit.await(5, TimeUnit.SECONDS)
                    "frame:$t"
                } finally {
                    inNativeCall.set(false)
                }
            },
            close = {
                if (inNativeCall.get()) overlapDetected.set(true)
                closedCount.incrementAndGet()
            }
        )

        val job = launch(Dispatchers.Default) {
            try {
                withContext(dispatcher) { session.ensureOpen() }
                withContext(dispatcher) { session.fetchFrame(1_500L) }
            } finally {
                withContext(NonCancellable + dispatcher) {
                    session.closeSession()
                }
            }
        }

        assertTrue(decodeEntered.await(5, TimeUnit.SECONDS))
        val canceler = launch(Dispatchers.Default) { job.cancelAndJoin() }
        // Let native decode finish after cancellation was requested.
        allowDecodeExit.countDown()
        canceler.join()

        assertFalse("close() must never overlap an in-flight decode()", overlapDetected.get())
        assertEquals(1, closedCount.get())
    }
}
