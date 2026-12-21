package nl.atlas.gallery

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SortCoverageStaticTest {
    // Match individual hosts so another grid in a picker file still gets checked.
    private val excluded = setOf(
        "AtlasFeatureGrid.kt:AtlasFeatureGrid", // Shared renderer, checked at its callers.
        "AtlasTimelineGallery.kt:AtlasTimelineGallery", // Shared timeline renderer.
        "MainActivity.kt:GalleryGrid", // Unused legacy tile renderer.
        "ExternalPickerHost.kt:PickerGrid", // External media picker.
        "ExternalPickerHost.kt:PickerPersonGrid", // External picker filtered by person.
        "AlbumPickerScreen.kt:AlbumPickerScreen", // Destination picker.
        "AtlasAlbumCoverChooser.kt:AtlasAlbumCoverChooser", // Album cover picker.
        "HideAlbumsScreen.kt:HideAlbumsScreen", // Album visibility settings.
        "PersonFaceCoverChooser.kt:PersonFaceCoverChooser", // Portrait picker.
        "PersonPageScreen.kt:PersonMergePicker", // Merge target picker.
        "QueryFacePickerScreen.kt:QueryFacePickerScreen", // Query face picker.
        "FaceSearchResultsScreen.kt:FaceReferenceChooser", // Reference picker, separate from results.
        "PersonPickerSheet.kt:PersonPickerSheet", // Swap target picker.
        "ReferencePhotosSheet.kt:ChoosePhotosSheet", // Swap reference picker.
        "ReferencePhotosSheet.kt:PhotosUsedSheet", // Editor reference inputs.
        "CompareAllScreen.kt:CompareAllScreen" // Comparison of edit variants.
    )

    private val grid = Regex("""\b(?:LazyVertical(?:Staggered)?Grid|AtlasTimelineGallery|AtlasFeatureGrid|AtlasRatioGallery)\s*\(""")
    private val order = Regex("""\b(?:PhotosOrderLine|AtlasOrderLine)\s*\(""")
    private val declaration = Regex(
        """(?m)^([ \t]*)@Composable\s+(?:@\w+(?:\([^\n]*\))?\s+)*(?:\w+\s+)*fun\s+(?:<[^>]+>\s+)?(?:\w+\.)?(\w+)\s*\("""
    )
    private val noise = Regex("""//[^\n]*|/\*[\s\S]*?\*/|"{3}[\s\S]*?"{3}|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])'""")

    private fun missing(file: String, source: String): Set<String> {
        val code = noise.replace(source, " ")
        if (!grid.containsMatchIn(code)) return emptySet()
        // The header can live in a sibling composable (Albums and People). MainActivity
        // hosts independent routes, so its Pictures header cannot cover every route.
        if (file != "MainActivity.kt" && order.containsMatchIn(code)) return emptySet()
        return declaration.findAll(code).mapNotNull { match ->
            val (indent, name) = match.destructured
            val host = "$file:$name"
            val start = match.range.last + 1
            // A block ends at its own indentation, including local routes in AtlasApp.
            val end = Regex("(?m)^$indent(?:}|@Composable\\b)").find(code, start)?.range?.first ?: code.length
            val body = code.substring(start, end)
            host.takeIf { it !in excluded && grid.containsMatchIn(body) && !order.containsMatchIn(body) }
        }.toSet()
    }

    @Test
    fun everyOverviewHasAnOrderLineOrAnOpenIssue() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val uncovered = root.walkTopDown().filter { it.extension == "kt" }
            .flatMap { missing(it.name, it.readText()) }.toSortedSet()

        // Verified open on GitHub for SORT-1C. Keep JVM tests offline and shrink this
        // set as the parent (#177) and the dedicated Trash unit (#2139) land.
        val openIssues = setOf("#177", "#2139")
        val pending = sortedSetOf<String>()
        val lines = checkNotNull(javaClass.getResource("/sort-coverage-pending.txt")).readText().lines()
        for (line in lines.filter { it.isNotBlank() }) {
            val (host, issue) = Regex("""(\w+\.kt:\w+)\s+(#[1-9]\d*)""").matchEntire(line)?.destructured
                ?: error("Expected File.kt:Composable #N in sort-coverage-pending.txt, got '$line'")
            assertTrue("Unverified issue in '$line'", issue in openIssues)
            assertTrue("Duplicate pending host in '$line'", pending.add(host))
        }
        assertEquals(
            "Missing PhotosOrderLine/AtlasOrderLine: ${uncovered - pending}\n" +
                "Remove sorted or obsolete hosts from sort-coverage-pending.txt: ${pending - uncovered}",
            pending, uncovered
        )
    }

    @Test
    fun commentsAndStringsAreNeitherGridsNorControls() {
        val source = """
            @Composable fun Example() {
                // PhotosOrderLine()
                val label = "AtlasOrderLine()"
                AtlasFeatureGrid()
            }
            @Composable fun Other() {
                /* LazyVerticalGrid() */
                val label = "AtlasTimelineGallery()"
            }
        """.trimIndent()
        assertEquals(setOf("Example.kt:Example"), missing("Example.kt", source))
    }
}
