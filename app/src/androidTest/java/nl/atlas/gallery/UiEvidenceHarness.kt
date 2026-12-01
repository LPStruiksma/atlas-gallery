package nl.atlas.gallery

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.awaitThat

/**
 * #645: a component harness (createComposeRule) that looks like the app, so
 * its UI-evidence screenshots can be judged against the spec. It copies what
 * MainActivity does around every route: dark ATLAS theme, the app's dark
 * system bars, and a DeepBg root Surface whose content colour is readable.
 *
 * [edgeToEdge] = false keeps content clear of the status bar, cutout and
 * navigation bar, as the app's Scaffold routes do. Full-screen routes that
 * handle insets themselves (the viewer) pass true, like MainActivity does.
 *
 * #366: [dark] = false gives the light theme with light system bars, so a
 * direct-mount route (e.g. Stories) renders in both themes with the same
 * status-bar insets the app's Scaffold content Column applies.
 */
@Composable
internal fun AtlasEvidenceHarness(
    edgeToEdge: Boolean = false,
    dark: Boolean = true,
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    SideEffect { view.context.findActivity()?.let { applyAtlasSystemBars(it.window, dark) } }
    AtlasGalleryTheme(dark = dark) {
        Surface(Modifier.fillMaxSize(), color = DeepBg,
            contentColor = MaterialTheme.colorScheme.onBackground) {
            if (edgeToEdge) content()
            else Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                content()
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Galaxy S24+ default display, set by [S24DisplayRule]. */
internal const val UI_EVIDENCE_WIDTH = 1080
internal const val UI_EVIDENCE_HEIGHT = 2340

/**
 * #645: why [bitmap] must not be published as UI evidence, or null when it
 * may. Evidence is at the owner's S24+ size, and its content area (between
 * the status bar and the navigation bar) is not one flat colour: an all-white
 * or all-black frame is a capture taken before anything was drawn.
 */
internal fun uiEvidenceProblem(bitmap: Bitmap): String? {
    val portrait = bitmap.width == UI_EVIDENCE_WIDTH && bitmap.height == UI_EVIDENCE_HEIGHT
    val landscape = bitmap.width == UI_EVIDENCE_HEIGHT && bitmap.height == UI_EVIDENCE_WIDTH
    if (!portrait && !landscape) {
        return "is ${bitmap.width}x${bitmap.height}, not " +
            "${UI_EVIDENCE_WIDTH}x$UI_EVIDENCE_HEIGHT portrait or " +
            "${UI_EVIDENCE_HEIGHT}x$UI_EVIDENCE_WIDTH landscape: " +
            "add S24DisplayRule as the outer rule"
    }
    val pixels = if (bitmap.config == Bitmap.Config.HARDWARE) {
        bitmap.copy(Bitmap.Config.ARGB_8888, false)
    } else bitmap
    try {
        val counts = HashMap<Int, Int>()
        var samples = 0
        val margin = bitmap.height * 8 / 100
        for (y in margin until bitmap.height - margin step BLANK_STRIDE) {
            for (x in 0 until bitmap.width step BLANK_STRIDE) {
                // 4 bits per channel: anti-aliasing noise is not content.
                val c = pixels.getPixel(x, y)
                val key = (c shr 4 and 0x0F0F0F)
                counts[key] = (counts[key] ?: 0) + 1
                samples++
            }
        }
        val (dominant, count) = counts.maxBy { it.value }
        val others = samples - count
        // A single short line of text covers hundreds of samples.
        return if (others * BLANK_RATIO < samples) {
            "is blank: $count of $samples content samples are one colour " +
                "(#%06X), only $others differ".format(dominant shl 4)
        } else null
    } finally {
        if (pixels !== bitmap) pixels.recycle()
    }
}

private const val BLANK_STRIDE = 6
private const val BLANK_RATIO = 2_000
internal const val BLANK_WAIT_TIMEOUT_MS = 5_000L
private const val BLANK_RETRY_IDLE_WINDOW_MS = 50L
private const val BLANK_RETRY_IDLE_TIMEOUT_MS = 250L
private const val BLANK_RETRY_FRAME_WAIT_TIMEOUT_MS = 1_500L
private const val BLANK_RETRY_FRAME_COUNT = 2
internal const val UI_EVIDENCE_LOG_TAG = "ATLAS_EVIDENCE"

/**
 * Core frame-wait loop with synchronized cancellation and an immutable result
 * snapshot. Parameterized on [scheduleNextFrame] so timeout and late-callback
 * races can be verified deterministically as well as against [Choreographer].
 */
internal fun awaitDrawnFramesWithScheduler(
    frames: Int,
    timeoutMs: Long,
    nowNanos: () -> Long = { System.nanoTime() },
    scheduleNextFrame: (onFrame: (Long) -> Unit) -> () -> Unit
): List<Long> {
    if (frames <= 0 || timeoutMs <= 0L) return emptyList()
    val lock = Any()
    val intervalsMs = ArrayList<Long>(frames)
    val done = CountDownLatch(1)
    var cancelled = false
    var lastFrameNanos = nowNanos()
    var pendingCancel: (() -> Unit)? = null
    var scheduleGen = 0
    var activeGen = 0

    lateinit var onFrame: (Long) -> Unit
    fun registerNextFrame() {
        val gen = synchronized(lock) {
            if (cancelled) return
            ++scheduleGen
        }
        val cancel = scheduleNextFrame(onFrame)
        val cancelNow = synchronized(lock) {
            if (cancelled) {
                true
            } else if (gen > activeGen) {
                activeGen = gen
                pendingCancel = cancel
                false
            } else {
                false
            }
        }
        if (cancelNow) {
            cancel()
        }
    }

    onFrame = { frameTimeNanos ->
        val scheduleAgain = synchronized(lock) {
            if (cancelled) {
                false
            } else {
                val deltaMs = ((frameTimeNanos - lastFrameNanos) / 1_000_000L).coerceAtLeast(0L)
                lastFrameNanos = frameTimeNanos
                intervalsMs += deltaMs
                if (intervalsMs.size >= frames) {
                    cancelled = true
                    pendingCancel = null
                    done.countDown()
                    false
                } else {
                    true
                }
            }
        }
        if (scheduleAgain) {
            registerNextFrame()
        }
    }

    registerNextFrame()

    done.await(timeoutMs, TimeUnit.MILLISECONDS)

    val cancelToRun: (() -> Unit)?
    val snapshot = synchronized(lock) {
        cancelled = true
        cancelToRun = pendingCancel
        pendingCancel = null
        intervalsMs.toList()
    }
    cancelToRun?.invoke()
    return snapshot
}

/**
 * Waits for [frames] display frames via [Choreographer] and returns an
 * immutable snapshot of the observed inter-frame intervals in milliseconds.
 * Never throws if the display stalls; cancels outstanding callbacks under a
 * lock on timeout so late frames cannot mutate the returned list.
 */
internal fun awaitDrawnFrames(
    frames: Int = BLANK_RETRY_FRAME_COUNT,
    timeoutMs: Long = BLANK_RETRY_FRAME_WAIT_TIMEOUT_MS
): List<Long> {
    if (frames <= 0 || timeoutMs <= 0L) return emptyList()
    val mainHandler = Handler(Looper.getMainLooper())
    return awaitDrawnFramesWithScheduler(frames = frames, timeoutMs = timeoutMs) { onFrame ->
        val callbackCancelled = AtomicBoolean(false)
        val callback = Choreographer.FrameCallback { frameTimeNanos ->
            if (!callbackCancelled.get()) {
                onFrame(frameTimeNanos)
            }
        }
        mainHandler.post {
            if (!callbackCancelled.get()) {
                Choreographer.getInstance().postFrameCallback(callback)
            }
        }
        val cancel: () -> Unit = {
            if (callbackCancelled.compareAndSet(false, true)) {
                mainHandler.post {
                    Choreographer.getInstance().removeFrameCallback(callback)
                }
            }
        }
        cancel
    }
}

/**
 * Waits for UI idle (logging the full throwable before continuing if idle-wait
 * fails), triggers [onRedraw] if provided, and waits for at least two newly
 * drawn display frames within the remaining [deadlineMs] budget, logging one
 * [UI_EVIDENCE_LOG_TAG] line per retry with wait time, frame timing, idle
 * status, and blank problem.
 */
internal fun waitForBlankRetry(
    filename: String,
    retry: Int,
    startedAtMs: Long,
    deadlineMs: Long,
    problem: String,
    onRedraw: (() -> Unit)? = null,
    clockMs: () -> Long = { SystemClock.uptimeMillis() },
    waitForIdle: (idleWindowMs: Long, timeoutMs: Long) -> Unit = { idleWindowMs, timeoutMs ->
        InstrumentationRegistry.getInstrumentation()
            .uiAutomation.waitForIdle(idleWindowMs, timeoutMs)
    },
    awaitFrames: (frames: Int, timeoutMs: Long) -> List<Long> = ::awaitDrawnFrames,
    logInfo: (tag: String, message: String) -> Unit = { tag, msg -> Log.i(tag, msg) },
    logWarn: (tag: String, message: String, error: Throwable) -> Unit = { tag, msg, err ->
        Log.w(tag, msg, err)
    }
): String {
    val retryStartMs = clockMs()
    val idleTimeoutMs = minOf(
        BLANK_RETRY_IDLE_TIMEOUT_MS,
        (deadlineMs - retryStartMs).coerceAtLeast(0L)
    )
    var idleStatus = "ok"
    if (idleTimeoutMs > 0L) {
        val idleWindowMs = minOf(BLANK_RETRY_IDLE_WINDOW_MS, idleTimeoutMs)
        try {
            waitForIdle(idleWindowMs, idleTimeoutMs)
        } catch (error: Exception) {
            idleStatus = "error(${error.javaClass.name}: ${error.message})"
            logWarn(
                UI_EVIDENCE_LOG_TAG,
                "$filename retry=$retry waitForIdle(${idleWindowMs}ms, ${idleTimeoutMs}ms) " +
                    "failed before redraw/frame fallback: ${error.javaClass.name}: ${error.message}",
                error
            )
        }
    } else {
        idleStatus = "skipped(remainingMs=0)"
    }
    onRedraw?.invoke()
    val frameWaitBudgetMs = minOf(
        BLANK_RETRY_FRAME_WAIT_TIMEOUT_MS,
        (deadlineMs - clockMs()).coerceAtLeast(0L)
    )
    val frameIntervalsMs = if (frameWaitBudgetMs > 0L) {
        awaitFrames(BLANK_RETRY_FRAME_COUNT, frameWaitBudgetMs)
    } else {
        emptyList()
    }
    val nowMs = clockMs()
    val waitMs = (nowMs - retryStartMs).coerceAtLeast(0L)
    val elapsedMs = (nowMs - startedAtMs).coerceAtLeast(0L)
    val frameTiming = if (frameIntervalsMs.isEmpty()) "none"
    else frameIntervalsMs.joinToString(",") { "${it}ms" }
    val line = "$filename retry=$retry waitMs=$waitMs elapsedMs=$elapsedMs " +
        "frameMs=$frameTiming idle=$idleStatus problem=$problem"
    logInfo(UI_EVIDENCE_LOG_TAG, line)
    return line
}

/**
 * Captures a frame and checks [uiEvidenceProblem]. Runs [beforeLook] before
 * every look (logging retries), clears any obstructing system ANR dialogs, and
 * if the capture is blank waits for idle, invokes [onRetry] (such as redrawing
 * resumed windows), and waits for at least two new drawn frames within
 * [timeoutMs] (default 5 s). Every retry wait is capped to the remaining
 * deadline budget and logs one [UI_EVIDENCE_LOG_TAG] line with wait time and
 * frame timing. Fails only if the capture is still blank after [timeoutMs],
 * keeping the first blank frame's numbers in the failure message.
 */
internal fun captureNonBlankUiEvidence(
    filename: String,
    timeoutMs: Long = BLANK_WAIT_TIMEOUT_MS,
    beforeLook: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    takeScreenshot: () -> Bitmap? = {
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
    },
    clockMs: () -> Long = { SystemClock.uptimeMillis() },
    clearAnrObstruction: () -> Pair<Int, Boolean> = {
        clearSystemAnrDialogs() to (visibleSystemAnrRoot() != null)
    },
    awaitFrames: (frames: Int, timeoutMs: Long) -> List<Long> = ::awaitDrawnFrames,
    waitForIdle: (idleWindowMs: Long, timeoutMs: Long) -> Unit = { idleWindowMs, timeout ->
        InstrumentationRegistry.getInstrumentation()
            .uiAutomation.waitForIdle(idleWindowMs, timeout)
    },
    logInfo: (tag: String, message: String) -> Unit = { tag, msg -> Log.i(tag, msg) },
    logWarn: (tag: String, message: String, error: Throwable) -> Unit = { tag, msg, err ->
        Log.w(tag, msg, err)
    },
    describeFailureFocus: () -> String = ::describeFocus
): Bitmap {
    var startedAtMs: Long? = null
    var deadlineMs = 0L
    var firstBlankProblem: String? = null
    var looks = 0
    var retries = 0
    while (true) {
        if (beforeLook != null) {
            if (looks > 0) {
                logInfo(
                    UI_EVIDENCE_LOG_TAG,
                    "$filename look ${looks + 1}: waiting for the captured state again"
                )
            }
            beforeLook()
        }
        looks++
        if (startedAtMs == null) {
            val captureStart = clockMs()
            startedAtMs = captureStart
            deadlineMs = captureStart + timeoutMs
        }
        val (cleared, anrVisible) = clearAnrObstruction()
        if (anrVisible) {
            val nowMs = clockMs()
            check(nowMs < deadlineMs) {
                "System ANR dialog obstructs UI evidence $filename after $cleared " +
                    "recovery actions; ${describeFailureFocus()}"
            }
            val waitBudgetMs = minOf(
                BLANK_RETRY_IDLE_TIMEOUT_MS,
                (deadlineMs - nowMs).coerceAtLeast(0L)
            )
            if (waitBudgetMs > 0L) {
                awaitFrames(BLANK_RETRY_FRAME_COUNT, waitBudgetMs)
            }
            continue
        }
        val bitmap = requireNotNull(takeScreenshot()) { "Screenshot acquisition failed" }
        val problem = uiEvidenceProblem(bitmap)
        if (problem == null) return bitmap
        bitmap.recycle()
        if (firstBlankProblem == null) firstBlankProblem = problem
        val nowMs = clockMs()
        if (nowMs >= deadlineMs) {
            val elapsedMs = (nowMs - startedAtMs).coerceAtLeast(0L)
            error(
                "UI evidence $filename $problem (first blank: $firstBlankProblem) " +
                    "after $retries retries in ${elapsedMs}ms; ${describeFailureFocus()}"
            )
        }
        retries++
        waitForBlankRetry(
            filename = filename,
            retry = retries,
            startedAtMs = startedAtMs,
            deadlineMs = deadlineMs,
            problem = problem,
            onRedraw = onRetry,
            clockMs = clockMs,
            waitForIdle = waitForIdle,
            awaitFrames = awaitFrames,
            logInfo = logInfo,
            logWarn = logWarn
        )
    }
}

/**
 * #366: SystemUI redraws the status-bar icons some time after the window asks
 * for a new appearance, later than Compose goes idle: one CI planning-dark
 * shot (run 44602607148) still had the light theme's dark icons on the dark
 * page. Before a capture after a theme switch, wait (5 s, [awaitThat]) until
 * the status-bar band holds icon ink of the right kind: light on [dark], else dark.
 */
internal fun ComposeTestRule.awaitStatusBarIconInk(dark: Boolean) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val res = instrumentation.targetContext.resources
    val id = res.getIdentifier("status_bar_height", "dimen", "android")
    val band = if (id != 0) res.getDimensionPixelSize(id) else 0
    check(band > 0) { "No status bar height to sample" }
    awaitThat("status-bar icons drawn ${if (dark) "light" else "dark"}", timeoutMs = 5_000L) {
        statusBarInkSamples(instrumentation.uiAutomation.takeScreenshot(), band, dark) >=
            STATUS_INK_MIN
    }
}

private fun statusBarInkSamples(shot: Bitmap?, band: Int, dark: Boolean): Int {
    val bitmap = requireNotNull(shot) { "Screenshot acquisition failed" }
    val pixels = if (bitmap.config == Bitmap.Config.HARDWARE) {
        bitmap.copy(Bitmap.Config.ARGB_8888, false)
    } else bitmap
    try {
        var hits = 0
        for (y in 0 until minOf(band, pixels.height) step 2) {
            for (x in 0 until pixels.width step 2) {
                val c = pixels.getPixel(x, y)
                val l = (0.2126 * Color.red(c) + 0.7152 * Color.green(c) +
                    0.0722 * Color.blue(c)) / 255.0
                if (if (dark) l > 0.65 else l < 0.6) hits++
            }
        }
        return hits
    } finally {
        if (pixels !== bitmap) pixels.recycle()
        bitmap.recycle()
    }
}

/** A clock and a few icons cover hundreds of 2-px samples; noise covers none. */
private const val STATUS_INK_MIN = 40
