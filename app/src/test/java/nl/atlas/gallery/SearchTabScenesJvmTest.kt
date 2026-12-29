package nl.atlas.gallery

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import java.util.concurrent.CountDownLatch
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.testkit.InventedScenes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #177: what the Search key of the Search tab found by description, through a rotation, in the real
 * MainActivity. Before, the words and their order came back without their scenes, and the page said
 * that nothing was found.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class SearchTabScenesJvmTest : SortedPagesDriver() {
    /** Only cliffs look like the description, so none of them is found by the word "beach". */
    @get:Rule(order = -2) val scenes = InventedScenes(ALIKE.map(Int::toLong))

    private fun describe(words: String) {
        waitFor("People follows the library") { people.ready }
        openSearch()
        type(words)
        compose.onNodeWithTag(FIELD).performImeAction()
    }

    @Test fun scenesWithoutAnyWordMatchAreThereAgainAfterARotation() {
        describe("sun over water")
        awaitGrid("the scenes, best first", ALIKE)
        rotate()
        waitFor("the same scenes") {
            assertFalse("nothing is found, which is not true", exists(hasText("No results", substring = true)))
            ids() == ALIKE
        }
        awaitGrid("and they stay", ALIKE)
        pick("size")
        awaitGrid("sorted together", largest(ALIKE))
        rotate()
        awaitGrid("in the order that was chosen", largest(ALIKE))
        assertLine("Size, largest first")
    }

    /** The scenes follow thirty beaches, so a list that comes back without them is too short for this place. */
    @Test fun thePlaceAmongTheScenesIsKept() {
        describe("beach")
        awaitGrid("the beaches first", newest(BEACHES))
        // The grid is another one once the scenes join the beaches.
        waitFor("the last scene to scroll to") {
            runCatching { compose.onNodeWithTag("atlas-feature-grid").performScrollToNode(tile(ALIKE.last())) }.isSuccess
        }
        var place = emptyList<Int>()
        waitFor("the last scene") { ids().also { place = it }.lastOrNull() == ALIKE.last() }
        assertTrue("$place", place.containsAll(ALIKE))
        rotate()
        waitFor("the same photos at the same place: $place", { "shown ${ids()}" }) { ids() == place }
        frames(20)
        assertEquals("and they stay", place, ids())
    }

    /** A chip on the turned phone asks for its own scenes: before, it left those of the old filter. */
    @Test fun aFilterAfterTheRotationIsAnotherQuestion() {
        describe("sun over water")
        awaitGrid("the scenes", ALIKE)
        rotate()
        awaitGrid("the scenes again", ALIKE)
        val asked = scenes.asked.size
        photosOnly()
        waitFor("the scenes of this filter") { scenes.asked.size > asked }
        awaitGrid("all of them are photos", ALIKE)
        assertEquals(SearchMediaKind.PHOTOS, model.rotation.searchSession?.facets?.kind)
    }

    @Test fun wordsThatWereOnlyTypedLookForNoScenes() {
        describe("sun over water")
        awaitGrid("the scenes", ALIKE)
        val asked = scenes.asked.toList()
        type(" and beach")
        waitFor("no scene has these words") { ids().isEmpty() }
        rotate()
        waitFor("nothing found") { exists(hasText("No results", substring = true)) }
        frames(20)
        assertEquals(asked, scenes.asked.toList())
    }

    /** On the owner's phone one search took thirty seconds (#2322). */
    @Test fun aSlowSearchKeepsThePlaceUntilItAnswers() {
        describe("beach")
        awaitGrid("the beaches first", newest(BEACHES))
        waitFor("the last scene to scroll to") {
            runCatching { compose.onNodeWithTag("atlas-feature-grid").performScrollToNode(tile(ALIKE.last())) }.isSuccess
        }
        var place = emptyList<Int>()
        waitFor("the last scene") { ids().also { place = it }.lastOrNull() == ALIKE.last() }
        whileSearchingSlowly { assertEquals("a list without its scenes is too short", emptyList<Int>(), ids()) }
        waitFor("the same photos at the same place: $place", { "shown ${ids()}" }) { ids() == place }
        frames(20)
        assertEquals("and they stay", place, ids())
    }

    @Test fun aSlowSearchNeverSaysThatNothingIsFound() {
        describe("sun over water")
        awaitGrid("the scenes", ALIKE)
        whileSearchingSlowly { assertFalse(exists(hasText("No results", substring = true))) }
        awaitGrid("the scenes again", ALIKE)
    }

    /** A search that ends without scenes ends the wait as well. */
    @Test fun aSlowSearchThatFailsLeavesTheWordsOwnPhotos() {
        describe("beach")
        awaitGrid("the beaches first", newest(BEACHES))
        compose.onNodeWithTag("atlas-feature-grid").performScrollToNode(tile(newest(BEACHES).last()))
        waitFor("further down") { ids().isNotEmpty() && ids().first() != newest(BEACHES).first() }
        scenes.failure = IllegalStateException("the text model stopped")
        whileSearchingSlowly { assertEquals(emptyList<Int>(), ids()) }
        waitFor("the beaches alone", { "shown ${ids()}" }) { ids().isNotEmpty() && ids().all { it in BEACHES } }
    }

    /** Turns the phone with a search that takes a minute, and looks a few times before it answers. */
    private fun whileSearchingSlowly(look: () -> Unit) {
        val answer = CountDownLatch(1)
        scenes.held = answer
        val asked = scenes.asked.size
        rotate()
        waitFor("the turned phone to look for the scenes") { scenes.asked.size > asked }
        repeat(6) {
            compose.mainClock.advanceTimeBy(10_000L)
            frames(5)
            look()
        }
        scenes.held = null
        answer.countDown()
    }

    @Test fun onlyAPlaceOrAnEmptyListWaitsForTheScenes() {
        fun photos(count: Int) = List(count) { n -> MediaRecord(id = n + 1L,
            uri = "content://media/external/images/media/${n + 1}", name = "$n.jpg", relativePath = "", sizeBytes = 1L,
            takenAtMillis = 1L, isVideo = false) }
        fun waits(words: Int, place: Int, scenesLast: Boolean = true, awaited: Boolean = true) =
            SearchTabScenes(null, awaited, place).awaitedBy(photos(words), scenesLast)
        assertTrue("\"No results\" would not be true", waits(words = 0, place = 0))
        assertFalse("the words' own photos are there at once", waits(words = 1, place = 0))
        assertTrue("a shorter list loses the place", waits(words = 30, place = 12))
        assertFalse("a place among thousands of the words' own photos is sure", waits(words = 2_000, place = 300))
        assertTrue("in another order the scenes stand between them", waits(words = 2_000, place = 300, scenesLast = false))
        assertTrue("near their end the scenes are on screen", waits(words = 2_000, place = 1_900))
        assertFalse("answered", waits(words = 0, place = 12, awaited = false))
        fun waitsFor(vararg chosen: Int) = SearchTabScenes(null, awaited = true, place = 0,
            chosen = chosen.mapTo(HashSet()) { photos(9)[it - 1].uri }).awaitedBy(photos(6), scenesLast = true)
        assertTrue("a selected photo that only the scenes have", waitsFor(1, 9))
        assertFalse("a selection among the words' own photos", waitsFor(1, 6))
    }

    private companion object {
        val ALIKE = listOf(4, 18, 32, 2, 46, 60, 10)
    }
}
