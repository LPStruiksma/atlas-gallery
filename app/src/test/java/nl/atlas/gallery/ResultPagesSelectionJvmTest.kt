package nl.atlas.gallery

import android.app.Activity
import android.content.ContentUris
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import nl.atlas.gallery.featurepersistence.PeopleBackupRow
import nl.atlas.gallery.featuresearch.visual.FindSimilarSession
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.InventedVisualIndex
import nl.atlas.gallery.testkit.keepPeople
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
 * SELECT-2 (#1187): search by face, Find similar and the page of an imported
 * person select as Photos does, in the real MainActivity. Before it, a long
 * press on any of them opened the photo or did nothing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class ResultPagesSelectionJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val pictures = List(16) {
        FakePicture("IMG_1187_$it.png", "Pictures/${if (it % 2 == 0) "ATLAS-Harbour" else "ATLAS-Hills"}/",
            1_790_000_000_000L - it * 1_000L, COLORS[it % COLORS.size])
    }
    private val library = FakeMediaLibrary(pictures)
    private val people = FakePeople()
    private val app = AppDriver(compose)

    /** Bea was kept from an earlier list, on photos 2, 5, 7, 8 and 11. */
    private val imported = object : ExternalResource() {
        override fun before() {
            PeopleRepository(RuntimeEnvironment.getApplication()).use { store ->
                store.keepPeople(BEA.map { id ->
                    val picture = pictures[id.toInt() - 1]
                    PeopleBackupRow(id.toLong(), 7, "Bea", "/storage/emulated/0/${picture.folder}${picture.name}")
                })
            }
        }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(imported).around(people).around(compose)

    // Search by face

    /** Ada is on photos 1, 2, 4, 6, 9 and 12; the search starts from photo 1. */
    private fun searchByFace() {
        app.waitFor("Pictures") { app.photos().size == 16 }
        app.waitFor("People follows the library") { people.ready }
        people.name("Ada", ADA.mapTo(HashSet()) { it.toInt() - 1 })
        people.readyForFaceSearch()
        openSearchTab()
        app.tap("atlas-search-by-face")
        app.tap("atlas-face-reference-0")
        app.tap("atlas-query-face-confirm")
        app.awaitStill("atlas-face-results-grid")
        assertEquals("one tile per photo of Ada", ADA.size, app.tiles(FACE).size)
    }

    @Test fun faceResultsSelectShareAndEndLikePhotos() {
        searchByFace()
        selectsLikePhotos(FACE, "atlas-face-results-grid", ADA.size)
        // Back once more leaves the results, not the app.
        app.back()
        app.waitFor("the Search tab") { app.exists("atlas-search-by-face") }
    }

    @Test fun faceResultsKeepTheSelectionThroughARotation() {
        searchByFace()
        keepsTheSelectionThroughARotation(FACE, "atlas-face-results-grid")
    }

    /** The page's own search narrows the list: "All" is what is on screen, not all that was found. */
    @Test fun allOnFilteredFaceResultsLeavesOutWhatTheFilterHides() {
        searchByFace()
        app.tap("atlas-search-expand")
        app.waitFor("its search field") { app.exists("atlas-scoped-search-field") }
        app.node("atlas-scoped-search-field").performTextInput("Hills")
        val hills = ADA.filter { it % 2 == 0L }
        app.waitFor("Ada in Hills") { app.tiles(FACE).size == hills.size }
        app.awaitStill("atlas-face-results-grid")
        app.hold(app.node("${FACE}0"))
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-all")
        app.awaitSelection("${hills.size} selected")
        assertEquals(hills.toSet(), app.sharedFromPill().mapTo(HashSet(), ContentUris::parseId))
    }

    /** #1196: Android moves two of the six and no more: the other four are still chosen, to try again. */
    @Test fun whatABatchCouldNotChangeStaysSelectedInTheResults() {
        searchByFace()
        app.hold(app.node("${FACE}0"))
        app.tap("atlas-selection-all")
        app.awaitSelection("${ADA.size} selected")
        app.tap("atlas-selection-trash")
        app.waitFor("Android's question") { library.requests.isNotEmpty() }
        library.trash(ADA[1], ADA[4])
        app.answerDialog(Activity.RESULT_OK)
        app.awaitSelection("${ADA.size - 2} selected")
        app.waitFor("the results without the two") { app.tiles(FACE).size == ADA.size - 2 }
        assertEquals("all that is left", app.tiles(FACE).keys, app.chosen(FACE))
        // The library may be read again before Atlas has checked with Android what became of the six.
        app.waitFor("and Atlas says so") { app.exists(hasText("4 couldn't be moved", substring = true)) }
    }

    // Find similar

    /** Photos 3, 5, 8 and 9 look like photo 1, best first; the index is invented. */
    private fun findSimilar() {
        app.waitFor("Pictures") { app.photos().size == 16 }
        app.waitFor("People follows the library") { people.ready }
        useInventedVisualIndex()
        openSearchTab()
        app.tap("atlas-search-find-similar")
        app.tap("atlas-face-reference-0")
        app.awaitStill("atlas-visual-search-grid")
        assertEquals("the photos like it", SIMILAR.size, app.tiles(HIT).size)
    }

    @Test fun similarResultsSelectShareAndEndLikePhotos() {
        findSimilar()
        val shared = selectsLikePhotos(HIT, "atlas-visual-search-grid", SIMILAR.size)
        assertEquals("the photos that were found, never the one searched with", SIMILAR.toSet(), shared)
        app.back()
        app.waitFor("the Search tab") { app.exists("atlas-search-by-face") }
    }

    @Test fun similarResultsKeepTheSelectionThroughARotation() {
        findSimilar()
        keepsTheSelectionThroughARotation(HIT, "atlas-visual-search-grid")
    }

    // The page of an imported person

    private fun openBea() {
        openSearchTab()
        app.node("atlas-search-field").performTextInput("Bea")
        app.tap("atlas-search-person-7")
        app.awaitPhotos("Bea's photos", BEA)
    }

    @Test fun anImportedPersonsPhotosSelectShareAndEndLikePhotos() {
        openBea()
        app.holdPhoto(5)
        app.awaitSelection("1 selected")
        app.tapPhoto(8)
        app.awaitSelection("2 selected")
        assertEquals(setOf(5L, 8L), app.chosen())
        app.tap("atlas-selection-all")
        app.awaitSelection("${BEA.size} selected")
        assertEquals(BEA, app.sharedFromPill().map(ContentUris::parseId))
        app.back()
        app.awaitSelection(null)
        assertTrue("still her page", app.exists("atlas-person-album-back"))
        assertEquals(BEA, app.photos())
    }

    /** #2266: her page turns with the phone as every other page does; before, it closed. */
    @Test fun anImportedPersonsPageTurnsWithItsWordsAndItsSelection() {
        openBea()
        app.tap("atlas-search-expand")
        app.waitFor("its field") { app.exists("atlas-scoped-search-field") }
        app.node("atlas-scoped-search-field").performTextInput("Hills")
        app.awaitPhotos("hers in Hills", listOf(2L, 8L))
        app.recreate()
        app.awaitPhotos("the same", listOf(2L, 8L))
        app.node("atlas-scoped-search-field").assertTextContains("Hills")
        app.node("atlas-scoped-search-field").performTextClearance()
        app.awaitPhotos("Bea's photos", BEA)
        app.holdPhoto(5)
        app.tapPhoto(8)
        app.awaitSelection("2 selected")
        app.recreate()
        app.awaitPhotos("Bea's photos", BEA)
        app.awaitSelection("2 selected")
        assertEquals(setOf(5L, 8L), app.chosen())
        // The row with her back button rests, greyed and unread, while photos are selected.
        app.back()
        app.awaitSelection(null)
        assertTrue("her page", app.exists("atlas-person-album-back"))
        assertEquals(BEA, app.photos())
    }

    /** What is chosen on her page belongs to it: the search under it starts with nothing chosen. */
    @Test fun aSelectionOnAnImportedPersonNeverMovesToTheSearchUnderIt() {
        openBea()
        app.holdPhoto(5)
        app.awaitSelection("1 selected")
        app.recreate()
        app.awaitSelection("1 selected")
        app.back()
        app.awaitSelection(null)
        assertTrue("still her page", app.exists("atlas-person-album-back"))
        app.back()
        app.waitFor("her page is closed") { !app.exists("atlas-person-album-back") }
        app.awaitPhotos("the search for Bea", BEA)
        app.awaitSelection(null)
        app.recreate()
        app.awaitPhotos("the search for Bea", BEA)
        assertFalse("a closed page stays closed", app.exists("atlas-person-album-back"))
        app.awaitSelection(null)
    }

    /** #181: a search by face inside her page turns with it, and leads back to it. */
    @Test fun aSearchInsideAnImportedPersonsPageTurnsWithThePhone() {
        app.waitFor("Pictures") { app.photos().size == 16 }
        app.waitFor("People follows the library") { people.ready }
        people.name("Ada", ADA.mapTo(HashSet()) { it.toInt() - 1 })
        people.readyForFaceSearch()
        openBea()
        app.tap("atlas-search-expand")
        app.tap("atlas-bottom-search-faces")
        app.waitFor("the choice, inside her page") { app.exists(hasText("Bea\u2019s photos, ${BEA.size} photos")) }
        app.recreate()
        app.waitFor("the choice, turned") { app.exists(hasText("Bea\u2019s photos, ${BEA.size} photos")) }
        app.tap("atlas-search-inside-person-0")
        app.tap("atlas-search-inside-find")
        val both = BEA.filter { it in ADA }.size
        app.waitFor("the photos of both") { app.tiles(INSIDE).size == both }
        app.recreate()
        app.waitFor("the photos of both, turned") { app.tiles(INSIDE).size == both }
        app.back()
        app.waitFor("the choice") { app.exists("atlas-search-inside-find") }
        app.back()
        app.awaitPhotos("Bea's photos", BEA)
        assertTrue("her page", app.exists("atlas-person-album-back"))
    }

    // TalkBack

    /** A finger's hold belongs to the whole grid; TalkBack asks the photo itself. */
    @Test fun talkBackStartsAndExtendsASelectionOnAResult() {
        searchByFace()
        app.node("${FACE}1").performSemanticsAction(SemanticsActions.OnLongClick)
        app.awaitSelection("1 selected")
        assertEquals(setOf(1), app.chosen(FACE))
        app.node("${FACE}2").performSemanticsAction(SemanticsActions.OnClick)
        app.awaitSelection("2 selected")
        // The page's own controls are one disabled item meanwhile, and its Back is not offered.
        assertFalse(app.exists("atlas-search-expand"))
        assertFalse(app.exists("atlas-face-search-back"))
    }

    // Frames

    /** The page of a person People found itself, which selected already (#1747): the bar to match. */
    @Test fun scannedPersonFrames() {
        app.waitFor("Pictures") { app.photos().size == 16 }
        app.waitFor("People follows the library") { people.ready }
        people.name("Ada", ADA.mapTo(HashSet()) { it.toInt() - 1 })
        app.openCollection("people", "atlas-people-home")
        app.tap("atlas-native-person-album")
        app.awaitPhotos("Ada's photos", ADA)
        app.holdPhoto(2)
        app.tapPhoto(4)
        app.awaitSelection("2 selected")
        app.framesInEveryLook("select-1187-scanned-person-two") {
            app.awaitPhotos("Ada's photos", ADA)
            app.awaitSelection("2 selected")
        }
    }

    @Test fun faceFrames() {
        searchByFace()
        app.hold(app.node("${FACE}1"))
        app.awaitSelection("1 selected")
        app.framesInEveryLook("select-1187-face-one") { ready("atlas-face-results-grid", "1 selected") }
        app.tap("atlas-selection-all")
        app.framesInEveryLook("select-1187-face-all") { ready("atlas-face-results-grid", "${ADA.size} selected") }
    }

    @Test fun similarFrames() {
        findSimilar()
        app.hold(app.node("${HIT}1"))
        app.node("${HIT}2").performClick()
        app.awaitSelection("2 selected")
        app.framesInEveryLook("select-1187-similar-two") { ready("atlas-visual-search-grid", "2 selected") }
    }

    @Test fun personFrames() {
        openBea()
        app.holdPhoto(5)
        app.tapPhoto(8)
        app.awaitSelection("2 selected")
        app.framesInEveryLook("select-1187-imported-person-two") {
            app.awaitPhotos("Bea's photos", BEA)
            app.awaitSelection("2 selected")
        }
    }

    // What every result page does

    /** Hold, tap, drag, All, Share and Back on a page with [count] tiles; gives the photos All shared. */
    private fun selectsLikePhotos(tile: String, grid: String, count: Int): Set<Long> {
        app.hold(app.node("${tile}1"))
        app.awaitSelection("1 selected")
        assertFalse("the photo did not open", app.exists("atlas-viewer"))
        assertEquals(setOf(1), app.chosen(tile))
        app.node("${tile}2").performClick()
        app.awaitSelection("2 selected")
        assertEquals(setOf(1, 2), app.chosen(tile))
        app.back()
        app.awaitSelection(null)
        assertEquals("the results stay", count, app.tiles(tile).size)
        app.awaitStill(grid)
        app.dragOver(grid, listOf(0, 1, 2).map { app.node("$tile$it") })
        app.awaitSelection("3 selected")
        assertEquals(setOf(0, 1, 2), app.chosen(tile))
        app.tap("atlas-selection-all")
        app.awaitSelection("$count selected")
        val shared = app.sharedFromPill().mapTo(HashSet(), ContentUris::parseId)
        assertEquals("every result, once", count, shared.size)
        app.back()
        app.awaitSelection(null)
        return shared
    }

    private fun keepsTheSelectionThroughARotation(tile: String, grid: String) {
        app.hold(app.node("${tile}1"))
        app.node("${tile}2").performClick()
        app.awaitSelection("2 selected")
        app.recreate()
        app.awaitStill(grid)
        app.awaitSelection("2 selected")
        assertEquals(setOf(1, 2), app.chosen(tile))
        app.node("${tile}0").performClick()
        app.awaitSelection("3 selected")
    }

    private fun ready(grid: String, title: String) {
        app.awaitStill(grid)
        app.awaitSelection(title)
    }

    private fun openSearchTab() {
        app.waitFor("Pictures") { app.photos().size == 16 }
        app.tap("atlas-nav-search")
        app.tap("atlas-search-scope-library")
        app.waitFor("the search field") { app.exists("atlas-search-field") }
    }

    /**
     * Find similar over an invented index. The page, the session and the photo access are the app's
     * own; only the model and its stored vectors are not. The app keeps the session through a
     * rotation, so putting it in place and rebuilding the page is enough.
     */
    private fun useInventedVisualIndex() {
        compose.runOnUiThread {
            val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
            val kept = checkNotNull(vm.rotation.results)
            val photos = vm.publishedInventory.value.displayItems(
                readGalleryMediaGrant(RuntimeEnvironment.getApplication()))
            vm.rotation.results = RetainedSearch(kept.host, kept.facePort, kept.face,
                FindSimilarSession(InventedVisualIndex(kept.facePort, photos, SIMILAR),
                    records = { uris -> photos.filter { it.uri in uris }.associateBy { it.uri } }))
        }
        app.recreate()
        app.waitFor("Pictures") { app.photos().size == 16 }
    }

    private companion object {
        val ADA = listOf(1L, 2L, 4L, 6L, 9L, 12L)
        val BEA = listOf(2L, 5L, 7L, 8L, 11L)
        val SIMILAR = listOf(3L, 5L, 8L, 9L)
        const val FACE = "atlas-face-result-"
        const val HIT = "atlas-visual-hit-"
        const val INSIDE = "atlas-search-inside-result-"
        val COLORS = listOf(0xFF2F7F86, 0xFFB5533C, 0xFFE0A84B, 0xFF4F6D3A, 0xFF6B5B95, 0xFF88B0C9, 0xFF9C6B4E)
            .map { it.toInt() }
    }
}
