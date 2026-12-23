package nl.atlas.gallery

import android.app.Activity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.visual.FindSimilarSession
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeChangeRequest
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.InventedVisualIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * KEEP-2 (#2266): a search survives what the user does with its results, in the real MainActivity.
 * Before it, favouriting one result, or a photo coming in, emptied the Search tab and closed the face
 * and similar results: each of them made Android's library a new one. Only another photo access may.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SearchLibraryChangeJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first, ids from 1: every third photo is in Hills, the others in Harbour. */
    private val library = FakeMediaLibrary(List(SIZE) { picture(it, if (it % 3 == 2) HILLS else HARBOUR) })
    private val people = FakePeople()
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(compose)

    private val harbour = (1L..SIZE).filter { it % 3 != 0L }

    private fun picture(step: Int, folder: String) = FakePicture("IMG_2266_$step.png", "Pictures/$folder/",
        1_790_000_000_000L - step * 1_000L, COLORS[Math.floorMod(step, COLORS.size)])

    // The Search tab

    /** Harbour's photos, only the photos, from the middle of the list. */
    private fun search(at: Int = 16) {
        openSearchTab()
        app.node("atlas-search-field").performTextInput("Harbour")
        app.node("atlas-search-field").performImeAction()
        app.waitFor("the results") { app.photos().take(8) == harbour.take(8) }
        putTheSceneCardAway()
        app.tap("atlas-search-kind-PHOTOS")
        app.waitFor("the filter") { selected("atlas-search-kind-PHOTOS") }
        app.waitFor("the results") { app.photos().take(8) == harbour.take(8) }
        if (at > 0) app.node(GRID).performScrollToIndex(at)
        app.awaitStill(GRID)
        val top = app.photos().first()
        assertTrue("the middle of the list, but photo $top is the first on screen", at == 0 || top > harbour.first())
    }

    private var sceneCardAway = false

    /** The Search key asks for the language file once. Its card leaves the results hardly any room; "Not now" holds. */
    private fun putTheSceneCardAway() {
        if (sceneCardAway) return
        app.waitFor("the scene card") { app.exists(SCENE_CARD) }
        assertTrue("the photos under it keep their size", app.exists(FOUR_COLUMNS))
        compose.onNode(hasText("Not now")).performClick()
        app.waitFor("the results alone") { !app.exists(SCENE_CARD) }
        sceneCardAway = true
    }

    private fun selected(tag: String) = app.exists(SemanticsMatcher("$tag, selected") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag).orEmpty() == tag &&
            node.config.getOrNull(SemanticsProperties.Selected) == true })

    private fun assertTheSameSearch() {
        app.node("atlas-search-field").assertTextContains("Harbour")
        app.node("atlas-search-kind-PHOTOS").assertIsSelected()
        assertFalse("the scene card stays away", app.exists(SCENE_CARD))
        assertTrue("four columns, as on every page", app.exists(FOUR_COLUMNS))
    }

    /** A photo in view that no change below touches, and where it is: it may not move for a frame. */
    private fun anchor(): Pair<Long, Offset> {
        val top = app.node(GRID).fetchSemanticsNode().boundsInRoot.top
        return app.places().filterValues { it.y >= top }.entries.sortedWith(compareBy({ it.value.y }, { it.value.x }))
            .first().toPair()
    }

    /**
     * [change] makes the library another one. In every frame until the app shows it, and a while after,
     * the results are on screen with [still] at its place; [inItsRow] when a new photo before it takes
     * a place of its own.
     */
    private fun whileTheLibraryChanges(
        still: Pair<Long, Offset>? = null, inItsRow: Boolean = false, change: () -> Unit
    ) {
        val before = published()
        change()
        fun check() {
            val places = app.places()
            assertTrue("the results never leave the screen; on screen:\n${app.screen()}", places.isNotEmpty())
            if (still != null) assertEquals("photo ${still.first} stays where it is", still.second,
                places[still.first]?.let { if (inItsRow) it.copy(x = still.second.x) else it })
        }
        app.waitFor("the changed library") { check(); published() > before }
        app.waitFor("People follows it") { check(); people.ready }
        repeat(40) { app.frames(1); check() }
    }

    private fun published(): Long = viewModel().publishedInventory.value.epoch
    private fun viewModel(): GalleryViewModel {
        lateinit var vm: GalleryViewModel
        compose.runOnUiThread { vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java] }
        return vm
    }
    private fun record(id: Long) = viewModel().publishedInventory.value.items.single { it.id == id }

    /** Android's dialog, allowed: MediaStore has changed by the time the app hears of it. */
    private fun allowInAndroid() {
        library.allow()
        app.answerDialog(Activity.RESULT_OK)
    }

    @Test fun aFavouriteLeavesTheSearchExactlyAsItIs() {
        search()
        val (still, place) = anchor()
        val chosen = app.photos()[2]
        app.holdPhoto(chosen)
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-more")
        app.tap("atlas-selection-more-favourite")
        app.waitFor("Android's dialog") { library.requests.isNotEmpty() }
        val shown = app.photos()
        whileTheLibraryChanges(still to place) { allowInAndroid() }
        assertEquals(listOf(FakeChangeRequest("create_favorite_request", listOf(chosen))), library.requests)
        assertTrue("it is a favourite now", record(chosen).isFavorite)
        app.waitFor("the selection ended") { app.selectionTitle() == null }
        assertEquals("the same photos", shown, app.photos())
        assertTheSameSearch()
        app.recreate()
        app.waitFor("the results") { app.photos().isNotEmpty() }
        assertTheSameSearch()
    }

    @Test fun aTrashedResultLeavesAndTheOthersStay() {
        search()
        val still = anchor()
        val chosen = app.photos()[2]
        app.holdPhoto(chosen)
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-trash")
        app.waitFor("Android's dialog") { library.requests.isNotEmpty() }
        whileTheLibraryChanges(still) { allowInAndroid() }
        app.waitFor("it left the results") { chosen !in app.photos() && app.photos().isNotEmpty() }
        assertEquals("only that one", harbour.filter { it != chosen && it >= still.first }.take(8),
            app.photos().filter { it >= still.first }.take(8))
        assertTheSameSearch()
        // Restored in Android's own trash: back at its place.
        whileTheLibraryChanges(still) { library.trash(chosen, trashed = false) }
        app.waitFor("it is back") { chosen in app.photos() }
        assertTheSameSearch()
    }

    /** What is still there stays chosen when another app trashes one of the chosen photos. */
    @Test fun aSelectionKeepsThePhotosThatAreStillThere() {
        search()
        val still = anchor()
        val (gone, first, second) = app.photos().drop(1).take(3)
        app.holdPhoto(gone)
        app.tapPhoto(first)
        app.tapPhoto(second)
        app.awaitSelection("3 selected")
        whileTheLibraryChanges(still) { library.trash(gone) }
        app.awaitSelection("2 selected")
        assertEquals(setOf(first, second), app.chosen())
        app.back()
        app.awaitSelection(null)
        assertTheSameSearch()
    }

    /** Into Hills, where the words no longer find it. */
    @Test fun aMovedResultLeavesTheSearchThatNoLongerFindsIt() {
        search()
        val still = anchor()
        val chosen = app.photos()[2]
        app.holdPhoto(chosen)
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-more")
        app.tap("atlas-selection-move-to-album")
        pickFolder(HILLS)
        app.waitFor("Android's dialog") { library.requests.isNotEmpty() }
        whileTheLibraryChanges(still) { app.answerDialog(Activity.RESULT_OK) }
        app.waitFor("it moved") { record(chosen).relativePath == "Pictures/$HILLS/" }
        app.waitFor("it left the results") { chosen !in app.photos() }
        assertTheSameSearch()
        app.recreate()
        app.waitFor("the results") { app.photos().isNotEmpty() && chosen !in app.photos() }
        assertTheSameSearch()
    }

    @Test fun aNewPhotoComesInWithoutMovingTheResultsInView() {
        search()
        val still = anchor()
        whileTheLibraryChanges(still, inItsRow = true) { library.add(picture(-1, HARBOUR)) }
        assertTheSameSearch()
        app.node(GRID).performScrollToIndex(0)
        app.waitFor("the new photo is the first result") { app.photos().first() == SIZE + 1L }
        assertEquals(listOf(SIZE + 1L) + harbour.take(7), app.photos().take(8))
    }

    @Test fun aNewPhotoIsThereAtTheTopOfTheResults() {
        search(at = 0)
        whileTheLibraryChanges { library.add(picture(-1, HARBOUR)) }
        app.waitFor("the new photo") { app.photos().first() == SIZE + 1L }
        assertTheSameSearch()
        app.tapPhoto(SIZE + 1L)
        app.waitFor("it opens") { app.exists("atlas-viewer") }
        app.back()
        app.waitFor("the results") { app.photos().firstOrNull() == SIZE + 1L }
        assertTheSameSearch()
    }

    @Test fun hidingAResultKeepsTheSearchAndUndoBringsItBack() {
        search()
        val still = anchor()
        val chosen = app.photos()[2]
        app.holdPhoto(chosen)
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-more")
        app.tap("atlas-selection-hide")
        app.waitFor("it left the results") { app.photos().isNotEmpty() && chosen !in app.photos() }
        assertEquals("the others stay where they are", still.second, app.places()[still.first])
        assertTheSameSearch()
        compose.onNode(hasText("Undo")).performClick()
        app.waitFor("it is back") { chosen in app.photos() }
        assertTheSameSearch()
    }

    /** The person filter depends on People, which follows each library a moment later. */
    @Test fun aPersonFilterHoldsWhilePeopleFollowsTheChangedLibrary() {
        app.waitFor("People follows the library") { people.ready }
        val ada = listOf(1L, 2L, 4L, 5L, 7L, 9L)
        people.name("Ada", ada.mapTo(HashSet()) { it.toInt() - 1 })
        openSearchTab()
        app.node("atlas-search-field").performTextInput("Ada")
        app.tap("atlas-search-person-suggestion")
        app.awaitPhotos("Ada's photos", ada)
        val before = published()
        people.hold()
        library.trash(4)
        app.waitFor("the changed library reaches People") {
            assertTrue("Ada's photos stay; on screen:\n${app.screen()}", app.photos().isNotEmpty())
            published() > before && people.reached
        }
        repeat(60) { app.frames(1); assertTrue(app.photos().isNotEmpty() && 4L !in app.photos().drop(ada.size)) }
        people.follow()
        app.awaitPhotos("Ada's photos without the trashed one", ada - 4L)
        assertTrue("still her chip", app.exists("atlas-search-person-chip"))
    }

    // Only another photo access ends a search

    @Test fun anotherPhotoAccessClearsTheSearchAndSaysSo() {
        search()
        app.leaveAndReturn { library.access(images = false, videos = false, selected = true) }
        app.waitFor("the message") { app.exists(hasText(CLEARED)) }
        app.waitFor("an empty search") { app.exists("atlas-search-field") }
        assertFalse("no words left", app.exists(hasText("Harbour")))
        assertFalse("no result left", app.photos().isNotEmpty())
        app.frame("keep-2266-access-changed-light")
    }

    @Test fun accessTakenAwayLeavesNothingAndGivenBackStartsEmpty() {
        search()
        app.leaveAndReturn { library.access(images = false, videos = false, selected = false) }
        app.waitFor("no photos") { app.photos().isEmpty() }
        assertFalse("no words left", app.exists(hasText("Harbour")))
        app.leaveAndReturn { library.access(images = true, videos = true, selected = true) }
        app.waitFor("the library") { viewModel().publishedInventory.value.items.size == SIZE }
        app.frames(20)
        assertFalse("the words do not come back", app.exists(hasText("Harbour")))
    }

    /** Nothing was searched, so there is nothing to say. */
    @Test fun anotherPhotoAccessSaysNothingWithoutASearch() {
        openSearchTab()
        app.leaveAndReturn { library.access(images = false, videos = false, selected = true) }
        app.waitFor("the Search tab") { app.exists("atlas-search-field") }
        repeat(30) { app.frames(1); assertFalse(app.exists(hasText(CLEARED))) }
    }

    @Test fun framesOfTheMessage() {
        for (look in AppDriver.Look.entries) {
            library.access(images = true, videos = true, selected = true)
            app.recreate(look::apply)
            app.waitFor("the library") { viewModel().publishedInventory.value.items.size == SIZE }
            openSearchTab()
            app.node("atlas-search-field").performTextInput("Harbour")
            app.waitFor("the results") { app.photos().take(8) == harbour.take(8) }
            app.leaveAndReturn { library.access(images = false, videos = false, selected = true) }
            app.waitFor("the message") { app.exists(hasText(CLEARED)) }
            app.frame("keep-2266-access-changed-${look.label}")
        }
    }

    // Search by face and Find similar

    private fun nameAda() {
        app.waitFor("People follows the library") { people.ready }
        people.name("Ada", ADA.mapTo(HashSet()) { it.toInt() - 1 })
        people.readyForFaceSearch()
    }

    private fun searchByFace() {
        nameAda()
        openSearchTab()
        app.tap("atlas-search-by-face")
        app.tap("atlas-face-reference-0")
        app.tap("atlas-query-face-confirm")
        app.awaitStill("atlas-face-results-grid")
        assertEquals("one tile per photo of Ada", ADA.toSet(), shownBy(FACE).toSet())
    }

    private fun inventSimilar() {
        app.waitFor("People follows the library") { people.ready }
        compose.runOnUiThread {
            val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
            val kept = checkNotNull(vm.rotation.results)
            vm.rotation.results = RetainedSearch(kept.host, kept.facePort, kept.face, FindSimilarSession(
                InventedVisualIndex(kept.facePort, vm.publishedInventory.value.items, SIMILAR),
                vm::searchRows, library = vm::searchedLibrary))
        }
        app.recreate()
    }

    private fun findSimilar() {
        inventSimilar()
        openSearchTab()
        app.tap("atlas-search-find-similar")
        app.tap("atlas-face-reference-0")
        app.awaitStill("atlas-visual-search-grid")
        assertEquals("the photos like it", SIMILAR.toSet(), shownBy(HIT).toSet())
    }

    @Test fun faceResultsFollowTheLibrary() {
        searchByFace()
        followsTheLibrary(FACE) { viewModel().rotation.results!!.face.revalidate() }
    }

    @Test fun similarResultsFollowTheLibrary() {
        findSimilar()
        followsTheLibrary(HIT) { viewModel().rotation.results!!.similar.revalidate() }
    }

    /** The same with another order than their own (#177): it stays, and every photo has its place in it. */
    @Test fun sortedFaceResultsFollowTheLibrary() {
        searchByFace()
        largestFirst(FACE)
        followsTheLibrary(FACE) { viewModel().rotation.results!!.face.revalidate() }
    }

    @Test fun sortedSimilarResultsFollowTheLibrary() {
        findSimilar()
        largestFirst(HIT)
        followsTheLibrary(HIT) { viewModel().rotation.results!!.similar.revalidate() }
    }

    /** FIND-2 (#181): results inside one album are the same results, and follow the same way. */
    @Test fun faceResultsInsideAnAlbumFollowTheLibrary() {
        nameAda()
        insideHarbour("faces")
        app.tap("atlas-search-inside-person-0")
        app.tap("atlas-search-inside-find")
        app.awaitStill("atlas-search-inside-grid")
        assertEquals("Ada's photos in Harbour", ADA.filter { it in harbour }.toSet(), shownBy(INSIDE).toSet())
        followsTheLibrary(INSIDE) { viewModel().rotation.results!!.face.revalidate() }
    }

    @Test fun similarResultsInsideAnAlbumFollowTheLibraryInAnotherOrder() {
        inventSimilar()
        insideHarbour("picture")
        app.tap("atlas-search-inside-photo-0")
        app.tap("atlas-search-inside-find")
        app.awaitStill("atlas-search-inside-grid")
        assertEquals("the photos like it in Harbour", SIMILAR.filter { it in harbour }, shownBy(INSIDE))
        largestFirst(INSIDE)
        followsTheLibrary(INSIDE) { viewModel().rotation.results!!.similar.revalidate() }
    }

    private fun insideHarbour(entry: String) {
        app.openCollection("albums", "atlas-album-card")
        pickFolder(HARBOUR)
        app.waitFor("the folder") { app.photos().take(4) == harbour.take(4) }
        app.tap("atlas-search-expand")
        app.tap("atlas-bottom-search-$entry")
        app.waitFor("the choice") { app.exists("atlas-search-inside-photo-0") }
    }

    /** The invented photos grow with their number. */
    private fun largestFirst(tile: String) {
        val found = shownBy(tile)
        assertTrue("another order than their own", found != found.sortedDescending())
        app.tap("atlas-photos-sort")
        app.tap("atlas-media-sort-size")
        order = "Sort: Size, largest first"
        app.waitFor(order) { app.exists(hasContentDescription(order)) && shownBy(tile) == found.sortedDescending() }
    }

    private var order = "Sort: Relevance"

    /** Open results through the user's own actions and somebody else's, until the photo access changes. */
    private fun followsTheLibrary(tile: String, holds: () -> Boolean) {
        // Best first; which of two equally good ones is first is the search's own business.
        val found = shownBy(tile)
        fun change(what: String, left: List<Long>, act: () -> Unit) {
            val before = published()
            act()
            fun check() = assertTrue("$what: the results never leave the screen; on screen:\n${app.screen()}",
                app.tiles(tile).isNotEmpty())
            app.waitFor("$what: the changed library") { check(); published() > before }
            app.waitFor("$what: People follows it") { check(); people.ready }
            app.waitFor("$what: ${left.size} results") { check(); app.tiles(tile).size == left.size }
            repeat(20) { app.frames(1); check() }
            assertEquals(what, left, shownBy(tile))
            // The line rests until the photos of a batch are read back and the selection ends (#1196).
            app.waitFor("$what: $order") { app.exists(hasContentDescription(order)) }
        }
        app.hold(app.node("${tile}1"))
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-more")
        app.tap("atlas-selection-more-favourite")
        app.waitFor("Android's dialog") { library.requests.size == 1 }
        change("a favourite", found, ::allowInAndroid)
        app.awaitSelection(null)
        val trashed = found[1]
        app.hold(app.node("${tile}1"))
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-trash")
        app.waitFor("Android's dialog") { library.requests.size == 2 }
        change("a trashed result", found - trashed, ::allowInAndroid)
        app.awaitSelection(null)
        change("a new photo", found - trashed) { library.add(picture(-1, HARBOUR)) }
        change("restored from the trash", found) { library.trash(trashed, trashed = false) }
        change("an edited result", found - found[2]) { library.edit(found[2]) }
        // Hidden is not Android's: no new library.
        app.hold(app.node("${tile}0"))
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-more")
        app.tap("atlas-selection-hide")
        app.waitFor("the hidden result left") { shownBy(tile) == found - found[2] - found[0] }
        // Opened from here, the viewer has exactly these.
        app.waitFor("no selection") { app.selectionTitle() == null }
        app.node("${tile}0").performClick()
        app.waitFor("a result opens") { app.exists("atlas-viewer") }
        assertEquals("in the order they stood", found - found[2] - found[0],
            viewModel().rotation.viewer?.items?.map { it.id })
        app.back()
        app.waitFor("the results") { shownBy(tile) == found - found[2] - found[0] }
        app.recreate()
        app.waitFor("the results after a rotation") { shownBy(tile) == found - found[2] - found[0] }
        assertTrue(holds())
        app.leaveAndReturn { library.access(images = false, videos = false, selected = true) }
        app.waitFor("the message") { app.exists(hasText(CLEARED)) }
        assertEquals("no result of the old access", emptyMap<Int, Boolean>(), app.tiles(tile))
    }

    /**
     * The ids of the photos behind the tiles of a result page, in their order. A face tile says the name
     * of its photo, as each one inside a page does; a similar one does not, so its place comes from the
     * session and the chosen [order].
     */
    private fun shownBy(tile: String): List<Long> {
        if (tile == INSIDE) return app.tiles(tile).keys.sorted().map { index ->
            app.node("$tile$index").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first()
                .substringAfter("IMG_2266_").substringBefore(".png").toLong() + 1
        }
        val results = viewModel().rotation.results!!
        val tiles = app.tiles(tile).keys
        val found = if (tile == FACE) {
            val byName = (results.face.state.value as FaceSearchState.Results).records.associate { it.name to it.id }
            tiles.sorted().map { index ->
                val said = app.node("$tile$index").fetchSemanticsNode()
                    .config[SemanticsProperties.ContentDescription].first()
                byName.entries.singleOrNull { said.endsWith(": " + it.key) }?.value ?: return emptyList()
            }.takeIf { it.size == byName.size }.orEmpty()
        } else (results.similar.state.value as FindSimilarState.Results).records.map { it.id }
            .let { if (order == "Sort: Relevance") it else it.sortedDescending() }
        return found.takeIf { it.indices.toSet() == tiles }.orEmpty()
    }

    private fun openSearchTab() {
        app.waitFor("Pictures") { app.photos().isNotEmpty() || app.exists("atlas-search-field") }
        if (!app.exists("atlas-search-field")) app.tap("atlas-nav-search")
        if (!app.exists("atlas-search-field")) app.tap("atlas-search-scope-library")
        app.waitFor("the search field") { app.exists("atlas-search-field") }
    }

    private fun pickFolder(name: String) {
        val card = hasTestTag("atlas-album-card") and hasText(name, substring = true)
        app.waitFor("the folder $name") { app.exists(card) }
        compose.onNode(card).performClick()
    }

    private companion object {
        /** Enough Harbour photos to stand in the middle of them. */
        const val SIZE = 150
        const val HARBOUR = "ATLAS-Harbour"
        const val HILLS = "ATLAS-Hills"
        const val GRID = "atlas-feature-grid"
        const val SCENE_CARD = "atlas-scene-language-file"
        val FOUR_COLUMNS = hasTestTag(GRID) and hasStateDescription("4 columns")
        const val FACE = "atlas-face-result-"
        const val HIT = "atlas-visual-hit-"
        const val INSIDE = "atlas-search-inside-result-"
        const val CLEARED = "Photo access changed, so your search was cleared."
        val ADA = listOf(1L, 2L, 4L, 6L, 9L, 12L)
        val SIMILAR = listOf(3L, 5L, 8L, 9L, 14L)
        val COLORS = listOf(0xFF2F7F86, 0xFFB5533C, 0xFFE0A84B, 0xFF4F6D3A, 0xFF6B5B95, 0xFF88B0C9, 0xFF9C6B4E)
            .map { it.toInt() }
    }
}
