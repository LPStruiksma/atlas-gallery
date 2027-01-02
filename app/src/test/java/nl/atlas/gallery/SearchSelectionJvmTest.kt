package nl.atlas.gallery

import android.app.Activity
import android.content.ContentUris
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeChangeRequest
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SELECT-2 (#1187): the results of the Search tab select as Photos does, in the
 * real MainActivity. Before it, a long press on a result did nothing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SearchSelectionJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first, ids from 1: every third photo is in Hills, the others in Harbour. */
    private val library = FakeMediaLibrary(List(18) {
        FakePicture("IMG_1187_$it.png", "Pictures/${if (it % 3 == 2) "ATLAS-Hills" else "ATLAS-Harbour"}/",
            1_790_000_000_000L - it * 1_000L, COLORS[it % COLORS.size])
    })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    /** Harbour's photos: 1, 2, 4, 5, 7, 8, 10, 11, 13, 14, 16, 17. */
    private val harbour = (1L..18L).filter { it % 3 != 0L }

    /** The Search tab with Harbour's photos; not [submit]ted, the field keeps the keyboard. */
    private fun search(submit: Boolean = true) {
        app.waitFor("the library") { app.photos().isNotEmpty() }
        app.tap("atlas-nav-search")
        app.tap("atlas-search-scope-library")
        app.waitFor("the search field") { app.exists("atlas-search-field") }
        app.node("atlas-search-field").performTextInput("Harbour")
        if (submit) app.node("atlas-search-field").performImeAction()
        app.awaitPhotos("the results", harbour)
    }

    /** Exactly these photos have a check mark, and the bar counts them. */
    private fun assertChosen(vararg ids: Long) {
        app.awaitSelection(if (ids.isEmpty()) "Select items" else "${ids.size} selected")
        assertEquals(ids.toSet(), app.chosen())
    }

    private fun imeShown() = shadowOf(RuntimeEnvironment.getApplication()
        .getSystemService(InputMethodManager::class.java)).isSoftInputVisible

    @Test fun aLongPressSelectsAResultWithTheBarAndTheActionsOfPhotos() {
        search()
        app.holdPhoto(4)
        assertChosen(4)
        listOf("atlas-selection-top-bar", "atlas-selection-all", "atlas-selection-share", "atlas-selection-trash",
            "atlas-selection-transfer", "atlas-selection-more").forEach { assertTrue(it, app.exists(it)) }
        assertFalse("the photo did not open", app.exists("atlas-viewer"))
        app.tapPhoto(7)
        assertChosen(4, 7)
        app.tapPhoto(4)
        app.tapPhoto(7)
        // Samsung: letting go of the last photo keeps the mode open.
        assertChosen()
    }

    /** ONE-3 (#1212): without knowing the long press. Before there are results, there is nothing to select. */
    @Test fun selectInTheMenuStartsWithNothingChosen() {
        app.waitFor("the library") { app.photos().isNotEmpty() }
        app.tap("atlas-nav-search")
        app.tap("atlas-search-scope-library")
        app.tap("atlas-search-overflow")
        app.waitFor("the menu") { app.exists("atlas-search-more-filters") }
        assertFalse(app.exists("atlas-search-select"))
        app.tap("atlas-search-more-filters")
        app.node("atlas-search-field").performTextInput("Harbour")
        app.awaitPhotos("the results", harbour)
        app.tap("atlas-search-overflow")
        app.tap("atlas-search-select")
        assertChosen()
        app.waitFor("the keyboard is gone") { !imeShown() }
        app.tapPhoto(4)
        assertChosen(4)
        app.back()
        app.awaitSelection(null)
        app.node("atlas-search-field").assertTextContains("Harbour")
    }

    /** The results are there while the words are still being typed, with the keyboard up. */
    @Test fun theKeyboardLeavesWhenAResultIsSelected() {
        search(submit = false)
        app.node("atlas-search-field").assertIsFocused()
        assertTrue("the keyboard is up while typing", imeShown())
        app.holdPhoto(4)
        assertChosen(4)
        app.waitFor("the keyboard is gone") { !imeShown() }
        // The words stay readable, and nothing in the search takes a touch meanwhile.
        app.frames(20)
        assertFalse("the keyboard stays away", imeShown())
        compose.onNodeWithTag("atlas-search-field").assertDoesNotExist()
        compose.onNode(hasContentDescription("Search")).assertExists()
        app.back()
        app.awaitSelection(null)
        app.node("atlas-search-field").assertIsNotFocused().assertTextContains("Harbour")
        assertFalse("nor does it come back by itself", imeShown())
    }

    @Test fun allTakesEveryResultAndNothingElse() {
        search()
        app.holdPhoto(4)
        assertChosen(4)
        app.tap("atlas-selection-all")
        assertChosen(*harbour.toLongArray())
        assertEquals("what is shared", harbour, app.sharedFromPill().map(ContentUris::parseId))
        app.tap("atlas-selection-all")
        assertChosen()
    }

    @Test fun aDragSelectsTheResultsInBetween() {
        search()
        // From the second photo of the first row to the third of the second one.
        val row = 4
        app.dragOver("atlas-feature-grid", listOf(harbour[1], harbour[2], harbour[row + 2]).map(app::photo))
        assertChosen(*harbour.subList(1, row + 3).toLongArray())
    }

    @Test fun backEndsTheSelectionBeforeTheSearch() {
        search()
        app.holdPhoto(4)
        assertChosen(4)
        app.back()
        app.awaitSelection(null)
        assertEquals("the results stay", harbour, app.photos())
        app.node("atlas-search-field").assertTextContains("Harbour")
        app.tapPhoto(4)
        app.waitFor("a tap opens a photo again") { app.exists("atlas-viewer") }
        app.back()
        app.waitFor("the results") { app.photos() == harbour }
        app.back()
        app.waitFor("Pictures") { app.photos() == (1L..18L).toList() }
    }

    /** Upright the bar takes the row above the photos; with larger text see [SearchTabOnItsSideJvmTest]. */
    @Test fun noPhotoMovesUnderTheFingerThatSelectsIt() {
        search()
        for (font in listOf(1f, 1.3f)) {
            app.recreate { RuntimeEnvironment.setFontScale(font) }
            app.waitFor("the results") { app.photos().isNotEmpty() }
            app.awaitStill("atlas-feature-grid")
            val before = app.places()
            app.holdPhoto(4)
            assertChosen(4)
            app.frames(30)
            assertEquals("at $font", before, app.places())
            app.back()
            app.awaitSelection(null)
            app.frames(30)
            assertEquals("at $font, afterwards", before, app.places())
        }
    }

    @Test fun aRotationKeepsTheSelection() {
        search()
        app.holdPhoto(4)
        app.tapPhoto(8)
        assertChosen(4, 8)
        app.recreate()
        app.awaitPhotos("the results", harbour)
        assertChosen(4, 8)
        app.tapPhoto(10)
        assertChosen(4, 8, 10)
    }

    @Test fun aHiddenPhotoIsNeverSelected() {
        search()
        app.holdPhoto(4)
        assertChosen(4)
        app.tap("atlas-selection-more")
        app.tap("atlas-selection-hide")
        val left = harbour - 4L
        app.awaitPhotos("the results without it", left)
        app.awaitSelection(null)
        app.holdPhoto(5)
        app.tap("atlas-selection-all")
        assertChosen(*left.toLongArray())
        assertEquals("what is shared", left, app.sharedFromPill().map(ContentUris::parseId))
    }

    @Test fun androidIsAskedToTrashAndToFavouriteExactlyTheChosenResults() {
        search()
        app.holdPhoto(4)
        app.tapPhoto(8)
        assertChosen(4, 8)
        app.tap("atlas-selection-trash")
        app.waitFor("Android's trash dialog") { library.requests.isNotEmpty() }
        assertEquals(listOf(FakeChangeRequest("create_trash_request", listOf(4, 8))), library.requests)
        // Cancelled: the photos and the selection are as they were.
        app.answerDialog(Activity.RESULT_CANCELED)
        assertChosen(4, 8)
        app.tap("atlas-selection-favourite")
        app.waitFor("Android's favourite dialog") { library.requests.size == 2 }
        assertEquals(FakeChangeRequest("create_favorite_request", listOf(4, 8)), library.requests.last())
    }

    /** Another search is another list: nothing chosen in the first one is left. */
    @Test fun leavingTheSearchDropsTheSelection() {
        search()
        app.holdPhoto(4)
        assertChosen(4)
        app.back()
        app.awaitSelection(null)
        app.tap("atlas-nav-photos")
        app.waitFor("Pictures") { app.photos().size == 18 }
        app.awaitSelection(null)
    }

    /**
     * Pictures, searched in the bar under the thumb: it selected before. The actions take the bar's
     * place while selecting; ending the selection brings the bar back with its words.
     */
    @Test fun picturesSearchedUnderTheThumbGiveTheirBarBackAfterTheSelection() {
        app.waitFor("the library") { app.photos().isNotEmpty() }
        app.tap("atlas-nav-search")
        app.node("atlas-scoped-search-field").performTextInput("Harbour")
        app.awaitPhotos("Pictures in Harbour", harbour)
        app.frame("select-1187-pictures-bar-before-light")
        app.holdPhoto(4)
        assertChosen(4)
        assertFalse("one bar at the bottom", app.exists("atlas-bottom-search"))
        app.tap("atlas-selection-all")
        assertChosen(*harbour.toLongArray())
        app.framesInEveryLook("select-1187-pictures-all") {
            app.awaitPhotos("Pictures in Harbour", harbour)
            assertChosen(*harbour.toLongArray())
        }
        app.back()
        app.awaitSelection(null)
        app.awaitPhotos("still Harbour", harbour)
        app.node("atlas-scoped-search-field").assertTextContains("Harbour").assertIsNotFocused()
    }

    @Test fun frames() {
        search()
        app.holdPhoto(4)
        assertChosen(4)
        app.framesInEveryLook("select-1187-search-one") { assertChosen(4) }
        app.tapPhoto(5)
        app.tapPhoto(8)
        app.tapPhoto(10)
        assertChosen(4, 5, 8, 10)
        app.framesInEveryLook("select-1187-search-many") { assertChosen(4, 5, 8, 10) }
        app.tap("atlas-selection-all")
        assertChosen(*harbour.toLongArray())
        app.framesInEveryLook("select-1187-search-all") { assertChosen(*harbour.toLongArray()) }
    }

    private companion object {
        val COLORS = listOf(0xFF2F7F86, 0xFFB5533C, 0xFFE0A84B, 0xFF4F6D3A, 0xFF6B5B95, 0xFF88B0C9, 0xFF9C6B4E)
            .map { it.toInt() }
    }
}
