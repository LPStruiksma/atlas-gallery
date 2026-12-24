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
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurealbums.AtlasAlbumsScreen
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.AtlasBottomSearchState
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.LocalAtlasBottomSearch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #2303: a header that is on screen before its photos keeps what was opened in it when they arrive. */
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

    /** The app's own search bar is there, as on every page: it knows that the header's field is in use. */
    private val bar = AtlasBottomSearchState()

    private fun showPerson() = compose.setContent {
        AtlasGalleryTheme { CompositionLocalProvider(LocalAtlasBottomSearch provides bar) {
            PersonPageScreen(ui = PersonPageUi("Synthetic Ada", read, hidden = false, mayHide = true),
                gridState = rememberLazyGridState(), catalogueEpoch = 1L, portrait = {}, onBack = {}, onOpen = {},
                onDialog = { asked = it }, nameDialog = {}, mergePicker = {}, onHide = {}, selectedUris = null,
                onSelectionChange = {}, onRemoveSelected = null, confirmMerge = {},
                searchAction = { AtlasSearch(query = query, onQueryChange = { query = it }) })
        } }
    }

    private fun photosArrive() {
        compose.onNodeWithTag("atlas-person-loading").assertExists()
        compose.runOnIdle { read = photos }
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
