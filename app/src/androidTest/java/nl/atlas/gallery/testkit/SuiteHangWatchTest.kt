package nl.atlas.gallery.testkit

import android.app.Activity
import android.app.Application
import android.graphics.PixelFormat
import android.os.Bundle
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
        val limitMs = 3_000L
        val watch = SuiteHangWatch(limitMs = limitMs, lookMs = 100L)
        val maxWindows = 3
        for (window in 1..maxWindows) {
            val root = openWindow()
            compose.onNodeWithText(LABEL).assertExists()
            val closed = AtomicBoolean(false)
            val began = SystemClock.uptimeMillis()
            watch.testStarted("SuiteHangWatchTest cannot be freed")
            try {
                val stopped = runCatching {
                    waitWhileTheWindowCloses(root) { closed.set(true) }
                }.exceptionOrNull()
                val elapsed = SystemClock.uptimeMillis() - began
                // Compose may have seen the frame before the window closed. Only a normal
                // return before the limit warrants setting up the hang with a fresh window.
                if (stopped == null) {
                    assertTrue("wait returned after ${elapsed}ms without an interrupt", elapsed < limitMs)
                    assertTrue("no wait hung across $window closed windows", window < maxWindows)
                    continue
                }
                if (generateSequence(stopped) { it.cause }.none { it is InterruptedException }) throw stopped
                assertTrue("the window closed before the interrupt", closed.get())
                assertTrue(elapsed >= limitMs)
                break
            } finally {
                watch.close()
            }
        }
        composeStillWorks()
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

    /** #1368: here the main thread itself holds the closing activity between "paused" and "stopped". */
    @Test fun anActivityThatDoesNotCloseIsRecordedOnce() {
        val application = compose.activity.application
        val watch = SuiteHangWatch(lookMs = 100L, closingMs = 500L)
        watch.testStarted("SuiteHangWatchTest does not close")
        val gone = CountDownLatch(1)
        val slow = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPaused(activity: Activity) = SystemClock.sleep(1_500L)
            override fun onActivityDestroyed(activity: Activity) = gone.countDown()
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        }
        application.registerActivityLifecycleCallbacks(slow) // after the watch's own
        try {
            assertNull(watch.notClosing)
            compose.activity.run { runOnUiThread { finish() } }
            assertTrue("the activity closed after all", gone.await(30, TimeUnit.SECONDS))
            val record = watch.notClosing.orEmpty()
            assertTrue(record, "is finishing and still paused after" in record)
        } finally {
            application.unregisterActivityLifecycleCallbacks(slow)
            watch.close()
        }
    }

    /**
     * Closes [root], the only Compose window, in the frame `waitForIdle()` waits for, before
     * Compose's own callback if it is still pending. In that case only [SuiteHangWatch] ends the wait.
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
