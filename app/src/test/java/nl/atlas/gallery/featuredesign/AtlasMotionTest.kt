package nl.atlas.gallery.featuredesign

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** FEEL-1 (#1803): the Elastic geometry and the spec kinds behind MOTION.md. */
class AtlasMotionTest {
    @Test fun rubberBandStartsNearOneToOneAndNeverPassesItsLimit() {
        val limit = 0.12f
        val tiny = AtlasMotion.rubberBand(0.001f, limit)
        assertEquals(0.001f * AtlasMotion.RUBBER_BAND_RESISTANCE, tiny, 0.0001f)
        var previous = 0f
        for (step in 1..200) {
            val moved = AtlasMotion.rubberBand(step * 0.05f, limit)
            assertTrue("monotonic at $step", moved > previous)
            assertTrue("below the limit at $step: $moved", moved < limit)
            previous = moved
        }
        assertEquals(-AtlasMotion.rubberBand(0.5f, limit), AtlasMotion.rubberBand(-0.5f, limit), 0f)
    }

    @Test fun rubberBandIgnoresNonsense() {
        assertEquals(0f, AtlasMotion.rubberBand(Float.NaN, 0.1f), 0f)
        assertEquals(0f, AtlasMotion.rubberBand(1f, 0f), 0f)
        assertEquals(0f, AtlasMotion.rubberBand(1f, Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, AtlasMotion.rubberBand(0f, 0.1f), 0f)
    }

    @Test fun pinchPastTheLastLevelGivesALittleAndOtherPinchesAreUntouched() {
        // A level exists in both directions: the pinch draws what the fingers ask.
        assertEquals(1.8f, AtlasMotion.pinchPastEnd(1.8f, canGrow = true, canShrink = true), 0f)
        assertEquals(0.6f, AtlasMotion.pinchPastEnd(0.6f, canGrow = true, canShrink = true), 0f)
        // Spreading at the largest level: resistance, capped at the limit.
        val past = AtlasMotion.pinchPastEnd(2.5f, canGrow = false, canShrink = true)
        assertTrue("gives: $past", past > 1f)
        assertTrue("capped: $past", past < 1f + AtlasMotion.PINCH_PAST_END_LIMIT)
        // Pinching in at the smallest level shrinks a little, never below the cap.
        val under = AtlasMotion.pinchPastEnd(0.4f, canGrow = true, canShrink = false)
        assertTrue("gives: $under", under < 1f)
        assertTrue("capped: $under", under > 1f - AtlasMotion.PINCH_PAST_END_LIMIT)
        assertEquals(1f, AtlasMotion.pinchPastEnd(Float.NaN, canGrow = false, canShrink = false), 0f)
    }

    @Test fun elasticNeverOvershootsAndQuickStaysWithinBudget() {
        assertEquals(1f, AtlasMotion.ELASTIC_DAMPING, 0f)
        assertTrue(AtlasMotion.QUICK_IN_MS <= 150)
        assertTrue(AtlasMotion.QUICK_OUT_MS <= AtlasMotion.QUICK_IN_MS)
        assertEquals(1f, AtlasMotion.QuickOutEase.transform(1f), 0f)
        assertEquals(0.25f, AtlasMotion.QuickOutEase.transform(0.5f), 0.0001f)
    }

    @Test fun orCutReturnsAnInstantSpecWhenAnimationsAreRemoved() {
        val spec = AtlasMotion.rigid<Float>()
        assertTrue(AtlasMotion.orCut(spec, disabled = false) === spec)
        assertTrue(AtlasMotion.orCut(spec, disabled = true) is androidx.compose.animation.core.SnapSpec<*>)
    }
}
