package nl.atlas.gallery

import android.print.PrintAttributes
import org.junit.Assert.*
import org.junit.Test

class ViewerPrintHandoffTest {
    private fun attributes(size: PrintAttributes.MediaSize): PrintAttributes =
        PrintAttributes.Builder().setMediaSize(size)
            .setResolution(PrintAttributes.Resolution("test", "test", 300, 300))
            .setMinMargins(PrintAttributes.Margins(250, 500, 250, 500))
            .build()

    @Test fun paperOrientationAndMarginsAffectPrintableGeometry() {
        val portrait = ViewerPrintHandoff.geometry(
            attributes(PrintAttributes.MediaSize.NA_LETTER))
        val landscape = ViewerPrintHandoff.geometry(
            attributes(PrintAttributes.MediaSize.NA_LETTER.asLandscape()))
        assertTrue(portrait.height > portrait.width)
        assertTrue(landscape.width > landscape.height)
        assertEquals(612, portrait.width)
        assertEquals(792, portrait.height)
        assertEquals(36, portrait.marginTop)
        assertEquals(18, portrait.marginLeft)
        assertEquals(576, portrait.drawableWidth)
        assertEquals(720, portrait.drawableHeight)
    }

    @Test fun giantPhotoIsSampledBeforeBitmapAllocation() {
        val sample = ViewerPrintHandoff.sampleSize(20000, 15000, 576, 720)
        assertTrue(sample > 1)
        assertTrue((20000L / sample) * (15000L / sample) <= 16_000_000L)
        assertEquals(1, ViewerPrintHandoff.sampleSize(640, 480, 576, 720))
    }
}
