package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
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

/** #2303, in the real MainActivity: a search that finds nothing says so once, in the open bar. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class NoMatchSaidOnceJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(List(5) {
        FakePicture("IMG_2303_$it.png", "Pictures/ATLAS-Harbour/", 1_790_000_000_000L - it * 1_000L)
    })
    private val people = FakePeople()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(compose)

    @Test fun onPictures() {
        waitFor("Pictures") { tiles() == 5 }
        saidOnce("pictures", "No pictures match “qqqzzz”")
    }

    @Test fun onPeople() {
        nameAda()
        openPeople()
        saidOnce("people", "No people match “qqqzzz”")
    }

    @Test fun onAPersonsPage() {
        nameAda()
        openPeople()
        compose.onNode(hasTestTag("atlas-native-person-album")).performClick()
        waitFor("her page") { exists(hasTestTag("atlas-person-page")) && tiles() == 3 }
        saidOnce("person", "No pictures match “qqqzzz”")
    }

    /** The bar above the slab says it; the page behind it does not. */
    private fun saidOnce(name: String, inTheBar: String) {
        compose.onNodeWithTag("atlas-nav-search").performClick()
        waitFor("the bar") { exists(hasTestTag("atlas-bottom-search")) }
        compose.onNodeWithTag(FIELD).performTextInput("qqqzzz")
        waitFor("the bar says it") { exists(hasTestTag("atlas-bottom-search-no-results")) }
        frames(60)
        compose.onAllNodes(isRoot())[0].captureRoboImage(File(JVM_SCREENSHOT_DIR, "polish-2303-13-$name.png").path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertEquals(listOf(inTheBar), said())
    }

    private fun nameAda() {
        waitFor("Pictures") { tiles() == 5 }
        waitFor("People follows the library") { people.ready }
        people.name("Ada", setOf(0, 1, 3))
    }

    private fun openPeople() {
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val card = hasTestTag("atlas-collections-category-people")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
        compose.onNode(card).performClick()
        waitFor("Ada") { exists(hasTestTag("atlas-native-person-album")) }
    }

    /** Every line on screen that says there is nothing. */
    private fun said(): List<String> = compose.onAllNodes(SemanticsMatcher("a line that nothing matches") { node ->
        texts(node.config.getOrNull(SemanticsProperties.Text)).any { it.startsWith("No ") }
    }, useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { texts(it.config.getOrNull(SemanticsProperties.Text)) }

    private fun texts(of: List<androidx.compose.ui.text.AnnotatedString>?) = of.orEmpty().map { it.text }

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

    private companion object { const val FIELD = "atlas-scoped-search-field" }
}
