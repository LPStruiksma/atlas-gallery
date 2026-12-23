package nl.atlas.gallery

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        "PersonFaceCoverChooser.kt:PersonCoverPage", // Portrait picker.
        "UnknownFacesReviewScreen.kt:UnknownGroupFacesPage", // Faces of one unnamed group, to judge who it is.
        "PersonPageScreen.kt:PersonMergePicker", // Merge target picker.
        "QueryFacePickerScreen.kt:QueryFacePickerScreen", // Query face picker.
        "FaceSearchResultsScreen.kt:FaceReferenceChooser", // Reference picker, separate from results.
        "SearchInsideChooser.kt:SearchInsideChooser", // Reference picker, separate from results (#181).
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

    // Routes that share one composable body: AtlasApp's tabs and DetailsLayerPage's layers.
    // Reported as File.kt:Composable.tab3 or File.kt:Composable.Day.
    private val route = Regex("""(?m)^([ \t]*)(?:tab == (\d)|is DetailsLayer\.(\w+))[^\n]*?->""")
    // The shared title's order line, and the one tab it is shown on.
    private val sharedOrderLine = Regex("""\borderLine\s*=\s*if \(photosControls\b""")
    private val sharedOrderTab = Regex("""\bval photosControls = [^\n]*?\btab == (\d)""")

    // A screen that shows its order line only when its host passes this argument, because the
    // viewer must then page in the grid's order. A call that leaves it out has no order line.
    private val fromHost = mapOf("HiddenMediaScreen" to "onOpenIn")

    /** The screens of [fromHost] that a call in [source] leaves without their order line. */
    private fun leftOff(source: String): Set<String> {
        val code = noise.replace(source, " ")
        return fromHost.filter { (screen, argument) ->
            calls(code, screen).any { !Regex("""\b$argument\s*=\s*\{""").containsMatchIn(it) }
        }.keys.mapTo(sortedSetOf()) { "$it.kt:$it" }
    }

    /** The arguments of each call of [screen] in [code], its declaration left out. */
    private fun calls(code: String, screen: String): List<String> =
        Regex("""(?<!\bfun )\b$screen\s*\(""").findAll(code).map { call ->
            var depth = 1
            code.substring(call.range.last + 1).takeWhile { char ->
                if (char == '(') depth++ else if (char == ')') depth--
                depth > 0
            }
        }.toList()

    /** Splits [body] into its routes and the code around them. */
    private fun routes(body: String): Pair<List<Triple<String, String, String>>, String> {
        val found = mutableListOf<Triple<String, String, String>>()
        val rest = StringBuilder()
        var at = 0
        while (true) {
            val match = route.find(body, at) ?: break
            val (indent, tab, layer) = match.destructured
            // A block ends at the brace under its first line, a one-line route before the next
            // line that is not indented deeper. Some code inside a block is indented less.
            val isBlock = body.substring(match.range.last + 1).lineSequence().first().trimEnd().endsWith("{")
            val stop = if (isBlock) "(?m)^$indent}" else "(?m)^[ \\t]{0,${indent.length}}\\S"
            val end = Regex(stop).find(body, match.range.last + 1)
                ?.range?.first ?: body.length
            rest.append(body, at, match.range.first)
            found += Triple(if (tab.isEmpty()) layer else "tab$tab", tab, body.substring(match.range.last + 1, end))
            at = end
        }
        return found to rest.append(body, at, body.length).toString()
    }

    private fun missing(file: String, source: String): Set<String> {
        val code = noise.replace(source, " ")
        if (!grid.containsMatchIn(code)) return emptySet()
        // The header can live in a sibling composable (Albums and People). MainActivity
        // hosts independent routes, so its Pictures header cannot cover every route.
        if (file != "MainActivity.kt" && order.containsMatchIn(code)) return emptySet()
        return declaration.findAll(code).flatMap { match ->
            val (indent, name) = match.destructured
            val host = "$file:$name"
            val start = match.range.last + 1
            // A block ends at its own indentation, including local routes in AtlasApp.
            val end = Regex("(?m)^$indent(?:}|@Composable\\b)").find(code, start)?.range?.first ?: code.length
            // Local composables are judged under their own name.
            val whole = code.substring(start, end)
            val body = declaration.findAll(whole).toList().asReversed().fold(whole) { text, local ->
                val stop = Regex("(?m)^${local.groupValues[1]}(?:}|@Composable\\b)")
                    .find(text, local.range.last + 1)?.range?.first ?: text.length
                text.removeRange(local.range.first, stop)
            }
            if (host in excluded || !grid.containsMatchIn(body)) return@flatMap emptySequence()
            val (arms, rest) = routes(body)
            val armsWithGrid = arms.filter { (_, _, arm) -> grid.containsMatchIn(arm) }
            if (armsWithGrid.isEmpty())
                return@flatMap if (order.containsMatchIn(body)) emptySequence() else sequenceOf(host)
            // One route's order line says nothing about the next route.
            val sharedTab = sharedOrderTab.find(rest)?.groupValues?.get(1)
                ?.takeIf { sharedOrderLine.containsMatchIn(rest) && order.containsMatchIn(rest) }
            val uncovered = armsWithGrid.filter { (_, tab, arm) ->
                !order.containsMatchIn(arm) && (tab.isEmpty() || tab != sharedTab)
            }.map { "$host.${it.first}" }
            // A grid outside every known route is on no tab the shared line is known to cover.
            (uncovered + listOfNotNull(host.takeIf { grid.containsMatchIn(rest) })).asSequence()
        }.toSet()
    }

    @Test
    fun everyOverviewHasAnOrderLineOrAnOpenIssue() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val uncovered = root.walkTopDown().filter { it.extension == "kt" }
            .flatMap { file -> file.readText().let { missing(file.name, it) + leftOff(it) } }.toSortedSet()

        // Verified open on GitHub for SORT-1C. Keep JVM tests offline and shrink this
        // set as the parent (#177) lands.
        val openIssues = setOf("#177")
        val pending = sortedSetOf<String>()
        val lines = checkNotNull(javaClass.getResource("/sort-coverage-pending.txt")).readText().lines()
        for (line in lines.filter { it.isNotBlank() }) {
            val (host, issue) = Regex("""(\w+\.kt:\w+(?:\.\w+)?)\s+(#[1-9]\d*)""").matchEntire(line)?.destructured
                ?: error("Expected File.kt:Composable[.route] #N in sort-coverage-pending.txt, got '$line'")
            assertTrue("Unverified issue in '$line'", issue in openIssues)
            assertTrue("Duplicate pending host in '$line'", pending.add(host))
        }
        assertEquals(
            "Missing PhotosOrderLine/AtlasOrderLine: ${uncovered - pending}\n" +
                "Remove sorted or obsolete hosts from sort-coverage-pending.txt: ${pending - uncovered}",
            pending, uncovered
        )
    }

    private fun tabs(header: String, search: String) = """
        @Composable
        private fun AtlasApp() {
            val photosControls = access && tab == 0 && personFilter == null
            AtlasScreenHeader(
                orderLine = if ($header) ({ PhotosOrderLine(sort) }) else null
            )
            when {
                tab == 0 -> {
                    AtlasTimelineGallery(items)
                }
                tab == 3 -> {
                    $search
                    AtlasFeatureGrid(items)
                }
            }
        }
    """.trimIndent()

    @Test
    fun oneTabsOrderLineDoesNotCoverAnotherTab() {
        val file = "MainActivity.kt"
        assertEquals(setOf("$file:AtlasApp.tab3"), missing(file, tabs("photosControls", "")))
        assertEquals(emptySet<String>(), missing(file, tabs("photosControls", "PhotosOrderLine(sort)")))
        // Without the shared line on tab 0, Pictures itself is uncovered.
        assertEquals(setOf("$file:AtlasApp.tab0"), missing(file, tabs("somethingElse", "PhotosOrderLine(sort)")))
    }

    @Test
    fun aGridOutsideTheKnownRoutesIsReported() {
        val source = tabs("photosControls", "PhotosOrderLine(sort)").replace("when {", "AtlasFeatureGrid(extra)\n    when {")
        assertEquals(setOf("MainActivity.kt:AtlasApp"), missing("MainActivity.kt", source))
    }

    @Test
    fun removingARealScreensOrderLineIsReported() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val person = root.walkTopDown().single { it.name == "PersonPageScreen.kt" }
        assertEquals(emptySet<String>(), missing(person.name, person.readText()))
        val without = person.readText().replace("PhotosOrderLine(", "Removed(")
        assertEquals(setOf("PersonPageScreen.kt:PersonPageScreen"), missing(person.name, without))
    }

    /** #177: Hidden has an order line in its file, but only a host that passes onOpenIn shows it. */
    @Test
    fun aHostThatLeavesHiddensOrderLineOffIsReported() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val host = root.walkTopDown().single { it.name == "MainActivity.kt" }.readText()
        assertEquals("Hidden is opened from one place", 1, calls(noise.replace(host, " "), "HiddenMediaScreen").size)
        assertEquals(emptySet<String>(), leftOff(host))
        // The viewer gets the list as the grid shows it, and still knows it is Hidden's.
        val hook = "onOpenIn = { shown, record -> openViewer(shown, record.uri, hiddenMode = true) },"
        assertTrue(hook, hook in host)
        assertEquals(setOf("HiddenMediaScreen.kt:HiddenMediaScreen"), leftOff(host.replace(hook, "")))
        assertEquals(setOf("HiddenMediaScreen.kt:HiddenMediaScreen"), leftOff(host.replace(hook, "onOpenIn = null,")))
        assertEquals(setOf("HiddenMediaScreen.kt:HiddenMediaScreen"), leftOff(host.replace(hook, "// $hook")))
    }

    /**
     * #177: a tap in the results asks on the main thread whether the whole list is still results.
     * Every photo against every photo froze that tap (5,000 results: 25 million addresses built).
     */
    @Test
    fun theHostLooksEveryResultUpOnceWhenAPhotoOpens() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val host = noise.replace(root.walkTopDown().single { it.name == "MainActivity.kt" }.readText(), " ")
        val scan = Regex("""\brecords\s*\.\s*(any|none|all|first|find|count)""")
        for (route in listOf("FindSimilarRoute", "FaceSearchRoute")) {
            val call = calls(host, route).single()
            assertTrue("$route asks the results once per photo", "current.holds(items)" in call)
            assertFalse("$route compares every photo with every photo", scan.containsMatchIn(call))
        }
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
