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

    private class FakeRetriever(val id: Int) {
        var initialized = false
        var released = false
        var releaseCount = 0
    }

    @Test fun seekPreviewSessionOpensOnceAcrossTwentyPositionsAndReleasesOnce() {
        var opens = 0
        var decodes = 0
        var closes = 0
        val session = ViewerSeekPreviewSession(
            allocate = { opens++; FakeRetriever(opens) },
            initialize = { handle -> handle.initialized = true },
            decode = { handle, timeMs -> decodes++; "retriever-${handle.id}@$timeMs" },
            close = { handle -> handle.released = true; handle.releaseCount++; closes++ }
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
            assertFalse(out.decodeFailed)
        }
        assertEquals(1, opens)
        assertEquals(20, decodes)
        assertEquals(0, closes)

        val closeOutcome = session.closeSession()
        assertEquals(ViewerSeekPreviewSession.CloseStatus.RELEASED, closeOutcome.status)
        assertTrue(closeOutcome.released)
        assertFalse(closeOutcome.failed)
        assertEquals(
            "Double close is a no-op",
            ViewerSeekPreviewSession.CloseStatus.NO_HANDLE,
            session.closeSession().status
        )
        assertEquals(1, closes)

        val afterClose = session.fetchFrame(1_000L)
        assertNull(afterClose.frame)
        assertEquals(1, opens)
        assertEquals(20, decodes)
    }

    @Test fun seekPreviewSessionReleasesAllocatedHandleWhenInitializeFailsAndRetainsRawDiagnostic() {
        ViewerSeekPreviewDiagnostics.clear()
        val privateUri = "file:///storage/emulated/0/DCIM/Camera/Private%20Family%20Clip.mp4"
        val allocatedHandles = mutableListOf<FakeRetriever>()
        val logged = mutableListOf<String>()
        val initError = IllegalArgumentException(
            "setDataSource failed for /storage/emulated/0/DCIM/Camera/Private Family Clip.mp4: status = 0x80000000"
        )
        val session = ViewerSeekPreviewSession<FakeRetriever, String>(
            allocate = { FakeRetriever(allocatedHandles.size + 1).also { allocatedHandles += it } },
            initialize = { throw initError },
            decode = { _, _ -> "never" },
            close = { handle -> handle.released = true; handle.releaseCount++ },
            onFailure = { event ->
                val rec = buildViewerSeekPreviewFailureRecord(
                    stage = event.stage,
                    gestureId = 7L,
                    targetMs = event.targetMs,
                    error = event.error,
                    cleanupError = event.cleanupError,
                    mediaUri = privateUri
                )
                ViewerSeekPreviewDiagnostics.record(rec)
                logged += rec.formatLogMessage()
            }
        )

        val first = session.fetchFrame(100L)
        val second = session.fetchFrame(200L)
        assertNull(first.frame)
        assertNull(second.frame)
        assertSame(initError, first.error)
        assertSame(initError, second.error)
        assertSame(initError, session.lastError)
        assertEquals(
            ViewerSeekPreviewSession.PartialCleanupStatus.RELEASED,
            first.partialCleanupStatus
        )
        assertNull(first.cleanupError)
        assertEquals("Failed initialize should not retry open on every scrub step", 1, allocatedHandles.size)
        assertTrue("Allocated handle MUST be released when initialize fails", allocatedHandles[0].released)
        assertEquals(1, allocatedHandles[0].releaseCount)

        val closeOutcome = session.closeSession()
        assertEquals(ViewerSeekPreviewSession.CloseStatus.NO_HANDLE, closeOutcome.status)
        assertEquals("closeSession must not double-release partially initialized handle", 1, allocatedHandles[0].releaseCount)

        val records = ViewerSeekPreviewDiagnostics.snapshot()
        assertEquals(1, records.size)
        val record = records.single()
        assertEquals(ViewerSeekPreviewFailureStage.OPEN, record.stage)
        assertEquals(7L, record.gestureId)
        assertEquals(IllegalArgumentException::class.java.name, record.errorClass)
        assertTrue(record.errorMessage!!.contains("status = 0x80000000"))
        assertFalse("Private URI path must be omitted", record.errorMessage.contains("Private Family Clip"))
        assertFalse("Private URI path must be omitted from trace", record.stackTrace.contains("Private Family Clip"))
        assertTrue(record.stackTrace.contains("seekPreviewSessionReleasesAllocatedHandleWhenInitializeFails"))
        assertEquals(1, logged.size)
        assertTrue(logged.single().contains("status = 0x80000000"))
    }

    @Test fun seekPreviewSessionPreservesCleanupFailureAlongsideFailedInitialize() {
        ViewerSeekPreviewDiagnostics.clear()
        val allocatedHandles = mutableListOf<FakeRetriever>()
        val initError = IllegalStateException("corrupt moov atom status=0x80000001")
        val cleanupError = RuntimeException("native release binder dead")
        val session = ViewerSeekPreviewSession<FakeRetriever, String>(
            allocate = { FakeRetriever(1).also { allocatedHandles += it } },
            initialize = { throw initError },
            decode = { _, _ -> "never" },
            close = { throw cleanupError },
            onFailure = { event ->
                ViewerSeekPreviewDiagnostics.record(
                    buildViewerSeekPreviewFailureRecord(
                        stage = event.stage,
                        gestureId = 8L,
                        targetMs = event.targetMs,
                        error = event.error,
                        cleanupError = event.cleanupError,
                        mediaUri = "content://media/external/video/media/42"
                    )
                )
            }
        )

        val openOutcome = session.ensureOpen()
        assertFalse(openOutcome.openedNow)
        assertSame(initError, openOutcome.error)
        assertEquals(ViewerSeekPreviewSession.PartialCleanupStatus.FAILED, openOutcome.partialCleanupStatus)
        assertSame(cleanupError, openOutcome.cleanupError)
        assertSame(cleanupError, session.lastCloseError)
        assertTrue("Original exception must carry suppressed cleanup failure", initError.suppressed.contains(cleanupError))
        assertEquals(1, allocatedHandles.size)
        assertEquals(ViewerSeekPreviewSession.CloseStatus.NO_HANDLE, session.closeSession().status)

        val record = ViewerSeekPreviewDiagnostics.snapshot().single()
        assertEquals(ViewerSeekPreviewFailureStage.OPEN, record.stage)
        assertEquals(IllegalStateException::class.java.name, record.errorClass)
        assertEquals(RuntimeException::class.java.name, record.cleanupErrorClass)
        assertTrue(record.cleanupErrorMessage!!.contains("native release binder dead"))
        val formatted = record.formatLogMessage()
        assertTrue(formatted.contains("corrupt moov atom status=0x80000001"))
        assertTrue(formatted.contains("native release binder dead"))
    }

    @Test fun seekPreviewSessionRetainsDecodeAndCloseFailureDiagnosticsWithoutFalseSuccessRelease() {
        ViewerSeekPreviewDiagnostics.clear()
        val privateUri = "content://media/external/video/media/9911"
        val decodeError = RuntimeException("decoder returned error -1010 for $privateUri")
        val closeError = RuntimeException("native release failed errno=EIO")
        val session = ViewerSeekPreviewSession<FakeRetriever, String>(
            allocate = { FakeRetriever(1) },
            initialize = { it.initialized = true },
            decode = { _, t -> if (t == 100L) throw decodeError else "frame:$t" },
            close = { throw closeError },
            onFailure = { event ->
                ViewerSeekPreviewDiagnostics.record(
                    buildViewerSeekPreviewFailureRecord(
                        stage = event.stage,
                        gestureId = 11L,
                        targetMs = event.targetMs,
                        error = event.error,
                        cleanupError = event.cleanupError,
                        mediaUri = privateUri
                    )
                )
            }
        )

        val badStep = session.fetchFrame(100L)
        assertNull(badStep.frame)
        assertTrue(badStep.decodeFailed)
        assertSame(decodeError, badStep.error)

        // Nonfatal fallback: next scrub step on the same open handle still succeeds.
        val okStep = session.fetchFrame(200L)
        assertEquals("frame:200", okStep.frame)
        assertNull(okStep.error)
        assertFalse(okStep.decodeFailed)

        // Cleanup failure must NOT report successful release.
        val closeOutcome = session.closeSession()
        assertEquals(ViewerSeekPreviewSession.CloseStatus.FAILED, closeOutcome.status)
        assertFalse(closeOutcome.released)
        assertTrue(closeOutcome.failed)
        assertSame(closeError, closeOutcome.error)
        assertSame(closeError, session.lastCloseError)
        assertEquals(ViewerSeekPreviewSession.CloseStatus.NO_HANDLE, session.closeSession().status)

        val records = ViewerSeekPreviewDiagnostics.snapshot()
        assertEquals(2, records.size)
        assertEquals(ViewerSeekPreviewFailureStage.DECODE, records[0].stage)
        assertEquals(100L, records[0].targetMs)
        assertTrue(records[0].errorMessage!!.contains("-1010"))
        assertFalse(records[0].errorMessage!!.contains("9911"))
        assertFalse(records[0].stackTrace.contains("9911"))

        assertEquals(ViewerSeekPreviewFailureStage.CLOSE, records[1].stage)
        assertNull(records[1].targetMs)
        assertEquals(RuntimeException::class.java.name, records[1].errorClass)
        assertTrue(records[1].errorMessage!!.contains("errno=EIO"))
        assertTrue(records[1].stackTrace.contains("seekPreviewSessionRetainsDecodeAndCloseFailureDiagnosticsWithoutFalseSuccessRelease"))
    }

    @Test fun stripPrivateMediaUriOmitsPrivateUriValuesOnlyWhileKeepingErrorDetails() {
        val fileUri = "file:///storage/emulated/0/DCIM/Camera/My%20Private%20Clip.mp4"
        val fileMsg = "java.io.FileNotFoundException: /storage/emulated/0/DCIM/Camera/My Private Clip.mp4: open failed: ENOENT (No such file or directory)"
        val strippedFile = stripPrivateMediaUri(fileMsg, fileUri)!!
        assertFalse(strippedFile.contains("My Private Clip"))
        assertFalse(strippedFile.contains("/storage/emulated/0/DCIM"))
        assertTrue(strippedFile.contains("java.io.FileNotFoundException"))
        assertTrue(strippedFile.contains("ENOENT (No such file or directory)"))

        val contentUri = "content://media/external/video/media/12345"
        val permMsg = "Permission Denial: reading MediaProvider uri content://media/external/video/media/12345 from pid=100 requires READ_MEDIA_VIDEO"
        val strippedContent = stripPrivateMediaUri(permMsg, contentUri)!!
        assertFalse(strippedContent.contains("12345"))
        assertTrue(strippedContent.contains("Permission Denial"))
        assertTrue(strippedContent.contains("READ_MEDIA_VIDEO"))

        val plainMsg = "setDataSource failed: status = 0x80000000"
        assertEquals(plainMsg, stripPrivateMediaUri(plainMsg, contentUri))
    }

    @Test fun serializedSeekSessionNeverOverlapsDecodeAndCloseOnCancel() = runBlocking {
        val decodeEntered = CountDownLatch(1)
        val allowDecodeExit = CountDownLatch(1)
        val inNativeCall = AtomicBoolean(false)
        val overlapDetected = AtomicBoolean(false)
        val closedCount = AtomicInteger(0)

        val dispatcher = Dispatchers.IO.limitedParallelism(1)
        val session = ViewerSeekPreviewSession(
            allocate = { "native-handle" },
            initialize = { },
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
