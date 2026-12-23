package nl.atlas.gallery

import android.Manifest
import android.app.Activity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.lifecycle.ViewModelProvider
import nl.atlas.gallery.featureorganization.BatchOperations
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ALBUM-M1e (#1966): Copy to folder and Move to folder of the open photo or video, in the real
 * MainActivity with its own MediaStore calls. The test answers Android's question itself; how that
 * looks belongs to ViewerAlbumsJourneyTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
class ViewerFoldersInAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first: 1, 2 and 3 in Harbour (3 is a video), 4 and 5 in Hills. */
    private val library = FakeMediaLibrary(List(5) { step ->
        FakePicture(if (step == 2) "VID_1966_3.mp4" else "IMG_1966_${step + 1}.png",
            if (step < 3) HARBOUR else HILLS, 1_790_000_000_000L - step * 1_000L, isVideo = step == 2)
    })

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    @Test fun aCopyMakesASecondFileAndTheViewerStaysOnTheItem() {
        openInHarbour(2)
        pickFolder("copy", HILLS)
        waitFor("the result") { message() == "Copied 1 item to ATLAS-Hills" }
        assertEquals(listOf("IMG_1966_4.png", "IMG_1966_5.png", "IMG_1966_2.png"), filesIn(HILLS))
        assertEquals("the original stays", HARBOUR, library.files.getValue(2).folder)
        assertEquals("a copy asks for nothing", emptyList<List<Long>>(), library.asked)
        assertShown(2, "2 of 3")
        assertFalse("the grid has nothing selected", back { exists("atlas-selection-pill") })
    }

    @Test fun aMoveOutOfItsFolderShowsTheNextItemThenTheOneBeforeThenTheGrid() {
        openInHarbour(2)
        pickFolder("move", HILLS)
        allow(2)
        waitFor("the result above the viewer") { message() == "Moved 1 item to ATLAS-Hills" }
        assertEquals(HILLS, library.files.getValue(2).folder)
        assertEquals("nothing else moved", listOf(HARBOUR, HARBOUR, HILLS, HILLS),
            listOf(1L, 3L, 4L, 5L).map { library.files.getValue(it).folder })
        assertShown(3, "2 of 2")
        // The video, with nothing after it.
        pickFolder("move", HILLS)
        allow(3)
        waitFor("the photo before it") { shown() == 1L }
        assertEquals("1 of 1", counter())
        assertEquals(HILLS, library.files.getValue(3).folder)
        pickFolder("move", HILLS)
        allow(1)
        waitFor("the grid") { !exists("atlas-viewer") && shown() == null }
        waitFor("the result on the grid") { message() == "Moved 1 item to ATLAS-Hills" }
        assertEquals(5, filesIn(HILLS).size)
    }

    /** Pictures still holds the item, and its next move starts from the folder it has now. */
    @Test fun aMoveInPicturesStaysOnTheItemInItsNewFolder() {
        waitFor("Pictures") { tiles().size == 5 }
        openTile(2)
        pickFolder("move", HILLS)
        allow(2)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        assertShown(2, "2 of 5")
        assertEquals("Details follows the file", "Pictures/ATLAS-Hills", path())
        pickFolder("move", HARBOUR)
        allow(2)
        waitFor("the second result") { message() == "Moved 1 item to ATLAS-Harbour" }
        assertEquals(HARBOUR, library.files.getValue(2).folder)
        assertShown(2, "2 of 5")
    }

    @Test fun backInThePickerClosesOnlyThePicker() {
        openInHarbour(2)
        openPicker("move")
        pressBack()
        waitFor("the photo again") { !exists(PICKER) }
        assertUntouched()
        assertNull(message())
        assertShown(2, "2 of 3")
    }

    /** After a turn the viewer can come back later than the picker, and is then the first to hear of Back. */
    @Test fun backAfterATurnStillClosesOnlyThePicker() {
        openInHarbour(2)
        openPicker("copy")
        compose.activityRule.scenario.recreate()
        waitFor("the picker after the turn") { exists(PICKER) && exists("atlas-viewer") }
        frames(60)
        pressBack()
        waitFor("the photo again") { !exists(PICKER) }
        assertShown(2, "2 of 3")
        assertUntouched()
    }

    @Test fun aRefusedMoveChangesNothingAndSelectsNothing() {
        openInHarbour(2)
        pickFolder("move", HILLS)
        answer(2, Activity.RESULT_CANCELED)
        waitFor("the result") { message() == "Move canceled · your photos are unchanged" }
        assertEquals(before, library.files)
        assertShown(2, "2 of 3")
        assertFalse("the grid did not start a selection", back { exists("atlas-selection-pill") })
    }

    @Test fun anItemThatIsGoneMovesNothing() {
        openInHarbour(2)
        openPicker("move")
        library.change(2) { null }
        waitFor("the library without it") { inventory().none { it == 2L } }
        choose(HILLS)
        waitFor("the reason") { message() == "Selection changed · select again" }
        assertEquals(emptyList<List<Long>>(), library.asked)
        assertEquals(before - 2L, library.files)
    }

    /** The library no longer has the file, and Atlas has not heard of it yet. */
    @Test fun anItemThatIsGoneUnnoticedMovesNothing() {
        openInHarbour(2)
        openPicker("move")
        library.change(2, notify = false) { null }
        choose(HILLS)
        waitFor("a reason") { message() != null }
        assertEquals("Nothing was moved · 1 couldn't be moved", message())
        assertEquals(emptyList<List<Long>>(), library.asked)
        assertEquals(before - 2L, library.files)
    }

    @Test fun aNewPhotoAndATurnedPhoneKeepThePickerForTheSameItem() {
        openInHarbour(2)
        openPicker("move")
        library.add(FakePicture("IMG_1966_9.png", HARBOUR, 1_790_000_100_000L))
        waitFor("the new photo") { 6L in inventory() }
        compose.activityRule.scenario.recreate()
        waitFor("the picker after the turn") { exists(PICKER) }
        choose(HILLS)
        allow(2)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        assertEquals(before + mapOf(2L to before.getValue(2).copy(folder = HILLS)), library.files - 6L)
        assertShown(3, "2 of 2")
    }

    @Test fun aTurnWhileAndroidAsksStillMovesOnlyThatItem() {
        openInHarbour(2)
        pickFolder("move", HILLS)
        waitFor("Android's question") { asks() }
        val code = requestCode()
        compose.activityRule.scenario.recreate()
        waitFor("the photo after the turn") { shown() == 2L }
        answer(2, Activity.RESULT_OK, code)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        assertEquals(before + mapOf(2L to before.getValue(2).copy(folder = HILLS)), library.files)
        assertShown(3, "2 of 2")
    }

    /** After process death only saved state is left: the picker and the photo are closed, nothing moves. */
    @Test fun aRestartedAppHasForgottenThePicker() {
        openInHarbour(2)
        openPicker("move")
        compose.runOnIdle { compose.activity.viewModelStore.clear() }
        compose.activityRule.scenario.recreate()
        waitFor("the folder") { tiles().size == 3 }
        frames(60)
        assertFalse(exists(PICKER))
        assertNull(shown())
        assertUntouched()
    }

    /** The access Atlas has is no longer the one the photo was opened on. */
    @Test fun changedPhotoAccessMovesNothing() {
        openInHarbour(2)
        openPicker("move")
        shadowOf(compose.activity.application).denyPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        choose(HILLS)
        waitFor("the reason above the photo") {
            exists(hasTestTag("atlas-batch-unchecked") and hasText("Photo access changed", substring = true)) }
        compose.onNodeWithTag("atlas-batch-close").performClick()
        waitFor("the end of it") { !exists("atlas-batch-panel") }
        assertUntouched()
        assertShown(2, "2 of 3")
    }

    @Test fun lostPhotoAccessClosesThePickerWithThePhoto() {
        openInHarbour(2)
        openPicker("move")
        shadowOf(compose.activity.application).denyPermissions(Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        waitFor("no photo and no picker") { !exists(PICKER) && !exists("atlas-viewer") }
        assertNull("and none waits for the next photo", gallery().rotation.viewerFolders.picking)
        assertUntouched()
    }

    /** A photo opened from the folder page that Details opened: that viewer's list is the folder too. */
    @Test fun aMoveInAViewerAboveAFolderPageShowsTheNextItemThere() {
        openAboveTheFolderPage()
        pickFolder("move", HILLS)
        allow(1)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        waitFor("the next photo of the folder") { counters().last() == "1 of 2" }
        pressBack()
        waitFor("the folder page") { !exists("atlas-details-layer-photo") }
        pressBack()
        waitFor("the first viewer") { !exists("atlas-details-folder-album") }
        assertShown(1, "1 of 5")
        assertEquals("Details follows the file", "Pictures/ATLAS-Hills", path())
    }

    /** That viewer follows its folder, so it can come back above the open picker and hear of Back first. */
    @Test fun backStillClosesOnlyThePickerAfterTheFolderBelowChanged() {
        openAboveTheFolderPage()
        openPicker("move")
        library.change(2) { null }
        waitFor("the folder without the other photo") { counters().last() == "1 of 2" }
        frames(60)
        assertTrue(exists(PICKER))
        pressBack()
        waitFor("the photo again") { !exists(PICKER) }
        assertTrue("its viewer is still open", exists("atlas-details-layer-photo"))
        assertEquals(before - 2L, library.files)
    }

    /** Hidden is not a folder: the photo is found there, moves, and stays hidden. */
    @Test fun aHiddenPhotoMovesAndStaysHidden() {
        waitFor("Pictures") { tiles().size == 5 }
        openTile(2)
        compose.onNodeWithTag("atlas-viewer-more").performClick()
        waitFor("Hide") { exists("atlas-viewer-hide") }
        compose.onNodeWithTag("atlas-viewer-hide").performClick()
        waitFor("the photo after it") { shown() == 3L }
        assertFalse("hidden from the grid", back { tiles().any { it.endsWith("-2") } })
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        val row = hasTestTag("atlas-albums-hidden-row")
        waitFor("the Hidden row") {
            runCatching { compose.onNodeWithTag("atlas-collections-list").performScrollToNode(row) }.isSuccess }
        compose.onNode(row).performClick()
        waitFor("the hidden photo") { exists("atlas-hidden-tile") }
        openTile("atlas-hidden-tile")
        pickFolder("move", HILLS)
        allow(2)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        assertEquals(HILLS, library.files.getValue(2).folder)
        assertShown(2, "1 of 1")
        assertTrue("still in Hidden", back { exists("atlas-hidden-tile") })
    }

    private val before by lazy { library.files }

    private fun openAboveTheFolderPage() {
        waitFor("Pictures") { tiles().size == 5 }
        assertEquals(5, before.size)
        openTile(1)
        compose.onNodeWithTag("atlas-details-open-folder").performScrollTo().performClick()
        waitFor("the folder page") { exists("atlas-details-folder-album") }
        frames(30)
        openTile("atlas-grid-media-1-photo")
        waitFor("its own viewer") { exists("atlas-details-layer-photo") }
        frames(60)
    }

    private fun openInHarbour(id: Long) {
        waitFor("Pictures") { tiles().size == 5 }
        assertEquals(5, before.size)
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists("atlas-collections-landing") }
        val albums = hasTestTag("atlas-collections-category-albums")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(albums)
        compose.onNode(albums).performClick()
        val folder = hasTestTag("atlas-album-card") and hasText("ATLAS-Harbour", substring = true)
        waitFor("the folder's card") {
            runCatching { compose.onNodeWithTag("atlas-album-grid").performScrollToNode(folder) }.isSuccess }
        compose.onNode(folder).performClick()
        waitFor("the folder") { tiles().size == 3 }
        openTile(id)
    }

    private fun openTile(id: Long) = openTile("atlas-timeline-media-$id")

    private fun openTile(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput { click() }
        waitFor("the photo") { shown() != null && exists("atlas-viewer-more") }
        frames(60)
    }

    /** Add to album is in the slab under a photo; under a video it is in More. */
    private fun openSheet() {
        fun tap(tag: String) = compose.onAllNodes(hasTestTag(tag)).run { get(fetchSemanticsNodes().lastIndex) }.performClick()
        if (!exists("atlas-viewer-add-to-album")) tap("atlas-viewer-more")
        waitFor("Add to album") { exists("atlas-viewer-add-to-album") }
        tap("atlas-viewer-add-to-album")
        waitFor("the sheet") { exists("atlas-add-sheet-new-album") }
    }

    private fun openPicker(way: String) {
        openSheet()
        val row = hasTestTag("atlas-add-sheet-$way-to-folder")
        compose.onNode(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag("atlas-add-to-album-sheet"))).performScrollToNode(row)
        compose.onNode(row).performClick()
        waitFor("the folders") { exists(PICKER) && exists("atlas-album-picker-album-0") }
        assertFalse("the sheet is closed", exists("atlas-add-sheet-new-album"))
    }

    private fun choose(folder: String) = compose.onNode(hasTestTag("atlas-album-card") and
        hasText(folder.removePrefix("Pictures/").trim('/')) and hasAnyAncestor(hasTestTag(PICKER))).performClick()

    private fun pickFolder(way: String, folder: String) {
        openPicker(way)
        choose(folder)
    }

    private fun allow(id: Long) = answer(id, Activity.RESULT_OK)

    /** Answers Android's question, which must be about exactly the item with this [id]. */
    private fun answer(id: Long, result: Int, code: Int? = null) {
        if (code == null) waitFor("Android's question") { asks() }
        assertEquals("only the open item is asked about", listOf(id), library.asked.last())
        compose.runOnIdle {
            assertTrue(compose.activity.activityResultRegistry.dispatchResult(code ?: requestCode(), result, null))
        }
        waitFor("the end of it") { !operations().running }
    }

    private fun asks() = operations().consent != null && lastRequest()?.requestCode != null
    private fun requestCode() = checkNotNull(lastRequest()).requestCode
    private fun lastRequest() = shadowOf(compose.activity).lastIntentSenderRequest
    private fun operations() = ViewModelProvider(compose.activity)[BatchOperations::class.java]
    private fun gallery() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
    private fun inventory(): List<Long> = gallery().publishedInventory.value.items.map { it.id }

    private fun filesIn(folder: String) = library.files.values.filter { it.folder == folder }.map { it.name }

    private fun assertUntouched() {
        assertEquals(before, library.files)
        assertEquals("Android was not asked", emptyList<List<Long>>(), library.asked)
    }

    private fun assertShown(id: Long, position: String) {
        waitFor("item $id as $position") { shown() == id && counter() == position }
        assertFalse(exists(PICKER))
        frames(60)
        assertEquals("and it stays there", listOf(id, position), listOf(shown(), counter()))
    }

    /** The item the open viewer is on, by its MediaStore id. */
    private fun shown(): Long? = gallery().rotation.viewer?.focusedUri?.substringAfterLast('/')?.toLong()

    private fun counter() = counters().lastOrNull()
    private fun counters() = texts("atlas-photo-counter")
    private fun message() = texts("atlas-selection-result-text").lastOrNull()
    private fun path() = texts("atlas-details-value-Path").lastOrNull()
    private fun texts(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun <T> back(look: () -> T): T {
        pressBack()
        waitFor("the grid") { !exists("atlas-viewer") }
        frames(60)
        return look()
    }

    private fun tiles(): List<String> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.TestTag] }

    private fun exists(tag: String) = exists(hasTestTag(tag))
    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; on screen:\n" +
                compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE))
            frames(2)
        }
    }

    private companion object {
        const val HARBOUR = "Pictures/ATLAS-Harbour/"
        const val HILLS = "Pictures/ATLAS-Hills/"
        const val PICKER = "atlas-album-picker"
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
    }
}
