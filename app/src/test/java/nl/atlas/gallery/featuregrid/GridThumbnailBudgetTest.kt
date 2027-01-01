package nl.atlas.gallery.featuregrid

import coil3.decode.DecodeUtils
import coil3.size.Scale
import org.junit.Assert.*
import org.junit.Test

class GridThumbnailBudgetTest {
    @Test fun smallPortraitAndSquareTilesAvoid900PxDecode() {
        assertEquals(96, gridPreviewRequestPixels(40, 40))
        assertEquals(160, gridPreviewRequestPixels(100, 100))
        assertEquals(160, gridPreviewRequestPixels(100, 175))
        assertEquals(160, gridPreviewRequestPixels(175, 100))
        assertTrue(gridPreviewRequestPixels(100, 175) < 900)
    }

    @Test fun largeTilesRetainBoundedFullResolution() {
        assertEquals(900, gridPreviewRequestPixels(1080, 810))
        assertEquals(900, gridPreviewRequestPixels(600, 800))
        assertEquals(900, gridPreviewRequestPixels(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(96, gridPreviewRequestPixels(Int.MAX_VALUE, 1))
    }

    /** The sizes are Coil's own, for a picture that fills its tile. */
    @Test fun aPhotoInADayRowIsDecodedAtOneAndAHalfTimesItsTileWhateverItsShape() {
        val photos = listOf(4000 to 3000, 3000 to 4000, 4000 to 2250, 2250 to 4000, 9000 to 3000, 3000 to 3000)
        // The rows of the two day stops on a screen of 1,080 pixels, and a row that has room to grow.
        for (rowHeight in listOf(332, 242, 450)) for ((width, height) in photos) {
            val cellWidth = rowHeight * width / height
            val pixels = gridPreviewRequestPixels(cellWidth, rowHeight)
            val scale = DecodeUtils.computeSizeMultiplier(width, height, pixels, pixels, Scale.FILL)
            val sharp = height * scale / rowHeight
            val what = "$width x $height in $cellWidth x $rowHeight: $sharp"
            assertTrue(what, sharp >= 1.49)
            // Up to one step of 32 pixels more.
            assertTrue(what, sharp <= 1.5 + 32.0 / minOf(cellWidth, rowHeight) + .01)
        }
    }

    @Test fun squareThreeFourSevenColumnBudgetsScaleWithMeasuredGeometry() {
        // 420 physical px viewport, 3px inset/gap: ceil column widths 136/102/57.
        val large = gridPreviewRequestPixels(136, 136)
        val medium = gridPreviewRequestPixels(102, 102)
        val small = gridPreviewRequestPixels(57, 57)
        assertEquals(224, large)
        assertEquals(160, medium)
        assertEquals(96, small)
        assertTrue(large > medium && medium > small)
    }

    @Test fun missingMeasurementUsesExistingSafeDefault() {
        assertEquals(400, gridPreviewRequestPixels(0, 300))
        assertEquals(400, gridPreviewRequestPixels(-5, 300))
        assertEquals(400, gridPreviewRequestPixels(400, 0))
    }

    @Test fun previewBucketsAreMonotoneBoundedAndDeterministicAtCatalogueScale() {
        var previous = 96
        repeat(150_000) { index ->
            val size = index + 1
            val value = gridPreviewRequestPixels(size, size)
            assertTrue(value in 96..900)
            assertTrue(value >= previous)
            assertEquals(value, gridPreviewRequestPixels(size, size))
            previous = value
        }
    }
}
