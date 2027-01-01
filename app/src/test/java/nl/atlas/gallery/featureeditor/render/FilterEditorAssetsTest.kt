package nl.atlas.gallery.featureeditor.render

import java.io.File
import java.nio.file.Files
import nl.atlas.gallery.featureeditor.filter.AtlasFilterCatalogue
import nl.atlas.gallery.featureeditor.filter.AtlasLut
import nl.atlas.gallery.featureeditor.filter.CustomFilterStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** The renderer's table of a look is the look's own table, node for node. */
class FilterEditorAssetsTest {
    private val packaged = listOf(File("src/main/assets"), File("app/src/main/assets")).first(File::isDirectory)

    /** What a node was before it was copied: the reference asked at that node. */
    private fun asked(reference: AtlasLut) = Lut3D.of(reference.size) { r, g, b, out ->
        val sample = reference.sample(r.toDouble(), g.toDouble(), b.toDouble())
        for (channel in 0..2) out[channel] = sample[channel].toFloat()
    }

    @Test fun everyPackagedLookKeepsItsColours() {
        val assets = FilterEditorAssets({ File(packaged, it).inputStream() },
            CustomFilterStore(Files.createTempDirectory("atlas-looks").toFile()), reportLoadFailure = { throw it })
        for (look in AtlasFilterCatalogue.looks) {
            val reference = checkNotNull(AtlasFilterCatalogue.load(look.id) { File(packaged, it).inputStream() })
            val table = checkNotNull(assets.lut(look.id, look.sha256))
            assertEquals(reference.size, table.size)
            assertArrayEquals(look.id, asked(reference).data, table.data, SAME)
        }
    }

    /** A filter made from a photo may have another number of nodes. */
    @Test fun aTableOfAnySizeKeepsItsColours() {
        for (size in listOf(2, 3, 12, 17, 65)) {
            val bytes = ByteArray(10 + size * size * size * 3) { if (it < 10) 0 else (it * 31 + it / 7).toByte() }
            "ATLASLUT1".toByteArray().copyInto(bytes)
            bytes[9] = size.toByte()
            val reference = AtlasLut.fromBytes(bytes)
            assertArrayEquals("$size", asked(reference).data, Lut3D(size, reference.nodes()).data, SAME)
        }
    }

    private companion object {
        /** A hundredth of one step in 8 bits. */
        const val SAME = .01f / 255f
    }
}
