package nl.atlas.gallery.featurealbums

import org.junit.Assert.*
import org.junit.Test

class AlbumShortcutsTest {
    @Test fun roundTripUsesStableVolumeAndRelativePath() {
        val route = AlbumShortcuts.decode(AlbumShortcuts.ACTION_OPEN_ALBUM,
            "external_primary", "DCIM/Camera/")
        assertEquals(AlbumBucketKey("external_primary", "DCIM/Camera/"), route)
    }

    @Test fun shortcutWaitsForTheRequiredGrantBoundPublication() {
        assertFalse(AlbumShortcuts.publicationIsFreshForShortcut(12L, 13L))
        assertTrue(AlbumShortcuts.publicationIsFreshForShortcut(13L, 13L))
        assertTrue(AlbumShortcuts.publicationIsFreshForShortcut(14L, 13L))
        // Activity recreation uses this unsatisfiable sentinel until its fresh scan is requested.
        assertFalse(AlbumShortcuts.publicationIsFreshForShortcut(14L, Long.MAX_VALUE))
    }

    @Test fun storageRootAlbumIsAValidShortcutRoute() {
        assertTrue(AlbumShortcuts.validPath(""))
        assertEquals(AlbumBucketKey("external_primary", ""),
            AlbumShortcuts.decode(AlbumShortcuts.ACTION_OPEN_ALBUM, "external_primary", ""))
    }

    @Test fun rejectedInputsCannotBecomeAlbumRoutes() {
        assertNull(AlbumShortcuts.decode("android.intent.action.VIEW",
            "external", "DCIM/Camera/"))
        assertNull(AlbumShortcuts.decode(AlbumShortcuts.ACTION_OPEN_ALBUM, null, "DCIM/Camera/"))
        for (path in listOf("/", "../DCIM/", "DCIM//Camera/", "DCIM/Camera",
                "DCIM/./", "DCIM/../", "DCIM/Camera/\u0000/")) {
            assertFalse(path, AlbumShortcuts.validPath(path))
        }
        assertFalse(AlbumShortcuts.validVolume("../external"))
    }
}
