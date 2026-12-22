package nl.atlas.gallery.featurecuration.compare

import nl.atlas.gallery.featurecuration.quality.BlurSignal
import nl.atlas.gallery.featurecuration.quality.ExposureSignal
import nl.atlas.gallery.featurecuration.quality.KeeperCandidate
import nl.atlas.gallery.featurecuration.quality.WholePhotoQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** TIDY-1C (#944): compare selection, shared zoom and the quality-hint fallback. */
class SimilarCompareTest {
    private val two = CompareState(listOf("a", "b"))

    @Test fun nothingIsSelectedUntilTheUserTaps() {
        assertTrue(two.selected.isEmpty())
        assertFalse(two.canKeepSelected)
        val picked = two.toggle("b")
        assertEquals(setOf("b"), picked.selected)
        assertTrue(picked.canKeepSelected)
        assertEquals(two.selected, picked.toggle("b").selected)
        // An unknown item never enters the selection.
        assertEquals(picked, picked.toggle("zz"))
    }

    @Test fun keepSelectedKeepsExactlyTheSelectionAndSetsAsideTheRestInDeckOrder() {
        val state = CompareState(listOf("a", "b", "c")).toggle("c").toggle("a")
        assertEquals(listOf(false, true, false), compareDecisions(state, keepAll = false))
        assertEquals(listOf("b"), state.notSelected)
    }

    @Test fun keepAllKeepsEveryItemWhateverIsSelected() {
        assertEquals(listOf(false, false), compareDecisions(two, keepAll = true))
        assertEquals(listOf(false, false), compareDecisions(two.toggle("a"), keepAll = true))
    }

    @Test fun keepSelectedNeedsSomeButNotAll() {
        assertThrows(IllegalArgumentException::class.java) { compareDecisions(two, keepAll = false) }
        val all = two.toggle("a").toggle("b")
        assertFalse(all.canKeepSelected)
        assertThrows(IllegalArgumentException::class.java) { compareDecisions(all, keepAll = false) }
    }

    @Test fun compareHoldsTwoToFourDistinctItemsAndAddsOnlyNewOnes() {
        assertThrows(IllegalArgumentException::class.java) { CompareState(listOf("a")) }
        assertThrows(IllegalArgumentException::class.java) { CompareState(listOf("a", "a")) }
        assertThrows(IllegalArgumentException::class.java) { CompareState(listOf("a", "b", "c", "d", "e")) }
        val three = two.toggle("a").including("c")
        assertEquals(listOf("a", "b", "c"), three.uris)
        assertEquals(setOf("a"), three.selected)
        assertEquals(three, three.including("b"))
        val four = three.including("d")
        assertEquals(four, four.including("e"))
    }

    @Test fun flipCyclesInOrderAndKeepsTheSharedZoom() {
        val zoomed = CompareState(listOf("a", "b", "c"), zoom = SharedZoom(2f, 10f, 0f))
            .withLayout(CompareLayout.FLIP)
        assertEquals("a", zoomed.flipUri)
        val once = zoomed.flipped()
        assertEquals("b", once.flipUri)
        assertEquals(zoomed.zoom, once.zoom)
        assertEquals("a", once.flipped().flipped().flipUri)
    }

    @Test fun sharedZoomClampsScaleAndPanToThePane() {
        val pane = 300f to 400f
        val pinched = SharedZoom.IDENTITY.transformed(3f, 1000f, -1000f, pane.first, pane.second)
        assertEquals(3f, pinched.scale)
        // At 3x a 300 px pane can pan 300 px each way, a 400 px pane 400 px.
        assertEquals(300f, pinched.offsetX)
        assertEquals(-400f, pinched.offsetY)
        assertEquals(COMPARE_MAX_SCALE, pinched.transformed(10f, 0f, 0f, pane.first, pane.second).scale)
        // Zooming back to 1x recentres: no offset survives at the whole photo.
        assertEquals(SharedZoom.IDENTITY, pinched.transformed(0.1f, 50f, 50f, pane.first, pane.second))
        // Garbage gesture values never produce NaN.
        val safe = pinched.transformed(Float.NaN, Float.POSITIVE_INFINITY, 0f, pane.first, pane.second)
        assertEquals(pinched, safe)
    }

    @Test fun resetAndDoubleTapReturnToTheWholePhoto() {
        val zoomed = two.copy(zoom = SharedZoom(2.4f, 30f, -12f))
        assertTrue(zoomed.resetZoom().zoom.isIdentity)
        assertEquals(COMPARE_DOUBLE_TAP_SCALE, SharedZoom.IDENTITY.toggled().scale)
        assertEquals(SharedZoom.IDENTITY, zoomed.zoom.toggled())
    }

    @Test fun shippedAdvisorNeverSuggestsWithoutACalibratedScore() {
        val hint = UncalibratedQualityAdvisor.advise(listOf("a", "b"))
        assertEquals(CompareQualityHint.NoSuggestion("quality score not calibrated"), hint)
    }

    private fun candidate(id: String, blur: Double) = KeeperCandidate(
        id, WholePhotoQuality(blur = BlurSignal(blur),
            exposure = ExposureSignal(clippedDarkFraction = .01, clippedLightFraction = .01, p05 = .1, p95 = .9),
            sampledWidth = 256, sampledHeight = 192, validSamples = 4096))

    @Test fun calibratedKeeperSuggestsOnlyWhenCalibratedAndConfident() {
        val signals = { uris: List<String> -> uris.map { candidate(it, if (it == "b") .9 else .1) } }
        assertEquals(CompareQualityHint.NoSuggestion("quality score not calibrated"),
            CalibratedKeeperAdvisor(calibrated = false, signals).advise(listOf("a", "b")))
        assertEquals(CompareQualityHint.Suggest("b", "sharper"),
            CalibratedKeeperAdvisor(calibrated = true, signals).advise(listOf("a", "b")))
        // A tie keeps the keeper's own abstention reason, never a generic label.
        val tie = { uris: List<String> -> uris.map { candidate(it, .5) } }
        assertEquals(CompareQualityHint.NoSuggestion("tie within provisional margin"),
            CalibratedKeeperAdvisor(calibrated = true, tie).advise(listOf("a", "b")))
        val partial = { _: List<String> -> listOf(candidate("a", .5)) }
        assertEquals(CompareQualityHint.NoSuggestion("quality signals missing for some items"),
            CalibratedKeeperAdvisor(calibrated = true, partial).advise(listOf("a", "b")))
    }
}
