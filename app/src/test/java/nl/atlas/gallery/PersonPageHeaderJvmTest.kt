package nl.atlas.gallery

import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurealbums.AtlasAlbumsScreen
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.AtlasBottomSearchState
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.LocalAtlasBottomSearch
import nl.atlas.gallery.featuresearch.SearchMediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2303: a header that is on screen before its photos keeps what was opened in it when they arrive.
 * #2749: and a finger that is on it in that moment.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonPageHeaderJvmTest {
    @get:Rule val compose = createComposeRule()

    private val photos = List(12) { i ->
        MediaRecord(i + 1L, "content://atlas.test/2303/${i + 1}", "Still $i", "DCIM/ATLAS-TEST/", 1_000L,
            1_760_000_000_000L - i * 86_400_000L, isVideo = false, modifiedAtSeconds = 1_760_000_000L,
            widthPixels = 800, heightPixels = 600)
    }
    /** Null while the page still reads who is on which photo. */
    private var read by mutableStateOf<List<MediaRecord>?>(null)
    private var query by mutableStateOf("")
    private var asked: PersonPageDialog? = null
    private var name by mutableStateOf<String?>("Synthetic Ada")
    private var backs = 0

    /** The app's own search bar is there, as on every page: it knows that the header's field is in use. */
    private val bar = AtlasBottomSearchState()

    /** What only the page with its photos in their own shapes needs. */
    private var view: PersonPageView? = null

    private fun showPerson() = compose.setContent {
        AtlasGalleryTheme { CompositionLocalProvider(LocalAtlasBottomSearch provides bar) {
            PersonPageScreen(ui = PersonPageUi(name, read, hidden = false, mayHide = true),
                gridState = rememberLazyGridState(), catalogueEpoch = 1L, portrait = {}, onBack = { backs++ }, onOpen = {},
                onDialog = { asked = it }, nameDialog = {}, mergePicker = {}, onHide = {}, selectedUris = null,
                onSelectionChange = {}, onRemoveSelected = null, confirmMerge = {}, view = view, place = "still",
                searchAction = { AtlasSearch(query = query, onQueryChange = { query = it }) })
        } }
    }

    private fun photosArrive(these: List<MediaRecord> = photos) {
        compose.onNodeWithTag("atlas-person-loading").assertExists()
        compose.runOnIdle { read = these }
        compose.waitUntil(20_000L) {
            compose.waitForIdle()
            compose.onAllNodes(SemanticsMatcher("media tile") { node ->
                node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
            }).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun theOpenMenuOfAPersonStaysOpenWhenTheirPhotosArrive() {
        showPerson()
        compose.onNodeWithTag("atlas-header-more").performClick()
        compose.onNodeWithTag("atlas-person-merge").assertExists()
        photosArrive()
        compose.onNodeWithTag("atlas-person-merge").assertExists().performClick()
        compose.runOnIdle { assertEquals(PersonPageDialog.MergePicker, asked) }
        compose.onAllNodesWithTag("atlas-person-merge").assertCountEquals(0)
    }

    @Test fun aSearchOpenedBeforeThePhotosArriveStaysOpen() {
        showPerson()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        compose.onNodeWithTag("atlas-scoped-search-field").assertIsFocused()
        photosArrive()
        compose.onNodeWithTag("atlas-scoped-search-field").assertIsFocused()
    }

    /** A finger goes down on [tag] while the photos are read, and is lifted when they are on screen. */
    private fun pressWhileThePhotosArrive(tag: String, these: List<MediaRecord> = photos, lift: Boolean = true) {
        showPerson()
        compose.onNodeWithTag(tag).performTouchInput { down(center) }
        photosArrive(these)
        compose.onAllNodesWithTag("atlas-person-loading").assertCountEquals(0)
        compose.onNodeWithTag("atlas-person-album-count").assertExists()
        // The finger is where it was: on the page, not on a button that may have taken the place of this one.
        compose.onNodeWithTag("atlas-person-page").performTouchInput { if (lift) up() else cancel() }
        compose.waitForIdle()
    }

    private fun besideTheName(): Boolean {
        val line = { tag: String -> compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
        return line("atlas-person-album-count").left > line("atlas-person-name").right
    }

    @Test fun aPressOnTheNameOpensItWhenThePhotosArriveUnderTheFinger() {
        pressWhileThePhotosArrive("atlas-person-name")
        assertEquals(PersonPageDialog.EditName, asked)
        assertTrue("the count is under a long name", !besideTheName())
    }

    @Test fun soItDoesWhenTheCountComesBesideAShortName() {
        name = "Ada"
        pressWhileThePhotosArrive("atlas-person-name")
        assertEquals(PersonPageDialog.EditName, asked)
        assertTrue("the count is beside the name", besideTheName())
    }

    @Test fun soDoesAddNameOnAGroupWithoutOne() {
        name = null
        pressWhileThePhotosArrive("atlas-person-name", photos.take(1))
        assertEquals(PersonPageDialog.EditName, asked)
    }

    @Test fun aPressOnBackGoesBackOnceWhenThePhotosArriveUnderTheFinger() {
        pressWhileThePhotosArrive("atlas-header-back")
        assertEquals(1, backs)
    }

    @Test fun aPressOnMoreOpensTheMenuWhenThePhotosArriveUnderTheFinger() {
        pressWhileThePhotosArrive("atlas-header-more")
        compose.onNodeWithTag("atlas-person-merge").assertExists()
    }

    @Test fun aPressOnSearchOpensItWhenThePhotosArriveUnderTheFinger() {
        pressWhileThePhotosArrive("atlas-search-expand")
        compose.onNodeWithTag("atlas-scoped-search-field").assertIsFocused()
    }

    @Test fun aPressThatIsTakenAwayDoesNothing() {
        pressWhileThePhotosArrive("atlas-person-name", lift = false)
        assertEquals(null, asked)
        compose.onNodeWithTag("atlas-person-name").performClick()
        assertEquals("an ordinary tap afterwards", PersonPageDialog.EditName, asked)
    }

    /** Photos in their own shapes that are read again, as after another photo access. */
    @Test fun aPressWhileThePhotosInTheirOwnShapesAreReadAgainIsKeptToo() {
        view = PersonPageView(SearchMediaKind.ALL, offersKind = false, onKind = {})
        showPerson()
        photosArrive()
        compose.onNodeWithTag("atlas-person-view").performClick()
        compose.onNodeWithTag("atlas-view-original").performScrollTo().performClick()
        compose.waitUntil(20_000L) {
            compose.waitForIdle()
            compose.onAllNodesWithTag("atlas-ratio-gallery").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("atlas-person-name").performTouchInput { down(center) }
        compose.runOnIdle { read = null }
        compose.onNodeWithTag("atlas-person-loading").assertExists()
        compose.runOnIdle { read = photos.drop(1) }
        compose.onAllNodesWithTag("atlas-person-loading").assertCountEquals(0)
        compose.onNodeWithTag("atlas-person-page").performTouchInput { up() }
        compose.runOnIdle { assertEquals(PersonPageDialog.EditName, asked) }
    }

    /** Reading is not the same as having none: the page says so only once it knows. */
    @Test fun aPersonWithoutPhotosSaysSoOnlyAfterTheyAreRead() {
        showPerson()
        compose.onNodeWithTag("atlas-person-loading").assertExists()
        compose.onAllNodesWithTag("atlas-timeline-empty").assertCountEquals(0)
        compose.runOnIdle { read = emptyList() }
        compose.onAllNodesWithTag("atlas-person-loading").assertCountEquals(0)
        compose.onNodeWithTag("atlas-timeline-empty").assertExists()
    }

    /** The same header move on the Albums page. */
    @Test fun theOpenMenuOfAlbumsStaysOpenWhenTheAlbumsArrive() {
        var loading by mutableStateOf(true)
        compose.setContent {
            AtlasGalleryTheme {
                AtlasAlbumsScreen(
                    albums = List(4) { i -> AlbumSummary("Pictures/Synthetic $i/", "Synthetic $i", 9, 9, 0, null,
                        false, 100L - i, coverMedia = photos[i]) },
                    sort = AlbumSort.RECENT, onSort = {}, onOpenAlbum = {}, mediaFilter = AlbumMediaFilter.ALL,
                    onMediaFilterChange = {}, isLoading = loading, onNewAlbum = {})
            }
        }
        compose.onNodeWithTag("atlas-header-more").performClick()
        compose.onNodeWithTag("atlas-albums-menu-new-album").assertExists()
        compose.runOnIdle { loading = false }
        compose.onNodeWithTag("atlas-album-grid").assertExists()
        compose.onNodeWithTag("atlas-albums-menu-new-album").assertExists()
    }
}
