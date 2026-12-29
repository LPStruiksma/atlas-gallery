package nl.atlas.gallery.testkit

import android.app.Activity
import android.app.Application
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * #2223: no single test may hold its shard until the 55-minute job limit. [AtlasRunListener]
 * runs one of these around every test of the suite. It does two things.
 *
 * **Frees a wait for a closed window.** Compose ends every `waitForIdle()` with
 * `waitForNextChoreographerFrame()` (ui-test 1.11.2): it posts a frame callback on the first
 * open window, the callback posts "seen", and the test loops, without a time limit, until it is
 * seen. When Android closes that window before the frame (rotation, font size, night mode), the
 * second post lands on a view without a window. Android keeps it for the day the view gets a
 * window again, so the test loops forever. When the test thread stays in that method for
 * [STUCK_LOOKS] looks in a row and a window closed shortly before, the closed window gets a
 * window for one moment: 1 x 1 px, no focus, no touch, its content taken out first. Android then
 * runs what it kept, and the test goes on with the window that is really there.
 *
 * **Ends a test that runs past [limitMs].** Any other wait without a limit: every thread's stack
 * goes to logcat under [HANG_LOG_TAG] and the test thread is interrupted, so that one test fails
 * where it stood and the rest of the shard still runs. The longest test takes 5.4 minutes.
 *
 * **Records an activity that does not close (#1368).** `ActivityScenario.close()` sometimes ends
 * after 45 seconds in "Activity never becomes requested state [DESTROYED] (last lifecycle
 * transition = PAUSED)", which does not say what it waited for. When a finishing activity is still
 * paused after [closingMs], the stacks of all threads and Android's own view of its activities and
 * transitions go to logcat, once per test. This changes nothing for the test.
 *
 * A test during which no window closes costs nothing but a sleeping thread.
 */
