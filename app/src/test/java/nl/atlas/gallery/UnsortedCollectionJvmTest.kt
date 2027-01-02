package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featurecollections.LivingRule
import nl.atlas.gallery.featurecollections.LivingRulePerson
import nl.atlas.gallery.featurepersistence.HiddenMediaStore
import nl.atlas.gallery.featuresearch.SearchDateWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SAVED-1C (#2401) in the real MainActivity: the row Unsorted in Albums and the page behind it, over sixty
 * invented pictures of which one is hidden.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class UnsortedCollectionJvmTest : SortedPagesDriver() {
    @get:Rule(order = -3) val hidden = object : ExternalResource() {
        override fun before() {
            HiddenMediaStore(RuntimeEnvironment.getApplication()).use { check(it.hide(listOf("external_primary/$HIDDEN"))) }
        }
    }

    /** An album can only be made of photos that the app knows. */
    @Before fun theLibraryIsRead() = waitFor("a scanned library") {
        ids().isNotEmpty() && model.publishedInventory.value.scanBoundGrant != null
    }

    @Test fun theRowCountsWhatIsInNoAlbumAndItsPageIsAnAlbum() {
        makeAlbum("Summer", IN_ALBUM)
        openAlbums()
        row("${LEFT.size} photos not in any album")
        compose.onNode(ROW).assertHeightIsAtLeast(48.dp)
        val order = listOf(hasTestTag("atlas-list-album-card"), ROW, hasText("Folders")).map(::top)
        assertEquals("your own albums, then the row, then the folders", order.sorted(), order)

        val before = top(ROW)
        openUnsorted()
        awaitGrid("everything that is in no album", newest(LEFT))
        assertFalse("nothing asks to tidy up", exists(hasText("tidy", substring = true, ignoreCase = true)))
        assertLine("Date taken, newest first")
        aToZ()
        awaitGrid("A to Z", names(LEFT))
        searchHere("beach")
        awaitGrid("the beaches among them", names(LEFT.filter { it in BEACHES }))
        openPhoto(names(LEFT.filter { it in BEACHES })[1])
        assertEquals("the viewer stays among them", names(LEFT.filter { it in BEACHES }),
            model.rotation.viewer?.items?.map { it.id.toInt() })
        back()
        awaitGrid("the search behind it", names(LEFT.filter { it in BEACHES }))
        compose.onNodeWithTag(PAGE_FIELD).performTextClearance()
        awaitGrid("all of them again", names(LEFT))
        rotate()
        awaitGrid("a turned phone", names(LEFT))
        back() // and no scroll by this test before it looks
        waitFor("Albums") { exists(ROW) }
        frames(20)
        assertEquals("the same place in Albums", before, top(ROW), 1f)
    }

    @Test fun backLandsWhereAlbumsWasAndANewVisitStartsAtItsTop() {
        look(font = 2f) // the page is then longer than the screen
        makeAlbum("Summer", IN_ALBUM)
        openAlbums()
        row("${LEFT.size} photos not in any album")
        compose.onNodeWithTag(GRID).performScrollToIndex(0)
        frames(20)
        val atTop = top(ROW)
        compose.onNodeWithTag(GRID).performScrollToIndex(1)
        frames(20)
        val place = top(ROW)
        assertTrue("the page has moved: $atTop, now $place", place < atTop - 20f)
        openUnsorted()
        back()
        waitFor("Albums") { exists(ROW) }
        frames(40)
        assertEquals("the same place", place, top(ROW), 1f)
        openCollection("albums", hasTestTag(GRID))
        frames(40)
        assertEquals("a new visit", atTop, top(ROW), 1f)
    }

    @Test fun theCountIsThereOnATurnedPhoneWithoutPassingCollections() {
        makeAlbum("Summer", IN_ALBUM)
        openAlbums()
        row("${LEFT.size} photos not in any album")
        rotate()
        row("${LEFT.size} photos not in any album")
        openUnsorted()
        awaitGrid("its photos", newest(LEFT))
        rotate()
        awaitGrid("its photos on a turned phone", newest(LEFT))
        backToAlbums()
        row("${LEFT.size} photos not in any album")
    }

    @Test fun addingToAnAlbumTakesAPhotoOutAndRemovingPutsItBack() {
        makeAlbum("Summer", IN_ALBUM)
        openAlbums()
        row("${LEFT.size} photos not in any album")
        openUnsorted()
        awaitGrid("before", newest(LEFT))
        val (first, second) = newest(LEFT)
        val files = library.files

        compose.onNode(tile(first), useUnmergedTree = true).performTouchInput { longClick() }
        waitFor("a selection") { exists(hasTestTag("atlas-selection-count")) }
        compose.onNode(tile(second), useUnmergedTree = true).performTouchInput { click() }
        compose.onNode(ALBUM_ACTION and hasText("Add to album")).performClick()
        waitFor("the sheet") { exists(hasTestTag("atlas-add-sheet-album")) }
        compose.onNode(hasTestTag("atlas-add-sheet-album") and hasText("Summer", substring = true)).performClick()
        awaitGrid("without the two, on the same page", newest(LEFT) - setOf(first, second))
        assertTrue(exists(TITLE))
        backToAlbums()
        row("${LEFT.size - 2} photos not in any album")

        openAlbum("Summer", made = true)
        compose.onNode(tile(first), useUnmergedTree = true).performTouchInput { longClick() }
        waitFor("a selection") { exists(hasTestTag("atlas-selection-count")) }
        compose.onNode(ALBUM_ACTION and hasText("Remove")).performClick()
        waitFor("it left the album") { ids().isNotEmpty() && first !in ids() }
        backToAlbums()
        row("${LEFT.size - 1} photos not in any album")
        openUnsorted()
        awaitGrid("it is back", newest(LEFT) - second)
        assertEquals("no file was touched", files, library.files)
        assertEquals("and Android was asked nothing", emptyList<Any>(), library.requests)
    }

    @Test fun whoNeverMadeAnAlbumSeesEverythingInItAndANewPhotoToo() {
        openAlbums()
        row("${SHOWN.size} photos not in any album")
        assertTrue(exists(ROW and hasText("not in any album", substring = true)))
        library.add(FakeNew)
        row("${SHOWN.size + 1} photos not in any album")
    }

    @Test fun aLivingAlbumIsAnAlbum() {
        makeAlbum("Summer", IN_ALBUM)
        val recent = newest(LEFT).take(5)
        runBlocking {
            model.collections.edit { it.createLiving("Lately",
                LivingRule(dateWindow = SearchDateWindow(NOW - days(recent.last()) * 3_600_000L, NOW + 1)), 1L) }
        }
        val inLiving = LEFT.filter { days(it) <= days(recent.last()) }
        openAlbums()
        row("${LEFT.size - inLiving.size} photos not in any album")
        openUnsorted()
        awaitGrid("without those of the living album", newest(LEFT - inLiving.toSet()))
        // A new photo that the rule takes is in an album as soon as it is there.
        library.add(FakeNew)
        frames(60)
        awaitGrid("still without it", newest(LEFT - inLiving.toSet()))
    }

    @Test fun withNothingLeftTheRowStaysAndThePageLeadsOn() {
        makeAlbum("Everything", SHOWN)
        openAlbums()
        row("0 photos not in any album")
        openUnsorted(photos = false)
        emptyPage()
        compose.onNodeWithTag("atlas-unsorted-back").assertHeightIsAtLeast(48.dp).performClick()
        waitFor("Albums") { exists(ROW) }
        openUnsorted(photos = false)
        emptyPage()
        compose.onNodeWithTag("atlas-unsorted-pictures").assertHeightIsAtLeast(48.dp).performClick()
        awaitGrid("Pictures", newest(SHOWN))
        assertFalse(exists(TITLE))
    }

    /** An album of somebody whose photos are not read yet: nobody knows what it holds. */
    @Test fun anOpenPageSaysItLoadsWhileAnAlbumIsNotRead() {
        makeAlbum("Summer", IN_ALBUM)
        openAlbums()
        openUnsorted()
        awaitGrid("before", newest(LEFT))
        waitFor("the count") { exists(hasText("${LEFT.size} photos")) }
        albumNotRead()
        waitFor("that it loads") { exists(hasText(LOADING)) }
        assertFalse("no number", exists(hasText("${LEFT.size} photos")))
        awaitGrid("the photos of a moment ago stay in place", newest(LEFT))
        assertTrue("and it still says so", exists(hasText(LOADING)))
    }

    @Test fun anEmptyPageDoesNotSayThatAllIsInAlbumsWhileOneIsNotRead() {
        makeAlbum("Everything", SHOWN)
        openAlbums()
        row("0 photos not in any album")
        openUnsorted(photos = false)
        emptyPage()
        albumNotRead()
        waitFor("that it loads") { exists(hasText(LOADING)) && !exists(hasTestTag("atlas-unsorted-empty")) }
    }

    private fun albumNotRead() = runBlocking {
        model.collections.edit { it.createLiving("Mila",
            LivingRule(people = listOf(LivingRulePerson("not-read-yet", "Mila"))), 1L) }
    }

    @Test fun rendersLight() = renders("light-100")
    @Test fun rendersDark() = renders("dark-100", night = true)
    @Test fun rendersLightAt200Percent() = renders("light-200", font = 2f)

    private fun renders(look: String, night: Boolean = false, font: Float = 1f) {
        look(night, font)
        makeAlbum("Summer", IN_ALBUM)
        openAlbums()
        row("${LEFT.size} photos not in any album")
        frame("unsorted-2401-row-$look")
        openUnsorted()
        awaitGrid("its photos", newest(LEFT))
        frame("unsorted-2401-page-$look")
        backToAlbums()
        makeAlbum("Everything", SHOWN)
        row("0 photos not in any album")
        frame("unsorted-2401-row-zero-$look")
        openUnsorted(photos = false)
        emptyPage()
        frame("unsorted-2401-page-empty-$look")
    }

    // ---- Steps -----------------------------------------------------------------

    private fun openAlbums() {
        openCollection("albums", hasTestTag(GRID))
        waitFor("the row") { toRow() }
    }

    private fun toRow() = runCatching { compose.onNodeWithTag(GRID).performScrollToNode(ROW) }.isSuccess && exists(ROW)

    private fun row(says: String) = waitFor("the row says $says", { rowText() }) { toRow() && rowText().contains(says) }

    private fun rowText() = compose.onAllNodes(ROW).fetchSemanticsNodes().firstOrNull()?.config?.let { config ->
        (config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString()
    }.orEmpty()

    private fun openUnsorted(photos: Boolean = true) {
        compose.onNode(ROW).performSemanticsAction(SemanticsActions.OnClick) // it may stand behind the slab
        waitFor("the page") { exists(TITLE) && (!photos || ids().isNotEmpty()) }
    }

    private fun backToAlbums() {
        back()
        waitFor("Albums") { exists(hasTestTag(GRID)) && toRow() }
        frames(20)
    }

    private fun emptyPage() = waitFor("that it is empty") {
        exists(hasTestTag("atlas-unsorted-empty") and hasText("All your available photos are in albums."))
    }

    private fun top(of: androidx.compose.ui.test.SemanticsMatcher) =
        compose.onAllNodes(of).fetchSemanticsNodes().first().positionInRoot.y

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String) {
        frames(20)
        val file = File(JVM_SCREENSHOT_DIR, "$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        val roots = compose.onAllNodes(isRoot())
        roots[roots.fetchSemanticsNodes().lastIndex]
            .captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(name, file.length() > 0)
    }

    private companion object {
        const val GRID = "atlas-album-grid"
        const val HIDDEN = 60
        const val LOADING = "Loading\u2026"
        /** The bar has one place for what the page can do with an album. */
        val ALBUM_ACTION = hasTestTag("atlas-selection-transfer")
        val ROW = hasTestTag("atlas-albums-unsorted")
        val TITLE = hasTestTag("atlas-header-title") and hasText("Unsorted")
        val SHOWN = (1..60) - HIDDEN
        /** From both folders. */
        val IN_ALBUM = (1..20).toList() + (46..50)
        val LEFT = SHOWN - IN_ALBUM.toSet()
        val FakeNew = nl.atlas.gallery.testkit.FakePicture("beach_new.png", "Pictures/$HARBOUR/", NOW)
    }
}
