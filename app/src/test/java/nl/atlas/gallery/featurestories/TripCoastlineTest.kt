package nl.atlas.gallery.featurestories

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class TripCoastlineTest {
    private val asset = File("src/main/assets/maps/ne_50m_land.bin")

    @Test fun shippedAssetDecodesAndHoldsIceland() {
        val rings = asset.inputStream().buffered().use { TripCoastline.decode(it) }
        assertTrue(rings.size > 1000)
        val iceland = rings.filter { it.minLon > -25.5 && it.maxLon < -13 && it.minLat > 63 && it.maxLat < 67 }
            .maxByOrNull { it.points.size / 2 }
        assertNotNull(iceland)
        assertTrue(iceland!!.points.size / 2 > 100)
    }

    @Test fun wrongMagicFailsWithItsOwnReason() {
        val e = assertThrows(IOException::class.java) {
            TripCoastline.decode(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 0, 0, 0, 0)))
        }
        assertTrue(e.message!!.contains("magic", ignoreCase = true))
    }
}
