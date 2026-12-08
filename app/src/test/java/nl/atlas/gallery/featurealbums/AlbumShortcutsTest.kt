package nl.atlas.gallery.featurealbums

import org.junit.Assert.*
import org.junit.Test

class AlbumShortcutsTest {
    @Test fun roundTripUsesStableVolumeAndRelativePath() {
        val route = AlbumShortcuts.decode(AlbumShortcuts.ACTION_OPEN_ALBUM,
            "external_primary", "DCIM/Camera/")
        assertEquals(AlbumBucketKey("external_primary", "DCIM/Camera/"), route)
    }

    @Test fun rejectedInputsCannotBecomeAlbumRoutes() {
        assertNull(AlbumShortcuts.decode("android.intent.action.VIEW",
            "external", "DCIM/Camera/"))
        assertNull(AlbumShortcuts.decode(AlbumShortcuts.ACTION_OPEN_ALBUM, null, "DCIM/Camera/"))
        for (path in listOf("", "/", "../DCIM/", "DCIM//Camera/", "DCIM/Camera",
                "DCIM/./", "DCIM/../", "DCIM/Camera/\u0000/")) {
            assertFalse(path, AlbumShortcuts.validPath(path))
        }
        assertFalse(AlbumShortcuts.validVolume("../external"))
    }
}
