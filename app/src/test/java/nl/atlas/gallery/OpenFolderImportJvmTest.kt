package nl.atlas.gallery

import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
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

/**
 * #2303, in the real MainActivity: an open folder keeps its photos on screen while photos are imported,
 * also a folder as long as Camera, and in the photos' own proportions.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class OpenFolderImportJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first; the last two are in Hills. */
    private val library = FakeMediaLibrary(List(LONG + 2) { picture(it, if (it < LONG) HARBOUR else HILLS) })
    private val people = FakePeople()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(compose)

    private fun picture(step: Int, folder: String) =
        FakePicture("IMG_2303_$step.png", "Pictures/$folder/", 1_790_000_000_000L - step * 1_000L)

    @Test fun aPhotoInAnotherFolderLeavesThePageAsItIs() {
        openHarbour()
        import(picture(-1, HILLS))
        assertEquals(1L, first())
    }

    @Test fun aPhotoInThisFolderJoinsTheOthers() {
        openHarbour()
        import(picture(-1, HARBOUR))
        waitFor("the new photo") { first() == NEW }
    }

    @Test fun theSameInDayRowsOfTheirOwnProportions() {
        openHarbour()
        larger("Large rows, real shape")
        import(picture(-1, HARBOUR))
        waitForTheNewPhotoOnTop()
    }

    @Test fun theSameWithOnePhotoPerRow() {
        openHarbour()
        larger("One photo per row, real shape")
        import(picture(-1, HARBOUR))
        waitForTheNewPhotoOnTop()
    }

    private fun openHarbour() {
        waitFor("Pictures") { tiles().isNotEmpty() }
        waitFor("People follows the library") { people.ready }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val card = hasTestTag("atlas-collections-category-albums")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
        compose.onNode(card).performClick()
        val folder = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        waitFor("the folder's card") { exists(folder) }
        compose.onNode(folder).performClick()
        waitFor("the folder") { exists(hasTestTag("atlas-timeline-grid")) && first() == 1L }
        frames(60)
    }

    /** TalkBack's "Larger tiles" until the page says [stop]: the same steps as a pinch. */
    private fun larger(stop: String) {
        while (size() != stop) {
            val before = size()
            var larger: CustomAccessibilityAction? = null
            waitFor("larger tiles than $before") {
                larger = nodes { larger(it) != null }.firstOrNull()?.let(::larger)
                larger != null
            }
            compose.runOnIdle { larger!!.action() }
            waitFor("another size than $before") { size() != before && tiles().isNotEmpty() }
        }
        frames(60)
    }

    /** What the page says its tile size is, such as "4 columns". */
    private fun size(): String? = nodes { true }
        .mapNotNull { it.config.getOrNull(SemanticsProperties.StateDescription) }
        .firstOrNull { it.endsWith(" columns") || it.endsWith(", real shape") }

    private fun larger(node: SemanticsNode) = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        .firstOrNull { it.label == LARGER_TILES_ACTION }

    /** One more photo in the library; no frame until well after the app has it is without photos. */
    private fun import(photo: FakePicture) {
        val before = people.epoch
        compose.mainClock.autoAdvance = false
        library.add(photo)
        val seen = mutableListOf<Int>()
        var after = 0
        while (after < 60) {
            check(seen.size < 5_000) { "the app never had the new photo: $seen" }
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(2)
            seen += tiles().size
            if (people.epoch != before && people.ready) after++
        }
        compose.mainClock.autoAdvance = true
        assertEquals("frames without photos", 0, seen.count { it == 0 })
    }

    /** The rows stay at the photo that was in the middle when they became larger. */
    private fun waitForTheNewPhotoOnTop() = waitFor("the new photo") {
        compose.onNodeWithTag("atlas-ratio-gallery").performScrollToIndex(0)
        compose.waitForIdle()
        first() == NEW
    }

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

    private fun nodes(which: (SemanticsNode) -> Boolean) =
        compose.onAllNodes(SemanticsMatcher("such a node", which)).fetchSemanticsNodes()

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    /** The photo in the top left corner, by its MediaStore id. */
    private fun first(): Long? = tiles().minWithOrNull(compareBy({ it.second.y }, { it.second.x }))?.first

    private fun tiles() = compose.onAllNodes(SemanticsMatcher("media tile") { node ->
        TILE.containsMatchIn(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
    }, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
        TILE.find(node.config[SemanticsProperties.TestTag])!!.groupValues[1].toLong() to node.positionInRoot
    }

    private companion object {
        const val HARBOUR = "ATLAS-Harbour"
        const val HILLS = "ATLAS-Hills"
        const val LONG = 2_100
        const val NEW = LONG + 3L
        val TILE = Regex("^atlas-(?:timeline|ratio)-media-(\\d+)")
    }
}
