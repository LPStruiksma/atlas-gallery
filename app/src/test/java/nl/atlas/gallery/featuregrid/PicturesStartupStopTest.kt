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
}
