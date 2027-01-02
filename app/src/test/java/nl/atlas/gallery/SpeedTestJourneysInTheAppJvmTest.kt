package nl.atlas.gallery

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ViewTreeObserver
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
    // The newest item is a video with an album of its own: the first album holds no photo.
    private val library = FakeMediaLibrary(List(120) { n ->
        val video = n == 0 || n == 4
        FakePicture("IMG_2689_%03d.%s".format(n, if (video) "mp4" else "png"), if (n == 0) "Movies/Clips/" else "DCIM/Harbour/",
            1_790_000_000_000L - n * 60_000L, isVideo = video, favourite = n in 6..8)
    })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    @Test fun everyNewStepReachesItsPageAndLeavesAtlasOpen() {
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

    @Test fun theSwipesBackStartFromAPhotoWhereTheFirstAlbumHasOne() {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
        val video = library.ids.first()
        library.delete(setOf(video))
        app.waitFor("Pictures without its newest video") { app.photos().run { isNotEmpty() && video !in this } }
        val step = steps(listOf(SpeedTestSteps.FEEL_QUICK_BACK)).outcomes.getValue(SpeedTestSteps.FEEL_QUICK_BACK)
        assertEquals(step.toString(), null, step.failed ?: step.skipped)
        assertTrue("${step.note}", "from a photo in an album ended on " in step.note!!)
    }

    /** The speed test begins on its own page of Settings, and Settings opens there again while it runs. */
    private fun openSpeedTest() {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
        app.awaitPhotos("the photos stand still", app.photos())
        Settings.Global.putFloat(compose.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        app.tap("atlas-nav-albums")
        app.tap("atlas-collections-settings")
        for (row in listOf("atlas-settings-help", "atlas-settings-speed")) {
            app.waitFor(row) { app.exists(row) }
            app.node(row).performScrollTo().performClick()
        }
        app.waitFor("the page of the speed test") { app.exists("atlas-settings-speed-screen") }
    }

    private fun steps(ids: List<String>): FrameBudgetJourneys.Run {
        openSpeedTest()
        val scope = CoroutineScope(Dispatchers.Main)
        // Asking the rule for it waits until nothing moves.
        val activity = compose.activity
        // A frame when its time has come: a grid that scrolls asks for the next one in every frame, and left
        // alone each of those would move the clock itself, for ever.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            val run = CompletableDeferred<FrameBudgetJourneys.Run>()
            // Atlas knows that the test runs, as on a phone: Settings then opens on the page of the test.
            check(SpeedTestSession.start(scope) { _, stop ->
                try {
                    run.complete(FrameBudgetJourneys(frames = ::DrawnFrames) { activity }.run(ids, 120, stop) { println("ATLAS_SCALE -> $it") })
                } catch (e: Throwable) {
                    run.completeExceptionally(e)
                    throw e
                }
                "ATLAS speed test"
            }) { "a speed test is running already" }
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
            SpeedTestSession.resetForTest()
            // A grid that still moves would keep the test from ever ending.
            repeat(300) { frame() }
            ShadowChoreographer.setPaused(false)
        }
    }

    private fun frame() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        // Compose tells of changed state by a dispatcher of its own, which a test before this one can leave waiting
        // for a message that went with it: then Back was made and the page never heard of it.
        Snapshot.sendApplyNotifications()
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
