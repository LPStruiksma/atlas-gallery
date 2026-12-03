package nl.atlas.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UiEvidenceHarnessTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test
    fun viewDrawnAfterDelayPassesBlankCheck() {
        val viewRef = AtomicReference<DelayedContentView?>()
        compose.setContent {
            AtlasEvidenceHarness(dark = false) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        DelayedContentView(context).also { viewRef.set(it) }
                    }
                )
            }
        }
        compose.waitForIdle()
        val view = requireNotNull(viewRef.get()) { "DelayedContentView did not mount" }
        val drawScheduled = AtomicBoolean(false)
        val beforeLookCalls = AtomicInteger(0)
        val retryLogs = mutableListOf<String>()

        val bitmap = captureNonBlankUiEvidence(
            filename = "harness-delayed-draw.png",
            beforeLook = { beforeLookCalls.incrementAndGet() },
            onRetry = {
                // Schedule the real draw only after the first capture is proven blank,
                // guaranteeing this test exercises the blank -> retry -> drawn transition.
                if (drawScheduled.compareAndSet(false, true)) {
                    view.postDelayed({ view.revealContent() }, 250L)
                }
            },
            logInfo = { tag, message ->
                Log.i(tag, message)
                if (message.contains("retry=")) retryLogs += message
            }
        )
        try {
            assertNull(uiEvidenceProblem(bitmap))
            assertTrue(
                "Expected at least one initial blank capture and retry before passing; " +
                    "beforeLookCalls=${beforeLookCalls.get()} logs=$retryLogs",
                retryLogs.isNotEmpty()
            )
            assertTrue(
                "Expected beforeLook to run on initial look and retries; " +
                    "beforeLookCalls=${beforeLookCalls.get()} retries=${retryLogs.size}",
                beforeLookCalls.get() >= retryLogs.size + 1
            )
            val firstRetry = retryLogs.first()
            assertTrue("Expected blank counts in retry log: $firstRetry",
                firstRetry.contains("is blank:"))
            assertTrue("Expected wait timing in retry log: $firstRetry",
                firstRetry.contains("waitMs=") && firstRetry.contains("elapsedMs="))
            assertTrue("Expected frame timing in retry log: $firstRetry",
                firstRetry.contains("frameMs="))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun viewThatNeverDrawsFailsBlankCheckWithinFiveSeconds() {
        compose.setContent {
            AtlasEvidenceHarness(dark = false) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context -> DelayedContentView(context) }
                )
            }
        }
        compose.waitForIdle()
        val filename = "harness-never-draws.png"
        val startedAt = SystemClock.uptimeMillis()
        val result = try {
            runCatching { saveUiEvidence(filename) }
        } finally {
            // Never leave an undeclared PNG in UI_EVIDENCE_DEVICE_DIR if the assertion regresses.
            val path = "$UI_EVIDENCE_DEVICE_DIR/${uiEvidenceDisplayName(filename)}"
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .executeShellCommand("rm -f $path")
                .close()
        }
        val elapsedMs = SystemClock.uptimeMillis() - startedAt
        val failure = result.exceptionOrNull()
        assertNotNull("Expected saveUiEvidence on a never-drawing screen to fail", failure)
        val message = failure?.message.orEmpty()
        assertTrue("Expected blank-frame counts in failure: $message", message.contains("is blank:"))
        assertTrue("Expected first blank frame counts in failure: $message",
            message.contains("first blank:"))
        assertTrue("Expected retry count in failure: $message",
            message.contains("after ") && message.contains(" retries"))
        assertTrue(
            "Expected saveUiEvidence to fail under the shared 5 s policy (not 10 s), " +
                "took ${elapsedMs}ms: $message",
            elapsedMs in 4_500L..7_500L
        )
    }

    @Test
    fun terminalFailureRetainsOriginalFirstAndLastRejectedPixels() {
        val first = blankFixture(Color.WHITE)
        val middle = blankFixture(Color.BLACK)
        val last = blankFixture(Color.LTGRAY)
        val frames = listOf(first, middle, last)
        var look = 0
        var now = 0L
        val names = mutableListOf<String>()
        val pixels = mutableListOf<Int>()
        val times = mutableListOf<Long>()
        val diagnosticError = IllegalStateException("synthetic diagnostic write failed")
        val warnings = mutableListOf<Throwable>()
        val failure = runCatching {
            captureNonBlankUiEvidence(
                filename = "synthetic.png",
                timeoutMs = 100L,
                takeScreenshot = { frames[look++] },
                clockMs = { now },
                clearAnrObstruction = { 0 to false },
                waitForIdle = { _, _ -> },
                awaitFrames = { _, _ -> now += 50L; listOf(16L, 16L) },
                describeFailureFocus = { "synthetic focused window" },
                retainRejectedFrame = { name, frame ->
                    names += name
                    pixels += frame.bitmap.getPixel(0, 0)
                    times += frame.captureEndedMs
                    assertTrue(frame.problem.contains("is blank:"))
                    if (name.endsWith("-first")) throw diagnosticError
                },
                describeRejectedRoot = { "synthetic root bounds" },
                logWarn = { _, _, error -> warnings += error }
            )
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(failure?.message.orEmpty().contains("first blank:"))
        assertTrue(failure?.message.orEmpty().contains("after 2 retries in 100ms; synthetic focused window"))
        assertEquals(listOf("synthetic.png-rejected-first", "synthetic.png-rejected-terminal"), names)
        assertEquals(listOf(Color.WHITE, Color.LTGRAY), pixels)
        assertEquals(listOf(0L, 100L), times)
        assertEquals(listOf(diagnosticError), warnings)
        assertTrue(failure?.suppressed?.contains(diagnosticError) == true)
        assertTrue(frames.all { it.isRecycled })
    }

    @Test
    fun successfulCaptureDoesNotRetainDiagnosticsOrTakeExtraScreenshots() {
        for (initialBlank in listOf(false, true)) {
            val first = blankFixture(Color.WHITE)
            val healthy = blankFixture(Color.WHITE).apply {
                Canvas(this).drawRect(100f, 300f, 800f, 900f, Paint().apply { color = Color.BLACK })
            }
            var looks = 0
            var now = 0L
            val accepted = captureNonBlankUiEvidence(
                filename = "healthy.png",
                takeScreenshot = { if (looks++ == 0 && initialBlank) first else healthy },
                clockMs = { now },
                clearAnrObstruction = { 0 to false },
                waitForIdle = { _, _ -> },
                awaitFrames = { _, _ -> now += 50L; listOf(16L, 16L) },
                retainRejectedFrame = { _, _ -> error("healthy path retained diagnostics") },
                describeRejectedRoot = { error("healthy path queried root") },
                describeFailureFocus = { error("healthy path queried focus") }
            )
            try {
                assertTrue(accepted === healthy)
                assertEquals(if (initialBlank) 2 else 1, looks)
                assertEquals(initialBlank, first.isRecycled)
                assertNull(uiEvidenceProblem(accepted))
            } finally {
                if (!first.isRecycled) first.recycle()
                accepted.recycle()
            }
        }
    }

    private fun blankFixture(color: Int): Bitmap =
        Bitmap.createBitmap(UI_EVIDENCE_WIDTH, UI_EVIDENCE_HEIGHT, Bitmap.Config.ARGB_8888)
            .apply { eraseColor(color) }

    @Test
    fun awaitDrawnFramesTimeoutCancelsAndReturnsImmutableSnapshot() {
        val pendingCallback = AtomicReference<((Long) -> Unit)?>()
        val frame2CancelCalls = AtomicInteger(0)
        val scheduledCount = AtomicInteger(0)
        var fakeNanos = 1_000_000_000L

        val snapshot = awaitDrawnFramesWithScheduler(
            frames = 2,
            timeoutMs = 25L,
            nowNanos = { fakeNanos },
            scheduleNextFrame = { onFrame ->
                val callIndex = scheduledCount.incrementAndGet()
                if (callIndex == 1) {
                    // Deliver frame 1 immediately, then stall frame 2 until after timeout.
                    fakeNanos += 16_000_000L
                    onFrame(fakeNanos)
                    val noopCancel: () -> Unit = {}
                    noopCancel
                } else {
                    pendingCallback.set(onFrame)
                    val frame2Cancel: () -> Unit = { frame2CancelCalls.incrementAndGet() }
                    frame2Cancel
                }
            }
        )

        assertEquals(listOf(16L), snapshot)
        assertEquals("Expected timeout to cancel outstanding frame-2 callback", 1, frame2CancelCalls.get())

        // Simulate a delayed frame arriving after timeout while iterating the returned list.
        val lateCallback = requireNotNull(pendingCallback.get())
        val observed = mutableListOf<Long>()
        for (interval in snapshot) {
            fakeNanos += 250_000_000L
            lateCallback(fakeNanos)
            observed += interval
        }
        assertEquals(listOf(16L), observed)
        assertEquals(listOf(16L), snapshot)

        // Also verify real Choreographer timeout cancels cleanly and snapshot stays immutable.
        val realSnapshot = awaitDrawnFrames(frames = 200, timeoutMs = 40L)
        val sizeAtTimeout = realSnapshot.size
        assertTrue("Expected real Choreographer timeout before 200 frames, got $sizeAtTimeout",
            sizeAtTimeout < 200)
        awaitDrawnFrames(frames = 2, timeoutMs = 1_500L)
        assertEquals(sizeAtTimeout, realSnapshot.size)
    }

    @Test
    fun waitForBlankRetryLogsFullIdleExceptionAndBoundsWaitToDeadline() {
        var fakeNowMs = 10_000L
        val startedAtMs = 5_120L
        val deadlineMs = startedAtMs + BLANK_WAIT_TIMEOUT_MS // 120 ms remaining
        val events = mutableListOf<String>()
        val loggedWarnings = mutableListOf<Pair<String, Throwable>>()
        val loggedInfos = mutableListOf<String>()
        var observedIdleTimeoutMs = -1L
        var observedFrameTimeoutMs = -1L
        val idleError = TimeoutException("simulated uiAutomation waitForIdle timeout")

        val line = waitForBlankRetry(
            filename = "harness-idle-error.png",
            retry = 3,
            startedAtMs = startedAtMs,
            deadlineMs = deadlineMs,
            problem = "is blank: 59022 of 59040 content samples are one colour (#F0F0F0), only 18 differ",
            onRedraw = {
                events += "redraw"
                fakeNowMs += 20L
            },
            clockMs = { fakeNowMs },
            waitForIdle = { _, timeoutMs ->
                observedIdleTimeoutMs = timeoutMs
                fakeNowMs += 40L
                throw idleError
            },
            awaitFrames = { _, timeoutMs ->
                events += "awaitFrames"
                observedFrameTimeoutMs = timeoutMs
                fakeNowMs += 30L
                listOf(15L, 15L)
            },
            logInfo = { _, message -> loggedInfos += message },
            logWarn = { _, message, error ->
                events += "logWarn"
                loggedWarnings += message to error
            }
        )

        assertEquals(120L, observedIdleTimeoutMs)
        assertEquals(60L, observedFrameTimeoutMs)
        assertEquals(listOf("logWarn", "redraw", "awaitFrames"), events)
        assertEquals(1, loggedWarnings.size)
        assertEquals(idleError, loggedWarnings.single().second)
        assertTrue(loggedWarnings.single().first.contains("simulated uiAutomation waitForIdle timeout"))
        assertEquals(listOf(line), loggedInfos)
        assertTrue("Expected full idle error in retry log: $line",
            line.contains("TimeoutException: simulated uiAutomation waitForIdle timeout"))
        assertTrue("Expected frame timings in retry log: $line",
            line.contains("frameMs=15ms,15ms"))
        assertTrue("Expected bounded waitMs in retry log: $line",
            line.contains("waitMs=90 elapsedMs=4970"))
    }
}

private class DelayedContentView(
    context: Context
) : View(context) {
    private var drawn = false
    private val backgroundPaint = Paint().apply { color = Color.rgb(0xF0, 0xF0, 0xF0) }
    private val contentPaint = Paint().apply { color = Color.rgb(0x1E, 0x4E, 0x8C) }

    fun revealContent() {
        drawn = true
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backgroundPaint)
        if (drawn) {
            canvas.drawRect(
                width * 0.2f,
                height * 0.35f,
                width * 0.8f,
                height * 0.65f,
                contentPaint
            )
        }
    }
}
