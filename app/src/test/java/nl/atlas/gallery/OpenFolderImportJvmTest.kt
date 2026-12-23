package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.printToString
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

/** #2303, in the real MainActivity: an open folder keeps its photos on screen while photos are imported. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class OpenFolderImportJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first: 0 to 5 in Harbour, 6 and 7 in Hills. */
    private val library = FakeMediaLibrary(List(8) { picture(it, if (it < 6) HARBOUR else HILLS) })
    private val people = FakePeople()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(compose)

    private fun picture(step: Int, folder: String) =
        FakePicture("IMG_2303_$step.png", "Pictures/$folder/", 1_790_000_000_000L - step * 1_000L)

    @Test fun aPhotoInAnotherFolderLeavesThePageAsItIs() {
        openHarbour()
        import(picture(20, HILLS))
        assertEquals(6, tiles())
    }

    @Test fun aPhotoInThisFolderJoinsTheOthers() {
        openHarbour()
        import(picture(20, HARBOUR))
        waitFor("the new photo") { tiles() == 7 }
    }

    private fun openHarbour() {
        waitFor("Pictures") { tiles() == 8 }
        waitFor("People follows the library") { people.ready }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val card = hasTestTag("atlas-collections-category-albums")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
        compose.onNode(card).performClick()
        val folder = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        waitFor("the folder's card") { exists(folder) }
        compose.onNode(folder).performClick()
        waitFor("the folder") { tiles() == 6 }
    }

    /** One more photo in the library; every single frame until well after the app has it shows photos. */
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
            seen += tiles()
            if (people.epoch != before && people.ready) after++
        }
        compose.mainClock.autoAdvance = true
        assertEquals("frames without photos", 0, seen.count { it == 0 })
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

    private fun tiles() = compose.onAllNodes(SemanticsMatcher("media tile") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
    }, useUnmergedTree = true).fetchSemanticsNodes().size

    private companion object {
        const val HARBOUR = "ATLAS-Harbour"
        const val HILLS = "ATLAS-Hills"
    }
}
