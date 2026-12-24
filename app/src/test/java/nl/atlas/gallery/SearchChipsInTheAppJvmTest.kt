package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * FIND-COMBO-3 (#1920) in the real MainActivity, mostly while a photo arrives:
 * every library change takes the names of the people away until People has
 * followed it (#585). In that gap the named person vanished from a People tab
 * with a chip, and a chip with their name read "Person".
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SearchChipsInTheAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first: 0, 1 and 2 in Harbour, 3 and 4 in Hills. */
    private val library = FakeMediaLibrary(List(5) { picture(it, if (it < 3) HARBOUR else HILLS) })
    private val people = FakePeople()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(compose)

    private fun picture(step: Int, folder: String) =
        FakePicture("IMG_1920_$step.png", "Pictures/$folder/", 1_790_000_000_000L - step * 1_000L)

    @Test fun aNewPhotoNeverTakesTheNamedPersonOffTheFilteredTab() {
        nameAda()
        open("people", hasTestTag("atlas-people-home"))
        val ada = hasTestTag("atlas-native-person-album")
        waitFor("Ada") { exists(ada) }
        pick(HARBOUR, "Album $HARBOUR")
        waitFor("Ada is in Harbour") { exists(ada) }
        duringALibraryChange("Ada stays on the tab") { exists(ada) }
    }

    @Test fun aNewPhotoNeverTakesTheNameOffAPersonChip() {
        nameAda()
        openHarbour()
        pick("ada", "Person Ada")
        waitFor("her two photos in it") { tiles().size == 2 }
        val chip = hasContentDescription("Person Ada, remove filter")
        duringALibraryChange("the chip keeps her name") { exists(chip) }
        waitFor("her two photos again") { tiles().size == 2 }
    }

    /** The way of the emulator journey: from an album with a header search to Pictures and its bar. */
    @Test fun picturesTakesAnAlbumChipInTheBarAfterAnAlbumsOwnSearch() {
        nameAda()
        openHarbour()
        pick("ada", "Person Ada")
        waitFor("her two photos in it") { tiles().size == 2 }
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("all pictures") { tiles().size == 5 }
        compose.onNodeWithTag("atlas-nav-search").performClick()
        waitFor("the bar") { exists(hasTestTag("atlas-bottom-search")) }
        choose(HILLS, "Album $HILLS")
        waitFor("the two photos in Hills") { tiles().size == 2 }
    }

    private fun openHarbour() {
        open("albums", hasTestTag("atlas-album-card"))
        val folder = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        waitFor("the folder's card") { exists(folder) }
        compose.onNode(folder).performClick()
        waitFor("the folder") { tiles().size == 3 }
    }

    /** Ada is on two Harbour photos and one Hills photo. */
    private fun nameAda() {
        waitFor("Pictures") { tiles().size == 5 }
        waitFor("People follows the library") { people.ready }
        people.name("Ada", setOf(0, 1, 3))
    }

    /** One more photo in Hills, and [holds] on every frame until People has followed it, and a while after. */
    private fun duringALibraryChange(what: String, holds: () -> Boolean) {
        val before = people.epoch
        people.hold()
        library.add(picture(9, HILLS))
        fun check() = assertTrue("$what; on screen:\n" +
            compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE), holds())
        waitFor("the new photo reaches People") { check(); people.reached }
        repeat(60) { frames(1); check() }
        people.follow()
        waitFor("People follows the new photo") { check(); people.epoch != before && people.ready }
        repeat(40) { frames(1); check() }
    }

    private fun open(category: String, landed: SemanticsMatcher) {
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val card = hasTestTag("atlas-collections-category-$category")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
        compose.onNode(card).performClick()
        waitFor(category) { exists(landed) }
    }

    private fun pick(typed: String, name: String) {
        compose.onNodeWithTag("atlas-search-expand").performClick()
        choose(typed, name)
    }

    private fun choose(typed: String, name: String) {
        waitFor("the search field") { exists(hasTestTag(FIELD)) }
        compose.onNodeWithTag(FIELD).performTextInput(typed)
        val offered = hasContentDescription("$name, add as filter")
        waitFor("$name offered") { exists(offered) }
        compose.onNode(offered).performClick()
        waitFor("$name picked") { exists(hasContentDescription("$name, remove filter")) }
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

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun tiles(): List<String> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.TestTag] }

    private companion object {
        const val HARBOUR = "ATLAS-Harbour"
        const val HILLS = "ATLAS-Hills"
        const val FIELD = "atlas-scoped-search-field"
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
    }
}
