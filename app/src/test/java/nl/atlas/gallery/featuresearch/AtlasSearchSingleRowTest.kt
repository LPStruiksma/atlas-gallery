package nl.atlas.gallery.featuresearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FIND-5 (#341, frame L): when the shared search panel switches to one row. */
class AtlasSearchSingleRowTest {
    @Test fun portraitKeepsTwoRowsWithAndWithoutKeyboard() {
        assertFalse(atlasSearchSingleRow(windowHeightDp = 832, keyboardObscuredDp = 0))
        assertFalse(atlasSearchSingleRow(windowHeightDp = 832, keyboardObscuredDp = 324))
    }

    @Test fun landscapeSwitchesOnlyWhileTheKeyboardIsUp() {
        assertFalse(atlasSearchSingleRow(windowHeightDp = 384, keyboardObscuredDp = 0))
        assertTrue(atlasSearchSingleRow(windowHeightDp = 384, keyboardObscuredDp = 184))
    }

    @Test fun windowThatResizesForTheKeyboardAlsoSwitches() {
        // ADJUST_RESIZE: the window shrinks above the keyboard, nothing covered.
        assertTrue(atlasSearchSingleRow(windowHeightDp = 175, keyboardObscuredDp = 0))
    }

    @Test fun thresholdIsStrict() {
        assertFalse(atlasSearchSingleRow(windowHeightDp = 480, keyboardObscuredDp = 200))
        assertTrue(atlasSearchSingleRow(windowHeightDp = 479, keyboardObscuredDp = 200))
    }
}

/**
 * #1318: keyboard obstruction by physical intersection, with the geometry
 * measured on the S24+ landscape emulator (issue #1318 paired probe): IME top
 * 562 on screen, window frame bottom 1080, raw IME inset 518 in both modes.
 */
class KeyboardObscuredGeometryTest {
    private val imeTop = imeTopOnScreen(windowBottomOnScreen = 1080, imeBottomInsetPx = 518)

    @Test fun keyboardTopComesFromTheWindowFrameAndRawInset() {
        assertEquals(562, imeTop)
    }

    @Test fun resizedHostIsNotCoveredAndKeeps494() {
        // ADJUST_RESIZE: host at y=68, 494 px high, raw inset still 518.
        val host = HostWindowGeometry(topOnScreen = 68, heightPx = 494, imeTopOnScreen = imeTop)
        assertEquals(0, host.keyboardObscuredPx)
        assertEquals(494, host.heightPx - host.keyboardObscuredPx)
    }

    @Test fun unresizedHostLosesTheOverlapAndAlsoKeeps494() {
        // ADJUST_NOTHING (or a lost resize): host still 1012 px high.
        val host = HostWindowGeometry(topOnScreen = 68, heightPx = 1012, imeTopOnScreen = imeTop)
        assertEquals(518, host.keyboardObscuredPx)
        assertEquals(494, host.heightPx - host.keyboardObscuredPx)
    }

    @Test fun bothModesReachTheSameSingleRowDecision() {
        val density = 2.8125f // 450 dpi
        listOf(494 to 0, 1012 to 518).forEach { (heightPx, obscuredPx) ->
            assertTrue(atlasSearchSingleRow((heightPx / density).toInt(), (obscuredPx / density).toInt()))
        }
        // Keyboard hidden: the full landscape host keeps its two rows.
        assertFalse(atlasSearchSingleRow((1012 / density).toInt(), 0))
    }

    @Test fun noKeyboardOrInvalidGeometryCoversNothing() {
        assertNull(imeTopOnScreen(windowBottomOnScreen = 1080, imeBottomInsetPx = 0))
        assertNull(imeTopOnScreen(windowBottomOnScreen = 0, imeBottomInsetPx = 518))
        assertNull(imeTopOnScreen(windowBottomOnScreen = 400, imeBottomInsetPx = 518))
        assertEquals(0, keyboardObscuredPx(regionBottomOnScreen = 1080, imeTopOnScreen = null))
    }

    @Test fun regionEndingAboveTheKeyboardIsNotCovered() {
        // Declutter viewport already above the keyboard (resized host or safeDrawing).
        assertEquals(0, keyboardObscuredPx(regionBottomOnScreen = 551, imeTopOnScreen = 562))
        assertEquals(0, keyboardObscuredPx(regionBottomOnScreen = 562, imeTopOnScreen = 562))
        assertEquals(507, keyboardObscuredPx(regionBottomOnScreen = 1069, imeTopOnScreen = 562))
    }

    @Test fun singleRowMenuSitsJustBelowTheMaterialWindowMargin() {
        // Measured S24+ landscape: anchor (header search icon) ends at y=233
        // in window coordinates; Material3 margin 48dp = 135 px at 450 dpi.
        assertEquals(135 + 1 - 233, atlasSearchSingleRowMenuOffsetPx(233, 135))
        assertNull(atlasSearchSingleRowMenuOffsetPx(-1, 135))
    }
}
