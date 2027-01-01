package nl.atlas.gallery

import android.app.Activity
import android.content.ContentUris
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import java.io.File
import nl.atlas.gallery.featurepersistence.HiddenMediaStore
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeChangeRequest
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.startPicturesAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-9 (#1226): hidden photos are chosen as on every other grid, in the real MainActivity: the same bar,
 * the same actions, and Unhide among them. Hidden had a bar of its own with Unhide alone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class HiddenSelectionJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val photos = File("src/test/resources/trip-route").listFiles()!!.sortedBy { it.name }
    /** Newest first, ids from 1. */
    private val library = FakeMediaLibrary(photos.mapIndexed { i, photo ->
        val bytes = photo.readBytes()
        FakePicture("IMG_1226_${photo.name}", "DCIM/Camera/", 1_790_000_000_000L - i * 660_000L, file = { bytes })
    })
    private val app = AppDriver(compose)
    private val four = object : ExternalResource() { override fun before() = startPicturesAt("MEDIUM") }
    /** Hidden before the app starts, newest first. */
    private val hidden = (3L..14L).toList()
    private val hide = object : ExternalResource() {
        override fun before() = check(store { hide(hidden.map { "external_primary/$it" }) }) { "nothing was hidden" }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(four).around(hide).around(compose)

    private fun <T> store(read: HiddenMediaStore.() -> T) = HiddenMediaStore(RuntimeEnvironment.getApplication()).use(read)
    private fun stored() = store { readOrNull() }!!.map { it.substringAfterLast('/').toLong() }.toSet()

    private fun openHidden() {
        app.tap("atlas-nav-albums")
        val row = hasTestTag("atlas-albums-hidden-row")
        // Rows that come in above it push it off the screen again: found and opened in one go.
        app.waitFor("Hidden") {
            if (!app.exists(GRID)) runCatching {
                app.node("atlas-collections-list").performScrollToNode(row)
                compose.onNode(row).performClick()
            }
            app.exists(GRID)
        }
        app.awaitStill(GRID)
    }

    /** In the order in which the page reads; with all of them laid out the n-th tile is the n-th hidden photo. */
    private fun tiles() = compose.onAllNodesWithTag("atlas-hidden-tile")
    private fun places(): List<Offset> = tiles().fetchSemanticsNodes().map { it.boundsInRoot.topLeft }
    private fun marks() = tiles().fetchSemanticsNodes().indices.filter { i ->
        tiles().fetchSemanticsNodes()[i].config.getOrNull(SemanticsProperties.Selected) == true }

    @Test fun hiddenPhotosHaveTheBarAndTheActionsOfEveryGrid() {
        openHidden()
        val before = places()
        app.hold(tiles()[1])
        app.awaitSelection("1 selected")
        app.awaitStill(GRID)
        assertEquals("no photo moved", before, places().take(before.size))
        assertEquals(listOf(1), marks())
        for (tag in listOf("atlas-selection-close", "atlas-selection-all", "atlas-selection-share", "atlas-hidden-unhide",
            "atlas-selection-trash", "atlas-selection-favourite", "atlas-selection-more")) assertTrue(tag, app.exists(tag))
        assertFalse("the tab bar is gone", app.exists("atlas-nav-pill"))

        app.tap("atlas-selection-more")
        app.waitFor("More") { app.exists("atlas-selection-more-menu") }
        for (tag in listOf("atlas-selection-add-to-album", "atlas-selection-copy-to-album", "atlas-selection-move-to-album"))
            assertTrue(tag, app.exists(tag))
        // A new picture of a hidden one would stand in Pictures, and Hide has nothing to do here.
        for (tag in listOf("atlas-selection-hide", "atlas-selection-create", "atlas-selection-ai-edit",
            "atlas-selection-swap-person")) assertFalse(tag, app.exists(tag))
        app.tap("atlas-selection-add-to-album")
        app.waitFor("Add to album") { app.exists("atlas-add-to-album-sheet") }
    }

    @Test fun selectAllSharesEveryHiddenPhotoAndNoOther() {
        openHidden()
        app.hold(tiles()[0])
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-all")
        app.awaitSelection("${hidden.size} selected")
        assertEquals(hidden, app.sharedFromPill().map(ContentUris::parseId))
        app.tap("atlas-selection-all")
        app.awaitSelection("Select items")
    }

    @Test fun aDragChoosesTheHiddenPhotosInBetween() {
        openHidden()
        app.dragOver(GRID, listOf(tiles()[0], tiles()[1], tiles()[2]))
        app.awaitSelection("3 selected")
        assertEquals(listOf(0, 1, 2), marks())
    }

    @Test fun unhideTakesExactlyTheChosenOnesOutAndCanBeUndone() {
        openHidden()
        app.hold(tiles()[0])
        tiles()[2].performClick()
        app.awaitSelection("2 selected")
        app.tap("atlas-hidden-unhide")
        app.waitFor("unhidden") { stored() == (hidden - setOf(3L, 5L)).toSet() }
        app.awaitSelection(null)
        assertTrue("still in Hidden", app.exists(GRID))
        app.tap("atlas-hidden-result-undo")
        app.waitFor("hidden again") { stored() == hidden.toSet() }
    }

    @Test fun androidIsAskedToTrashAndToFavouriteExactlyTheChosenOnes() {
        openHidden()
        app.hold(tiles()[0])
        tiles()[1].performClick()
        app.awaitSelection("2 selected")
        app.tap("atlas-selection-favourite")
        app.waitFor("Android's favourite dialog") { library.requests.isNotEmpty() }
        assertEquals(listOf(FakeChangeRequest("create_favorite_request", listOf(3, 4))), library.requests)
        app.answerDialog(Activity.RESULT_CANCELED)
        app.awaitSelection("2 selected")
        app.tap("atlas-selection-trash")
        app.waitFor("Android's trash dialog") { library.requests.size == 2 }
        assertEquals(FakeChangeRequest("create_trash_request", listOf(3, 4)), library.requests.last())
        app.answerDialog(Activity.RESULT_CANCELED)
        app.awaitSelection("2 selected")
        assertEquals("nothing was unhidden", hidden.toSet(), stored())
    }

    @Test fun backAndTheCrossLeaveTheSelectionFirstAndARotationKeepsIt() {
        openHidden()
        app.hold(tiles()[0])
        app.awaitSelection("1 selected")
        app.recreate()
        app.awaitSelection("1 selected")
        assertEquals(listOf(0), marks())
        app.tap("atlas-selection-close")
        app.awaitSelection(null)
        assertTrue("still in Hidden", app.exists(GRID))
        app.hold(tiles()[0])
        app.awaitSelection("1 selected")
        app.back()
        app.awaitSelection(null)
        assertTrue("still in Hidden", app.exists(GRID))
        app.back()
        app.waitFor("Collections") { app.exists("atlas-collections-landing") }
    }

    /** Hidden has a list of its own: Pictures is as it was behind it. */
    @Test fun picturesKeepsItsPlaceBehindHidden() {
        app.waitFor("Pictures") { app.exists(PICTURES) }
        app.node(PICTURES).performScrollToIndex(2)
        app.awaitStill(PICTURES)
        val before = ratioTiles()
        openHidden()
        app.hold(tiles()[0])
        app.awaitSelection("1 selected")
        app.back()
        app.awaitSelection(null)
        app.tap("atlas-nav-photos")
        app.waitFor("Pictures") { app.exists(PICTURES) }
        app.awaitStill(PICTURES)
        assertEquals(before, ratioTiles())
    }

    private fun ratioTiles() = (1..22).associateWith { id ->
        compose.onAllNodesWithTag("atlas-ratio-media-$id-photo", useUnmergedTree = true).fetchSemanticsNodes()
            .singleOrNull()?.positionInRoot
    }.filterValues { it != null }

    @Test fun frames() {
        openHidden()
        app.frame("select-1226-hidden-before-light")
        app.hold(tiles()[0])
        tiles()[2].performClick()
        tiles()[4].performClick()
        app.awaitSelection("3 selected")
        app.framesInEveryLook("select-1226-hidden") {
            app.awaitSelection("3 selected")
            app.awaitStill(GRID)
        }
    }

    private companion object {
        const val GRID = "atlas-hidden-grid"
        const val PICTURES = "atlas-ratio-gallery"
    }
}
