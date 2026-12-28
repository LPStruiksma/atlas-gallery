package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.DrainMainLooperRule
import nl.atlas.gallery.JVM_SCREENSHOT_DIR
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.SearchPagesShell
import nl.atlas.gallery.SearchPagesShell.Page
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2364 (FIND-3B2): month and file name rows under the search of a page, on the app's own search field,
 * chips and matching ([SearchPagesShell]). Harbour holds June 2019, June 2021 and January 2021; Hills
 * holds June 2018, which Harbour's own search never offers.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class ScopedMonthAndNameRowsJvmTest {
    @get:Rule(order = -2) val drain = DrainMainLooperRule()
    @get:Rule val compose = createComposeRule()
    private val shell = SearchPagesShell()
    private var dark by mutableStateOf(false)

    private fun taken(photo: MediaRecord, date: String, name: String) = photo.copy(name = name,
        takenAtMillis = LocalDate.parse(date).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
    private val june2021 = shell.harbour.subList(0, 4).mapIndexed { i, it -> taken(it, "2021-06-0${9 - i}", "IMG_2021060${9 - i}_10000$i.jpg") }
    private val january2021 = shell.harbour.subList(4, 6).map { taken(it, "2021-01-05", "Sketch_000${it.id}.jpg") }
    private val june2019 = shell.harbour.subList(6, 9).mapIndexed { i, it -> taken(it, "2019-06-04", "IMG_20190604_10000$i.jpg") }
    private val hills = shell.hills.take(5).map { taken(it, "2018-06-01", "HILL_000${it.id}.jpg") }
    /** An album and a file name that a typed "jun" finds too. */
    private val juneWalk = taken(shell.photo(61, "Pictures/June walk/"), "2020-06-02", "June_0001.jpg")
    private val harbour = june2021 + january2021 + june2019

    private fun show(page: Page, fontScale: Float = 1f, more: List<MediaRecord> = emptyList()) {
        shell.publish(more + harbour + hills)
        shell.named = shell.everybody
        shell.page = page
        set(fontScale) { shell.Content() }
        if (page != Page.PICTURES) compose.onNodeWithTag("atlas-search-expand").performClick()
        else compose.runOnIdle { assertTrue(shell.bar.requestOpen()) }
        compose.waitForIdle()
    }

    private fun set(fontScale: Float = 1f, content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
            }
        }
    }

    private val field get() = compose.onNodeWithTag("atlas-scoped-search-field")
    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun await(what: String, condition: () -> Boolean) = try {
        compose.waitUntil(what, 10_000L, condition)
    } catch (timeout: Throwable) {
        throw AssertionError("$what; words '${shell.search.query}', chips ${shell.search.facets}; on screen:\n" +
            compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE), timeout)
    }
    private fun awaitNode(matcher: SemanticsMatcher) = await(matcher.description) { exists(matcher) }

    /** Each offered row from the top down: what TalkBack calls it, and the state it adds. */
    private fun rows(): List<Pair<String, String?>> = compose.onAllNodes(
        hasTestTag("atlas-scoped-date-suggestion") or hasTestTag("atlas-scoped-suggestion") or
            hasTestTag("atlas-scoped-month-suggestion") or hasTestTag("atlas-scoped-name-suggestion")
    ).fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map {
        it.config[SemanticsProperties.ContentDescription].single() to it.config.getOrNull(SemanticsProperties.StateDescription)
    }
    private fun awaitRows(vararg expected: Pair<String, String?>) =
        await("rows ${expected.toList()}, not ${rows()}") { rows() == expected.toList() }
    private fun awaitPhotos(expected: List<MediaRecord>) {
        val tags = expected.map { "photo-${it.id}" }
        await("photos ${expected.map { it.id }}") {
            compose.onAllNodes(SemanticsMatcher("a photo") {
                it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("photo-") == true
            }).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] } == tags
        }
    }

    @Test fun aMonthOfThisAlbumBecomesItsDateChip() {
        show(Page.ALBUM)
        field.performTextInput("jun")
        // Newest first; June 2018 is in another album.
        awaitRows("Date June 2021, add as filter" to "Date, 4 photos", "Date June 2019, add as filter" to "Date, 3 photos")
        assertTrue(exists(hasText("Inside Harbour, also matching")))
        compose.onAllNodesWithTag("atlas-scoped-month-suggestion")[0].assertHeightIsAtLeast(48.dp)
        compose.onNode(hasContentDescription("Date June 2019, add as filter")).performScrollTo().performClick()
        awaitNode(hasContentDescription("Date June 2019, remove filter"))
        assertEquals("the words that found it are used up", "", shell.search.query)
        awaitPhotos(june2019)
        // One date at a time: the months are offered again once the chip is gone.
        field.performTextInput("jun")
        compose.waitForIdle()
        compose.onAllNodesWithTag("atlas-scoped-month-suggestion").assertCountEquals(0)
        compose.onNode(hasContentDescription("Date June 2019, remove filter")).performScrollTo().performClick()
        awaitRows("Date June 2021, add as filter" to "Date, 4 photos", "Date June 2019, add as filter" to "Date, 3 photos")
    }

    @Test fun aFileNameGoesIntoTheFieldAndIsNotOfferedAgain() {
        show(Page.PICTURES)
        field.performTextInput("IMG_2019")
        awaitRows("File name IMG_20190604, search for this" to null)
        assertTrue("the row says what it is", exists(hasText("File name")))
        compose.onNodeWithTag("atlas-scoped-name-suggestion").performScrollTo().performClick()
        await("the name is the search now") { shell.search.query == "IMG_20190604" }
        awaitPhotos(june2019)
        awaitRows()
        assertTrue("text is no chip", !shell.search.facets.hasScopedChips())
    }

    @Test fun peopleAndAlbumsComeFirstThenMonthsThenAName() {
        show(Page.PICTURES, more = listOf(juneWalk))
        field.performTextInput("jun")
        awaitRows("Album June walk, add as filter" to "Album, 1 photo", "Date June 2021, add as filter" to "Date, 4 photos",
            "Date June 2020, add as filter" to "Date, 1 photo", "File name June, search for this" to null)
        // The words of all rows start at one edge, with or without a picture.
        val edges = listOf("June walk", "June 2021", "June 2020", "June").map { words ->
            compose.onNode(SemanticsMatcher("text $words") { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == words
            }, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
        }
        assertEquals(edges.toString(), 1, edges.toSet().size)
    }

    @Test fun nothingOfferedSaysNothingMatches() {
        show(Page.PICTURES)
        field.performTextInput("zzz")
        awaitNode(hasText("No pictures match “zzz”"))
        assertEquals(emptyList<Any>(), rows())
        // A row that is offered takes the sentence's place, also where no photo carries the words.
        field.performTextReplacement("janu")
        awaitRows("Date January 2021, add as filter" to "Date, 2 photos")
        await("no sentence beside a row") { !exists(hasText("No pictures match", substring = true)) }
    }

    /** The rows of the last letter stand until the next are read; the Date row is there at once. */
    @Test fun aMonthNeverStandsBesideItsOwnDateRow() {
        val june = ScopedMonthsAndNames(harbour).matching("june 201")
        assertEquals(listOf("June 2019"), june.map { it.source.title })
        var typed by mutableStateOf("june 201")
        set { ScopedFacetPanel(LocalSearchFacets(), emptyList(), june, {}, {}, typed = typed, preview = SearchPagesShell.Tile) }
        assertEquals(listOf("Date June 2019, add as filter" to "Date, 3 photos"), rows())
        compose.runOnIdle { typed = "june 2019" }
        compose.waitForIdle()
        assertEquals("the Date row alone", listOf("Date June 2019, add as filter" to null), rows())
    }

    /** Record only: how the rows look, light and dark, at 100% and 200% text. */
    private fun frames(name: String, page: Page, words: String, row: String, fontScale: Float = 1f) {
        show(page, fontScale, more = listOf(juneWalk))
        compose.runOnIdle { shell.keyboardDp = 290 }
        compose.waitForIdle()
        field.performTextInput(words)
        awaitNode(hasContentDescription(row))
        for (mode in listOf("light", "dark")) {
            compose.runOnIdle { dark = mode == "dark" }
            compose.waitForIdle()
            val file = File(JVM_SCREENSHOT_DIR, "month-and-name-2364-$name-$mode.png")
            check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
            compose.onRoot().captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            assertTrue("${file.name} written", file.length() > 0)
        }
    }
    @Test fun monthRows() = frames("album", Page.ALBUM, "jun", "Date June 2021, add as filter")
    @Test fun monthRowsAt200Percent() = frames("album-200", Page.ALBUM, "jun", "Date June 2021, add as filter", 2f)
    @Test fun allKindsOfRows() = frames("bar", Page.PICTURES, "jun", "File name June, search for this")
    @Test fun allKindsOfRowsAt200Percent() =
        frames("bar-200", Page.PICTURES, "jun", "File name June, search for this", 2f)
    @Test fun nameRow() = frames("name", Page.PICTURES, "IMG_2019", "File name IMG_20190604, search for this")
}
