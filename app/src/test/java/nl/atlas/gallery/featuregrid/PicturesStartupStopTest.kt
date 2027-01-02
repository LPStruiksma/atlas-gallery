package nl.atlas.gallery.featuregrid

import org.junit.Assert.*
import org.junit.Test

class PicturesStartupStopTest {
    @Test fun missingOrLegacyPreferencesMigrateToDayRows() {
        assertEquals(GalleryZoomStop.MEDIUM, resolvePicturesStartupStop(false, null, null))
        assertEquals(GalleryZoomStop.LARGE, resolvePicturesStartupStop(false, null, 3))
        for (legacy in listOf(4, 7, 12, 28, 1, 0, -1, 99, "3", 3L)) {
            assertEquals("legacy=$legacy", GalleryZoomStop.MEDIUM,
                resolvePicturesStartupStop(false, null, legacy))
        }
    }

    @Test fun allSixVersionedChoicesWinOverEveryLegacyValue() {
        for (stop in GalleryZoomStop.entries) {
            for (legacy in listOf(null, 3, 4, 7, 12, 28, 1)) {
                assertEquals(stop, resolvePicturesStartupStop(true, stop.name, legacy))
            }
        }
    }

    @Test fun corruptVersionedPreferenceDoesNotRemigrateLegacyThree() {
        for (invalid in listOf(null, "", "medium", "UNKNOWN", 3, true)) {
            assertEquals(GalleryZoomStop.MEDIUM,
                resolvePicturesStartupStop(true, invalid, 3))
        }
    }

    /** #603: what a start reads ahead for is the size Pictures was left at, also with the phone on its side. */
    @Test fun theFirstTilesAreAsLargeAsPicturesWasLeft() {
        fun sides(stop: GalleryZoomStop) = listOf(firstTileSide(stop, 1080, 2400), firstTileSide(stop, 2400, 1080))
        assertEquals(listOf(270f, 270f), sides(GalleryZoomStop.MEDIUM))
        assertEquals(listOf(90f, 90f), sides(GalleryZoomStop.MONTH))
        assertEquals("in their own proportions", sides(GalleryZoomStop.LARGE), sides(GalleryZoomStop.ORIGINAL))
    }
}