internal class SuiteHangWatch(
    private val limitMs: Long = 600_000L,
    private val lookMs: Long = 1_000L,
    private val closingMs: Long = 10_000L,
) : Application.ActivityLifecycleCallbacks {
    private class Closed(val root: View, val at: Long, var tries: Int = 0)

    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())
    private val closed = ArrayList<Closed>()
    private var registered = false
    private var dog: Thread? = null
    private var interrupted = false
    private val paused = HashMap<Activity, Long>()

    /** What the last test's record of an activity that does not close was about, or null. */
    @Volatile var notClosing: String? = null
        private set

    /** How often this watch gave a closed window its moment. */
    @Volatile var freed = 0
        private set

    /** Call on the thread that runs the test. */
    fun testStarted(name: String) {
        testFinished()
        if (!registered) {
            (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application)
                .registerActivityLifecycleCallbacks(this)
            registered = true
        }
        val testThread = Thread.currentThread()
        notClosing = null
        dog = Thread({ watch(name, testThread) }, "atlas-suite-hang-watch").apply {
            isDaemon = true
            start()
        }
    }

    /** Call on the thread that ran the test. After it returns this watch interrupts nobody. */
    fun testFinished() {
        val stopped = synchronized(lock) {
            dog?.interrupt()
            dog = null
            closed.clear()
            paused.clear()
            if (interrupted) Thread.interrupted() // not into the next test
            interrupted.also { interrupted = false }
        }
        if (stopped) awaitEspressoDone()
    }

    /**
     * An interrupt ends the test's wait, but not the turn of Espresso's loop on the main thread
     * that the test waited for. Whoever uses Espresso or Compose before that turn is over gets
     * "Already interrogating!". The turn may even have to start still: it was posted before the
     * message below, so once that message runs, the turn is over or on the main thread's stack.
     */
    private fun awaitEspressoDone() {
        val until = SystemClock.uptimeMillis() + ESPRESSO_DONE_MS
        val started = CountDownLatch(1)
        main.post { started.countDown() }
        started.await(ESPRESSO_DONE_MS, TimeUnit.MILLISECONDS)
        while (SystemClock.uptimeMillis() < until && Looper.getMainLooper().thread.stackTrace
                .any { it.className == "androidx.test.espresso.base.Interrogator" }) {
            Thread.sleep(20L)
        }
    }

    fun close() {
        testFinished()
        if (registered) (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            as Application).unregisterActivityLifecycleCallbacks(this)
        registered = false
    }

    /** [root] was the root view of a window that has just closed, or is closing now. */
    fun windowClosed(root: View) {
        synchronized(lock) { if (dog != null) closed += Closed(root, SystemClock.uptimeMillis()) }
    }

    private fun watch(name: String, testThread: Thread) {
        val self = Thread.currentThread()
        val started = SystemClock.uptimeMillis()
        var nextLimit = started + limitMs
        var stuck = 0
        try {
            while (true) {
                Thread.sleep(lookMs)
                val now = SystemClock.uptimeMillis()
                if (now >= nextLimit) {
                    dumpAll("$name still runs after ${(now - started) / 1000} s", testThread)
                    synchronized(lock) {
                        if (dog !== self) return
                        interrupted = true
                        testThread.interrupt()
                    }
                    nextLimit = SystemClock.uptimeMillis() + AFTER_INTERRUPT_MS
                }
                if (notClosing == null) recordNotClosing(name, now, testThread)
                val any = synchronized(lock) { closed.isNotEmpty() }
                stuck = if (any && testThread.waitsForAFrame()) stuck + 1 else 0
                if (stuck >= STUCK_LOOKS) {
                    main.post { free(name) }
                    stuck = 0
                } else if (stuck == 0) {
                    // Keep a closed activity's views no longer than a wait can need them.
                    synchronized(lock) { closed.removeAll { now - it.at > KEEP_MS } }
                }
            }
        } catch (_: InterruptedException) {
            // The test ended.
        }
    }

    private fun recordNotClosing(name: String, now: Long, testThread: Thread) {
        val (activity, since) = synchronized(lock) {
            paused.entries.firstOrNull { it.key.isFinishing && now - it.value >= closingMs }?.toPair()
        } ?: return
        val what = "$name: $activity is finishing and still paused after ${now - since} ms (#1368)"
        notClosing = what
        dumpAll(what, testThread)
        for ((command, lines) in listOf(
            "dumpsys activity activities" to 400,
            // The transitions that Android's shell still plays or keeps waiting.
            "dumpsys activity service com.android.systemui/.SystemUIService WMShell" to 400,
            // The home screen takes part in most of them: what it is busy with.
            "timeout 30 su 0 debuggerd -b ${testShell("pidof $LAUNCHER").substringBefore(' ')}" to 1_500,
        )) {
            Log.w(HANG_LOG_TAG, "--- $command ---")
            runCatching { testShell(command) }.getOrElse { "failed: $it" }.lineSequence()
                .filter(String::isNotBlank).take(lines).forEach { Log.w(HANG_LOG_TAG, it) }
        }
    }

    /** Main thread: gives every closed window that has no window now one for a moment. */
    private fun free(name: String) {
        val roots = synchronized(lock) {
            closed.filter { !it.root.isAttachedToWindow && it.root.parent == null && it.tries < MAX_TRIES }
                .onEach { it.tries++ }.map { it.root }
        }
        val host = ActivityLifecycleMonitorRegistry.getInstance()
            .getActivitiesInStage(Stage.RESUMED).firstOrNull()
        if (host == null) {
            Log.w(HANG_LOG_TAG, "$name waits for a closed window; no open activity to help it from")
            return
        }
        for (root in roots) try {
            // Its old content must not start again in the new window.
            (root as? ViewGroup)?.removeAllViews()
            root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    view.removeOnAttachStateChangeListener(this)
                    // [host] can be destroyed by now, which already took the window away.
                    main.post {
                        runCatching { host.windowManager.removeViewImmediate(view) }.onFailure {
                            Log.w(HANG_LOG_TAG, "$name: $view was already gone", it)
                        }
                    }
                }
                override fun onViewDetachedFromWindow(view: View) = Unit
            })
            host.windowManager.addView(root, WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT))
            freed++
            Log.w(HANG_LOG_TAG, "$name waited for a frame of a window that is closed ($root); " +
                "freed it (#2223)")
        } catch (failure: Exception) {
            Log.w(HANG_LOG_TAG, "$name waits for a closed window ($root); could not free it", failure)
        }
    }

    override fun onActivityDestroyed(activity: Activity) {
        synchronized(lock) { paused.remove(activity) }
        activity.window?.peekDecorView()?.let(::windowClosed)
    }
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) {
        synchronized(lock) { paused.remove(activity) }
    }
    override fun onActivityPaused(activity: Activity) {
        synchronized(lock) { if (dog != null) paused[activity] = SystemClock.uptimeMillis() }
    }
    override fun onActivityStopped(activity: Activity) {
        synchronized(lock) { paused.remove(activity) }
    }
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit

    private companion object {
        const val STUCK_LOOKS = 8
        const val MAX_TRIES = 5
        const val KEEP_MS = 15_000L
        const val AFTER_INTERRUPT_MS = 30_000L
        const val ESPRESSO_DONE_MS = 10_000L
        const val LAUNCHER = "com.android.launcher3"
    }
}

/** Whether this thread is in Compose's endless wait for the next frame, past the posting of it. */
internal fun Thread.waitsForAFrame(): Boolean {
    val names = stackTrace.map { it.methodName }
    val wait = names.indexOf("waitForNextChoreographerFrame")
    return wait > 0 && names.subList(0, wait).any { it == "runUntilIdle" }
}
