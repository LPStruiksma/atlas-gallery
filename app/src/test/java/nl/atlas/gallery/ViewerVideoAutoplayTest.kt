package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** VIDEO-AUTO (#1652): which settled page may start its video by itself. */
class ViewerVideoAutoplayTest {
    private val none = VIEWER_NO_AUTOPLAY_PAGE

    private fun arm(
        previous: Int, settled: Int, armed: Int = none, enabled: Boolean = true,
        access: ViewerAccess = ViewerAccess.LIBRARY, restored: Boolean = false
    ) = viewerVideoAutoplayArm(previous, settled, armed, enabled, access, restored)

    @Test fun openingAVideoArmsItsPage() {
        assertEquals(3, arm(previous = none, settled = 3))
    }

    @Test fun swipingToAnotherVideoIsANewActivation() {
        // Page 3 played (disarmed), the user swipes to 4, then back to 3.
        assertEquals(4, arm(previous = 3, settled = 4))
        assertEquals(3, arm(previous = 4, settled = 3))
    }

    @Test fun theSameSettledPageNeverRearmsAfterPlayOrManualPause() {
        // Details closed, back from the background, a recomposition: same settled page.
        assertEquals(none, arm(previous = 3, settled = 3, armed = none))
        // Still loading: the arm survives until the player consumes it.
        assertEquals(3, arm(previous = 3, settled = 3, armed = 3))
    }

    @Test fun switchOffArmsNothing() {
        assertEquals(none, arm(previous = none, settled = 3, enabled = false))
        assertEquals(none, arm(previous = 3, settled = 4, armed = 3, enabled = false))
    }

    @Test fun lockScreenCameraReviewNeverAutoplays() {
        assertEquals(none, arm(previous = none, settled = 0, access = ViewerAccess.SECURE))
        assertEquals(none, arm(previous = 0, settled = 1, access = ViewerAccess.SECURE))
        // Another app's video (read-only viewer) follows the switch.
        assertEquals(0, arm(previous = none, settled = 0, access = ViewerAccess.EXTERNAL))
    }

    @Test fun aRestoredViewerLeavesItsEntryToRotationButArmsLaterSwipes() {
        assertEquals(none, arm(previous = none, settled = 2, restored = true))
        assertEquals(3, arm(previous = 2, settled = 3, restored = true))
    }

    @Test fun scrubbingZoomOrDetailsStopAnArmedStart() {
        assertTrue(viewerVideoAutoplayMayStart(scrubbing = false, zoomed = false, detailsOpen = false))
        assertFalse(viewerVideoAutoplayMayStart(scrubbing = true, zoomed = false, detailsOpen = false))
        assertFalse(viewerVideoAutoplayMayStart(scrubbing = false, zoomed = true, detailsOpen = false))
        assertFalse(viewerVideoAutoplayMayStart(scrubbing = false, zoomed = false, detailsOpen = true))
    }

    @Test fun restoreFlagIsReadOnceAndClearedWithTheViewer() {
        val playback = ViewerRotationPlayback()
        assertFalse(playback.takeRestoredEntry())
        playback.armAutoPlay()
        assertTrue(playback.takeRestoredEntry())
        assertFalse(playback.takeRestoredEntry())
        playback.armAutoPlay()
        playback.clear()
        assertFalse(playback.takeRestoredEntry())
    }

    @Test fun defaultIsOn() {
        assertTrue(ViewerVideoAutoplay.DEFAULT)
    }
}
