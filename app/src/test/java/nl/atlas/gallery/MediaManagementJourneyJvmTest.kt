package nl.atlas.gallery

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.ViewConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToNode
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
import org.robolectric.shadows.ShadowToast

/**
 * #1648 in the real MainActivity: deleting, restoring and deleting for good while Android asks each
 * time (Off) and while it answers by itself (On). When it does, Android's part of a change is
 * [allowed] without anybody pressing a button.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class MediaManagementJourneyJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(List(12) {
        FakePicture("IMG_1648_$it.png", "Pictures/ATLAS-Harbour/", 1_790_000_000_000L - it * 1_000L)
    })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    private val offers get() = RuntimeEnvironment.getApplication()
        .getSharedPreferences("atlas_media_management", Context.MODE_PRIVATE)

    /** The user set Android's switch and is back in Atlas. */
    private fun androidSays(on: Boolean?) = app.leaveAndReturn { library.mediaManagement(on) }

    private fun pictures(vararg gone: Long) = app.awaitPhotos("Pictures", (1L..12L).filter { it !in gone })

    /** Android's part, by the user's yes or by itself: the library changes, then Atlas hears OK. */
    private fun allowed(count: Int): FakeChangeRequest {
        app.waitFor("request $count to Android") { library.requests.size == count }
        val request = library.requests.last()
        library.allow()
        app.answerDialog(Activity.RESULT_OK)
        return request
    }

    private fun deleteFromTheGrid(id: Long) {
        app.holdPhoto(id)
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-trash")
    }

    private fun openTrash() {
        app.tap("atlas-nav-albums")
        app.waitFor("Collections") { app.exists("atlas-collections-landing") }
        app.openTrashFromCollections()
        app.waitFor("the Trash") { app.exists("atlas-trash-empty-action") }
    }

    private fun says(tag: String, text: String) = app.waitFor("$tag: $text") {
        app.exists(hasTestTag(tag) and hasText(text)) }

    private fun openSettings() {
        app.tap("atlas-nav-albums")
        app.tap("atlas-collections-settings")
        app.waitFor("Settings") { app.exists("atlas-settings-screen") }
    }

    /** Each time Atlas opened Android's own screen for this, and for which app. */
    private fun androidsScreenOpened(): List<String?> =
        generateSequence { shadowOf(compose.activity).nextStartedActivity }
            .filter { it.action == Settings.ACTION_REQUEST_MANAGE_MEDIA }.map { it.dataString }.toList()

    private fun switch(): ToggleableState? = app.node(ROW).fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.ToggleableState)

    // --- Settings

    @Test fun theSettingsRowIsAndroidsSwitch() {
        pictures()
        openSettings()
        assertFalse("Atlas can't ask for it yet", app.exists(ROW))
        androidSays(false)
        app.waitFor("the row") { app.exists(ROW) }
        assertEquals(ToggleableState.Off, switch())
        app.node(ROW).performScrollTo().performClick()
        assertEquals(listOf("package:${compose.activity.packageName}"), androidsScreenOpened())
        assertEquals("a tap changes nothing here", ToggleableState.Off, switch())
        androidSays(true)
        assertEquals(ToggleableState.On, switch())
        androidSays(false)
        assertEquals("taken back in Android's Settings", ToggleableState.Off, switch())
    }

    // --- Deleting for good

    @Test fun whileAndroidAsksAtlasAddsNoQuestion() {
        library.trash(1, 2, 3)
        androidSays(false)
        pictures(1, 2, 3)
        openTrash()
        app.tap("atlas-trash-empty-action")
        app.waitFor("Android's question") { library.requests.size == 1 }
        assertFalse(app.exists(QUESTION))
        assertEquals(FakeChangeRequest("create_delete_request", listOf(1, 2, 3)), library.requests.single())
        app.answerDialog(Activity.RESULT_CANCELED)
        says("atlas-trash-message", "Cancelled. Everything is still in Trash.")
        app.tap("atlas-trash-empty-action")
        allowed(2)
        says("atlas-trash-message", "3 deleted forever.")
        assertEquals((4L..12L).toList(), library.ids)
    }

    @Test fun whenAndroidDoesNotAskAtlasAsksBeforeEmptyingTheTrash() {
        library.trash(1, 2, 3)
        androidSays(true)
        pictures(1, 2, 3)
        openTrash()
        app.tap("atlas-trash-empty-action")
        app.waitFor("Atlas's question") { app.exists(QUESTION) }
        assertTrue(app.exists(hasText("Delete 3 items forever?")))
        assertTrue(app.exists(hasText("This can't be undone.")))
        app.tap("atlas-trash-forever-cancel")
        app.waitFor("the question closes") { !app.exists(QUESTION) }
        app.frames(10)
        assertEquals("nothing was asked of Android", emptyList<FakeChangeRequest>(), library.requests)

        app.tap("atlas-trash-empty-action")
        app.waitFor("Atlas's question") { app.exists(QUESTION) }
        // Deleted elsewhere while the question is open: it is not part of what was asked.
        library.trash(4)
        app.tap("atlas-trash-forever-confirm")
        assertEquals(FakeChangeRequest("create_delete_request", listOf(1, 2, 3)), allowed(1))
        says("atlas-trash-message", "3 deleted forever.")
        assertEquals((4L..12L).toList(), library.ids)
        assertFalse(app.exists(QUESTION))
    }

    @Test fun aSelectionAndAnOpenPhotoAskTooAndRestoreDoesNot() {
        library.trash(1, 2, 3)
        androidSays(true)
        pictures(1, 2, 3)
        openTrash()
        app.hold(compose.onAllNodes(hasTestTag("atlas-trash-tile"))[0])
        app.tap("atlas-trash-delete")
        app.waitFor("the question for one") { app.exists(hasText("Delete 1 item forever?")) }
        app.tap("atlas-trash-forever-cancel")
        app.waitFor("the question closes") { !app.exists(QUESTION) }
        assertTrue("the choice stays", app.exists("atlas-trash-delete"))
        app.tap("atlas-trash-restore")
        assertEquals("create_trash_request", allowed(1).method)
        says("atlas-trash-message", "1 restored.")
        assertEquals(2, library.trashed.size)

        // The page still shows the restored one for a moment, and closes a photo that is not in the Trash.
        app.waitFor("the two that are left") {
            compose.onAllNodes(hasTestTag("atlas-trash-tile")).fetchSemanticsNodes().size == 2 }
        app.tapFirst("atlas-trash-tile")
        app.tap("atlas-trash-preview-delete")
        app.waitFor("the question over the photo") { app.exists(QUESTION) && app.exists("atlas-trash-preview") }
        app.tap("atlas-trash-forever-confirm")
        assertEquals("create_delete_request", allowed(2).method)
        app.waitFor("the photo closes") { !app.exists("atlas-trash-preview") }
        assertEquals(11, library.ids.size)
    }

    /** Android's setting changes while Atlas is on screen: what counts is the moment of the tap. */
    @Test fun theStateIsReadAtTheTap() {
        library.trash(1, 2, 3)
        androidSays(false)
        pictures(1, 2, 3)
        openTrash()
        library.mediaManagement(true)
        app.tap("atlas-trash-empty-action")
        app.waitFor("Atlas's question") { app.exists(QUESTION) }
        app.tap("atlas-trash-forever-cancel")
        app.waitFor("the question closes") { !app.exists(QUESTION) }
        library.mediaManagement(false)
        app.tap("atlas-trash-empty-action")
        app.waitFor("Android's question") { library.requests.size == 1 }
        assertFalse(app.exists(QUESTION))
    }

    // --- To the Trash and back

    @Test fun aDeleteGoesToTheTrashWithUndoAndNoQuestion() {
        androidSays(true)
        pictures()
        app.tapPhoto(2)
        app.tap("atlas-viewer-trash")
        assertEquals(FakeChangeRequest("create_trash_request", listOf(2)), allowed(1))
        says(RESULT_TEXT, "Moved to Trash")
        assertFalse(app.exists(androidx.compose.ui.test.isDialog()))
        app.tap("atlas-trash-undo")
        assertEquals(FakeChangeRequest("create_trash_request", listOf(2)), allowed(2))
        says(RESULT_TEXT, "Restored 1 item")
        assertEquals(emptyList<Long>(), library.trashed)
        // Nobody could say No, so a photo that stays is not passed over in silence.
        val shown = SystemClock.uptimeMillis()
        app.waitFor("longer than a double tap") {
            SystemClock.uptimeMillis() - shown > ViewConfiguration.getDoubleTapTimeout() }
        app.tap("atlas-viewer-trash")
        app.answerDialog(Activity.RESULT_CANCELED)
        assertEquals("Not moved to Trash. Android returned result code 0.", ShadowToast.getTextOfLatestToast())
    }

    /** Without Android's question nobody canceled anything: what is said is Android's own answer. */
    @Test fun aNoThatNobodyGaveIsNotCalledCanceled() {
        library.trash(1)
        androidSays(false)
        pictures(1)
        deleteFromTheGrid(2)
        app.answerDialog(Activity.RESULT_CANCELED)
        says(RESULT_TEXT, "Trash canceled · your photos are unchanged")
        androidSays(true)
        app.tap("atlas-selection-trash")
        app.answerDialog(Activity.RESULT_CANCELED)
        says(RESULT_TEXT, "Nothing was moved to Trash. 1 left unchanged. " +
            "Reason: Android's confirmation returned result code 0.")
        app.tap("atlas-selection-trash")
        allowed(3)
        app.tap("atlas-trash-undo")
        app.answerDialog(Activity.RESULT_CANCELED)
        says(RESULT_TEXT, "Nothing was restored. The items are in Trash. Android returned result code 0.")
        assertEquals(listOf(1L, 2L), library.trashed)

        openTheFolder()
        app.tap("atlas-header-more")
        app.tap("atlas-folder-delete")
        app.answerDialog(Activity.RESULT_CANCELED)
        says(RESULT_TEXT, "Nothing was moved to Trash. Your folder is unchanged. Android returned result code 0.")

        app.back()
        openTrash()
        app.tap("atlas-trash-empty-action")
        app.tap("atlas-trash-forever-confirm")
        app.answerDialog(Activity.RESULT_CANCELED)
        says("atlas-trash-message", "Everything is still in Trash: Android returned result code 0.")
        assertEquals(12, library.ids.size)
    }

    private fun openTheFolder() {
        app.openCollection("albums", "atlas-album-card")
        app.waitFor("the folder") { app.exists("atlas-album-card") }
        // Its middle lies behind the floating tab bar since Unsorted stands above it (#2401).
        app.node("atlas-album-card").performSemanticsAction(SemanticsActions.OnClick)
        app.waitFor("its photos") { app.photos().isNotEmpty() }
    }

    @Test fun aDeletedFolderKeepsItsTwoWaysBack() {
        androidSays(true)
        pictures()
        openTheFolder()
        app.tap("atlas-header-more")
        app.tap("atlas-folder-delete")
        assertEquals(12, allowed(1).ids.size)
        app.waitFor("Undo and Open Trash") { app.exists("atlas-trash-undo") && app.exists("atlas-folder-trash-open") }
    }

    // --- The offer

    @Test fun theOfferFollowsTheThirdDeleteOnceItsResultHasLeft() {
        androidSays(false)
        pictures()
        for (id in 1L..3L) {
            assertFalse("not before the third yes", app.exists(OFFER))
            deleteFromTheGrid(id)
            allowed(id.toInt())
            app.waitFor("the result") { app.exists("atlas-trash-undo") }
            assertFalse("Undo comes first", offers.getBoolean("offered", false))
        }
        app.frames(200)
        assertTrue("three seconds later Undo is still there", app.exists("atlas-trash-undo"))
        assertFalse(offers.getBoolean("offered", false))
        app.waitFor("the result has left") { !app.exists("atlas-trash-undo") }
        app.waitFor("the offer") { app.exists(OFFER) }
        says(RESULT_TEXT, MediaManagementOffer.TEXT)
        assertTrue("shown is used up", offers.getBoolean("offered", false))
        app.tap(OFFER)
        assertEquals(1, androidsScreenOpened().size)
        app.waitFor("the offer leaves") { !app.exists(RESULT) }

        deleteFromTheGrid(4)
        allowed(4)
        neverOffered()
    }

    @Test fun theOfferIsNotBroughtBackByATurnOfThePhone() {
        offers.edit().putInt("yeses", 2).commit()
        androidSays(false)
        pictures()
        app.tapPhoto(2)
        app.tap("atlas-viewer-trash")
        allowed(1)
        app.waitFor("the offer, over the photo") { app.exists(OFFER) }
        assertTrue(app.exists("atlas-viewer"))
        app.recreate()
        app.waitFor("the photo again") { app.exists("atlas-viewer") }
        assertFalse("a sentence without its buttons is no offer", app.exists(hasText(MediaManagementOffer.TEXT)))
        app.back()
        pictures(2)
        deleteFromTheGrid(5)
        allowed(2)
        neverOffered()
    }

    @Test fun notNowClosesItAndNothingElse() {
        offers.edit().putInt("yeses", 2).commit()
        androidSays(false)
        pictures()
        deleteFromTheGrid(1)
        allowed(1)
        app.waitFor("the offer") { app.exists(OFFER) }
        app.tap("atlas-media-management-not-now")
        app.waitFor("it leaves") { !app.exists(RESULT) }
        assertEquals("Android's screen stays closed", emptyList<String>(), androidsScreenOpened())
    }

    @Test fun aNoOrAnUndoIsNoReasonToOffer() {
        offers.edit().putInt("yeses", 3).commit()
        androidSays(false)
        pictures()
        deleteFromTheGrid(1)
        app.answerDialog(Activity.RESULT_CANCELED)
        app.waitFor("the result") { app.exists(RESULT) }
        app.waitFor("it leaves") { !app.exists(RESULT) }
        app.frames(100)
        assertFalse(offers.getBoolean("offered", false))
        app.back()
        app.awaitSelection(null)
        deleteFromTheGrid(1)
        allowed(2)
        app.tap("atlas-trash-undo")
        app.waitFor("Android asks about the restore") { library.requests.size == 3 }
        app.frames(100)
        assertFalse("not between Undo and its result", app.exists(OFFER))
        allowed(3)
        says(RESULT_TEXT, "Restored 1 item")
        app.waitFor("the offer after the restore") { app.exists(OFFER) }
    }

    /** #1966: the open photo moves with the same question. The offer waits while the folder list lies over the photo. */
    @Test fun aMoveOfTheOpenPhotoCountsToo() {
        offers.edit().putInt("yeses", 2).commit()
        library.add(FakePicture("IMG_1648_hills.png", "Pictures/ATLAS-Hills/", 1_780_000_000_000L))
        androidSays(false)
        app.awaitPhotos("Pictures", (1L..13L).toList())
        app.tapPhoto(2)
        openFolders()
        compose.onNode(hasText("ATLAS-Hills") and hasTestTag("atlas-album-card") and
            hasAnyAncestor(hasTestTag("atlas-album-picker"))).performClick()
        assertEquals(FakeChangeRequest("create_write_request", listOf(2)), allowed(1))
        says(RESULT_TEXT, "Moved 1 item to ATLAS-Hills")
        assertEquals("Pictures/ATLAS-Hills/", library.files.getValue(2).folder)
        openFolders()
        app.waitFor("the result has left") { !app.exists(RESULT) }
        app.frames(100)
        assertFalse("nobody would see it", offers.getBoolean("offered", false))
        app.back()
        app.waitFor("the offer, over the photo") { app.exists(OFFER) && app.exists("atlas-viewer") }
    }

    /** The folder list for the open photo: Add to album, Move to folder. */
    private fun openFolders() {
        app.waitFor("Add to album") { app.exists("atlas-viewer-add-to-album") && !app.exists("atlas-viewer-late-tap") }
        app.tapFirst("atlas-viewer-add-to-album")
        val row = hasTestTag("atlas-add-sheet-move-to-folder")
        app.waitFor("the sheet") { app.exists("atlas-add-to-album-sheet") }
        compose.onNode(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag("atlas-add-to-album-sheet")))
            .performScrollToNode(row)
        compose.onNode(row).performClick()
        app.waitFor("the folders") { app.exists("atlas-album-picker-album-0") }
    }

    @Test fun noOfferWhenItIsOnOrCannotBe() {
        offers.edit().putInt("yeses", 3).commit()
        pictures()
        for ((count, state) in listOf(null, true).withIndex()) {
            androidSays(state)
            deleteFromTheGrid(count + 1L)
            allowed(count + 1)
            neverOffered()
        }
        assertFalse("still there for when it helps", offers.getBoolean("offered", false))
    }

    /** For the reviewer: a delete's result with Undo, and the offer after it, on Pictures and over a photo. */
    @Test fun framesOfTheResultAndTheOffer() {
        androidSays(false)
        for ((turn, look) in AppDriver.Look.entries.withIndex()) {
            app.recreate(look::apply)
            for ((step, place) in listOf("pictures", "photo").withIndex()) {
                offers.edit().putInt("yeses", 2).putBoolean("offered", false).commit()
                val count = turn * 2 + step + 1
                pictures(*(1L until count).toList().toLongArray())
                if (place == "photo") {
                    app.tapPhoto(count.toLong())
                    app.tap("atlas-viewer-trash")
                } else deleteFromTheGrid(count.toLong())
                allowed(count)
                app.waitFor("the result") { app.exists("atlas-trash-undo") }
                app.frame("media-1648-undo-$place-${look.label}")
                app.waitFor("the offer") { app.exists(OFFER) }
                app.frame("media-1648-offer-$place-${look.label}")
                app.tap("atlas-media-management-not-now")
                if (place == "photo") app.back()
            }
        }
    }

    /** The result comes, stays its time and leaves; well after that there is still no offer. */
    private fun neverOffered() {
        app.waitFor("the result") { app.exists("atlas-trash-undo") }
        app.waitFor("it leaves") { !app.exists(RESULT) }
        app.frames(100)
        assertFalse(app.exists(OFFER))
    }

    private fun AppDriver.tapFirst(tag: String) =
        compose.onAllNodes(hasTestTag(tag))[0].performClick()

    private companion object {
        const val ROW = "atlas-settings-media-management"
        const val QUESTION = "atlas-trash-forever-question"
        const val OFFER = "atlas-media-management-turn-on"
        const val RESULT = "atlas-selection-result"
        const val RESULT_TEXT = "atlas-selection-result-text"
    }
}
