package nl.atlas.gallery

import android.app.Activity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

/**
 * #1648 in the real MainActivity: more photos than Android takes at once. While it asks about each
 * part, each part is the user's own next step, as before; when it doesn't, one tap goes through all
 * of them, and Stop still stops.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class MediaManagementRoundsJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(List(IN_TRASH + CLEANED) {
        FakePicture("IMG_1648_$it.png", if (it < IN_TRASH) "Pictures/ATLAS-Hills/" else "Pictures/$HARBOUR/",
            1_790_000_000_000L - it * 1_000L)
    })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    private fun allowed(count: Int): List<Long> {
        app.waitFor("request $count to Android") { library.requests.size == count }
        // The next one may be there as soon as this one is answered.
        val ids = library.requests.last().ids
        library.allow()
        app.answerDialog(Activity.RESULT_OK)
        return ids
    }

    private fun message(text: String) = app.waitFor("the line: $text") {
        app.exists(hasTestTag("atlas-trash-message") and hasText(text)) }

    /** The Trash with [IN_TRASH] photos. */
    private fun openALargeTrash(on: Boolean) {
        library.trash(*LongArray(IN_TRASH) { it + 1L })
        app.leaveAndReturn { library.mediaManagement(on) }
        app.waitFor("the others") { app.photos().firstOrNull() == IN_TRASH + 1L }
        app.tap("atlas-nav-albums")
        app.waitFor("Collections") { app.exists("atlas-collections-landing") }
        app.node("atlas-collections-trash-row").performScrollTo().performClick()
        app.waitFor("the Trash") { app.exists("atlas-trash-empty-action") }
    }

    private fun emptyALargeTrash(on: Boolean) {
        openALargeTrash(on)
        app.tap("atlas-trash-empty-action")
    }

    private fun deleteAllSelected() {
        app.tap("atlas-header-more")
        app.tap("atlas-trash-select")
        app.tap("atlas-trash-select-all")
        app.tap("atlas-trash-delete")
    }

    private fun confirm() {
        app.waitFor("one question for all of it") { app.exists(hasText("Delete $IN_TRASH items forever?")) }
        app.tap("atlas-trash-forever-confirm")
    }

    @Test fun oneYesEmptiesALargeTrashWhenAndroidDoesNotAsk() {
        emptyALargeTrash(on = true)
        confirm()
        val first = allowed(1)
        assertEquals(TWO_THOUSAND, first.size)
        val rest = allowed(2)
        assertEquals("everything once", (1L..IN_TRASH).toList(), (first + rest).sorted())
        message("$IN_TRASH deleted forever.")
        assertFalse(app.exists("atlas-trash-forever-question"))
        assertEquals(CLEANED, library.ids.size)
    }

    @Test fun stopHereEndsItAfterThePartThatIsRunning() {
        emptyALargeTrash(on = true)
        confirm()
        app.waitFor("the first part") { library.requests.size == 1 }
        app.tap("atlas-trash-stop")
        allowed(1)
        message("$TWO_THOUSAND deleted forever. ${IN_TRASH - TWO_THOUSAND} items still in Trash.")
        app.frames(30)
        assertEquals("no second request", 1, library.requests.size)
        assertFalse(app.exists("atlas-trash-stop"))
        assertTrue("and it can start again", app.exists("atlas-trash-empty-action"))
    }

    /** A selection has no lines above its photos; a run brings them back, and into sight. */
    @Test fun aLargeSelectionCanBeStoppedFromItsFirstPart() {
        openALargeTrash(on = true)
        deleteAllSelected()
        confirm()
        app.waitFor("the first part") { library.requests.size == 1 }
        app.tap("atlas-trash-stop")
        allowed(1)
        message("$TWO_THOUSAND deleted forever. ${IN_TRASH - TWO_THOUSAND} items still in Trash.")
        app.waitFor("what is left stays selected") { app.exists(hasText("${IN_TRASH - TWO_THOUSAND} selected")) }
        assertEquals(1, library.requests.size)
    }

    @Test fun aLargeSelectionShowsItsNextStepWhileAndroidAsks() {
        openALargeTrash(on = false)
        deleteAllSelected()
        allowed(1)
        app.tap("atlas-trash-continue")
        assertEquals(IN_TRASH - TWO_THOUSAND, allowed(2).size)
        message("$IN_TRASH deleted forever.")
        assertEquals(CLEANED, library.ids.size)
    }

    /** Android's setting goes off while the first part runs: Stop still means stop, not a Continue that does nothing. */
    @Test fun stopHereHoldsWhenAndroidAsksAgain() {
        emptyALargeTrash(on = true)
        confirm()
        app.waitFor("the first part") { library.requests.size == 1 }
        app.tap("atlas-trash-stop")
        library.mediaManagement(false)
        allowed(1)
        message("$TWO_THOUSAND deleted forever. ${IN_TRASH - TWO_THOUSAND} items still in Trash.")
        app.waitFor("Empty Trash again") { app.exists(hasTestTag("atlas-trash-empty-action") and isEnabled()) }
        assertFalse(app.exists("atlas-trash-continue"))
        assertEquals(1, library.requests.size)
    }

    /** Two thousand photos are looked up between the tap and Android: long enough for its setting to go on. */
    @Test fun turnedOnRightAfterTheTapAtlasStillAsks() {
        emptyALargeTrash(on = false)
        library.mediaManagement(true)
        app.waitFor("one question for all of it") { app.exists(hasText("Delete $IN_TRASH items forever?")) }
        assertEquals("Android was asked nothing", null, shadowOf(compose.activity).lastIntentSenderRequest)
        app.tap("atlas-trash-forever-cancel")
        app.waitFor("Empty Trash again") { app.exists(hasTestTag("atlas-trash-empty-action") and isEnabled()) }
        assertEquals(IN_TRASH + CLEANED, library.ids.size)
    }

    /** The user leaves between two parts and takes a photo back: that one is not deleted on the return. */
    @Test fun aPartThatIsReadyInTheBackgroundWaitsAndLooksAgain() {
        emptyALargeTrash(on = true)
        confirm()
        app.waitFor("Android has the first part") { shadowOf(compose.activity).lastIntentSenderRequest != null }
        var first = emptyList<Long>()
        var back = 0L
        app.leaveAndReturn {
            first = allowed(1)
            app.waitFor("the second part is ready") { library.requests.size == 2 }
            app.frames(30)
            back = library.requests.last().ids.first()
            library.trash(back, trashed = false)
            assertEquals("nothing opens in the background", 2, library.requests.size)
        }
        val rest = allowed(3)
        assertEquals((1L..IN_TRASH).toList() - back, (first + rest).sorted())
        message("${IN_TRASH - 1} deleted forever. 1 item changed outside Atlas and was left alone.")
        assertTrue("it is still there", back in library.ids && back !in library.trashed)
    }

    @Test fun whileAndroidAsksEachPartIsTheUsersOwnStep() {
        emptyALargeTrash(on = false)
        allowed(1)
        app.waitFor("Continue") { app.exists("atlas-trash-continue") }
        app.frames(30)
        assertEquals("nothing goes on by itself", 1, library.requests.size)
        assertFalse(app.exists("atlas-trash-forever-question"))
        // Turned on between the two parts: from here Android asks nothing, so Atlas does.
        library.mediaManagement(true)
        app.tap("atlas-trash-continue")
        app.waitFor("the question for the rest") { app.exists(hasText("Delete ${IN_TRASH - TWO_THOUSAND} items forever?")) }
        app.tap("atlas-trash-forever-cancel")
        app.waitFor("Continue again") { app.exists("atlas-trash-continue") }
        library.mediaManagement(false)
        app.tap("atlas-trash-continue")
        allowed(2)
        message("$IN_TRASH deleted forever.")
        assertEquals(CLEANED, library.ids.size)
    }

    /** Declutter in a folder of [CLEANED] photos, all of them set aside, on the review page. */
    private fun setAllAside(on: Boolean) {
        library.trash(*LongArray(IN_TRASH) { it + 1L })
        app.leaveAndReturn { library.mediaManagement(on) }
        app.waitFor("the others") { app.photos().firstOrNull() == IN_TRASH + 1L }
        app.openCollection("albums", "atlas-album-card")
        val folder = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        app.waitFor("the folder") { app.exists(folder) }
        compose.onNode(folder).performClick()
        app.waitFor("its photos") { app.photos().isNotEmpty() }
        app.tap("atlas-header-more")
        app.tap("atlas-open-declutter")
        repeat(CLEANED) { app.tap("atlas-declutter-discard") }
        app.tap("atlas-declutter-review")
        app.waitFor("the review") { app.exists("atlas-declutter-trash") }
        ShadowToast.reset()
    }

    private fun button(text: String) = app.waitFor("the button: $text") {
        app.exists(hasTestTag("atlas-declutter-trash") and hasText(text)) }

    @Test fun declutterGoesThroughAllItsRoundsWhenAndroidDoesNotAsk() {
        setAllAside(on = true)
        button("Delete $CLEANED")
        app.tap("atlas-declutter-trash")
        assertEquals(200, allowed(1).size)
        assertEquals(CLEANED - 200, allowed(2).size)
        app.waitFor("the deck closes") { !app.exists("atlas-declutter-surface") }
        assertEquals(IN_TRASH + CLEANED, library.trashed.size)
        assertEquals("said once", 1, ShadowToast.shownToastCount())
        assertEquals("Moved selected items to Android Trash", ShadowToast.getTextOfLatestToast())
    }

    /** The user leaves after the first round: the next one waits for the return, and looks at its photos then. */
    @Test fun aDeclutterRoundInTheBackgroundWaitsForTheReturn() {
        setAllAside(on = true)
        app.tap("atlas-declutter-trash")
        app.waitFor("Android has the first round") { shadowOf(compose.activity).lastIntentSenderRequest != null }
        app.leaveAndReturn {
            allowed(1)
            app.frames(10)
            assertEquals("Android is asked nothing in the background", 1, library.requests.size)
        }
        assertEquals(CLEANED - 200, allowed(2).size)
        app.waitFor("the deck closes") { !app.exists("atlas-declutter-surface") }
        assertEquals(IN_TRASH + CLEANED, library.trashed.size)
    }

    @Test fun declutterStopsAfterTheRoundThatIsRunning() {
        setAllAside(on = true)
        app.tap("atlas-declutter-trash")
        app.waitFor("the first round") { library.requests.size == 1 }
        app.tap("atlas-declutter-stop")
        allowed(1)
        button("Delete ${CLEANED - 200}")
        app.frames(30)
        assertEquals(1, library.requests.size)
        assertEquals(1, ShadowToast.shownToastCount())
    }

    /** The button is a promise: turned on after it was drawn, "Delete 200 of 203" is still 200. */
    @Test fun declutterNeverDeletesMoreThanItsButtonSaid() {
        setAllAside(on = false)
        button("Delete 200 of $CLEANED")
        library.mediaManagement(true)
        app.tap("atlas-declutter-trash")
        assertEquals(200, allowed(1).size)
        button("Delete ${CLEANED - 200}")
        app.frames(30)
        assertEquals("the rest waits for its own tap", 1, library.requests.size)
        assertEquals(IN_TRASH + 200, library.trashed.size)
    }

    /** Two hundred are in the Trash by then, so nothing on screen may say that nothing happened. */
    @Test fun aLaterRoundThatFailsSaysWhatWasMoved() {
        setAllAside(on = true)
        app.tap("atlas-declutter-trash")
        allowed(1)
        app.waitFor("the second round") { library.requests.size == 2 }
        app.answerDialog(Activity.RESULT_CANCELED)
        assertEquals("Not moved to Trash. Android returned result code 0 · 200 were moved to Trash before this",
            ShadowToast.getTextOfLatestToast())
        button("Delete ${CLEANED - 200}")

        // The same tap again, for a photo that another app changed in the meantime: this tap moved none.
        changedByAnotherApp(IN_TRASH + CLEANED + 0L)
        app.tap("atlas-declutter-trash")
        refused("nothing was trashed")
    }

    @Test fun aPhotoThatChangedBeforeALaterRoundSaysWhatWasMoved() {
        setAllAside(on = true)
        app.tap("atlas-declutter-trash")
        app.waitFor("the first round") { library.requests.size == 1 }
        changedByAnotherApp(IN_TRASH + CLEANED + 0L)
        allowed(1)
        refused("200 were moved to Trash before this")
        assertEquals(1, library.requests.size)
        assertEquals(IN_TRASH + 200, library.trashed.size)
    }

    private fun changedByAnotherApp(id: Long) = library.change(id) { it.copy(takenAtMillis = it.takenAtMillis - 1_000L) }

    private fun refused(soFar: String) = app.waitFor("the reason, with: $soFar") {
        app.exists(hasTestTag("atlas-declutter-validation-error") and hasText(
            "Selected files changed or became inaccessible. Start this review again; $soFar.")) }

    @Test fun declutterKeepsItsRoundsWhileAndroidAsks() {
        setAllAside(on = false)
        button("Delete 200 of $CLEANED")
        app.tap("atlas-declutter-trash")
        app.waitFor("the first round") { library.requests.size == 1 }
        assertFalse(app.exists("atlas-declutter-stop"))
        allowed(1)
        button("Delete ${CLEANED - 200}")
        app.frames(30)
        assertEquals("nothing goes on by itself", 1, library.requests.size)
        app.tap("atlas-declutter-trash")
        allowed(2)
        app.waitFor("the deck closes") { !app.exists("atlas-declutter-surface") }
        assertEquals(IN_TRASH + CLEANED, library.trashed.size)
    }

    private companion object {
        const val TWO_THOUSAND = 2_000
        const val IN_TRASH = 2_003
        const val CLEANED = 203
        const val HARBOUR = "ATLAS-Harbour"
    }
}
