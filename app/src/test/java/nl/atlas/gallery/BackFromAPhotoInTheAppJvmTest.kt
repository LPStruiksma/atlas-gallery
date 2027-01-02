package nl.atlas.gallery

import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import java.time.Duration
import nl.atlas.gallery.featureperf.GridFramePath
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.appLog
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
import org.robolectric.shadows.ShadowSystemClock

/**
 * #2687 and #2688 in the real MainActivity, from a folder and with animations on: the page under a photo stays
 * as it is, one Back is enough from a video too, and what is done while Atlas is held does not pile up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class BackFromAPhotoInTheAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(List(60) { n ->
        val video = n + 1 == VIDEO
        FakePicture("IMG_2688_%02d.%s".format(n, if (video) "mp4" else "png"), "DCIM/Harbour/",
            1_790_000_000_000L - n * 60_000L, isVideo = video)
    })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    // ---- The page under a photo (#2687) ------------------------------------------

    @Test fun openingAPhotoAndGoingBackComposesNoTileOfThePageAgain() {
        openFolder()
        var tiles = 0
        GridFramePath.sink = { part, _ -> if (part == GridFramePath.TILE) tiles++ }
        try {
            for (photo in listOf(5L, 6L)) {
                openPhoto(photo)
                app.frames(90)
                assertEquals("tiles composed under photo $photo", 0, tiles)
                back()
                framesUntilThePhotoIsGone()
                app.frames(30)
                assertEquals("tiles composed for the way back from photo $photo", 0, tiles)
            }
        } finally { GridFramePath.sink = null }
    }

    @Test fun oneBackLeavesAVideoAsSoonAsAPhoto() {
        openFolder()
        val frames = listOf(5L, VIDEO.toLong()).map { item ->
            openPhoto(item)
            // The seeker of a video has opened by itself.
            app.frames(90)
            back()
            framesUntilThePhotoIsGone().also { app.frames(30) }
        }
        assertEquals("frames from Back to the folder, from a photo and from a video", frames[0].toFloat(), frames[1].toFloat(), 3f)
        assertTrue("$frames", frames[0] < 30)
    }

    // ---- Moves made in a hold (#2688) ----------------------------------------------

    @Test fun swipesBackInAHoldGoOneScreenBack() {
        openFolder()
        for (touchesFirst in listOf(false, true)) {
            openPhoto(5)
            app.frames(40)
            held(1_500) { from ->
                val swipes = listOf(100L, 500L, 900L, 1_300L).map { from + it }
                if (touchesFirst) { swipes.forEach(::edge); swipes.forEach { _ -> back() } }
                else swipes.forEach { edge(it); back(); shadowOf(Looper.getMainLooper()).idle() }
            }
            framesUntilThePhotoIsGone()
            app.frames(60)
            assertTrue("the folder the photo was opened from, touches first: $touchesFirst", inFolder())
            assertEquals(appLog(), if (touchesFirst) 6 else 3, compose.activity.moves.leftOut)
        }
        // And from there every Back counts again.
        edge(SystemClock.uptimeMillis()); back()
        app.waitFor("the albums") { !inFolder() && app.exists("atlas-album-grid") }
    }

    @Test fun swipesInAHoldGoOnePhotoOn() {
        openFolder()
        openPhoto(5)
        app.frames(40)
        held(1_500) { from -> for (at in listOf(100L, 500L, 900L)) swipe(from + at) }
        app.frames(90)
        assertEquals("6", counter())
        repeat(3) { swipe(SystemClock.uptimeMillis()); app.frames(12) }
        app.frames(90)
        assertEquals("quick swipes on a screen that keeps up all count", "9", counter())
    }

    // ---- Hands and eyes ------------------------------------------------------------

    private fun openFolder() {
        app.openCollection("albums", "atlas-album-grid")
        app.awaitStill("atlas-album-card")
        compose.onNode(hasTestTag("atlas-album-card") and hasText("Harbour", substring = true))
            .performSemanticsAction(SemanticsActions.OnClick)
        app.waitFor("the folder") { inFolder() && app.photos().isNotEmpty() }
        app.awaitPhotos("its photos stand still", app.photos())
        compose.activity.contentResolver.let { resolver ->
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            Settings.Global.putFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
        }
    }

    private fun inFolder() = app.exists(hasTestTag("atlas-header-title") and hasText("Harbour"))

    private fun openPhoto(id: Long) {
        app.tapPhoto(id)
        app.waitFor("photo $id") { app.exists("atlas-photo-counter") && counter() == "$id" }
    }

    private fun counter() = app.node("atlas-photo-counter").fetchSemanticsNode()
        .config[SemanticsProperties.Text].joinToString("") { it.text }.substringBefore(" of ")

    /** The test is on the main thread itself; `runOnUiThread` would empty its queue after every move. */
    private fun back() = compose.activity.onBackPressedDispatcher.onBackPressed()

    private fun framesUntilThePhotoIsGone(): Int {
        var frames = 0
        compose.mainClock.autoAdvance = false
        try {
            while (app.exists("atlas-main-pager")) {
                check(frames++ < 300) { "still there:\n${app.screen()}" }
                compose.mainClock.advanceTimeByFrame()
                Thread.sleep(2)
                shadowOf(Looper.getMainLooper()).idle()
            }
        } finally { compose.mainClock.autoAdvance = true }
        return frames
    }

    /** The main thread is busy for so long; what was done from then on comes in afterwards, in one go. */
    private fun held(millis: Long, moves: (from: Long) -> Unit) {
        val from = SystemClock.uptimeMillis()
        ShadowSystemClock.advanceBy(Duration.ofMillis(millis))
        moves(from)
    }

    private fun touch(action: Int, downAt: Long, at: Long, x: Float) {
        val root = compose.activity.window.decorView
        val event = MotionEvent.obtain(downAt, at, action, root.width * x, root.height * .4f, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        root.dispatchTouchEvent(event)
        event.recycle()
    }

    /** Android's own swipe back: the finger comes down at the edge and is taken away from the app. */
    private fun edge(downAt: Long) {
        touch(MotionEvent.ACTION_DOWN, downAt, downAt, .005f)
        touch(MotionEvent.ACTION_CANCEL, downAt, downAt + 40, .005f)
    }

    /** One photo on. */
    private fun swipe(downAt: Long) {
        touch(MotionEvent.ACTION_DOWN, downAt, downAt, .8f)
        for (step in 1..6) touch(MotionEvent.ACTION_MOVE, downAt, downAt + step * 10, .8f - step * .1f)
        touch(MotionEvent.ACTION_UP, downAt, downAt + 65, .2f)
    }

    private companion object { const val VIDEO = 7 }
}
