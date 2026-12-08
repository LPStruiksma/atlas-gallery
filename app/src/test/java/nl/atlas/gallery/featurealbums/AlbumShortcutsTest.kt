package nl.atlas.gallery.featurealbums

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test

class AlbumShortcutsTest {
    @Test fun roundTripUsesStableVolumeAndRelativePath() {
        val intent = Intent(AlbumShortcuts.ACTION_OPEN_ALBUM)
            .putExtra(AlbumShortcuts.EXTRA_VOLUME, "external_primary")
            .putExtra(AlbumShortcuts.EXTRA_PATH, "DCIM/Camera/")
        assertEquals(AlbumBucketKey("external_primary", "DCIM/Camera/"),
            AlbumShortcuts.routeFrom(intent))
    }

    @Test fun rejectedInputsCannotBecomeAlbumRoutes() {
        assertNull(AlbumShortcuts.routeFrom(Intent(Intent.ACTION_VIEW)
            .putExtra(AlbumShortcuts.EXTRA_VOLUME, "external")
            .putExtra(AlbumShortcuts.EXTRA_PATH, "DCIM/Camera/")))
        for (path in listOf("", "/", "../DCIM/", "DCIM//Camera/", "DCIM/Camera",
                "DCIM/./", "DCIM/../", "DCIM/Camera/\u0000/")) {
            assertFalse(path, AlbumShortcuts.validPath(path))
        }
        assertFalse(AlbumShortcuts.validVolume("../external"))
    }
}
