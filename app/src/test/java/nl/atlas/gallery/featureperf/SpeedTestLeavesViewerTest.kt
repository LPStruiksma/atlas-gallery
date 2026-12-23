package nl.atlas.gallery.featureperf

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * #2237: after the filmstrip journey the photo viewer is still open, and Pictures is mounted
 * under it with its nav pill. The speed test tapped that hidden pill, so its taps landed on the
 * viewer and Collections never opened. A photo that closes slowly gets one Back, not two.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpeedTestLeavesViewerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun picturesIsReachedWithOneBackAndNoTapOnTheViewer() {
        var viewer by mutableStateOf(true)
        var closing by mutableStateOf(false)
        var viewerTaps = 0
        var picturesTaps = 0
        var backs = 0
        compose.setContent {
            // MainActivity: the page under an open photo keeps its nodes behind cleared semantics.
            Box(Modifier.fillMaxSize().then(if (viewer) Modifier.clearAndSetSemantics {} else Modifier)) {
                Box(Modifier.fillMaxSize().testTag("atlas-timeline-grid"))
                Box(Modifier.align(Alignment.BottomCenter).size(120.dp, 64.dp).testTag("atlas-nav-photos")
                    .clickable { picturesTaps++ })
            }
            if (viewer) {
                Box(Modifier.fillMaxSize().testTag("atlas-main-pager").clickable { viewerTaps++ })
                BackHandler { backs++; closing = true }
                if (closing) LaunchedEffect(Unit) { delay(1_200); viewer = false }
            }
        }
        compose.waitForIdle()

        val scope = CoroutineScope(Dispatchers.Main)
        try {
            val shown = scope.async { FrameBudgetJourneys { compose.activity }.showPictures(compose.activity) }
            repeat(400) {
                if (shown.isCompleted) return@repeat
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                // The photo's closing time runs on the compose clock.
                compose.mainClock.advanceTimeBy(50)
                compose.waitForIdle()
            }
            assertTrue("Pictures was not reached", shown.isCompleted)
            assertEquals("taps that landed on the open photo", 0, viewerTaps)
            assertEquals("taps on Pictures, which was already showing", 0, picturesTaps)
            assertEquals("Backs while the photo closed", 1, backs)
            assertFalse("the photo is still open", viewer)
            assertFalse("Atlas was left", compose.activity.isFinishing)
        } finally {
            scope.cancel()
        }
    }
}
