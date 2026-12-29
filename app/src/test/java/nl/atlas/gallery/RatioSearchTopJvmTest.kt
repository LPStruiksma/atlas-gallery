package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import nl.atlas.gallery.featuregrid.LARGER_TILES_ACTION
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #2303, in the real MainActivity: a search typed far down in the photos' own shapes shows its first photo. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class RatioSearchTopJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Two a day, newest first (ids 1, 2, 3…): one in Harbour, one in Hills. */
    private val library = FakeMediaLibrary(List(120) {
        FakePicture("IMG_2303_$it.png", if (it % 2 == 0) "Pictures/ATLAS-Harbour/" else "Pictures/ATLAS-Hills/",
            1_790_000_000_000L - (it / 2) * 86_400_000L - it * 1_000L)
    })

    private val people = FakePeople()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(compose)

    @Test fun aSearchTypedFarDownStartsAtItsTop() {
        farDown()
        type("h", "a", "rb", "our")
        assertEquals("the newest photo in Harbour", 1, first(RATIO))
    }

    @Test fun aSearchOnPeopleLeavesPicturesWhereItWas() {
        waitFor("People follows the library") { people.ready }
        people.name("Ada", setOf(0, 1, 3))
        val place = farDown()
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists("atlas-collections-landing") }
        val card = hasTestTag("atlas-collections-category-people")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
        compose.onNode(card).performClick()
        waitFor("Ada") { exists("atlas-native-person-album") }
        type("A", "d", "a")
        assertEquals("the photos behind People", null, first(RATIO))
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures") { first(RATIO) != null }
        frames(60)
        assertEquals(place, first(RATIO))
    }

    /** Pictures in the photos' own shapes, rows away from its top: the first photo there. */
    private fun farDown(): Int? {
        waitFor("Pictures") { first("atlas-timeline-media-") != null }
        frames(30)
        while (first(RATIO) == null) larger()
        // They open at the photo that was in the middle of the squares.
        compose.onNodeWithTag("atlas-ratio-gallery").performScrollToIndex(0)
        frames(30)
        assertEquals(1, first(RATIO))
        compose.onNodeWithTag("atlas-ratio-gallery").performScrollToIndex(40)
        waitFor("far down") { first(RATIO).let { it != null && it > 40 } }
        frames(30)
        return first(RATIO)
    }

    private fun type(vararg typed: String) {
        compose.onNodeWithTag("atlas-nav-search").performClick()
        waitFor("the bar") { exists("atlas-bottom-search") }
        for (letters in typed) {
            compose.onNodeWithTag("atlas-scoped-search-field").performTextInput(letters)
            frames(3)
        }
        frames(120)
    }

    private fun larger() {
        val node = compose.onNode(SemanticsMatcher("can show larger tiles") { node ->
            node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == LARGER_TILES_ACTION }
        }).fetchSemanticsNode()
        compose.runOnIdle { node.config[SemanticsActions.CustomActions].first { it.label == LARGER_TILES_ACTION }.action() }
        frames(60)
    }

    /** The number of the first photo on screen: 1 is the newest. */
    private fun first(tag: String): Int? = compose.onAllNodes(SemanticsMatcher("a photo") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith(tag)
    }, useUnmergedTree = true).fetchSemanticsNodes().filter { it.boundsInRoot.height > 0f }
        .minByOrNull { it.boundsInRoot.top * 10_000 + it.boundsInRoot.left }
        ?.config?.get(SemanticsProperties.TestTag)?.removePrefix(tag)?.substringBefore('-')?.toInt()

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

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
                compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE))
            frames(1)
        }
    }

    private companion object { const val RATIO = "atlas-ratio-media-" }
}
