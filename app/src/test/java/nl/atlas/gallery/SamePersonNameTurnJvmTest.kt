package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.samePersonQueueAnswer
import nl.atlas.gallery.testkit.OpenWindows
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-14A (#1898): the phone is turned while a name is half typed in "Same person?", and the people
 * are still being read when the page is there again. Real page, dialog, host and store.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SamePersonNameTurnJvmTest {
    private val library = LookAlikeLibrary()
    private val round = SamePersonQueueSession()
    private var people by mutableStateOf<PeopleHomeSummary?>(null)
    private var restoring by mutableStateOf(false)
    private var closed = 0

    @After fun cleanup() = library.close()

    @Test fun aHalfTypedNameWaitsForThePeopleAndGoesOn() = turned {
        assertWaiting()
        found()
        awaitThat("the name again") { find(FIELD) != null }
        assertEquals("An", text(FIELD))
        type(FIELD, "na")
        awaitThat("the face to name") { enabled("atlas-person-name-save") }
        done(FIELD)
        awaitThat("the saved name") { round.nameRequest == null }
        assertEquals(listOf("Anna"), checkNotNull(library.host.reviewState(library.epoch)).names.values.toList())
    }

    @Test fun aGroupThatChangedMeanwhileIsSaidOnceThePeopleAreThere() = turned {
        val live = checkNotNull(library.host.liveReview(library.epoch))
        assertTrue(library.host.review(PeopleClusterReviewCommand(live,
            samePersonQueueAnswer(round.found.single(), same = false))))
        settle()
        assertWaiting()
        found()
        awaitThat("what changed") { shows("Group changed") }
        assertNull(find(FIELD))
        click("atlas-same-queue-return")
        assertNull(round.nameRequest)
        assertEquals(0, closed)
    }

    /** Nothing is read any more: the page does not wait for ever. */
    @Test fun withoutPeopleTheNameIsNotKeptWaiting() = turned {
        assertWaiting()
        restoring = false
        awaitThat("what changed") { shows("Group changed") }
        assertNull(find(FIELD))
    }

    @Test fun backFromTheWaitLeadsToTheQuestion() = turned {
        click("atlas-same-queue-close")
        assertNull(round.nameRequest)
        assertEquals(0, closed)
        found()
        awaitThat("the question") { find(NAME) != null }
        assertNull(find(FIELD))
    }

    /** Opens the page, types half a name and turns the phone; the people are not read yet then. */
    private fun turned(check: OpenWindows.() -> Unit) {
        library.publish()
        found()
        OpenWindows { Page() }.use { page ->
            page.awaitThat("the question") { page.find(NAME)?.let { page.enabled(NAME) } == true }
            page.click(NAME)
            page.awaitThat("the name") { page.find(FIELD) != null }
            page.type(FIELD, "An")
            people = null
            restoring = true
            page.recreate { Page() }
            page.check()
        }
    }

    private fun found() {
        people = PeopleHomeSummary(library.epoch, "synthetic", emptyMap(), emptyList())
        restoring = false
    }

    private fun OpenWindows.assertWaiting() {
        assertNotNull("it says that it is reading", find("atlas-same-queue-loading"))
        assertFalse("nothing says yet that the group changed", shows("Group changed"))
        assertNull("no way to lose the name by mistake", find("atlas-same-queue-return"))
        assertNull("nor is it shown before the people may be", find(FIELD))
        assertNotNull(round.nameRequest)
    }

    private fun OpenWindows.shows(words: String) =
        nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == words } == true }

    private fun OpenWindows.awaitThat(what: String, reached: () -> Boolean) {
        val until = System.nanoTime() + 20_000_000_000
        while (!reached()) {
            check(System.nanoTime() < until) { "not seen: $what" }
            settle(100)
            Thread.sleep(5)
        }
    }

    @Composable private fun Page() = AtlasGalleryTheme(dark = false) {
        SamePersonQueueRoute(library.host, people, round, restoring) { closed++ }
    }

    private companion object {
        const val FIELD = "atlas-person-name-field"
        const val NAME = "atlas-same-queue-subject-name"
    }
}
