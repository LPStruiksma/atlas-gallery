package nl.atlas.gallery.featureperf

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * #2316: Pictures at one item per row composes the photo below the screen before it is shown. That
 * photo reports the top of the grid as its place, where the newest video stands: the speed test took it
 * for the first photo, and its tap opened the video. In the app's own JVM tests a list never composes
 * ahead (Compose switches that off under Robolectric), so the row is made here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpeedTestTapsShownPhotoTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun aPhotoThatIsOnlyPreparedIsNotTheFirstPhoto() {
        compose.setContent {
            Layout({
                Box(Modifier.fillMaxWidth().height(160.dp).testTag("atlas-ratio-media-3-video")) {
                    Box(Modifier.size(24.dp).semantics { contentDescription = "Video" })
                }
                Box(Modifier.fillMaxWidth().height(160.dp).testTag("atlas-ratio-media-1-photo"))
                Box(Modifier.fillMaxWidth().height(160.dp).testTag("atlas-ratio-media-2-photo"))
            }, Modifier.fillMaxSize().testTag("atlas-ratio-gallery")) { rows, constraints ->
                val measured = rows.map { it.measure(constraints.copy(minHeight = 0)) }
                layout(constraints.maxWidth, constraints.maxHeight) {
                    measured[0].place(0, 0)
                    measured[1].place(0, measured[0].height)
                    // The third row is ready for the next scroll and not on screen.
                }
            }
        }
        compose.waitForIdle()

        val scope = CoroutineScope(Dispatchers.Main)
        try {
            val found = scope.async {
                FrameBudgetJourneys { compose.activity }.firstTile(compose.activity, 90) { delay(400) }
            }
            repeat(400) {
                if (found.isCompleted) return@repeat
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                compose.waitForIdle()
            }
            assertTrue("no tile", found.isCompleted)
            @Suppress("OPT_IN_USAGE", "OPT_IN_USAGE_ERROR")
            val tile = found.getCompleted()
            assertEquals("the tap at ${tile.bounds.center} opens another item", "atlas-ratio-media-1-photo", tile.tag)
        } finally {
            scope.cancel()
        }
    }
}
