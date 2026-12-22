package nl.atlas.gallery.featuredesign

import org.junit.Assert.*
import org.junit.Test

class CollectionStripGeometryTest {
    @Test fun mixedRatiosFitTogetherAtOneHeightWithoutCropping() {
        val widths = listOf(0.5f, 1f, 2f, 1.5f)
        val height = collectionStripHeight(widths, availableWidth = 250f, gap = 4f, maxHeight = 96f)
        assertEquals(47.6f, height, 0.001f)
        assertEquals(250f, widths.sum() * height + 12f, 0.001f)
    }

    @Test fun shortStripKeepsNaturalWidthInsteadOfStretchingOrPadding() {
        assertEquals(96f, collectionStripHeight(listOf(0.5f), 320f, 4f, 96f), 0f)
        assertEquals(0f, collectionStripHeight(emptyList(), 320f, 4f, 96f), 0f)
    }

    @Test fun narrowViewportNeverProducesNegativeHeight() {
        assertEquals(0f, collectionStripHeight(listOf(1f, 1f), 2f, 4f, 96f), 0f)
        assertEquals(10f, collectionStripHeight(listOf(20f), 200f, 4f, 96f), 0f)
    }
}
