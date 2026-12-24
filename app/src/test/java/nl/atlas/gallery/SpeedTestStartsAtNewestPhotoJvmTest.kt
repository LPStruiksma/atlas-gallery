package nl.atlas.gallery

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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

/**
 * #2316: the speed test's viewer journeys opened the first tile on screen, wherever the fling and the
 * pinch before them had left the grid. At the end of the library that is the oldest item: nothing to
 * swipe to, and a video opens without details. They begin at the first photo of Pictures now.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SpeedTestStartsAtNewestPhotoJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    /** The newest and the oldest item are videos; picture 1 is the newest photo. */
    @get:Rule val chain: RuleChain = RuleChain.outerRule(FakeMediaLibrary(List(PICTURES) { step ->
        FakePicture("IMG_2316_%03d.png".format(step + 1), "Pictures/ATLAS-Speed-2316/", NOW - step * 1_000L)
    })).around(FakeVideos(listOf(
        FakeVideo(NEWEST_CLIP, "CLIP_2316_new.mp4", "Movies/ATLAS-Speed-2316/", NOW + 60_000L, 3_000L),
        FakeVideo(NEWEST_CLIP + 1, "CLIP_2316_old.mp4", "Movies/ATLAS-Speed-2316/", NOW - 900_000L, 3_000L)
    ))).around(compose)

    @Test fun aViewerJourneyBeginsAtTheNewestPhotoFromTheEndOfTheLibrary() {
        waitFor("Pictures") { tiles().contains("$TILE$NEWEST_CLIP") }
        compose.onNodeWithTag(GRID).performScrollToIndex(PICTURES)
        waitFor("the end of the library") { !tiles().contains("${TILE}1") }

        val tile = firstTile()
        assertEquals("the newest photo, not the newer video beside it", "${TILE}1", tile.tag)
        assertTrue("the newest item is a video and on screen", tiles().contains("$TILE$NEWEST_CLIP"))
        assertFalse(tile.isVideoTile)
        // A second journey finds the grid there and has nothing to scroll.
        assertEquals("${TILE}1", firstTile().tag)
        // With hardly anything after the photo to swipe to, the first item is the better start.
        assertEquals("$TILE$NEWEST_CLIP", firstTile(mediaCount = 11).tag)
        assertEquals("${TILE}1", firstTile(mediaCount = 12).tag)
    }

    private fun firstTile(mediaCount: Int = PICTURES + 2): FrameBudgetJourneys.Node {
        val scope = CoroutineScope(Dispatchers.Main)
        try {
            val found = scope.async {
                FrameBudgetJourneys { compose.activity }.firstTile(compose.activity, mediaCount) { delay(400) }
            }
            repeat(600) {
                if (found.isCompleted) return@repeat
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                compose.mainClock.advanceTimeBy(50)
                compose.waitForIdle()
            }
            assertTrue("no tile after 30 s", found.isCompleted)
            @Suppress("OPT_IN_USAGE", "OPT_IN_USAGE_ERROR")
            return found.getCompleted()
        } finally {
            scope.cancel()
        }
    }

    private fun tiles(): List<String> = compose.onAllNodes(SemanticsMatcher("a tile") {
        it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith(TILE) == true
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
        const val PICTURES = 90
        const val NEWEST_CLIP = 5_000L
        const val GRID = "atlas-timeline-grid"
        const val TILE = "atlas-timeline-media-"
    }
}
