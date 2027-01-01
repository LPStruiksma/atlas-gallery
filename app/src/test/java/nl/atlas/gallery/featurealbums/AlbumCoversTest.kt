package nl.atlas.gallery.featurealbums

import org.junit.Assert.assertEquals
import org.junit.Test

/** #1227: how the chosen covers are written down, and what a damaged note gives. */
class AlbumCoversTest {
    private val camera = AlbumBucketKey("external_primary", "DCIM/Camera/")
    private val odd = AlbumBucketKey("1a2b-3c4d", "Pictures/A = b; c, \"d\" | é 家/")

    @Test fun whatIsKeptComesBack() {
        val covers = mapOf(camera to "content://media/external/images/media/1", odd to "content://media/external/images/media/2")
        assertEquals(covers, AlbumCovers.decode(AlbumCovers.encode(covers)))
        assertEquals(emptyMap<AlbumBucketKey, String>(), AlbumCovers.decode(AlbumCovers.encode(emptyMap())))
    }

    @Test fun aDamagedLineIsLeftOutAndTheRestStays() {
        val whole = AlbumCovers.encode(mapOf(camera to "content://media/external/images/media/1"))
        val kept = mapOf(camera to "content://media/external/images/media/1")
        assertEquals(kept, AlbumCovers.decode("external_primary\u0001DCIM\n$whole"))
        assertEquals(kept, AlbumCovers.decode("$whole\n\u0001\u0001"))
        assertEquals(emptyMap<AlbumBucketKey, String>(), AlbumCovers.decode(null))
    }
}
