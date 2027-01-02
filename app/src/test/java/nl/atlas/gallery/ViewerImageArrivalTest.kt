package nl.atlas.gallery

import nl.atlas.gallery.featuredesign.AtlasMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** FLOW-6 (#715): the viewer's sharper-layer arrival rules (brief rev 2, P0-P4 and V0-V4). */
class ViewerImageArrivalTest {
    @Test fun nothingArrivedLeavesTheLowerLayerAlone() {
        // P1/P3 and V0/V1: the preview or poster stays, whatever is underneath.
        for (painted in listOf(false, true)) for (off in listOf(false, true)) {
            assertEquals(ViewerArrival.WAITING, viewerArrival(arrived = false, lowerPainted = painted,
                animationsDisabled = off))
        }
    }

    @Test fun aWarmPageDissolvesTheBaseOverThePreview() {
        // P4: borrowed bitmap or 800 px preview on screen, 2400 px arrives.
        assertEquals(ViewerArrival.DISSOLVE, viewerArrival(arrived = true, lowerPainted = true,
            animationsDisabled = false))
    }

    @Test fun aColdOpenCutsTheBaseInRatherThanFadingFromBlack() {
        // Cold miss: nothing was painted, so a fade would only start from the black ground.
        assertEquals(ViewerArrival.CUT, viewerArrival(arrived = true, lowerPainted = false,
            animationsDisabled = false))
    }

    @Test fun removeAnimationsCutsOnlyOnceTheLayerIsReady() {
        assertEquals(ViewerArrival.CUT, viewerArrival(arrived = true, lowerPainted = true,
            animationsDisabled = true))
        // Not ready yet: still waiting, never an early cut.
        assertEquals(ViewerArrival.WAITING, viewerArrival(arrived = false, lowerPainted = true,
            animationsDisabled = true))
    }

    @Test fun aOneSidedFadeNeverShowsTheGroundWhileCoilsTwoSidedOneDid() {
        // P4 at p = .25 / .50 / .75 (and the ends): the opaque preview stays under the base.
        for (p in listOf(0f, .25f, .5f, .75f, 1f)) {
            assertEquals("one-sided at p=$p", 1f, viewerArrivalCoverage(lowerAlpha = 1f, upperAlpha = p), 1e-6f)
        }
        // Coil's crossfade (start 1 - p under end p) let 25 % black through at p = .5: the blink.
        assertEquals(.75f, viewerArrivalCoverage(lowerAlpha = .5f, upperAlpha = .5f), 1e-6f)
        // V3: the poster (upper) at 1 - p over the opaque live frame also never dips.
        for (p in listOf(.25f, .5f, .75f)) {
            assertEquals("video at p=$p", 1f, viewerArrivalCoverage(lowerAlpha = 1f, upperAlpha = 1f - p), 1e-6f)
        }
    }

    @Test fun arrivalTimesStayInsideTheBrief() {
        assertTrue(AtlasMotion.IMAGE_ARRIVAL_MS in 1..120)
        assertTrue(AtlasMotion.VIDEO_FIRST_FRAME_MS in 1..350)
    }
}
