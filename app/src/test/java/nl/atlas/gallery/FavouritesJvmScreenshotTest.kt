package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import nl.atlas.gallery.featurealbums.FavouritesEmptyPage
import nl.atlas.gallery.featurealbums.FavouritesProjection
import nl.atlas.gallery.featurealbums.favouritesLandingMember
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionLoad
import nl.atlas.gallery.featuredesign.CollectionSourceState
import nl.atlas.gallery.featuredesign.CollectionsLanding
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.LocalSearchControls
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.SearchStartChoice
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * FAV-1 (#1189): JVM renders (1080 x 2340, light and dark, 100% and 200% text) of the first
 * Collections row, the Favourites page, the page after its last favourite went, and the Search
 * chip, from the production composables. Record only. The emulator journey renders the real app.
 *
 * Photos are the licence-clean stock copies of the reviewed design frames
 * (docs/design/org-live/photos, Unsplash licence); names and counts are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class FavouritesJvmScreenshotTest {
    private val files = listOf("s-fjord.jpg", "daan.jpg", "s-coast.jpg", "s-shore.jpg", "s-waves.jpg", "s-bay.jpg",
        "s-river.jpg", "daan-lake.jpg", "s-falls.jpg", "s-pebbles.jpg", "daan-dusk.jpg", "daan-mist.jpg")
    private val bitmaps: List<ImageBitmap> by lazy {
        files.map { name ->
            BitmapFactory.decodeFile(File("../docs/design/org-live/photos", name).path,
                BitmapFactory.Options().apply { inSampleSize = 4 }).asImageBitmap()
        }
    }

    /** Every third one is a video; the shape of each strip tile is the picture's own. */
    private fun record(index: Int, video: Boolean = index % 3 == 2) = MediaRecord(index + 1L,
        "content://media/external/images/media/${index + 1}", "Synthetic_$index", "DCIM/Camera/", 3_000_000L,
        1_763_000_000_000L - index * 86_400_000L, video, durationMillis = if (video) 14_000L + index * 61_000L else 0L,
        widthPixels = bitmaps[index].width, heightPixels = bitmaps[index].height, isFavorite = true, favoriteKnown = true)

    @Composable
    private fun Picture(media: MediaRecord, modifier: Modifier, scale: ContentScale) =
        Image(bitmaps[(media.id - 1).toInt()], null, modifier, contentScale = scale)

    private fun render(name: String, content: @Composable () -> Unit) {
        val was = Locale.getDefault()
        Locale.setDefault(Locale.UK)
        try {
            for (scale in listOf(1f, 2f)) {
                val pair = jvmScreenshot("fav1-1189-$name-${(scale * 100).toInt()}") {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        Box(Modifier.statusBarsPadding()) { content() }
                    }
                }
                assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
            }
        } finally {
            Locale.setDefault(was)
        }
    }

    @Composable
    private fun Landing(strip: List<MediaRecord>, photos: Int, videos: Int,
                        state: CollectionSourceState = CollectionSourceState.READY, failure: String? = null) {
        val album = CollectionLandingMember("Coastal weekend", "Album", "84 items", "12 Nov 2025",
            listOf(record(3), record(4), record(6)), onOpen = {})
        val person = CollectionLandingMember("Noor", "Person", "1,204 photos", "13 Nov 2025",
            listOf(record(1), record(7), record(9)), onOpen = {})
        CollectionsLanding(
            members = listOf(person, album), access = CollectionAccess.FULL, load = CollectionLoad.READY,
            listState = rememberLazyListState(), onCategory = {}, onSettings = {}, onPhotoDna = {}, onHideAlbums = {},
            onRetry = {}, hiddenCount = 3, onOpenHidden = {}, onOpenTrash = {},
            favourites = favouritesLandingMember(
                FavouritesProjection(strip, 1L, photos, videos, strip, 1_763_000_000_000L), { "13 Nov 2025" }) {},
            favouritesState = state, favouritesFailure = failure
        ) { media, modifier -> Picture(media, modifier, ContentScale.Fit) }
    }

    @Test fun collectionsRow() = render("row") { Landing(listOf(record(0), record(1), record(2), record(3)), 328, 14) }

    @Test fun collectionsRowWithOnlyVideos() = render("row-videos") {
        Landing(listOf(record(1, video = true), record(5), record(8)), 0, 3)
    }

    @Test fun collectionsRowFailed() = render("row-failed") {
        Landing(emptyList(), 0, 0, CollectionSourceState.FAILED,
            "SQLiteException: no such column: is_favorite (code 1 SQLITE_ERROR)")
    }

    @Composable
    private fun Header(subtitle: String?, order: Boolean = true) = AtlasGalleryHeader(
        title = "Favourites", subtitle = subtitle, headline = AtlasHeadline.Page,
        onBack = {}, backDescription = "Collections",
        menuItems = listOf(AtlasHeaderMenuItem("Select", "select") {}),
        actions = {
            IconButton(onClick = {}) { Icon(Icons.Outlined.GridView, contentDescription = "View") }
            IconButton(onClick = {}) { Icon(Icons.Outlined.Search, contentDescription = "Search") }
        },
        orderLine = if (order) ({ PhotosOrderLine(sort = MediaSort(MediaSortKey.DATE_CREATED,
            SortDirection.DESCENDING), onSort = {}, onShuffle = {}) }) else null)

    @Test fun page() = render("page") {
        val shown = files.indices.map { record(it) }
        Column(Modifier.fillMaxSize()) {
            Header(albumCountWords(shown.count { !it.isVideo }, shown.count { it.isVideo }))
            LazyVerticalGrid(GridCells.Fixed(4), Modifier.fillMaxSize().padding(horizontal = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(shown) { media ->
                    Box(Modifier.aspectRatio(1f)) {
                        Picture(media, Modifier.fillMaxSize(), ContentScale.Crop)
                        if (media.isVideo) Text("▶", Modifier.align(Alignment.BottomEnd).padding(6.dp))
                    }
                }
            }
        }
    }

    @Test fun emptyPage() = render("empty") {
        Column(Modifier.fillMaxSize()) {
            Header(null, order = false)
            FavouritesEmptyPage()
        }
    }

    @Test fun searchChip() = render("search") {
        Column(Modifier.fillMaxSize()) {
            LocalSearchControls(filters = LocalSearchFacets(text = "beach", favouritesOnly = true,
                kind = SearchMediaKind.PHOTOS), people = emptyList(), history = EphemeralSearchHistory(),
                onlyTheseFacesAvailable = false, onFiltersChange = {}, onSubmittedQuery = {}, onClearHistory = {},
                hasResults = true, quickMedia = setOf(SearchStartChoice.FAVOURITES), onSaveAsLivingAlbum = {},
                dateNowMillis = 1_763_000_000_000L)
        }
    }
}
