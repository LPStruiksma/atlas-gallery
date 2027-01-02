package nl.atlas.gallery

import android.Manifest
import android.app.Activity
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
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
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featurecollections.COLLECTION_ROUTE_VOLUME
import nl.atlas.gallery.featurecollections.LivingRule
import nl.atlas.gallery.featurecollections.LivingRuleFolder
import nl.atlas.gallery.featurecollections.collectionRoutePath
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

    /** The picker is gone at the first tap: a quick second one must not press what stands below it. */
    @Test fun theSecondTapOfADoubleTapPressesNothingInTheViewer() {
        openInHarbour(2)
        val more = compose.onNodeWithTag(MORE).fetchSemanticsNode().boundsInRoot.center
        openPicker("copy")
        val folder = compose.onNode(folderCard(HILLS)).fetchSemanticsNode().boundsInRoot.center
        compose.onAllNodes(isRoot())[0].performTouchInput {
            click(folder)
            advanceEventTime(120)
            click(more)
        }
        waitFor("the result") { message() == "Copied 1 item to ATLAS-Hills" }
        assertFalse("More opened by itself", exists(MORE_MENU))
        assertShown(2, "2 of 3")
        compose.onNodeWithTag(MORE).performClick()
        waitFor("the menu, at a tap of its own") { exists(MORE_MENU) }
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

    /** Storage lists go by date or kind, whatever the folder: they keep the item. */
    @Test fun aListOfAYearKeepsTheMovedPhoto() {
        openStorageList("2026")
        openTile(2)
        // Largest first, as every list of Storage: the made files grow with their id.
        assertShown(2, "4 of 5")
        pickFolder("move", HILLS)
        allow(2)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        assertShown(2, "4 of 5")
    }

    @Test fun theListOfVideosKeepsTheMovedVideo() {
        openStorageList("Videos")
        openTile(3)
        pickFolder("move", HILLS)
        allow(3)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        assertShown(3, "1 of 1")
    }

    /** Search, Screenshots goes by the folder: it lets go of a screenshot that left it. */
    @Test fun aScreenshotMovedAwayLeavesTheListOfScreenshots() {
        waitFor("Pictures") { tiles().size == 5 }
        library.add(FakePicture("Screenshot_a.png", SHOTS, 1_790_000_200_000L))
        library.add(FakePicture("Screenshot_b.png", SHOTS, 1_790_000_100_000L))
        waitFor("both") { inventory().containsAll(listOf(6L, 7L)) }
        compose.runOnIdle { NavFlags(gallery()).tab.value = 3 }
        waitFor("the shortcut") { exists("atlas-search-start-SCREENSHOTS") }
        compose.onNodeWithTag("atlas-search-start-SCREENSHOTS").performClick()
        waitFor("two results") { results().size == 2 }
        frames(60)
        openTile(results().first { it.contains("-6") })
        pickFolder("move", HILLS)
        allow(6)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        assertShown(7, "1 of 1")
    }

    /** A living album with a folder in its rule lets go of the item too. */
    @Test fun aPhotoMovedAwayLeavesALivingAlbumOfItsFolder() {
        waitFor("Pictures") { tiles().size == 5 }
        val album = checkNotNull(runBlocking { gallery().collections.edit { ledger -> ledger.createLiving("Boats", LivingRule(
            folders = listOf(LivingRuleFolder(HARBOUR, MediaStore.VOLUME_EXTERNAL_PRIMARY))), 1L) } })
        compose.runOnIdle {
            NavFlags(gallery()).albumVolume.value = COLLECTION_ROUTE_VOLUME
            NavFlags(gallery()).album.value = collectionRoutePath(album.uid)
        }
        waitFor("the album") { tiles().size == 3 }
        openTile(1)
        pickFolder("move", HILLS)
        allow(1)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        assertShown(2, "1 of 2")
    }

    /** Favourites leaves hidden folders out, as Pictures does: so does the photo open from it. */
    @Test fun aFavouriteMovedToAHiddenFolderLeavesThePageOfFavourites() {
        withTwoFavouritesAndHillsHidden()
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("the row of Favourites") { exists("atlas-collections-favourites") }
        compose.onNodeWithTag("atlas-collections-favourites").performClick()
        waitFor("the favourites") { tiles().size == 2 }
        frames(60)
        openTile(1)
        // To a folder that is not hidden it stays a favourite there.
        pickFolder("move", MUSEUM)
        allow(1)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Museum" }
        assertShown(1, "1 of 2")
        pickFolder("move", HILLS)
        allow(1)
        waitFor("the second result") { message() == "Moved 1 item to ATLAS-Hills" }
        assertShown(2, "1 of 1")
    }

    @Test fun aFavouriteMovedToAHiddenFolderLeavesTheSearchForFavourites() {
        withTwoFavouritesAndHillsHidden()
        compose.runOnIdle { NavFlags(gallery()).tab.value = 3 }
        waitFor("the shortcut") { exists("atlas-search-start-FAVOURITES") }
        compose.onNodeWithTag("atlas-search-start-FAVOURITES").performClick()
        waitFor("two results") { results().size == 2 }
        frames(60)
        openTile(results().first { it.contains("-1") })
        pickFolder("move", HILLS)
        allow(1)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        assertShown(2, "1 of 1")
    }

    /** Moved, renamed by another app, then moved to a folder that has the old name: only that name is its own. */
    @Test fun aNewNameSurvivesTheNextMove() {
        waitFor("Pictures") { tiles().size == 5 }
        library.add(FakePicture("IMG_1966_2.png", MUSEUM, 1_789_000_000_000L))
        waitFor("the sixth") { tiles().size == 6 }
        openTile(2)
        pickFolder("move", HILLS)
        allow(2)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        library.change(2) { it.copy(name = "Boat.png") }
        waitFor("Details has the new name") { name() == "Boat.png" }
        pickFolder("move", MUSEUM)
        allow(2)
        waitFor("the second result") { message() == "Moved 1 item to ATLAS-Museum" }
        assertEquals("Boat.png", library.files.getValue(2).name)
    }

    /** A copy of a hidden photo is a new file: both the choice and the result say that it is not hidden. */
    @Test fun aCopyOfAHiddenPhotoSaysThatItIsNotHidden() {
        waitFor("Pictures") { tiles().size == 5 }
        openTile(1)
        assertEquals("Makes a second file", openPicker("copy"))
        pressBack()
        back { }
        openHidden(2)
        assertEquals("Makes a second file that is not hidden", openPicker("copy"))
        choose(HILLS)
        waitFor("the result") { message() == "Copied 1 item to ATLAS-Hills. The copy is not hidden." }
        assertShown(2, "1 of 1")
        assertEquals("the original stays", HARBOUR, library.files.getValue(2).folder)
    }

    /** Hidden is not a folder: the photo is found there, moves, and stays hidden. */
    @Test fun aHiddenPhotoMovesAndStaysHidden() {
        openHidden(2)
        pickFolder("move", HILLS)
        allow(2)
        waitFor("the result") { message() == "Moved 1 item to ATLAS-Hills" }
        assertEquals(HILLS, library.files.getValue(2).folder)
        assertShown(2, "1 of 1")
        assertTrue("still in Hidden", back { exists("atlas-hidden-tile") })
    }

    private val before by lazy { library.files }

    /** Hides the photo in its viewer and opens it again in Hidden. */
    private fun openHidden(id: Long) {
        waitFor("Pictures") { tiles().size == 5 }
        openTile(id)
        compose.onNodeWithTag("atlas-viewer-more").performClick()
        waitFor("Hide") { exists("atlas-viewer-hide") }
        compose.onNodeWithTag("atlas-viewer-hide").performClick()
        waitFor("the photo after it") { shown() == id + 1 }
        assertFalse("hidden from the grid", back { tiles().any { it.endsWith("-$id") } })
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        val row = hasTestTag("atlas-albums-hidden-row")
        // Found and opened in one go: rows that come in above it push it off the screen again.
        waitFor("the Hidden row") {
            runCatching { compose.onNodeWithTag("atlas-collections-list").performScrollToNode(row) }
            val open = compose.onAllNodes(row).fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsActions.OnClick)?.action
            open != null && compose.runOnUiThread(open)
        }
        waitFor("the hidden photo") { exists("atlas-hidden-tile") }
        openTile("atlas-hidden-tile")
    }

    private fun withTwoFavouritesAndHillsHidden() {
        waitFor("Pictures") { tiles().size == 5 }
        library.setFavourite(setOf(1L, 2L), true)
        library.add(FakePicture("IMG_1966_6.png", MUSEUM, 1_789_000_000_000L))
        waitFor("the sixth") { tiles().size == 6 }
        HiddenAlbums.write(HiddenAlbums.preferences(compose.activity),
            setOf(AlbumBucketKey(MediaStore.VOLUME_EXTERNAL_PRIMARY, HILLS)))
        compose.activityRule.scenario.recreate()
        waitFor("Pictures without Hills") { tiles().size == 4 }
        frames(30)
    }

    /** Storage, a row of it: the list it opens. */
    private fun openStorageList(row: String) {
        waitFor("Pictures") { tiles().size == 5 }
        compose.runOnIdle {
            NavFlags(gallery()).tab.value = 1
            NavFlags(gallery()).collectionsLandingOpen.value = true
            NavFlags(gallery()).cleanUpOpen.value = true
            NavFlags(gallery()).insightsOpen.value = true
        }
        val node = hasTestTag("atlas-insights-row") and hasContentDescription("$row,", substring = true)
        waitFor("the row") { runCatching {
            compose.onNodeWithTag("atlas-insights-list").performScrollToNode(node) }.isSuccess }
        compose.onNode(node).performClick()
        waitFor("its list") { !exists("atlas-insights-list") && tiles().isNotEmpty() }
        frames(60)
    }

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

    /** Add to album is a button of its own, in the sheet below a photo and on the slab below a video. */
    private fun openSheet() {
        fun tap(tag: String) = compose.onAllNodes(hasTestTag(tag)).run { get(fetchSemanticsNodes().lastIndex) }.performClick()
        waitFor("Add to album") { exists("atlas-viewer-add-to-album") && !exists("atlas-viewer-late-tap") }
        tap("atlas-viewer-add-to-album")
        waitFor("the sheet") { exists("atlas-add-sheet-new-album") }
    }

    /** Gives the second line of the row it was opened with. */
    private fun openPicker(way: String): String {
        openSheet()
        val row = hasTestTag("atlas-add-sheet-$way-to-folder")
        compose.onNode(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag("atlas-add-to-album-sheet"))).performScrollToNode(row)
        val note = compose.onNode(row).fetchSemanticsNode().config[SemanticsProperties.Text].last().text
        compose.onNode(row).performClick()
        waitFor("the folders") { exists(PICKER) && exists("atlas-album-picker-album-0") }
        assertFalse("the sheet is closed", exists("atlas-add-sheet-new-album"))
        return note
    }

    private fun folderCard(folder: String) = hasTestTag("atlas-album-card") and
        hasText(folder.removePrefix("Pictures/").trim('/')) and hasAnyAncestor(hasTestTag(PICKER))

    private fun choose(folder: String) = compose.onNode(folderCard(folder)).performClick()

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
    private fun name() = texts("atlas-details-value-Name").lastOrNull()
    /** The tiles of a search, by tag. */
    private fun results() = compose.onAllNodes(SemanticsMatcher("a tile") {
        it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().contains("-media-") }, useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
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
        const val MUSEUM = "Pictures/ATLAS-Museum/"
        const val SHOTS = "Pictures/Screenshots/"
        const val PICKER = "atlas-album-picker"
        const val MORE = "atlas-viewer-more"
        const val MORE_MENU = "atlas-viewer-more-menu"
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
    }
}
