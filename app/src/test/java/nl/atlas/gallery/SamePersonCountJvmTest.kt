package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import nl.atlas.gallery.testkit.AppDriver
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #1221 in the real MainActivity: what People says about "Same person?" is what there is to ask.
 * The app's own store, grouping and list of questions with invented people; no model runs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SamePersonCountJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val people = FakePeople()
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain
        .outerRule(FakeMediaLibrary(List(GROUPS * GROUP) { step ->
            FakePicture("IMG_1221_$step.png", "Pictures/ATLAS-SamePerson/", 1_790_000_000_000L - step * 1_000L)
        })).around(people).around(compose)

    /** Groups of three; [alike] says which looks like which other one. */
    private fun openPeople(alike: Map<Int, Int>) {
        app.waitFor("People follows the library") { people.ready }
        people.scan(alike) { FIRST + it / GROUP }
        assertEquals(List(GROUPS) { GROUP }, people.unknown().map { it.members.size })
        people.host.resume()
        app.openCollection("people", HOME)
    }

    @Test fun groupsThatLookLikeNobodyElseLeaveNoQuestionToOpen() {
        openPeople(emptyMap())
        app.waitFor("the people are read") { app.exists(NEW_FACES) }
        app.waitFor("every pair was looked at") { people.review().questions?.done == true }
        app.frames(30)
        assertFalse("nothing to ask, nothing to open", app.exists(SAME))
    }

    @Test fun theNumberIsTheNumberOfQuestionsAndAnAnswerTakesOneAway() {
        openPeople(mapOf(FIRST + 1 to FIRST, FIRST + 3 to FIRST + 2))
        app.waitFor("two questions") { number() == "2" }
        repeat(2) { left ->
            app.tap(SAME)
            app.waitFor("the question") { app.exists("atlas-same-queue-no") }
            assertTrue(app.exists(hasText(if (left == 0) "2 open questions" else "1 open question")))
            app.tap("atlas-same-queue-no")
            app.waitFor("the answer is kept") { people.review().clusters.reviews.cannotLink.size == left + 1 }
            app.tap("atlas-same-queue-close")
            app.waitFor("People again") { app.exists(HOME) }
            if (left == 0) app.waitFor("one question left") { number() == "1" }
        }
        app.waitFor("no question left") { !app.exists(SAME) }
    }

    /** Skip is not an answer: the question is still open, and Show skipped is behind this row. */
    @Test fun aSkippedQuestionCanStillBeReached() {
        openPeople(mapOf(FIRST + 1 to FIRST))
        app.waitFor("one question") { number() == "1" }
        app.tap(SAME)
        app.waitFor("the question") { app.exists("atlas-same-queue-skip") }
        app.tap("atlas-same-queue-skip")
        app.waitFor("only skipped questions") { app.exists("atlas-same-queue-show-skipped") }
        app.tap("atlas-same-queue-close")
        app.waitFor("still one question") { number() == "1" }
    }

    /** The number beside Same person?, or null. */
    private fun number(): String? = compose.onAllNodes(hasTestTag("$SAME-count"), useUnmergedTree = true)
        .fetchSemanticsNodes().firstOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }

    private companion object {
        const val HOME = "atlas-people-home"
        /** The first identity, see [FakePeople.FakeFace]. */
        const val FIRST = 64
        const val GROUPS = 5
        const val GROUP = 3
        const val SAME = "atlas-people-same-open"
        const val NEW_FACES = "atlas-people-review"
    }
}
