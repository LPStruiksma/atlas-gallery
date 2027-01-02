package nl.atlas.gallery

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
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

/** #2303, in the real MainActivity: "Not now" on the search card of the Search tab is an answer for this search, also on a turned phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
class NotNowStaysJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(List(40) {
        FakePicture("IMG_2303_$it.png", "Pictures/ATLAS-Harbour/", 1_790_000_000_000L - it * 1_000L)
    })

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(FakePeople()).around(compose)

    @Test fun notNowOnTheCardStaysNotNow() {
        sendASearch()
        compose.onNodeWithText("Not now").performClick()
        frames(30)
        assertFalse("the card has gone", offered())
        turn(S24_LANDSCAPE)
        assertFalse("nor is it there in landscape", offered())
        turn(S24_PORTRAIT)
        assertFalse("nor back upright", offered())
    }

    /** #2643: in Pictures' own search the page runs under the open bar; a tap on the short offer must not open a card whose buttons lie there. */
    @Test @Config(qualifiers = "w384dp-h600dp-port-420dpi") fun theOpenedOfferStandsWithItsButtonsAboveTheBar() {
        waitFor("Pictures") { exists("atlas-nav-search") && !exists("atlas-library-loading") }
        frames(60)
        compose.onNodeWithTag("atlas-nav-search").performClick()
        waitFor("its field") { exists("atlas-scoped-search-field") }
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("IMG_2303_39")
        frames(60)
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        waitFor("the offer on scenes") { exists(OFFER) }
        frames(60)
        compose.onNodeWithContentDescription("More about search by what\u2019s in your photos").performClick()
        waitFor("the whole offer") { exists(WHOLE_OFFER) }
        frames(90)
        val bar = compose.onNodeWithTag("atlas-bottom-search-frame", useUnmergedTree = true).getUnclippedBoundsInRoot()
        for (button in listOf("Not now", "Download")) {
            val bounds = compose.onNodeWithText(button).getUnclippedBoundsInRoot()
            assertTrue("$button at $bounds stands above the bar at $bar", bounds.bottom <= bar.top)
        }
        compose.onNodeWithText("Not now").performClick()
        frames(30)
        assertFalse("refused", offered())
    }

    /** Typed and sent on the Search tab, with the card above the photos. */
    private fun sendASearch() {
        waitFor("Pictures") { exists("atlas-nav-search") && !exists("atlas-library-loading") }
        frames(60)
        compose.onNodeWithTag("atlas-nav-search").performClick()
        waitFor("the bar") { exists("atlas-search-scope-library") }
        compose.onNodeWithTag("atlas-search-scope-library").performClick()
        waitFor("the Search tab") { exists("atlas-search-field") }
        compose.onNodeWithTag("atlas-search-field").performTextInput("harbour")
        waitFor("the pictures of Harbour") { photos() }
        compose.onNodeWithTag("atlas-search-field").performImeAction()
        // Short over the pictures of Harbour (#2643).
        waitFor("the offer on scenes") { exists(OFFER) }
        frames(60)
    }

    /** The phone is turned: Android makes a new MainActivity for it. */
    private fun turn(qualifiers: String) {
        val before = compose.activity
        RuntimeEnvironment.setQualifiers(qualifiers)
        waitFor("a new activity") { compose.activity !== before }
        waitFor("the pictures again") { photos() }
        frames(120)
    }

    private fun offered() = exists(OFFER) || exists(WHOLE_OFFER)

    private fun photos() = exists("atlas-feature-grid")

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

    private companion object { const val OFFER = "atlas-scene-language-offer"; const val WHOLE_OFFER = "atlas-scene-language-file" }
}
