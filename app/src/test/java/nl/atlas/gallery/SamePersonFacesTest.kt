package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import nl.atlas.gallery.LookAlikeLibrary.Companion.CLEAR
import nl.atlas.gallery.LookAlikeLibrary.Companion.PHOTOS
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.SamePersonQueueItem
import nl.atlas.gallery.featurepeopleui.captureQueueName
import nl.atlas.gallery.featurepeopleui.samePersonQueueAnswer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #170: a side of "Same person?" opens to all its faces, on the real screen, host and store. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SamePersonFacesTest {
    @get:Rule val compose = createComposeRule()

    private val library = LookAlikeLibrary()
    private var shown by mutableStateOf(true)
    private var closed = 0

    @After fun cleanup() {
        shown = false
        compose.waitForIdle()
        library.close()
    }

    @Test fun aSideShowsAllItsFacesTheClearOnesFirst() {
        open()
        compose.onNode(hasTestTag("atlas-same-queue-subject-more")).performClick()
        wait("the faces") { shows(hasTestTag(face(0))) }
        assertTrue(shows(hasText("24 faces")))
        // Only what is in view is read, not the whole group.
        compose.waitForIdle()
        assertTrue("${library.cut.toSet().size} read", library.cut.toSet().size < PHOTOS.count())
        val all = library.host.shownFaces.all(library.epoch, library.groups().first().members)
        assertEquals(4, all.take(4).count { library.photo(it) in CLEAR })
        compose.onNode(hasTestTag(GRID)).performScrollToIndex(23)
        assertTrue(shows(hasTestTag(face(23))))

        // A tap draws that face large; the other side is one tap away.
        tap(face(23))
        compose.onNode(hasTestTag(face(23))).assertIsSelected()
        tap("atlas-same-queue-tab-other")
        wait("the other side") { shows(hasText("16 faces")) && shows(hasTestTag(face(0))) }
        compose.onNode(hasTestTag("atlas-same-queue-tab-other")).assertIsSelected()

        // Back leads to the question, and only from there out of the screen.
        tap("atlas-same-queue-close")
        wait("the question") { shows(hasTestTag("atlas-same-queue-subject-more")) }
        assertEquals(0, closed)
        tap("atlas-same-queue-close")
        assertEquals(1, closed)
    }

    @Test fun strangersAreTakenOutAndUndoBringsThemBack() {
        open()
        val before = library.groups()
        tap("atlas-same-queue-subject-more")
        wait("the faces") { shows(hasTestTag(face(0))) }
        compose.onNode(hasTestTag(face(0))).performTouchInput { longClick() }
        tap(face(1))
        tap(face(2))
        tap(face(2))
        assertTrue(shows(hasText("2 chosen")))
        // Yes and No wait while faces are being chosen.
        assertFalse(shows(hasTestTag("atlas-same-queue-yes")))
        tap("atlas-same-queue-faces-remove")
        wait("the same question without them") { shows(hasText("22 faces")) && shows(hasTestTag(face(0))) }
        assertTrue(library.groups().any { it.members.size == 22 })
        assertTrue(shows(hasTestTag("atlas-same-queue-yes")))

        tap("atlas-same-queue-undo")
        wait("all of them again") { shows(hasText("24 faces")) && shows(hasTestTag(face(0))) }
        assertEquals(before.map { it.members }, library.groups().map { it.members })
        assertFalse(shows(hasTestTag("atlas-same-queue-undo")))
    }

    @Test fun choosingCanBeLeftAndNothingChosenRemovesNothing() {
        open()
        tap("atlas-same-queue-other-more")
        wait("the faces") { shows(hasTestTag(face(0))) }
        tap("atlas-same-queue-faces-select")
        compose.onNode(hasTestTag("atlas-same-queue-faces-remove")).assertIsNotEnabled()
        tap(face(3))
        compose.onNode(hasTestTag("atlas-same-queue-faces-remove")).assertIsEnabled()
        // One step back leaves the choosing, not the faces.
        tap("atlas-same-queue-close")
        assertTrue(shows(hasText("16 faces")))
        assertTrue(shows(hasTestTag("atlas-same-queue-yes")))
        assertEquals(listOf(24, 16), library.groups().map { it.members.size })
    }

    /** ONE-14A (#1898): the phone turns in the middle of a round. */
    @Test fun turningThePhoneKeepsTheMarksAndUndo() {
        val round = SamePersonQueueSession()
        val phone = StateRestorationTester(compose)
        open(round, phone::setContent)
        tap("atlas-same-queue-other-mixed")
        phone.emulateSavedInstanceStateRestore()
        wait("the question") { shows(hasTestTag("atlas-same-queue-subject-more")) }
        compose.onNode(hasTestTag("atlas-same-queue-other-mixed")).assertIsOn()
        compose.onNode(hasTestTag("atlas-same-queue-subject-mixed")).assertIsOff()
        tap("atlas-same-queue-other-mixed")

        val before = library.groups().map { it.members }
        tap("atlas-same-queue-yes")
        wait("one group") { library.groups().size == 1 && shows(hasTestTag("atlas-same-queue-undo")) }
        phone.emulateSavedInstanceStateRestore()
        tap("atlas-same-queue-undo")
        wait("the same question") { shows(hasTestTag("atlas-same-queue-subject-more")) }
        assertEquals(before, library.groups().map { it.members })
        // Asked again, it starts without marks.
        compose.onNode(hasTestTag("atlas-same-queue-other-mixed")).assertIsOff()
        assertEquals(0, closed)
    }

    /** Somebody else answered while a name was being given: the page says so and leads back. */
    @Test fun aNameForAChangedGroupLeadsBackToTheQuestion() {
        val round = SamePersonQueueSession()
        open(round)
        val live = checkNotNull(library.host.liveReview(library.epoch))
        val asked = round.found.single()
        compose.runOnUiThread {
            round.nameRequest = checkNotNull(captureQueueName(live, asked, true,
                library.host.stableSamePersonSkipScope(library.epoch)))
            assertTrue(library.host.review(PeopleClusterReviewCommand(live, samePersonQueueAnswer(asked, same = false))))
        }
        wait("what changed") { shows(hasText("Group changed")) }
        assertFalse(shows(hasTestTag("atlas-same-queue-yes")))
        assertFalse(shows(hasTestTag("atlas-person-name-dialog")))
        tap("atlas-same-queue-return")
        wait("the list without it") { shows(hasText("No open questions.")) }
        assertNull(round.nameRequest)
        assertEquals(0, closed)
    }

    /** What is open belongs to one pair of groups, and is kept when the phone is turned. */
    @Test fun anotherQuestionStartsClosed() {
        val item = question(1, 2)
        val sides = SamePersonSides()
        assertNull(sides.opened(item))
        assertFalse(sides.back(item))
        sides.open(item, false, id(12))
        assertEquals(false, sides.opened(item))
        assertEquals(listOf(id(12), id(20), id(21), id(22)), sides.samples(item, false))
        assertNull(sides.opened(question(1, 3)))
        assertEquals(question(1, 3).otherSamples, sides.samples(question(1, 3), false))
        sides.choose(setOf(id(20)))

        val saved = with(SamePersonSides.Saver) { SaverScope { true }.save(sides) }
        val again = checkNotNull(SamePersonSides.Saver.restore(checkNotNull(saved)))
        assertEquals(false, again.opened(item))
        assertEquals(setOf(id(20)), again.chosen)
        assertEquals(sides.samples(item, false), again.samples(item, false))

        // The group's own name changed with the faces taken out of it; Undo changes it back.
        again.moved(PersonPageTarget.Unnamed(FaceClusterId(id(21))), item.subject)
        assertNull(again.opened(item))
        assertNull(again.chosen)
        assertEquals(false, again.opened(item.copy(other = FaceClusterId(id(21)))))
        again.movedBack()
        assertEquals(false, again.opened(item))
    }

    private fun question(subject: Int, other: Int) = SamePersonQueueItem(
        PersonPageTarget.Named(PersonKey("synthetic-$subject")), "Person $subject", 9, List(4) { id(subject * 10 + it) },
        FaceClusterId(id(other * 10)), 8, List(4) { id(other * 10 + it) })

    private fun id(number: Int) = NativeFaceObservationId("%032x".format(number))
    private fun face(index: Int) = "atlas-same-queue-face-$index"

    private fun open(
        round: SamePersonQueueSession = SamePersonQueueSession(),
        show: (@Composable () -> Unit) -> Unit = compose::setContent
    ) {
        library.publish()
        show {
            AtlasGalleryTheme {
                if (shown) SamePersonQueueRoute(library.host,
                    PeopleHomeSummary(library.epoch, "synthetic", emptyMap(), emptyList()), round) { closed++ }
            }
        }
        wait("the question") { shows(hasTestTag("atlas-same-queue-subject-more")) && shows(hasText("1 open question")) }
    }

    private fun tap(tag: String) {
        wait("$tag to tap") { shows(hasTestTag(tag)) }
        compose.onNode(hasTestTag(tag)).performClick()
        compose.waitForIdle()
    }

    private fun shows(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun wait(what: String, done: () -> Boolean) = compose.waitUntil(what, 20_000) {
        compose.waitForIdle()
        done()
    }

    private companion object {
        const val GRID = "atlas-same-queue-faces"
    }
}
