package nl.atlas.gallery

import android.app.Activity
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.geometry.Rect
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Real-uptime gesture and frame cadence, matching the existing PERF-A2A witness.
 * Kept local to BENCH-RUN-1 so the existing production witness is unchanged.
 */
internal object BenchmarkRealScroll {
    fun capture(activity: Activity, bounds: Rect): BenchmarkFrameRun {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val origin = IntArray(2)
        var hz = 0f
        instrumentation.runOnMainSync {
            activity.window.decorView.getLocationOnScreen(origin)
            hz = activity.display?.refreshRate ?: 0f
        }
        check(hz > 0f && bounds.height > 0f && bounds.width > 0f)
        val sampler = ChoreographerFrames(instrumentation)
        val captured = try {
            sampler.start()
            injectFling(instrumentation, origin[0] + bounds.center.x,
                origin[1] + bounds.top + bounds.height * .76f,
                origin[1] + bounds.top + bounds.height * .30f)
            val post = sampler.awaitPostGestureFrames(12, 950L)
            val stamps = sampler.stop()
            check(post) { "Expected 12 post-release frames; captured timestamps: $stamps" }
            stamps
        } finally {
            sampler.close()
        }
        return BenchmarkFrameRun(captured, hz.toDouble())
    }

    private fun injectFling(instrumentation: android.app.Instrumentation, x: Float, startY: Float, endY: Float) {
        // Schedule a real-uptime input sequence rather than advancing the
        // Compose test clock. Await the last injected event, not a timer.
        val automation = instrumentation.uiAutomation
        val downAt = SystemClock.uptimeMillis()
        val scheduled = Executors.newSingleThreadScheduledExecutor()
        val finished = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        try {
            for (step in 0..13) {
                scheduled.schedule(Runnable {
                    try {
                        if (failure.get() == null) {
                            val action = when (step) {
                                0 -> MotionEvent.ACTION_DOWN
                                13 -> MotionEvent.ACTION_UP
                                else -> MotionEvent.ACTION_MOVE
                            }
                            val y = when (step) {
                                0 -> startY
                                13 -> endY
                                else -> startY + (endY - startY) * step / 12f
                            }
                            val event = MotionEvent.obtain(
                                downAt, SystemClock.uptimeMillis(), action, x, y, 0)
                            try {
                                event.source = InputDevice.SOURCE_TOUCHSCREEN
                                check(automation.injectInputEvent(event, true)) {
                                    "Real touchscreen injection failed at step " + step
                                }
                            } finally { event.recycle() }
                        }
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                    } finally {
                        if (step == 13) finished.countDown()
                    }
                }, step * 16L, TimeUnit.MILLISECONDS)
            }
            check(finished.await(10, TimeUnit.SECONDS)) { "Scheduled real-time gesture never finished" }
            failure.get()?.let { throw it }
        } finally {
            scheduled.shutdownNow()
        }
    }

    /** Re-arming Choreographer.FrameCallback; records every frameTimeNanos. */
    private class ChoreographerFrames(
        private val instrumentation: android.app.Instrumentation
    ) : AutoCloseable {
        private val stamps = Collections.synchronizedList(ArrayList<Long>())
        @Volatile private var running = false
        @Volatile private var postReleaseLatch: CountDownLatch? = null
        private val stopped = CountDownLatch(1)
        private val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                stamps.add(frameTimeNanos)
                postReleaseLatch?.countDown()
                if (running) Choreographer.getInstance().postFrameCallback(this)
                else stopped.countDown()
            }
        }
        fun start() {
            check(!running)
            running = true
            instrumentation.runOnMainSync { Choreographer.getInstance().postFrameCallback(callback) }
        }
        fun awaitPostGestureFrames(count: Int, timeoutMs: Long): Boolean {
            val latch = CountDownLatch(count)
            postReleaseLatch = latch
            val completed = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            postReleaseLatch = null
            return completed
        }
        fun stop(): List<Long> {
            check(running)
            running = false
            check(stopped.await(5, TimeUnit.SECONDS)) { "Choreographer callback did not stop" }
            return synchronized(stamps) { stamps.toList() }
        }
        override fun close() {
            if (running) {
                running = false
                instrumentation.runOnMainSync {
                    Choreographer.getInstance().removeFrameCallback(callback)
                }
            }
        }
    }


}
