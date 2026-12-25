package nl.atlas.gallery.featurestories

import kotlin.math.sqrt
import nl.atlas.gallery.featurestories.YearsFaceAlignment.Photo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YearsFaceAlignmentTest {
    private val width = 990f
    private val height = 1300f

    /** A face of [size] (part of the photo's height, square in pixels) around a point. */
    private fun photo(aspect: Float, x: Float, y: Float, size: Float) =
        Photo(aspect, YearsFace(x - size / aspect / 2, y - size / 2, x + size / aspect / 2, y + size / 2))

    private fun faceOnFrame(photo: Photo, at: YearsPlacement): Triple<Float, Float, Float> {
        val f = photo.face
        return Triple(at.left + (f.left + f.right) / 2 * at.width, at.top + (f.top + f.bottom) / 2 * at.height,
            sqrt((f.right - f.left) * at.width * (f.bottom - f.top) * at.height))
    }

    private fun assertCovers(at: YearsPlacement) {
        assertTrue("gap: $at", at.left <= 0.5f && at.top <= 0.5f &&
            at.left + at.width >= width - 0.5f && at.top + at.height >= height - 0.5f)
    }

    private val album = listOf(
        photo(0.75f, 0.5f, 0.35f, 0.3f), photo(1.5f, 0.3f, 0.4f, 0.25f),
        photo(1.33f, 0.65f, 0.45f, 0.2f), photo(0.56f, 0.45f, 0.3f, 0.18f))

    @Test fun theFaceKeepsItsPlaceAndSizeInEveryPhoto() {
        val size = YearsFaceAlignment.faceSize(album, width, height)
        for (photo in album) {
            val at = YearsFaceAlignment.place(photo, size, width, height)
            assertTrue(at.toString(), at.aligned)
            assertCovers(at)
            assertEquals(photo.aspect, at.width / at.height, 0.001f)
            val (x, y, on) = faceOnFrame(photo, at)
            assertEquals(width * YearsFaceAlignment.CENTRE_X, x, 1f)
            assertEquals(height * YearsFaceAlignment.CENTRE_Y, y, 1f)
            assertEquals(size, on, 1f)
        }
    }

    @Test fun aFaceAtTheEdgeComesAsCloseAsThePhotoAllowsAndSaysSo() {
        val edge = photo(1.5f, 0.09f, 0.2f, 0.2f)
        val size = YearsFaceAlignment.faceSize(album + edge, width, height)
        // One photo that cannot follow does not enlarge the others.
        assertEquals(YearsFaceAlignment.faceSize(album, width, height), size, 0.01f)
        val at = YearsFaceAlignment.place(edge, size, width, height)
        assertFalse(at.aligned)
        assertCovers(at)
        assertEquals(size, faceOnFrame(edge, at).third, 1f)
    }

    @Test fun aTinyFaceIsNotEnlargedIntoABlur() {
        val far = photo(1.5f, 0.5f, 0.5f, 0.02f)
        val at = YearsFaceAlignment.place(far, width * YearsFaceAlignment.SMALLEST_FACE, width, height)
        assertFalse(at.aligned)
        assertCovers(at)
        assertEquals(height * YearsFaceAlignment.MAX_ZOOM, at.height, 1f)
    }

    @Test fun aVeryClosePortraitStillCoversTheFrame() {
        val close = photo(0.8f, 0.5f, 0.5f, 0.75f)
        val at = YearsFaceAlignment.place(close, width * YearsFaceAlignment.SMALLEST_FACE, width, height)
        assertFalse(at.aligned)
        assertCovers(at)
    }

    /** A photo exactly as wide as its frame comes out a rounding error narrower: no reason to stop. */
    @Test fun everyWindowSizeAndShapeOfPhotoGetsAPlace() {
        for (w in 48..240) for (aspect in listOf(0.5625f, 0.75f, 0.92f, 1.3333f, 1.7778f)) for (h in listOf(w * 1f, w * 1.3f)) {
            val close = photo(aspect, 0.5f, 0.45f, 0.5f)
            val at = YearsFaceAlignment.place(close, YearsFaceAlignment.faceSize(listOf(close), w * 1f, h), w * 1f, h)
            assertTrue("$w x $h, $aspect: $at", at.left <= 0f && at.top <= 0f &&
                at.left + at.width >= w - 0.01f && at.top + at.height >= h - 0.01f)
        }
    }

    @Test fun theFaceSizeStaysBetweenItsLimits() {
        val corner = List(4) { photo(1.5f, 0.08f, 0.1f, 0.1f) }
        val small = List(4) { photo(0.76f, 0.5f, 0.42f, 0.05f) }
        assertEquals(width * YearsFaceAlignment.LARGEST_FACE, YearsFaceAlignment.faceSize(List(4) {
            photo(1.5f, 0.2f, 0.1f, 0.19f) }, width, height), 0.5f)
        assertTrue(YearsFaceAlignment.faceSize(corner, width, height) <= width * YearsFaceAlignment.LARGEST_FACE)
        assertEquals(width * YearsFaceAlignment.SMALLEST_FACE, YearsFaceAlignment.faceSize(small, width, height), 0.5f)
        assertEquals(width * YearsFaceAlignment.SMALLEST_FACE, YearsFaceAlignment.faceSize(emptyList(), width, height), 0.5f)
    }

    @Test fun aPhotoWithoutAKnownFaceIsCentredAndClaimsNothing() {
        val at = YearsFaceAlignment.cover(1.5f, width, height)
        assertCovers(at)
        assertFalse(at.aligned)
        assertEquals(width / 2, at.left + at.width / 2, 0.5f)
    }
}
