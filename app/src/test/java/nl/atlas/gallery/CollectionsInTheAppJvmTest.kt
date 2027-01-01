package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ONE-5 (#1219) in the real MainActivity: what was in the ⋮ of Collections has a place on the page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class CollectionsInTheAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(List(12) {
        FakePicture("IMG_1219_$it.png", "Pictures/ATLAS-${if (it < 8) "Harbour" else "Hills"}/",
            1_790_000_000_000L - it * 1_000L)
    })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
    private fun landing() = app.waitFor("Collections") { app.exists("atlas-collections-landing") }

    private fun open(row: String, page: String) {
        app.node("atlas-collections-list").performScrollToNode(hasTestTag(row))
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 400f) }
        app.node(row).performClick()
        app.waitFor(page) { app.exists(page) }
        back()
        landing()
    }

    @Test fun theGearAndEveryRowOpenTheirPageAndBackIsCollections() {
        app.tap("atlas-nav-albums")
        app.waitFor("the album pictured last") { app.exists("atlas-collections-hero") }
        assertFalse("no menu is left", app.exists("atlas-header-more"))
        val albums = compose.onNode(hasTestTag("atlas-collections-category-albums")).fetchSemanticsNode()
        assertEquals("2 albums", albums.config.getOrNull(SemanticsProperties.Text)?.map { it.text }?.last())

        app.tap("atlas-collections-settings")
        app.waitFor("Settings") { app.exists("atlas-settings-screen") }
        back()
        landing()
        open("atlas-collections-category-stories", "atlas-stories-back")
        open("atlas-collections-clean-up", "atlas-clean-up")
        open("atlas-collections-trash-row", "atlas-trash")

        app.node("atlas-collections-list").performScrollToNode(hasTestTag("atlas-collections-hero"))
        app.tap("atlas-collections-hero")
        app.awaitPhotos("the album on the large photo", (1L..8L).toList())
    }

    private fun albumsRow() = compose.onNode(hasTestTag("atlas-collections-category-albums")).fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    /** Review of #2581: other photos picked in Android's own picker while Atlas still has the former list. */
    @Test fun nothingOfTheFormerPhotosIsCountedWhileOtherPickedPhotosAreRead() {
        library.access(images = false, videos = false, selected = true)
        app.leaveAndReturn {}
        app.tap("atlas-nav-albums")
        app.waitFor("both albums") { "2 albums" in albumsRow() }
        app.leaveAndReturn {
            library.holdAnswers()
            (9L..12L).forEach { id -> library.change(id, notify = false) { null } }
        }
        app.waitFor("Collections without the former photos") { !app.exists("atlas-collections-hero") }
        assertEquals(listOf("Albums"), albumsRow())
        library.answer()
        app.waitFor("the photos picked now") { "1 album" in albumsRow() }
    }

    /** Review of #2581: the date belongs to the photo it stands on, not to a newer video beside it. */
    @Test fun theDateOnTheLargePhotoIsThatOfThePhoto() {
        val day = 86_400_000L
        library.add(FakePicture("VID_1219.mp4", "Pictures/ATLAS-Harbour/", 1_790_000_000_000L + 40 * day, isVideo = true))
        app.tap("atlas-nav-albums")
        val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
            .format(java.util.Date(1_790_000_000_000L))
        app.waitFor("the album with the video") { compose.onAllNodes(hasText("8 photos and 1 video"), useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Latest photo $date"), useUnmergedTree = true).assertExists()
    }
}
