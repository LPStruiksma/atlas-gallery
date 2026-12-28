package nl.atlas.gallery.featureperf

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

    /** #142: the sheet's top moves once the opening photo's shape is known; the tap goes where it rests. */
    @Test fun theDetailsHandleIsTappedWhereItRests() {
        var settled by mutableStateOf(false)
        var details by mutableStateOf(true)
        var elsewhere = 0
        compose.setContent {
            Box(Modifier.fillMaxSize().testTag("atlas-main-pager").clickable { elsewhere++ })
            if (details) Box(Modifier.padding(top = if (settled) 240.dp else 80.dp)
                .fillMaxSize().testTag("atlas-viewer-details")) {
                Box(Modifier.align(Alignment.TopCenter).size(96.dp, 48.dp).testTag("atlas-viewer-sheet-handle")
                    .clickable { details = false })
            }
        }
        compose.waitForIdle()

        val scope = CoroutineScope(Dispatchers.Main)
        try {
            val hidden = scope.async { FrameBudgetJourneys { compose.activity }.hideDetails { delay(400); settled = true; delay(400) } }
            repeat(100) {
                if (hidden.isCompleted) return@repeat
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                compose.waitForIdle()
            }
            assertTrue("the details were not hidden", hidden.isCompleted)
            assertFalse("the details are still open", details)
            assertEquals("taps beside the handle", 0, elsewhere)
        } finally {
            scope.cancel()
        }
    }

    /** Run 51699024267: the albums came in after Collections was shown, and the tap went to the row's old place. */
    @Test fun aCategoryOfCollectionsIsTappedWhereItRests() {
        var collections by mutableStateOf(false)
        var albums by mutableStateOf(false)
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                if (!collections) Box(Modifier.fillMaxSize().testTag("atlas-timeline-grid"))
                else Box(Modifier.fillMaxSize().testTag("atlas-collections-list")) {
                    Box(Modifier.padding(top = if (albums) 240.dp else 40.dp).size(200.dp, 48.dp)
                        .testTag("atlas-collections-category-people"))
                }
                Box(Modifier.align(Alignment.BottomCenter).size(120.dp, 64.dp).testTag("atlas-nav-albums")
                    .clickable { collections = true })
            }
        }
        compose.waitForIdle()

        val scope = CoroutineScope(Dispatchers.Main)
        try {
            scope.launch { while (!collections) delay(50); delay(600); albums = true }
            val found = scope.async {
                FrameBudgetJourneys { compose.activity }.collectionsCategory(compose.activity, "people") { delay(1_000) }
            }
            repeat(100) {
                if (found.isCompleted && albums) return@repeat
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                compose.waitForIdle()
            }
            assertTrue("Collections did not open", found.isCompleted && albums)
            @Suppress("OPT_IN_USAGE", "OPT_IN_USAGE_ERROR")
            val row = found.getCompleted()
            assertEquals("the row's place once the albums are there",
                compose.onNodeWithTag("atlas-collections-category-people").fetchSemanticsNode().boundsInWindow, row.bounds)
        } finally {
            scope.cancel()
        }
    }
}
