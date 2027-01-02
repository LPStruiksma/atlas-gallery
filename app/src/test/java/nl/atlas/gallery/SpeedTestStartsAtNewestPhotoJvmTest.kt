package nl.atlas.gallery

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Window
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollToIndex
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import nl.atlas.gallery.featuregrid.ORIGINAL_PROPORTIONS_ACTION
import nl.atlas.gallery.featureperf.FrameBudgetJourneys
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.FakeVideo
import nl.atlas.gallery.testkit.FakeVideos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * #2316: the speed test's viewer journeys opened the first tile on screen, wherever the fling and the
 * pinch before them had left the grid, and also when that was a video: it opens without details, and the
 * swipes after it measured a screen that stood still. They begin at the first photo of Pictures now.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SpeedTestStartsAtNewestPhotoJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    /** The eight newest items and the oldest one are videos; picture 1 is the newest photo. */
    @get:Rule val chain: RuleChain = RuleChain.outerRule(FakeMediaLibrary(List(PICTURES) { step ->
        FakePicture("IMG_2316_%03d.png".format(step + 1), "Pictures/ATLAS-Speed-2316/", NOW - step * 1_000L)
    })).around(FakeVideos(List(NEW_CLIPS) { step ->
        FakeVideo(NEWEST_CLIP + step, "CLIP_2316_$step.mp4", "Movies/ATLAS-Speed-2316/", NOW + 60_000L - step * 1_000L, 3_000L)
    } + FakeVideo(NEWEST_CLIP + NEW_CLIPS, "CLIP_2316_old.mp4", "Movies/ATLAS-Speed-2316/", NOW - 900_000L, 3_000L)))
        .around(compose)

    @Test fun aViewerJourneyBeginsAtTheNewestPhotoFromTheEndOfTheLibrary() {
        waitFor("Pictures") { tiles().contains("$TILE$NEWEST_CLIP") }
        compose.onNodeWithTag(GRID).performScrollToIndex(PICTURES)
        waitFor("the end of the library") { !tiles().contains("${TILE}1") }

        val tile = firstTile()
        assertEquals("the newest photo, not the newer videos beside it", "${TILE}1", tile.tag)
        assertTrue("the newest item is a video and on screen", tiles().contains("$TILE$NEWEST_CLIP"))
        assertFalse(tile.isVideoTile)
        // A second journey finds the grid there and has nothing to scroll.
        assertEquals("${TILE}1", firstTile().tag)
        // With hardly anything after the photo to swipe to, the first item is the better start.
        assertEquals("$TILE$NEWEST_CLIP", firstTile(mediaCount = 10 + NEW_CLIPS).tag)
        assertEquals("${TILE}1", firstTile(mediaCount = 11 + NEW_CLIPS).tag)
    }

    /** The pinch journey leaves Pictures so: a video at the top is then all there is to open. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun aViewerJourneyScrollsPastVideosThatFillTheScreen() {
        waitFor("Pictures") { tiles().contains("$TILE$NEWEST_CLIP") }
        compose.onNodeWithTag(GRID).performCustomAccessibilityActionWithLabel(ORIGINAL_PROPORTIONS_ACTION)
        val clip = "$ROW_TILE$NEWEST_CLIP-video"
        val photo = "${ROW_TILE}1-photo"
        waitFor("one item per row") { tiles().run { isNotEmpty() && all { it.startsWith(ROW_TILE) } } }

        val tile = firstTile()
        assertEquals(photo, tile.tag)
        assertFalse("the newest video has left the screen: ${tiles()}", clip in tiles())
        val pill = compose.onNodeWithTag("atlas-nav-pill").fetchSemanticsNode().boundsInWindow
        assertTrue("${tile.bounds}: the tap would land on $pill", tile.bounds.center.y < pill.top)

        // On a phone that stutters, half a swipe arrives at once: still no fling past the first photo.
        val callback = compose.activity.window.callback
        compose.activity.window.callback = object : Window.Callback by callback {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 1)
                return callback.dispatchTouchEvent(event)
            }
        }
        assertEquals(photo, firstTile(stutterMs = 150).tag)
        compose.activity.window.callback = callback

        // Back at the top when too little follows that photo.
        assertEquals(clip, firstTile(mediaCount = 10 + NEW_CLIPS).tag)
        assertFalse(photo in tiles())
    }

    /** With [stutterMs] the main thread stands still that long before every frame. */
    private fun firstTile(mediaCount: Int = PICTURES + NEW_CLIPS + 1, stutterMs: Long = 0): FrameBudgetJourneys.Node {
        val scope = CoroutineScope(Dispatchers.Main)
        // While a grid scrolls the app asks for frame after frame (GridScrollFrameCounter), so nothing
        // here waits for rest: one frame at a time, by both clocks.
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ShadowChoreographer.setPaused(true)
        try {
            val found = scope.async {
                FrameBudgetJourneys { compose.activity }.firstTile(compose.activity, mediaCount) { delay(400) }
            }
            repeat(5_000) {
                if (found.isCompleted) return@repeat
                frame(stutterMs)
            }
            assertTrue("no tile after 80 s", found.isCompleted)
            @Suppress("OPT_IN_USAGE", "OPT_IN_USAGE_ERROR")
            return found.getCompleted()
        } finally {
            scope.cancel()
            // A grid that still moves would keep the test from ever ending.
            repeat(300) { frame() }
            ShadowChoreographer.setPaused(false)
        }
    }

    private fun frame(stutterMs: Long = 0) {
        if (stutterMs > 0) SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + stutterMs)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        // Compose tells of changed state by a dispatcher of its own, which a test before this one can leave waiting
        // for a message that went with it: then Back was made and the page never heard of it.
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(stutterMs + 16)
    }

    private fun tiles(): List<String> = compose.onAllNodes(SemanticsMatcher("a tile") {
        it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }
            ?.let { tag -> tag.startsWith(TILE) || tag.startsWith(ROW_TILE) } == true
    }, useUnmergedTree = true).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }

    private fun waitFor(what: String, met: () -> Boolean) {
        val until = System.nanoTime() + 60_000_000_000L
        while (!met()) {
            check(System.nanoTime() < until) { "$what did not come; tiles ${tiles()}, grid ${
                compose.onAllNodes(hasTestTag(GRID)).fetchSemanticsNodes().map { it.config }}" }
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(5)
            compose.waitForIdle()
        }
    }

    private companion object {
        const val NOW = 1_790_000_000_000L
        const val PICTURES = 250 // More than one screen, also of seven columns.
        const val NEWEST_CLIP = 5_000L
        const val NEW_CLIPS = 8
        const val GRID = "atlas-timeline-grid"
        const val TILE = "atlas-timeline-media-"
        const val ROW_TILE = "atlas-ratio-media-"
    }
}
