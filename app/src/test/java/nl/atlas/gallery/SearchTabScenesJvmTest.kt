package nl.atlas.gallery

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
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

    @Test fun onlyAPlaceOrAnEmptyListWaitsForTheScenes() {
        val some = listOf(MediaRecord(id = 1L, uri = "content://media/external/images/media/1", name = "1.jpg",
            relativePath = "", sizeBytes = 1L, takenAtMillis = 1L, isVideo = false))
        assertTrue("\"No results\" would not be true", SearchTabScenes(null, true, false).awaitedBy(emptyList()))
        assertFalse("the words' own photos are there at once", SearchTabScenes(null, true, false).awaitedBy(some))
        assertTrue("a shorter list loses the place", SearchTabScenes(null, true, true).awaitedBy(some))
        assertFalse("answered", SearchTabScenes(null, false, true).awaitedBy(emptyList()))
    }

    private companion object {
        val ALIKE = listOf(4, 18, 32, 2, 46, 60, 10)
    }
}
