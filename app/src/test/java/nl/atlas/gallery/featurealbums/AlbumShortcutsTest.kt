package nl.atlas.gallery.featurealbums

import org.junit.Assert.assertEquals
import org.junit.Test

/** SYS-1 (#1595): the home-screen icon crops the cover, it never stretches it. */
class AlbumShortcutsTest {
    @Test fun landscapeCoverCropsTheSidesAndKeepsAspect() {
        // 4:3 cover (1600x1200): a 1200 square from the middle, 200 px off each side.
        assertEquals(AlbumShortcuts.SquareCrop(left = 200, top = 0, side = 1200),
            AlbumShortcuts.squareCrop(1600, 1200))
    }

    @Test fun portraitCoverCropsTopAndBottom() {
        assertEquals(AlbumShortcuts.SquareCrop(left = 0, top = 150, side = 900),
            AlbumShortcuts.squareCrop(900, 1200))
    }

    @Test fun squareCoverIsUntouchedAndTinyInputsStayValid() {
        assertEquals(AlbumShortcuts.SquareCrop(0, 0, 192), AlbumShortcuts.squareCrop(192, 192))
        assertEquals(AlbumShortcuts.SquareCrop(0, 0, 1), AlbumShortcuts.squareCrop(0, 0))
    }
}
