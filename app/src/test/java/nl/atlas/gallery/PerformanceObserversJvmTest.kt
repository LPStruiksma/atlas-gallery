package nl.atlas.gallery

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** #1018: A6 is recorded for the publication it belongs to, also when its photos arrive a moment later. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PerformanceObserversJvmTest {
    @get:Rule val compose = createComposeRule()

    private data class Page(val epoch: Long, val scope: String = "pictures", val hasPhotos: Boolean = true,
        val fromCache: Boolean = false, val granted: Boolean = true)
    private var page by mutableStateOf(Page(epoch = -1L, hasPhotos = false))

    @Before fun start() {
        PerformanceSession.install(RuntimeEnvironment.getApplication())
        val timer = PublicationFrameTimer()
        compose.setContent {
            ObserveCatalogPublication(timer, page.epoch, page.fromCache, page.granted, page.scope, page.hasPhotos)
        }
    }
    private fun show(next: Page) {
        page = next
        compose.waitForIdle()
        ShadowSystemClock.advanceBy(Duration.ofMillis(40))
    }
    private fun a6() = PerformanceSession.aggregate.snapshot("action_a6_ms")

    @Test fun photosThatArriveAfterThePublicationStillCount() {
        show(Page(epoch = 1L, hasPhotos = false))
        assertEquals("Nothing on screen yet", 0, a6().count)
        show(Page(epoch = 1L, hasPhotos = true))
        assertEquals("The publication's first frame with photos", 1, a6().count)
        assertTrue("Counted from the publication, not from the photos: ${a6().p50}", a6().p50!! >= 40.0)

        show(Page(epoch = 1L, hasPhotos = false))
        show(Page(epoch = 1L, hasPhotos = true))
        assertEquals("One publication is one sample", 1, a6().count)
    }

    @Test fun cachedUngrantedAndLeftPagesDoNotCount() {
        show(Page(epoch = 1L, fromCache = true))
        show(Page(epoch = 2L, granted = false))
        // The user moved on before this page had photos; the next page's photos are not its first frame.
        show(Page(epoch = 3L, hasPhotos = false))
        show(Page(epoch = 3L, scope = "search", hasPhotos = false))
        show(Page(epoch = 3L, scope = "search", hasPhotos = true))
        assertEquals(0, a6().count)
    }

    @Test fun theTimerKeepsOneStartPerPublication() {
        val timer = PublicationFrameTimer()
        assertEquals(100L, timer.waiting(4L, "pictures", 100L))
        assertEquals("the same publication keeps its start", 100L, timer.waiting(4L, "pictures", 900L))
        assertTrue(timer.finish(4L))
        assertFalse("measured once", timer.finish(4L))
        assertNull("a rotation asks again for the same publication", timer.waiting(4L, "pictures", 950L))
        assertEquals(1_000L, timer.waiting(5L, "pictures", 1_000L))
        assertFalse("an older publication's frame is not this one's", timer.finish(4L))
        assertNull(timer.waiting(5L, "an album", 1_100L))
        assertNull("coming back does not revive it", timer.waiting(5L, "pictures", 1_200L))
    }
}
