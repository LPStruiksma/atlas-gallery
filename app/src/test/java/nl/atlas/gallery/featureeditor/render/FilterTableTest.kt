package nl.atlas.gallery.featureeditor.render

import java.io.File
import java.nio.file.Files
import nl.atlas.gallery.featureeditor.filter.AtlasFilterCatalogue
import nl.atlas.gallery.featureeditor.filter.CustomFilterStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The table a look is drawn with is the table in its file, point for point. */
class FilterTableTest {
    private val assets = FilterEditorAssets(
        openAsset = { File("src/main/assets/$it").inputStream() },
        customStore = CustomFilterStore(Files.createTempDirectory("filter-table").toFile()),
        reportLoadFailure = { throw it })

    @Test fun everyLookIsDrawnWithTheValuesOfItsFile() = AtlasFilterCatalogue.looks.forEach { look ->
        val file = File("src/main/assets/editor/luts/${look.id}.lut").readBytes()
        val table = assets.lut(look.id, look.sha256)!!
        assertEquals(look.id, 33, table.size)
        assertEquals(look.id, file.size - 10, table.data.size)
        val off = table.data.indices.filter { table.data[it] != ((file[it + 10].toInt() and 0xff) / 255.0).toFloat() }
        assertTrue("${look.id}: ${off.size} values differ, first at ${off.firstOrNull()}", off.isEmpty())
    }
}
