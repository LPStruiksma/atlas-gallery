package nl.atlas.gallery

import org.junit.Assert.*
import org.junit.Test

class ViewerPrintHandoffTest {
    @Test fun paperOrientationAndMarginsAffectPrintableGeometry() {
        // Letter portrait and landscape in mils; pure inputs avoid android.jar
        // framework stubs returning null in a local JVM unit test.
        val portrait = ViewerPrintHandoff.geometryMils(
            8500, 11000, 250, 500, 250, 500)
        val landscape = ViewerPrintHandoff.geometryMils(
            11000, 8500, 250, 500, 250, 500)
        assertTrue(portrait.height > portrait.width)
        assertTrue(landscape.width > landscape.height)
        assertEquals(612, portrait.width)
        assertEquals(792, portrait.height)
        assertEquals(36, portrait.marginTop)
        assertEquals(18, portrait.marginLeft)
        assertEquals(576, portrait.drawableWidth)
        assertEquals(720, portrait.drawableHeight)
        assertEquals(792, landscape.width)
        assertEquals(612, landscape.height)
        assertEquals(756, landscape.drawableWidth)
        assertEquals(540, landscape.drawableHeight)
    }

    @Test fun narrowPageClampsMarginsToNonzeroDrawableArea() {
        val page = ViewerPrintHandoff.geometryMils(
            1000, 1000, 900, 900, 900, 900)
        assertEquals(72, page.width)
        assertEquals(72, page.height)
        assertEquals(1, page.drawableWidth)
        assertEquals(1, page.drawableHeight)
    }

    @Test fun giantPhotoIsSampledBeforeBitmapAllocation() {
        val sample = ViewerPrintHandoff.sampleSize(20000, 15000, 576, 720)
        assertTrue(sample > 1)
        assertTrue((20000L / sample) * (15000L / sample) <= 16_000_000L)
        assertEquals(1, ViewerPrintHandoff.sampleSize(640, 480, 576, 720))
    }
}
