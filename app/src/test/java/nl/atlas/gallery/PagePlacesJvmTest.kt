package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import kotlin.math.abs
import nl.atlas.gallery.featuresearch.SearchHistoryEntry
import nl.atlas.gallery.featuresearch.SearchHistoryScope
import nl.atlas.gallery.featuresearch.searchHistoryStoreFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SORT-1S (#177) in the real MainActivity: a page that another page covers for a moment is still
 * where it was, and still in its order, and only opening it anew or picking another order starts it
 * at its top.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class PagePlacesJvmTest : SortedPagesDriver() {
    private val harbour = (1..45).toList()
    private val album = hasTestTag("atlas-header-title") and hasText(HARBOUR)

    // ---------------------------------------------------------------- an album under Search

    @Test fun anAlbumKeepsItsPlaceUnderSearch() {
        openAlbum(HARBOUR)
        for ((bar, way) in listOf("atlas-search-expand" to "atlas-search-scope-library",
            "atlas-nav-search" to "atlas-bottom-search-details")) {
            val place = down(TIMELINE)
            searchOverTheAlbum(bar, way)
            back()
            assertBackAt(place, way)
            up(TIMELINE)
        }
    }

    @Test fun anAlbumInOriginalProportionsKeepsItsPlaceUnderSearch() = keepsItsPlaceIn("atlas-view-original", ROWS)

    @Test fun anAlbumWithoutDatesKeepsItsPlaceUnderSearch() = keepsItsPlaceIn("atlas-timeline-toggle", PLAIN)

    private fun keepsItsPlaceIn(layout: String, grid: String) {
        openAlbum(HARBOUR)
        choose(layout, grid)
        val place = down(grid)
        searchOverTheAlbum()
        back()
        assertBackAt(place, "Back in $grid")
        rotate()
        assertBackAt(place, "turning the phone in $grid")
    }

    /** The page on screen in another layout, from its View sheet. */
    private fun choose(layout: String, grid: String) {
        compose.onNodeWithTag("atlas-photos-view").performClick()
        waitFor("the View sheet") { exists(hasTestTag(layout)) }
        compose.onNodeWithTag(layout).performSemanticsAction(SemanticsActions.OnClick)
        waitFor(grid) { exists(hasTestTag(grid)) && !exists(hasTestTag(TIMELINE)) && ids().isNotEmpty() }
        frames(30)
    }

    /** Search is open over the album, and the tab bar then leaves both: the next visit is a new one. */
    @Test fun anAlbumThatWasLeftFromSearchStartsAtItsTopAgain() {
        openAlbum(HARBOUR)
        val top = ids()
        down(TIMELINE)
        searchOverTheAlbum()
        openAlbum(HARBOUR)
        frames(40)
        assertEquals(top, ids())
    }

    // ---------------------------------------------------------------- its own search field, with recent searches (#2436)

    @Test fun theSearchFieldOpensOverAnAlbumWhereItIs() = theFieldOpensHalfway("light")
    @Test fun inTheDark() = theFieldOpensHalfway("dark", night = true)
    @Test fun at200Percent() = theFieldOpensHalfway("light-font200", font = 2f)
    @Test fun inTheDarkAt200Percent() = theFieldOpensHalfway("dark-font200", night = true, font = 2f)
    @Test fun inOriginalProportions() = theFieldOpensHalfway("original", ROWS)

    private fun theFieldOpensHalfway(name: String, grid: String = TIMELINE, night: Boolean = false, font: Float = 1f) {
        look(night, font)
        searchHistoryStoreFor(RuntimeEnvironment.getApplication()).update {
            it.remember(SearchHistoryScope.ALBUM, SearchHistoryEntry("lighthouse"))
                .remember(SearchHistoryScope.ALBUM, SearchHistoryEntry("low tide"))
        }
        openAlbum(HARBOUR)
        if (grid == ROWS) {
            choose("atlas-view-original", ROWS)
            compose.onNodeWithTag("one2-view-close").performClick()
            waitFor("the View sheet to close") { !exists(hasTestTag("one2-view-close")) }
        }
        val first = ids().first()
        val restingHeader = headerBottom()
        down(grid)
        val place = places()
        fun assertInPlace(how: String) {
            frames(40)
            assertEquals("the photos $how", place, places())
        }
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the recent searches") { exists(hasTestTag("atlas-search-recents")) }
        assertInPlace("while the field is open")
        frame("$name-field-halfway")
        // #1227: the large cover photo makes room for the field, so the header is another height than it was.
        assertTrue("the open field is another header: $restingHeader, now ${headerBottom()}",
            abs(headerBottom() - restingHeader) > 100f)

        compose.onNodeWithTag("atlas-search-scope-library").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("the Search tab") { exists(hasTestTag(FIELD)) && !exists(album) }
        frames(30)
        back()
        waitFor("the album again") { exists(album) && ids().isNotEmpty() }
        assertInPlace("after Back from the Search tab")
        frame("$name-back-at-place")

        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the recent searches again") { exists(hasTestTag("atlas-search-recents")) }
        assertInPlace("with the field open once more")
        up(grid)
        frame("$name-field-at-top")
        assertEquals("the first photo of the page", first, ids().first())
        assertTrue("the first photo lies whole under the field: ${topOf(first)}, the field ends at ${headerBottom()}",
            topOf(first) >= headerBottom())
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String) {
        val file = File(JVM_SCREENSHOT_DIR, "search-field-2436-$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        captureScreenRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("${file.name} written", file.length() > 0)
    }

    private fun places(): Map<Int, Float> = ids().associateWith(::topOf)

    private fun headerBottom(): Float = compose.onNodeWithTag("atlas-scrolling-header").fetchSemanticsNode()
        .let { it.positionInRoot.y + it.size.height }

    private fun searchOverTheAlbum(bar: String = "atlas-search-expand", way: String = "atlas-search-scope-library") {
        compose.onNodeWithTag(bar).performClick()
        waitFor("the search bar") { exists(hasTestTag(way)) }
        compose.onNodeWithTag(way).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("the Search tab") { exists(hasTestTag(FIELD)) && !exists(album) }
        frames(30)
    }

    private fun assertBackAt(place: List<Int>, how: String) {
        waitFor("the album again") { exists(album) && ids().isNotEmpty() }
        frames(40)
        assertEquals("the album's place after $how", place, ids())
    }

    // ---------------------------------------------------------------- Storage

    /** The row's own order is no new order of Pictures, whose place it once reset. */
    @Test fun picturesKeepsItsPlaceAndItsOrderWhileStorageHasItsOwn() {
        waitFor("Pictures") { ids().isNotEmpty() && exists(hasTestTag(TIMELINE)) }
        // All sixty fit on one screen of its small squares.
        choose("atlas-view-original", ROWS)
        val place = down(ROWS)
        openInsights()
        openRow()
        awaitGrid("largest first", largest(harbour))
        back()
        waitFor("Storage again") { exists(ROW) }
        assertFalse(exists(album))
        back()
        back()
        waitFor("Collections again") { exists(hasTestTag("atlas-collections-landing")) }
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures again") { exists(hasTestTag(ROWS)) && ids().isNotEmpty() }
        frames(40)
        assertEquals("Pictures' place", place, ids())
        up(ROWS)
        val newestFirst = newest((1..60).toList())
        waitFor("newest first") { ids().let { it.isNotEmpty() && it == newestFirst.take(it.size) } }
    }

    @Test fun aGridFromStorageKeepsItsOrderForTheWholeVisit() {
        openInsights()
        openRow()
        awaitGrid("largest first", largest(harbour))
        assertLine("Size, largest first")
        rotate()
        awaitGrid("a turned phone", largest(harbour))
        searchOverTheAlbum()
        rotate()
        waitFor("the Search tab") { exists(hasTestTag(FIELD)) }
        back()
        awaitGrid("behind Search", largest(harbour))
        assertLine("Size, largest first")

        aToZ()
        awaitGrid("A to Z", names(harbour))
        rotate()
        awaitGrid("what was picked there, on a turned phone", names(harbour))

        back()
        openRow()
        awaitGrid("the next visit", largest(harbour))
        openAlbum(HARBOUR)
        awaitGrid("the album itself", newest(harbour))
        assertLine("Date taken, newest first")
    }

    /** Collections → Clean up → Storage. */
    private fun openInsights() {
        waitFor("the slab") { exists(hasTestTag("atlas-nav-albums")) }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        for ((list, row) in listOf("atlas-collections-list" to "atlas-collections-clean-up",
            "atlas-clean-up-list" to "atlas-clean-up-storage")) {
            waitFor(list) { exists(hasTestTag(list)) }
            compose.onNodeWithTag(list).performScrollToNode(hasTestTag(row))
            compose.onNodeWithTag(row).performSemanticsAction(SemanticsActions.OnClick)
        }
        waitFor("Storage") { exists(ROW) }
    }

    private fun openRow() {
        waitFor("the row") { exists(ROW) }
        compose.onAllNodes(ROW).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        waitFor("the row's photos") { exists(album) && ids().isNotEmpty() }
    }

    // ---------------------------------------------------------------- a named person

    @Test fun anotherOrderStartsAPersonsPageAtItsTop() {
        waitFor("Pictures") { ids().isNotEmpty() }
        waitFor("People follows the library") { people.ready }
        val hers = newest((1..60).toList()).take(45)
        people.name("Ada", (0 until 45).toSet())
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Ada in Collections") { exists(hasText("Ada", substring = true)) }
        openCollection("people", hasTestTag("atlas-people-home"))
        val ada = hasTestTag("atlas-native-person-album")
        waitFor("Ada") { exists(ada) }
        compose.onNode(ada).performClick()
        awaitGrid("Ada, newest first", hers)
        fun startsAtItsTop(what: String, order: List<Int>) {
            awaitGrid(what, order)
            val start = topOf(order.first())
            up(TIMELINE)
            assertEquals("$what: nothing above it", start, topOf(order.first()), 1f)
        }
        // The order line leaves with her photos (#2353): from the middle of the page it is one way up.
        down(TIMELINE, to = 40) // her large photo (#788) is above them
        waitFor("no order line over her photos") { !exists(ORDER) }
        up(TIMELINE)
        fun aLittleDown() {
            val start = topOf(ids()[4])
            compose.onNodeWithTag(TIMELINE).performScrollToIndex(5) // past one row
            frames(20)
            assertTrue("the order line is still there", exists(ORDER))
            assertTrue("the page has moved", topOf(ids()[4]) < start - 100f)
        }
        aLittleDown()
        val place = ids().map { it to topOf(it) }
        pick("date_created")
        frames(40)
        assertEquals("the order it has is no other order", place, ids().map { it to topOf(it) })
        flip()
        startsAtItsTop("oldest first", hers.asReversed())
        aLittleDown()
        flip()
        startsAtItsTop("newest first", hers)
        aLittleDown()
        pick("size")
        startsAtItsTop("largest first", largest(hers))
        aLittleDown()
        pick("random")
        startsAtItsTop("shuffled", shuffled(hers, 12345L))
        aLittleDown()
        flip()
        startsAtItsTop("another shuffle", shuffled(hers, 12346L))
    }

    private fun topOf(id: Int): Float =
        compose.onNode(tile(id), useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y

    // ---------------------------------------------------------------- hands

    /** To the middle of the page; returns the photos there. */
    private fun down(grid: String, to: Int = if (grid == ROWS) 12 else 24): List<Int> {
        val top = ids()
        compose.onNodeWithTag(grid).performScrollToIndex(to)
        waitFor("further down") { ids().isNotEmpty() && ids().first() != top.first() }
        frames(20)
        return ids().also {
            assertNotEquals(top, it)
            assertTrue("clear of the top: $it", top.first() !in it)
        }
    }

    private fun up(grid: String) {
        compose.onNodeWithTag(grid).performScrollToIndex(0)
        frames(20)
    }

    private companion object {
        const val TIMELINE = "atlas-timeline-grid"
        const val PLAIN = "atlas-feature-grid"
        const val ROWS = "atlas-ratio-gallery"
        val ORDER = hasTestTag("atlas-photos-sort")
        val ROW = hasTestTag("atlas-insights-row") and hasContentDescription(HARBOUR, substring = true)
    }
}
