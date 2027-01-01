package nl.atlas.gallery

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.swipe
import androidx.lifecycle.ViewModelProvider
import nl.atlas.gallery.featuregrid.ORIGINAL_PROPORTIONS_ACTION
import nl.atlas.gallery.featuregrid.SQUARE_GRID_ACTION
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * FAV-1 (#1189) in the real MainActivity: a photo that loses its heart leaves the Favourites page
 * and the photos on screen stay where they were, in the square grid and in original proportions,
 * also under an open photo and in the page's own search. A new visit starts at the newest, as in
 * every album.
 * And what its order line does to the rest (#641, #698): a new order starts Pictures at its top,
 * but never takes the user away from a photo they went to in the meantime.
 * Synthetic pictures only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class FavouritesInTheAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first, ids 1 to 160; every fourth has no heart. */
    private val library = FakeMediaLibrary(List(160) {
        FakePicture("IMG_1189_$it.png", "Pictures/ATLAS-Fav/", 1_790_000_000_000L - it * 1_000L,
            favourite = it % 4 != 3)
    })

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    @Test fun theSquareGridKeepsItsPlaceWhenHeartsGo() {
        openFavourites()
        heartsGoFrom(SQUARE)
    }

    @Test fun originalProportionsKeepTheirPlaceWhenHeartsGo() {
        openFavourites()
        toOriginalProportions()
        heartsGoFrom(ROWS)
    }

    @Test fun aSearchInOriginalProportionsKeepsItsPlaceToo() {
        openFavourites()
        toOriginalProportions()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the search field") { exists(hasTestTag(FIELD)) }
        compose.onNodeWithTag(FIELD).performTextInput("IMG_1189")
        waitFor("what it finds") { exists(hasTestTag(FIELD) and hasText("IMG_1189")) && tops(ROWS).isNotEmpty() }
        frames(60)
        heartsGoFrom(ROWS)
    }

    @Test fun aFolderStartsAtTheNewestOnEveryVisitToo() {
        waitFor("Pictures") { tops(SQUARE).isNotEmpty() }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        val category = hasTestTag("atlas-collections-category-albums")
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(category)
        compose.onNode(category).performClick()
        val card = hasTestTag("atlas-album-card") and hasText("ATLAS-Fav", substring = true)
        repeat(2) { visit ->
            waitFor("the folder's card") { exists(card) }
            compose.onNode(card).performClick()
            waitFor("visit ${visit + 1} starts at the newest") { 1L in tops(SQUARE) && 4L in tops(SQUARE) }
            frames(60)
            scrollDown()
            assertTrue("scrolled away from the newest", 1L !in tops(SQUARE))
            systemBack()
        }
    }

    @Test fun aNewVisitStartsAtTheNewest() {
        openFavourites()
        for (tiles in listOf(SQUARE, ROWS)) {
            if (tiles === ROWS) toOriginalProportions()
            scrollDown()
            assertTrue("scrolled away from the newest", 1L !in tops(tiles))
            systemBack()
            waitFor("Collections") { exists(ROW) }
            compose.onNode(ROW).performClick()
            waitFor("the page starts at the newest") { exists(TITLE) && 1L in tops(tiles) }
            frames(60)
            assertTrue("and stays there", 1L in tops(tiles))
        }
    }

    @Test fun theSquareGridComesBackFromAPhotoAtItsPlace() {
        openFavourites()
        heartsGoUnderAPhotoOf(SQUARE)
    }

    @Test fun originalProportionsComeBackFromAPhotoAtTheirPlace() {
        openFavourites()
        toOriginalProportions()
        heartsGoUnderAPhotoOf(ROWS)
    }

    @Test fun aSearchInTheWholeLibraryLeavesThePageWhereItWas() {
        openFavourites()
        scrollDown()
        val before = tops(SQUARE)
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the search bar") { exists(hasTestTag("atlas-search-scope-library")) }
        compose.onNodeWithTag("atlas-search-scope-library").performClick()
        waitFor("the Search tab") { exists(hasTestTag("atlas-search-field")) && !exists(TITLE) }
        systemBack()
        waitFor("the page again") { exists(TITLE) && tops(SQUARE).isNotEmpty() }
        frames(60)
        assertEquals(before, tops(SQUARE))
    }

    /** Not from Atlas, which ends its own selection: another app takes the last hearts away. */
    @Test fun aSelectionEndsWhenTheLastHeartGoesInAnotherApp() {
        openFavourites()
        compose.onNode(tile(1L, SQUARE)).performSemanticsAction(SemanticsActions.OnLongClick)
        waitFor("a selection") { exists(SELECTION) }
        library.setFavourite((2L..160L).toSet(), false)
        waitFor("one favourite") { hearts() == 1 && tops(SQUARE).keys == setOf(1L) }
        frames(60)
        assertTrue("the photo that is left is still selected", exists(SELECTION))
        library.setFavourite(setOf(1L), false)
        waitFor("no favourites") { hearts() == 0 && exists(hasTestTag("atlas-favourites-empty")) }
        frames(60)
        assertTrue("nothing left to select", !exists(SELECTION))
        assertTrue("the tab bar is back", exists(hasTestTag("atlas-nav-photos")))
        assertTrue("and Back above the page", exists(TITLE))
    }

    /** #177: Favourites sorts like every album, and Pictures stays as it was. */
    @Test fun anOrderOfItsOwnKeepsItsPlaceTooAndIsThereOnTheNextVisit() {
        openFavourites()
        compose.onNodeWithTag(DIRECTION).performClick()
        waitFor("the oldest first") { 159L in tops(SQUARE) && 1L !in tops(SQUARE) }
        frames(60)
        scrollDown()
        val before = tops(SQUARE)
        val first = before.keys.first()
        assertTrue("scrolled away from the oldest: ${before.keys}", first < 130L)
        takeHearts(setOf(159L, 158L, 155L), SQUARE)
        assertEquals("photo $first after three above it went; on screen ${tops(SQUARE).keys}",
            before[first], tops(SQUARE)[first])
        systemBack()
        waitFor("Collections") { exists(ROW) }
        compose.onNode(ROW).performClick()
        waitFor("the oldest that is left") { exists(TITLE) && 157L in tops(SQUARE) && 1L !in tops(SQUARE) }
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures, still newest first") { tops(SQUARE).keys.containsAll(listOf(1L, 4L)) }
    }

    /** #177: Favourites has an order of its own, so Pictures stays where it was until it gets a new one itself. */
    @Test fun aNewOrderStartsPicturesAtItsTopAgain() {
        waitFor("Pictures") { 1L in tops(SQUARE) }
        scrollDown()
        val before = tops(SQUARE)
        assertTrue("scrolled away from the newest", 1L !in before)
        openFavourites()
        compose.onNodeWithTag(DIRECTION).performClick()
        waitFor("Favourites, oldest first") { tops(SQUARE).keys.firstOrNull() == OLDEST_HEART }
        frames(60)
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures") { !exists(TITLE) && tops(SQUARE).isNotEmpty() }
        frames(60)
        assertEquals("the place and the order it had", before, tops(SQUARE))
        // Its order line is at the top.
        compose.onNodeWithTag(SQUARE_GRID).performScrollToIndex(0)
        waitFor("the order line") { exists(hasTestTag(DIRECTION)) }
        compose.onNodeWithTag(DIRECTION).performClick()
        waitFor("Pictures, from its oldest") { tops(SQUARE).keys.firstOrNull() == 160L }
        frames(60)
        assertEquals("and it stays there", 160L, tops(SQUARE).keys.first())
    }

    /** The new order moves that photo to the other end, and is first shown under it or after it. */
    @Test fun aPhotoOpenedRightAfterANewOrderIsThereAfterBack() {
        waitFor("Pictures") { 1L in tops(SQUARE) }
        frames(60)
        // Two taps before the next frame: from then on the old order is gone.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(DIRECTION).performSemanticsAction(SemanticsActions.OnClick)
        compose.onNode(tile(1L, SQUARE)).performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.autoAdvance = true
        waitFor("photo 1") { counter() == "1 of 160" }
        // Over the photo: its details stand below it (#142) and scroll by themselves.
        compose.onNodeWithTag("atlas-main-pager").performTouchInput {
            swipe(Offset(right - 1f, height * .25f), Offset(left + 1f, height * .25f))
        }
        waitFor("photo 2") { counter() == "2 of 160" }
        systemBack()
        waitFor("photo 2 in the grid") { !exists(hasTestTag("atlas-viewer")) && 2L in tops(SQUARE) }
        frames(60)
        assertOldestFirstWith(2L)
    }

    /** The timeline is first shown long after the new order here, and then at the photo in the rows. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun theSquareGridOpensAtThePhotoAfterANewOrderInOriginalProportions() {
        waitFor("Pictures") { 1L in tops(SQUARE) }
        toOriginalProportions()
        // Only at the top there is an order line.
        compose.onNodeWithTag(RATIO_GRID).performScrollToIndex(0)
        waitFor("the order line") { exists(hasTestTag(DIRECTION)) }
        compose.onNodeWithTag(DIRECTION).performClick()
        waitFor("oldest first") { tops(ROWS).keys.firstOrNull() == 160L }
        frames(60)
        // Far enough that the top of the square grid does not show it too.
        compose.onNodeWithTag(RATIO_GRID).performScrollToIndex(120)
        frames(30)
        val middle = tops(ROWS).keys.toList().let { it[it.size / 2] }
        compose.onNodeWithTag(RATIO_GRID).performCustomAccessibilityActionWithLabel(SQUARE_GRID_ACTION)
        waitFor("photo $middle in the square grid") { tops(ROWS).isEmpty() && middle in tops(SQUARE) }
        frames(60)
        assertOldestFirstWith(middle)
    }

    private fun assertOldestFirstWith(photo: Long) {
        val shown = tops(SQUARE).keys.toList()
        assertTrue("photo $photo stays on screen: $shown", photo in shown)
        assertEquals("oldest first", shown.sortedDescending(), shown)
    }

    private fun tile(photo: Long, tiles: Regex) = SemanticsMatcher("photo $photo") { id(it, tiles) == photo }

    private fun heartsGoFrom(tiles: Regex) {
        scrollDown()
        val before = tops(tiles)
        val onScreen = before.keys.toList()
        assertTrue("scrolled away from the newest: $onScreen", onScreen.first() > 30L)

        // Three hearts far above: what was on screen stays.
        takeHearts(setOf(1L, 2L, 5L), tiles)
        assertEquals("photo ${onScreen[0]} after three above it went; on screen ${tops(tiles).keys}",
            before[onScreen[0]], tops(tiles)[onScreen[0]])

        // The first two on screen: the next one keeps its height.
        val gone = onScreen.take(2).toSet()
        val next = onScreen[2]
        takeHearts(gone, tiles)
        val after = tops(tiles)
        assertEquals("photo $next after $gone went; on screen ${after.keys}", before[next], after[next])
    }

    private fun heartsGoUnderAPhotoOf(tiles: Regex) {
        scrollDown()
        val before = tops(tiles)
        val (first, next) = before.keys.toList()
        // In the middle: the last ones lie behind the bar at the bottom.
        val open = before.keys.filter { before[it] != before[first] }.let { it[it.size / 2] }
        compose.onNode(tile(open, tiles), useUnmergedTree = true).performTouchInput { click() }
        waitFor("the photo") { exists(hasTestTag("atlas-viewer")) }
        // The first one on the page under the photo and some far above: one whole row, so that the
        // photos below keep their neighbours.
        val gone = listOf(5L, 2L, 1L, first).takeLast(before.values.groupingBy { it }.eachCount().values.max()).toSet()
        library.setFavourite(gone, false)
        waitFor("the hearts are off") { hearts() == HEARTS - gone.size }
        frames(60)
        systemBack()
        waitFor("back on the page") { !exists(hasTestTag("atlas-viewer")) && tops(tiles).keys.let { open in it && first !in it } }
        frames(60)
        assertEquals("photo $next after photo $open; on screen ${tops(tiles).keys}", before[next], tops(tiles)[next])
    }

    /** "N of M" in the viewer; null while it has none. */
    private fun counter(): String? =
        compose.onAllNodesWithTag("atlas-photo-counter").fetchSemanticsNodes().firstOrNull()?.text()

    private fun systemBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun openFavourites() {
        waitFor("Pictures") { tops(SQUARE).isNotEmpty() }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("the row") { exists(ROW) }
        compose.onNode(ROW).performClick()
        waitFor("the page") { exists(TITLE) && tops(SQUARE).keys.let { it.isNotEmpty() && 4L !in it && 1L in it } }
    }

    @OptIn(ExperimentalTestApi::class)
    private fun toOriginalProportions() {
        compose.onNodeWithTag(SQUARE_GRID).performCustomAccessibilityActionWithLabel(ORIGINAL_PROPORTIONS_ACTION)
        waitFor("original proportions") { tops(ROWS).isNotEmpty() && tops(SQUARE).isEmpty() }
    }

    /**
     * To a row in the middle of the page. In one step: during a fling the app counts frames
     * (GridScrollFrameCounter), and this test's clock then never comes to rest.
     */
    private fun scrollDown() {
        val rows = exists(hasTestTag(RATIO_GRID))
        compose.onNodeWithTag(if (rows) RATIO_GRID else SQUARE_GRID).performScrollToIndex(if (rows) 24 else 62)
        frames(30)
    }

    /** The hearts go as after Android's own question; the page shows the library without them. */
    private fun takeHearts(ids: Set<Long>, tiles: Regex) {
        val left = hearts() - ids.size
        library.setFavourite(ids, false)
        // Scrolled down or during a search the page does not show its count.
        waitFor("$left favourites") { hearts() == left && count().let { it == left || it == -1 } &&
            tops(tiles).keys.let { it.isNotEmpty() && it.none(ids::contains) } }
        frames(60)
    }

    /** Hearts in the library the app shows. */
    private fun hearts(): Int = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        .publishedInventory.value.items.count { it.isFavorite }

    /** The number under the page's title. */
    private fun count(): Int = compose.onAllNodes(SemanticsMatcher("the count") { COUNT.matches(it.text()) },
        useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.text()
        ?.let { COUNT.matchEntire(it)!!.groupValues[1].toInt() } ?: -1

    private fun androidx.compose.ui.semantics.SemanticsNode.text() =
        config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()

    /** Tile tops by photo id, in reading order. */
    private fun tops(tiles: Regex): Map<Long, Int> = compose.onAllNodes(SemanticsMatcher("tile") { id(it, tiles) != null },
        useUnmergedTree = true).fetchSemanticsNodes().filter { it.boundsInRoot.height > 1f }
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .associate { id(it, tiles)!! to it.positionInRoot.y.toInt() }

    private fun id(node: androidx.compose.ui.semantics.SemanticsNode, tiles: Regex): Long? =
        tiles.matchEntire(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())?.groupValues?.get(1)?.toLong()

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; on screen:\n" +
                compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE).take(20_000))
            frames(1)
        }
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        const val HEARTS = 120
        const val OLDEST_HEART = 159L
        const val DIRECTION = "atlas-photos-sort-direction"
        const val SQUARE_GRID = "atlas-timeline-grid"
        const val RATIO_GRID = "atlas-ratio-gallery"
        const val FIELD = "atlas-scoped-search-field"
        val ROW = hasTestTag("atlas-collections-favourites")
        val SELECTION = hasTestTag("atlas-selection-top-bar")
        val TITLE = hasTestTag("atlas-header-title") and hasText("Favourites")
        val COUNT = Regex("(\\d+) photos?")
        val SQUARE = Regex("atlas-timeline-media-(\\d+)")
        val ROWS = Regex("atlas-ratio-media-(\\d+)-photo")
    }
}
