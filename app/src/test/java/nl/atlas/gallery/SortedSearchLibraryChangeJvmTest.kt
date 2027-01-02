package nl.atlas.gallery

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Three things a search has at once, in the real MainActivity: an order of its own (SORT-1S #177),
 * a library that changes under it (KEEP-2 #2266) and photos that are being selected (SELECT-2 #1187).
 * The order chosen for a search outlives the change, with its words and its place, and a selection
 * takes the photos in the order they are shown.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class SortedSearchLibraryChangeJvmTest : SortedPagesDriver() {
    private val all = (1..60).toList()
    private val app by lazy { AppDriver(compose) }

    private fun changed(change: () -> Unit) {
        val before = model.publishedInventory.value.epoch
        change()
        waitFor("the changed library") { model.publishedInventory.value.epoch > before }
    }

    /** From the photo at [index] on, whatever the page's own controls leave room for. */
    private fun scrollTo(grid: String, index: Int, order: List<Int>) {
        // These words fit every photo, so the list alone doesn't tell that their answer is drawn.
        app.awaitStill(grid)
        compose.onNodeWithTag(grid).performScrollToIndex(index)
        app.awaitStill(grid)
        assertTrue("further down than ${ids()}", ids().first() !in order.take(4))
    }

    /**
     * Photos before the ones on screen go, and one comes. Afterwards the list is [order] in its new
     * composition, and [still] is in the row where it was.
     */
    private fun assertTheRestStays(grid: String, line: String, order: (List<Int>) -> List<Int>, of: List<Int>) {
        val still = ids().first()
        val height = app.places().getValue(still.toLong()).y
        val gone = order(of).take(3)
        changed { library.trash(*gone.map { it.toLong() }.toLongArray()) }
        val left = order(of - gone.toSet())
        waitFor("the others where they were", { "photo $still was at $height; ${app.places()}" }) {
            val shown = ids()
            shown.isNotEmpty() && left.windowed(shown.size).any { it == shown } &&
                app.places()[still.toLong()]?.y == height
        }
        repeat(40) { frame ->
            frames(1)
            val places = app.places()
            assertEquals("photo $still stays; frame $frame shows $places", height, places[still.toLong()]?.y)
        }
        compose.onNodeWithTag(grid).performScrollToIndex(0)
        awaitGrid("the list from its top", left)
        assertLine(line)
    }

    @Test fun theLibrarySearchKeepsItsOrderAndPlaceInAChangedLibrary() {
        openSearch()
        type("png")
        awaitGrid("every photo, newest first", newest(all))
        aToZ()
        awaitGrid("A to Z", names(all))
        scrollTo("atlas-feature-grid", 24, names(all))
        assertTheRestStays("atlas-feature-grid", "File name, A to Z", ::names, all)
        compose.onNodeWithTag(FIELD).assertTextContains("png")

        // A photo that comes in takes its place in that order, and the viewer has it there too.
        val left = names(all - names(all).take(3).toSet())
        changed { library.add(FakePicture("aaa.png", "Pictures/$HARBOUR/", NOW - 400L * 86_400_000L)) }
        awaitGrid("the oldest photo, first by name", listOf(61) + left)
        openPhoto(left[1])
        assertEquals("the viewer's order", listOf(61) + left, model.rotation.viewer?.items?.map { it.id.toInt() })
        back()
        awaitGrid("the results behind it", listOf(61) + left)
        assertLine("File name, A to Z")
    }

    @Test fun relevanceKeepsItsPlaceToo() {
        openSearch()
        type("png")
        awaitGrid("every photo, newest first", newest(all))
        scrollTo("atlas-feature-grid", 24, newest(all))
        assertTheRestStays("atlas-feature-grid", "Relevance", ::newest, all)
    }

    @Test fun aSearchInAnAlbumKeepsItsOrderAndPlace() {
        openAlbum(HARBOUR)
        val harbour = (1..45).toList()
        pick("size")
        awaitGrid("the album, largest first", largest(harbour))
        searchHere("png")
        awaitGrid("largest first", largest(harbour))
        scrollTo("atlas-timeline-grid", 20, largest(harbour))
        assertTheRestStays("atlas-timeline-grid", "Size, largest first", ::largest, harbour)
        compose.onNodeWithTag(PAGE_FIELD).assertTextContains("png")
    }

    @Test fun aSearchOnANamedPersonsPageKeepsItsOrderAndPlace() {
        waitFor("Pictures") { ids().isNotEmpty() }
        waitFor("People follows the library") { people.ready }
        people.name("Ada", (0 until 60).toSet())
        openCollection("people", hasTestTag("atlas-people-home"))
        val ada = hasTestTag("atlas-native-person-album")
        waitFor("Ada") { exists(ada) }
        compose.onNode(ada).performClick()
        awaitGrid("Ada, newest first", newest(all))
        pick("size")
        awaitGrid("Ada, largest first", largest(all))
        searchHere("png")
        awaitGrid("largest first", largest(all))
        // This page's header is tall, and the grid counts from under it.
        scrollTo("atlas-timeline-grid", 40, largest(all))
        assertTheRestStays("atlas-timeline-grid", "Size, largest first", ::largest, all)
        compose.onNodeWithTag(PAGE_FIELD).assertTextContains("png")
    }

    /** A page opened from People kept its photos only sometimes: each change emptied it until it was read again. */
    @Test fun aPersonsPageIsNeverEmptyWhileTheLibraryChanges() {
        waitFor("Pictures") { ids().isNotEmpty() }
        waitFor("People follows the library") { people.ready }
        people.name("Ada", (0 until 60).toSet())
        openCollection("people", hasTestTag("atlas-people-home"))
        val ada = hasTestTag("atlas-native-person-album")
        waitFor("Ada") { exists(ada) }
        compose.onNode(ada).performClick()
        awaitGrid("Ada, newest first", newest(all))
        pick("size")
        awaitGrid("Ada, largest first", largest(all))
        searchHere("png")
        awaitGrid("largest first", largest(all))
        var left = largest(all)
        // Busy workers, as on a phone: what is sorted again takes a moment.
        val busy = CoroutineScope(Dispatchers.Default)
        repeat(Runtime.getRuntime().availableProcessors() * 4) {
            busy.launch { while (isActive) { Thread.sleep(4); yield() } }
        }
        try {
            repeat(4) { round ->
                val before = model.publishedInventory.value.epoch
                val gone = left.first()
                left = left.drop(1)
                library.trash(gone.toLong())
                waitFor("change $round") {
                    val shown = ids()
                    assertTrue("empty while photo $gone goes, round $round", shown.isNotEmpty())
                    model.publishedInventory.value.epoch > before && shown == left.take(shown.size)
                }
                // The change itself is a second reading of the library, a moment later.
                repeat(40) {
                    frames(1)
                    assertTrue("empty after photo $gone went, round $round", ids().isNotEmpty())
                }
            }
        } finally {
            busy.cancel()
        }
    }

    /** One finger over the first photo of the second row and on: what lies between them on screen. */
    @Test fun aSelectionTakesTheResultsInTheOrderTheyStand() {
        openSearch()
        type("beach")
        pick("size")
        val order = largest(BEACHES)
        awaitGrid("largest first", order)
        app.dragOver("atlas-feature-grid", listOf(order[1], order[2], order[3], order[6]).map { app.photo(it.toLong()) })
        app.awaitSelection("6 selected")
        assertEquals(order.subList(1, 7).toSet(), app.chosen().map { it.toInt() }.toSet())
        assertEquals("nothing moved", order.take(8), ids().take(8))
        assertTrue("another order can't be picked meanwhile", !exists(hasTestTag("atlas-photos-sort")))
        app.frame("search-sorted-selection-light")

        // The library changes meanwhile: the chosen photos stay chosen, the trashed one leaves.
        changed { library.trash(order[2].toLong()) }
        app.awaitSelection("5 selected")
        assertEquals((order.subList(1, 7) - order[2]).toSet(), app.chosen().map { it.toInt() }.toSet())
        back()
        app.awaitSelection(null)
        awaitGrid("the same order", order - order[2])
        assertLine("Size, largest first")
        assertTrue(exists(hasTestTag(FIELD) and hasText("beach")))
    }
}
