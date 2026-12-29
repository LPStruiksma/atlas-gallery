package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featuresearch.AtlasBottomSearchPanel
import nl.atlas.gallery.featuresearch.AtlasBottomSearchState
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.LocalAtlasBottomSearch
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** BRAND-L7 (#660): Pictures' own header, grid and bar together, as MainActivity mounts them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class BottomSearchPicturesJvmTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var state: AtlasBottomSearchState
    private var query by mutableStateOf("")
    private val photos = (1L..12L).map { id ->
        MediaRecord(id = id, uri = "content://media/external/images/media/$id",
            name = if (id <= 3) "beach_$id.jpg" else "Synthetic_$id.jpg", relativePath = "Pictures/ATLAS-TEST/",
            sizeBytes = 1024L, takenAtMillis = 1_760_000_000_000L - id * 86_400_000L, isVideo = false,
            modifiedAtSeconds = 1_760_000_000L, widthPixels = 800, heightPixels = 600)
    }

    private fun show(fontScale: Float) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            AtlasGalleryTheme {
                state = rememberBottomSearch(RotationRoutes(), "pictures", GalleryMediaGrant(true, true, false), false)
                BottomSearchEntryActions(state, {}, {}, {})
                var result by remember { mutableStateOf<Pair<String, List<MediaRecord>>?>(null) }
                val active = query.isNotBlank()
                LaunchedEffect(query, active) {
                    result = null
                    if (active) result = query to withContext(Dispatchers.Default) {
                        photos.filter { query in it.name }
                    }
                }
                val current = result?.takeIf { it.first == query }?.second
                val visible = if (!active) photos else current.orEmpty()
                val pending = active && current == null
                CompositionLocalProvider(LocalAtlasBottomSearch provides state) {
                    Scaffold(bottomBar = {
                        AtlasGalleryNavigation(selected = AtlasDestination.PHOTOS, onSelect = {},
                            searchOpen = state.open, searchBar = { AtlasBottomSearchPanel(state) })
                    }) { insets ->
                        Box(Modifier.padding(top = insets.calculateTopPadding()))
                        AtlasTimelineGallery(
                            items = visible, sort = TimelineSort.NEWEST, gridState = rememberLazyGridState(),
                            onOpen = {}, modifier = Modifier.fillMaxSize(), busy = pending,
                            header = {
                                AtlasGalleryHeader(
                                    modifier = Modifier.testTag("pictures-header"),
                                    title = "Pictures", headline = AtlasHeadline.Page,
                                    subtitle = photosHeaderStatus(false, false, visible.size),
                                    actions = {
                                        AtlasSearch(query = query, onQueryChange = { query = it },
                                            barNoMatchText = steadyNoMatchText(
                                                if (active && !pending && visible.isEmpty())
                                                    "No pictures match “${query.trim()}”" else null, pending))
                                    })
                            },
                            picturesAtlasAccess = if (!active) ({ true }) else null)
                    }
                }
            }
        }
    }

    private fun typeAWordWithoutPictures(fontScale: Float) {
        show(fontScale)
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            compose.onAllNodesWithTag("atlas-timeline-media-1").fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle { assertTrue(state.requestOpen()) }
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("qqqzzz")
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            compose.onAllNodesWithTag("atlas-timeline-empty").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("atlas-bottom-search-no-results").assertExists()
        // At 200% the open header reaches past the middle of the screen: the empty line stands under it.
        val header = compose.onNodeWithTag("pictures-header").fetchSemanticsNode().boundsInRoot
        val empty = compose.onNodeWithTag("atlas-timeline-empty").fetchSemanticsNode().boundsInRoot
        assertTrue("empty line $empty under header $header", empty.top >= header.bottom)
    }

    @Test fun aWordWithoutPicturesSaysSoAt100Percent() = typeAWordWithoutPictures(1f)

    @Test fun aWordWithoutPicturesSaysSoAt200Percent() = typeAWordWithoutPictures(2f)
}
