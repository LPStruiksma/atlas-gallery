package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** #1836, #2280: the leaving Pictures layout stays until the arriving one has drawn a photo of its own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS)
class HoldLeavingScreenJvmTest {
    @get:Rule val compose = createComposeRule()

    private var screen by mutableIntStateOf(TIMELINE)
    private val tiles = arrayOfNulls<PhotoDrawSignal>(HOLD_SCREENS)

    /** Both layouts are ready at once; each test says which one draws a photo. */
    @Before fun switchToRows() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            HoldLeavingScreen(screen, arrived = true, Modifier.fillMaxSize()) { id, _ ->
                tiles[id] = LocalPhotoDrawSignal.current
                Box(Modifier.fillMaxSize().testTag("screen-$id"))
            }
        }
        frames()
        photoDrawnOn(TIMELINE)
        switchTo(ROWS)
    }

    private fun switchTo(id: Int) {
        compose.runOnIdle { screen = id }
        compose.waitForIdle()
        frames()
    }

    private fun frames(count: Int = 6) = repeat(count) { compose.mainClock.advanceTimeByFrame() }

    private fun photoDrawnOn(id: Int) {
        compose.runOnUiThread { checkNotNull(tiles[id]) { "screen $id is not composed" }.drawn() }
        frames()
    }

    private fun held() = compose.onNodeWithTag("screen-$TIMELINE").assertExists()
    private fun gone() = compose.onNodeWithTag("screen-$TIMELINE").assertDoesNotExist()

    @Test fun aPhotoTheLeavingScreenLoadsAgainDoesNotLetItGo() {
        held()
        photoDrawnOn(TIMELINE)
        held()
        photoDrawnOn(ROWS)
        gone()
    }

    @Test fun withoutAnyPhotoItIsLetGoAfterTheLongestWait() {
        ShadowSystemClock.advanceBy(Duration.ofMillis(PHOTO_WAIT_MAX_MS - 100))
        frames()
        held()
        ShadowSystemClock.advanceBy(Duration.ofMillis(100))
        frames()
        gone()
    }

    @Test fun anEarlierVisitOfTheArrivingScreenDoesNotCount() {
        photoDrawnOn(ROWS)
        gone()
        switchTo(TIMELINE)
        compose.onNodeWithTag("screen-$ROWS").assertExists()
        photoDrawnOn(TIMELINE)
        compose.onNodeWithTag("screen-$ROWS").assertDoesNotExist()
    }

    private companion object {
        const val ROWS = 0
        const val TIMELINE = 1
    }
}
