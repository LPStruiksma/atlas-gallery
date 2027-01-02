package nl.atlas.gallery

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ViewTreeObserver
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import nl.atlas.gallery.featureperf.FrameBudgetJourneys
import nl.atlas.gallery.featureperf.FrameSample
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/**
 * #2689: the speed test's own fingers in the real MainActivity: every step of v5 finds its page, does what it
 * says and leaves Atlas where the next step can begin. The times of a JVM test mean nothing and are not looked at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SpeedTestJourneysInTheAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(List(120) { n ->
        val video = n == 4
        FakePicture("IMG_2689_%03d.%s".format(n, if (video) "mp4" else "png"), "DCIM/Harbour/",
            1_790_000_000_000L - n * 60_000L, isVideo = video, favourite = n in 6..8)
    })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    @Test fun everyNewStepReachesItsPageAndLeavesAtlasOpen() {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
        app.awaitPhotos("the photos stand still", app.photos())
        Settings.Global.putFloat(compose.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val steps = SpeedTestSteps.feelSteps.drop(9)
        val run = steps(steps)
        for (id in steps) println("ATLAS_SCALE $id ${run.outcomes[id]}")
        println("ATLAS_SCALE ${run.note} ${run.noteFailure}")
        for (id in steps) {
            val step = run.outcomes.getValue(id)
            assertEquals(id, null, step.failed)
            assertEquals(id, null, step.skipped)
            assertTrue("$id ${step.note}", step.answers.isNotEmpty() && "answer on screen: " in step.note!!)
        }
    }

    private fun steps(ids: List<String>): FrameBudgetJourneys.Run {
        val scope = CoroutineScope(Dispatchers.Main)
        // Asking the rule for it waits until nothing moves.
        val activity = compose.activity
        // A frame when its time has come: a grid that scrolls asks for the next one in every frame, and left
        // alone each of those would move the clock itself, for ever.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            val run = scope.async {
                FrameBudgetJourneys(frames = ::DrawnFrames) { activity }.run(ids, 120, { false }) { println("ATLAS_SCALE -> $it") }
            }
            val until = System.nanoTime() + 300_000_000_000L
            while (!run.isCompleted) {
                check(System.nanoTime() < until) { "not done after 300 s" }
                frame()
                // The workers live in real time.
                Thread.sleep(4)
            }
            @Suppress("OPT_IN_USAGE", "OPT_IN_USAGE_ERROR")
            return run.getCompleted()
        } finally {
            scope.cancel()
            // A grid that still moves would keep the test from ever ending.
            repeat(300) { frame() }
            ShadowChoreographer.setPaused(false)
        }
    }

    private fun frame() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        compose.mainClock.advanceTimeBy(16)
    }

    /** Robolectric measures no frames: each time the window is about to draw counts as one. */
    private class DrawnFrames(private val act: Activity) : FrameBudgetJourneys.FrameFeed {
        private var listener: ViewTreeObserver.OnPreDrawListener? = null

        override fun start(handler: Handler, frame: (FrameSample?) -> Unit) {
            val drawn = ViewTreeObserver.OnPreDrawListener {
                val at = System.nanoTime()
                handler.post { frame(FrameSample(at, 8.0, 16.7)) }
                true
            }
            listener = drawn
            act.window.decorView.viewTreeObserver.addOnPreDrawListener(drawn)
        }

        override fun stop() {
            listener?.let { act.window.decorView.viewTreeObserver.removeOnPreDrawListener(it) }
        }
    }
}
