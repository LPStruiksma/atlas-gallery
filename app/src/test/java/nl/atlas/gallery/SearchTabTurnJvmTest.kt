package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #2303, in the real MainActivity: turning the phone and back leaves a search on the Search tab as it was. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
class SearchTabTurnJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(List(40) {
        FakePicture("IMG_2303_$it.png", "Pictures/ATLAS-Harbour/", 1_790_000_000_000L - it * 1_000L)
    })

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(FakePeople()).around(compose)

    @Test fun theAnswerOfASentSearchAndItsColumnsStay() {
        val chosen = sendASearch()
        turn(S24_LANDSCAPE)
        assertTrue("the answer is there in landscape", exists(ANSWER))
        assertEquals("the same photos, as many as fit", "8 columns", columns())
        turn(S24_PORTRAIT)
        assertTrue("the answer is there again", exists(ANSWER))
        assertEquals(chosen, columns())
    }

    @Test fun notNowOnTheCardStaysNotNow() {
        sendASearch()
        compose.onNodeWithText("Not now").performClick()
        frames(30)
        assertFalse("the card has gone", exists(ANSWER))
        turn(S24_LANDSCAPE)
        assertFalse("nor is it there in landscape", exists(ANSWER))
        turn(S24_PORTRAIT)
        assertFalse("nor back upright", exists(ANSWER))
    }

    /** Typed and sent on the Search tab, with the answer above the photos; gives their columns. */
    private fun sendASearch(): String? {
        waitFor("Pictures") { exists("atlas-nav-search") && !exists("atlas-library-loading") }
        frames(60)
        compose.onNodeWithTag("atlas-nav-search").performClick()
        waitFor("the bar") { exists("atlas-search-scope-library") }
        compose.onNodeWithTag("atlas-search-scope-library").performClick()
        waitFor("the Search tab") { exists("atlas-search-field") }
        compose.onNodeWithTag("atlas-search-field").performTextInput("harbour")
        waitFor("the pictures of Harbour") { columns() != null }
        val chosen = columns()
        compose.onNodeWithTag("atlas-search-field").performImeAction()
        waitFor("the answer on scenes") { exists(ANSWER) }
        frames(60)
        assertEquals("the answer above them leaves the size of the photos", chosen, columns())
        return chosen
    }

    /** The phone is turned: Android makes a new MainActivity for it. */
    private fun turn(qualifiers: String) {
        val before = compose.activity
        RuntimeEnvironment.setQualifiers(qualifiers)
        waitFor("a new activity") { compose.activity !== before }
        waitFor("the pictures again") { columns() != null }
        frames(120)
    }

    private fun columns(): String? = compose.onAllNodes(hasTestTag("atlas-feature-grid")).fetchSemanticsNodes()
        .firstOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription)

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

    private companion object { const val ANSWER = "atlas-scene-language-file" }
}
