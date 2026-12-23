package nl.atlas.gallery.testkit

import android.graphics.PixelFormat
import android.os.SystemClock
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/** #2223: the hang that cost a shard 55 minutes, made on purpose, and the watch that ends it. */
@RunWith(AndroidJUnit4::class)
class SuiteHangWatchTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun aWaitForAWindowThatClosedGoesOn() {
        val watch = SuiteHangWatch(lookMs = 100L)
        val root = openWindow()
        compose.onNodeWithText(LABEL).assertExists()
        watch.testStarted("SuiteHangWatchTest")
        try {
            waitWhileTheWindowCloses(root) { watch.windowClosed(root) }
            assertTrue("the watch freed the wait", watch.freed > 0)
        } finally {
            watch.close()
        }
        composeStillWorks()
    }

    /** The same hang when nobody tells the watch of the window: the limit ends it. */
    @Test fun aWaitTheWatchCannotFreeEndsAtItsLimitAndTheNextTestRuns() {
        val watch = SuiteHangWatch(limitMs = 3_000L, lookMs = 100L)
        val root = openWindow()
        compose.onNodeWithText(LABEL).assertExists()
        val began = SystemClock.uptimeMillis()
        watch.testStarted("SuiteHangWatchTest cannot be freed")
        try {
            val stopped = runCatching { waitWhileTheWindowCloses(root) {} }.exceptionOrNull()
            assertTrue("the wait was interrupted, not ended: $stopped",
                generateSequence(stopped) { it.cause }.any { it is InterruptedException })
            assertTrue(SystemClock.uptimeMillis() - began >= 3_000L)
        } finally {
            watch.close()
        }
        composeStillWorks()
    }

    /**
     * Closes the only Compose window in the frame `waitForIdle()` waits for, before Compose's own
     * callback in that frame runs. Without [SuiteHangWatch] this test never ends.
     */
    @Test fun probeTheSameWithoutTheRescueHangs() {
        val watch = SuiteHangWatch(limitMs = 20_000L, lookMs = 100L)
        val testThread = Thread.currentThread()
        val root = openWindow()
        compose.onNodeWithText(LABEL).assertExists()
        val closed = AtomicBoolean(false)
        watch.testStarted("SuiteHangWatchTest")
        try {
            val close = object : Runnable {
                override fun run() {
                    // Posted one frame ago, so it runs before what Compose posted since.
                    if (testThread.waitsForAFrame()) {
                        compose.activity.windowManager.removeViewImmediate(root)
                        closed.set(true)
                    } else root.postOnAnimation(this)
                }
            }
            compose.runOnUiThread { root.postOnAnimation(close) }
            // One wait is enough, unless the frame finds the test thread between two looks.
            var waits = 0
            val began = SystemClock.uptimeMillis()
            var stuck: Throwable? = null
            try { while (!closed.get() && waits++ < 100) compose.waitForIdle() } catch (t: Throwable) { stuck = t }
            android.util.Log.i(TEST_KIT_LOG_TAG, "PROBE2223 without the rescue: closed=${closed.get()} waits=$waits " +
                "after ${SystemClock.uptimeMillis() - began} ms: $stuck")
            assertTrue("hung until the limit: $stuck", stuck != null && SystemClock.uptimeMillis() - began >= 20_000L)
            assertTrue("the window closed during one of $waits waits", closed.get())
        } finally {
            watch.close()
        }
        val second = openWindow()
        compose.onNodeWithText(LABEL).assertExists()
        compose.runOnUiThread { compose.activity.windowManager.removeViewImmediate(second) }
    }

    @Test fun aTestPastItsLimitIsInterruptedAndTheNextOneIsNot() {
        val watch = SuiteHangWatch(limitMs = 500L, lookMs = 50L)
        val began = SystemClock.uptimeMillis()
        watch.testStarted("SuiteHangWatchTest over its limit")
        try {
            CountDownLatch(1).await()
            fail("nothing counts this latch down")
        } catch (_: InterruptedException) {
            assertTrue(SystemClock.uptimeMillis() - began >= 500L)
        }
        watch.testFinished()
        assertFalse("no interrupt is left for the next test", Thread.currentThread().isInterrupted)
        watch.testStarted("SuiteHangWatchTest within its limit")
        SystemClock.sleep(200L)
        watch.close()
        SystemClock.sleep(600L)
        assertFalse("a finished test is not interrupted", Thread.currentThread().isInterrupted)
    }

    /**
     * Closes [root], the only Compose window, in the frame `waitForIdle()` waits for, before
     * Compose's own callback in that frame runs. Without [SuiteHangWatch] this never returns.
     */
    private fun waitWhileTheWindowCloses(root: FrameLayout, onClosed: () -> Unit) {
        val testThread = Thread.currentThread()
        val closed = AtomicBoolean(false)
        val close = object : Runnable {
            override fun run() {
                // Posted one frame ago, so it runs before what Compose posted since.
                if (testThread.waitsForAFrame()) {
                    compose.activity.windowManager.removeViewImmediate(root)
                    onClosed()
                    closed.set(true)
                } else root.postOnAnimation(this)
            }
        }
        compose.runOnUiThread { root.postOnAnimation(close) }
        // One wait is enough, unless the frame finds the test thread between two looks.
        var waits = 0
        while (!closed.get() && waits++ < 100) compose.waitForIdle()
        assertTrue("the window closed during one of $waits waits", closed.get())
    }

    private fun composeStillWorks() {
        val second = openWindow()
        compose.onNodeWithText(LABEL).assertExists()
        compose.runOnUiThread { compose.activity.windowManager.removeViewImmediate(second) }
    }

    private fun openWindow(): FrameLayout = compose.runOnUiThread {
        val activity = compose.activity
        FrameLayout(activity).apply {
            setViewTreeLifecycleOwner(activity)
            setViewTreeSavedStateRegistryOwner(activity)
            addView(ComposeView(activity).apply { setContent { Text(LABEL) } })
            activity.windowManager.addView(this, WindowManager.LayoutParams(600, 300,
                WindowManager.LayoutParams.TYPE_APPLICATION,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.OPAQUE))
        }
    }

    private companion object {
        const val LABEL = "a window that closes"
    }
}
