package nl.atlas.gallery.featureplaces

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** PLACE-SEARCH (#2553): the shipped list of places, asked for positions everybody can look up. */
class PlaceAtlasTest {
    private fun at(lat: Double, lon: Double, kind: PlaceAtlas.Kind? = null): Set<String> =
        atlas.at(lat, lon).filter { kind == null || atlas.kind(it) == kind }.mapTo(HashSet()) { atlas.names(it).first() }

    @Test fun aPositionIsInItsTownRegionAndCountry() {
        assertTrue(at(48.8584, 2.2945).containsAll(setOf("Paris", "France")))
        assertTrue(at(52.3600, 4.8852).containsAll(setOf("Amsterdam", "North Holland", "The Netherlands")))
        assertTrue("a suburb is still the city", "Amsterdam" in at(52.3030, 4.9740))
        assertTrue("the airport of another municipality is not", "Utrecht" !in at(52.3105, 4.7683))
        assertTrue(at(40.6892, -74.0445).contains("New York"))
        assertTrue(at(-33.8568, 151.2153).containsAll(setOf("Sydney", "Australia")))
        assertTrue(at(35.6586, 139.7454).containsAll(setOf("Tokyo", "Japan")))
    }

    @Test fun aNeighbourOfItsOwnSizeKeepsItsPhotos() {
        val delft = at(52.0116, 4.3571)
        assertTrue(delft.toString(), "Delft" in delft)
        assertFalse(delft.toString(), "Rotterdam" in delft)
    }

    @Test fun islandsAreFound() {
        assertTrue(at(53.0550, 4.7970).toString(), "Texel" in at(53.0550, 4.7970, PlaceAtlas.Kind.ISLAND))
        assertTrue(at(35.3387, 25.1442).toString(), "Crete" in at(35.3387, 25.1442, PlaceAtlas.Kind.ISLAND))
    }

    @Test fun nothingIsSaidFarOutAtSeaAndTheWorldIsRound() {
        assertEquals(emptySet<String>(), at(40.0, -40.0))
        assertEquals(emptySet<String>(), at(-60.0, -120.0))
        // Egvekinot lies a little past 180 degrees.
        assertEquals("Russia", at(66.32, -179.99, PlaceAtlas.Kind.COUNTRY).single())
        assertEquals("Russia", at(66.32, 179.95, PlaceAtlas.Kind.COUNTRY).single())
        listOf(90.0, -90.0).forEach { atlas.at(it, 180.0) }
    }

    @Test fun dutchNamesAreKnownAndOrdinaryWordsAreMarked() {
        fun names(lat: Double, lon: Double, english: String) =
            atlas.at(lat, lon).map(atlas::names).single { it.first() == english }
        assertTrue("Parijs" in names(48.8584, 2.2945, "Paris"))
        assertTrue("Frankrijk" in names(48.8584, 2.2945, "France"))
        assertTrue("Londen" in names(51.5007, -0.1246, "London"))
        assertTrue(atlas.ordinaryWords.containsAll(setOf("nice", "best", "park", "bath")))
        listOf("paris", "berlin", "amsterdam", "rome", "venice", "java", "texel", "lima").forEach { assertFalse(it, it in atlas.ordinaryWords) }
    }

    @Test fun aBrokenFileSaysWhatIsWrong() {
        val said = assertThrows(IOException::class.java) { PlaceAtlas.decode(ByteArrayInputStream(deflated(ByteArray(64)))) }
        assertEquals("place asset: bad magic 0x0", said.message)
        val bytes = file.readBytes()
        assertThrows(IOException::class.java) { PlaceAtlas.decode(ByteArrayInputStream(bytes.copyOf(bytes.size / 2))) }
    }

    @Test fun manyPositionsAreQuick() {
        val random = java.util.Random(5)
        val start = System.nanoTime()
        repeat(20_000) { atlas.at(random.nextDouble() * 20 + 40, random.nextDouble() * 20) }
        val took = (System.nanoTime() - start) / 1_000_000
        println("20,000 positions in $took ms")
        assertTrue("$took ms", took < 20_000)
    }

    private fun deflated(bytes: ByteArray) = java.io.ByteArrayOutputStream().also { out ->
        java.util.zip.DeflaterOutputStream(out).use { it.write(bytes) } }.toByteArray()

    companion object {
        val file: File = listOf("src/main/assets", "app/src/main/assets").map { File(it, PlaceAtlas.ASSET) }.first(File::exists)
        val atlas: PlaceAtlas by lazy { file.inputStream().use(PlaceAtlas::decode) }
    }
}
