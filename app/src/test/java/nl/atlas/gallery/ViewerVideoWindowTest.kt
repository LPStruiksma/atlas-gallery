package nl.atlas.gallery

import android.graphics.PixelFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** FLOW-6 (#1938): the window format a video surface needs, set before any player mounts. */
class ViewerVideoWindowTest {
    @Test fun anOpaqueWindowBecomesTranslucentBeforeTheFirstPlayer() {
        assertEquals(PixelFormat.TRANSLUCENT, viewerVideoWindowFormat(PixelFormat.OPAQUE))
        assertEquals(PixelFormat.TRANSLUCENT, viewerVideoWindowFormat(PixelFormat.UNKNOWN))
        assertEquals(PixelFormat.TRANSLUCENT, viewerVideoWindowFormat(PixelFormat.RGB_565))
        assertEquals(PixelFormat.TRANSLUCENT, viewerVideoWindowFormat(PixelFormat.RGBX_8888))
    }

    @Test fun aWindowThatAlreadyHasAlphaIsLeftAlone() {
        for (f in listOf(PixelFormat.TRANSLUCENT, PixelFormat.TRANSPARENT, PixelFormat.RGBA_8888,
                PixelFormat.RGBA_F16, PixelFormat.RGBA_1010102)) {
            assertTrue(pixelFormatHasAlpha(f))
            assertEquals(f, viewerVideoWindowFormat(f))
        }
        assertFalse(pixelFormatHasAlpha(PixelFormat.OPAQUE))
    }
}
