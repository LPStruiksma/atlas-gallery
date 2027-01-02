package nl.atlas.gallery

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasPageColor
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.PeopleProfileUi
import nl.atlas.gallery.featuresearch.AtlasBottomSearchPanel
import nl.atlas.gallery.featuresearch.AtlasBottomSearchState
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.LocalAtlasBottomSearch
import nl.atlas.gallery.featuresearch.LocalSearchHistory
import nl.atlas.gallery.featuresearch.NamedRoster
import nl.atlas.gallery.featuresearch.ScopedNamedPeople
import nl.atlas.gallery.featuresearch.ScopedOwn
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import nl.atlas.gallery.featuresearch.SearchHistoryController
import nl.atlas.gallery.featuresearch.SearchHistoryScope
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.recentPictureSearches

/**
 * FIND-COMBO-3 (#1920): MainActivity's Pictures, album and People pages for JVM
 * tests, on the app's own parts: the per-page search store, matching, chip
 * panel, header search, People screen, slab and thumb bar. Only the photo grid
 * is a stand-in (coloured tiles). Synthetic names and photos.
 */
internal class SearchPagesShell {
    enum class Page(val depth: Int, val route: String, val title: String) {
        PICTURES(0, "pictures", "Pictures"), ALBUM(1, "album", "Harbour"), PEOPLE(0, "people", "People"),
        PERSON(1, "person", "Ada")
    }

    var page by mutableStateOf(Page.PICTURES)
    /** Another value is another Activity: everything remembered is gone, the ViewModel's store stays. */
    var activity by mutableStateOf(0)
    /** A photo takes the page's place, header and slab included, as the viewer does. */
    var photoOpen by mutableStateOf(false)
    var keyboardDp by mutableStateOf(0)
    /** The searches kept on the phone; null keeps none. */
    var history by mutableStateOf<SearchHistoryController?>(null)
    /** The words of every search the photo pages were asked to run, in order. */
    val submitted = mutableListOf<String>()
    val routes = RotationRoutes()
    lateinit var bar: AtlasBottomSearchState
        private set
    val search get() = routes.searchAt(page.depth, page.route, GRANTS, AtlasSearchScope.THIS_SCREEN)

    val harbour = (1L..18L).map { photo(it, HARBOUR) }
    val hills = (21L..30L).map { photo(it, HILLS) }
    var library by mutableStateOf(harbour + hills)
        private set
    /** Ada: three Harbour and two Hills photos. Bo: Hills only. Mila (imported): one of each. */
    private val photosOf = mapOf("ada" to (harbour.take(3) + hills.take(2)), "bo" to hills.takeLast(4))
    private val mila = PersonEntry(7L, "Mila", setOf(harbour[4].absolutePath, hills[4].absolutePath))
    private val daan = PersonEntry(8L, "Daan", setOf(hills[5].absolutePath))
    private val imported = listOf(mila, daan)
    val everybody = ScopedNamedPeople(listOf(SearchPerson("ada", "Ada"), SearchPerson("bo", "Bo")),
        { key -> photosOf.getValue(key).mapTo(HashSet()) { it.uri } })
    /** Who People says is named, as [rememberScopedNamedPeople] hands it on; the tiles keep [ROSTER] throughout. */
    var named by mutableStateOf(everybody)

    /**
     * A new library publication, as MainActivity sees it: [photos] in a new
     * list, and People unreadable until it follows (gatedForHidden, #585):
     * nobody in the list of names, while the tab holds the tiles it showed.
     */
    fun publish(photos: List<MediaRecord> = library) {
        library = photos.toList()
        named = ScopedNamedPeople(emptyList(), { null }, { awaitCancellation() }, NamedRoster.PENDING)
    }

    fun photo(id: Long, folder: String, volume: String = "external") = MediaRecord(id,
        "content://media/$volume/images/media/$id", "p$id.jpg", folder, 42L,
        1_700_000_000_000L - id * 86_400_000L, false, volumeName = volume)

    @Composable
    fun Content() = key(activity) {
        val shown = page
        val search = remember(shown) { this.search }
        val base = remember(shown, library) {
            if (shown == Page.ALBUM) library.filter { it.relativePath == HARBOUR } else library
        }
        val bottom = rememberBottomSearch(routes, shown.route, GRANTS, photoOpen)
        bar = bottom
        BottomSearchEntryActions(bottom, {}, {}, {})
        Keyboard()
        CompositionLocalProvider(LocalAtlasBottomSearch provides bottom,
            LocalSearchHistory provides (history ?: recentPictureSearches(emptyList()))) {
            if (photoOpen) Text("A photo") else Box(Modifier.fillMaxSize()) {
                Scaffold(containerColor = AtlasPageColor, bottomBar = {
                    AtlasGalleryNavigation(selected = when (shown) {
                        Page.PICTURES -> AtlasDestination.PHOTOS
                        Page.ALBUM -> AtlasDestination.ALBUMS
                        else -> AtlasDestination.PEOPLE
                    }, onSelect = {}, searchOpen = bottom.open, searchBar = { AtlasBottomSearchPanel(bottom) })
                }) { insets ->
                    Box(Modifier.padding(top = insets.calculateTopPadding())) {
                        when (shown) {
                            Page.PEOPLE -> People(search)
                            Page.PERSON -> Text("Ada's own page")
                            else -> Photos(shown, search, base)
                        }
                    }
                }
                if (keyboardDp > 0) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(keyboardDp.dp)
                    .background(Color(0xFF7A7D86)), contentAlignment = Alignment.Center) { Text("keyboard") }
            }
        }
    }

    @Composable
    private fun Photos(shown: Page, search: RotationRoutes.SearchRoute, base: List<MediaRecord>) {
        val matches = rememberOverviewMatches(search, search.active, base, library, imported, 1L, "1", named, null)
        val photos = if (search.active) matches.orEmpty() else base
        val nothing = search.active && matches?.isEmpty() == true
        Column {
            AtlasGalleryHeader(title = shown.title, headline = AtlasHeadline.Page, actions = {
                AtlasSearch(query = search.query, onQueryChange = { search.query = it },
                    historyScope = SearchHistoryScope.PHOTOS,
                    barNoMatchText = steadyNoMatchText(if (nothing) "No pictures match ${search.described}" else null,
                        pending = search.active && matches == null, page = search),
                    kept = search, onClosed = { search.clear() }, onSubmitted = { submitted += search.query },
                    scopeChip = rememberOverviewScopeChip(shown.title, base.first().takeIf { shown == Page.ALBUM }, Tile),
                    suggestionsTool = {
                        OverviewFacetPanel(search, shown.title, base, imported, named,
                            if (shown == Page.ALBUM) ScopedOwn(SearchAlbumLocation("external", HARBOUR)) else ScopedOwn(), Tile)
                    })
            })
            if (nothing) AtlasEmptyState(title = "No matching pictures")
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                for (row in photos.chunked(4)) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (cell in 0 until 4) row.getOrNull(cell).let { photo ->
                        val square = Modifier.weight(1f).aspectRatio(1f)
                        if (photo == null) Box(square) else Tile(photo, square.testTag("photo-${photo.id}"))
                    }
                }
            }
        }
    }

    @Composable
    private fun People(search: RotationRoutes.SearchRoute) = PeopleHomeScreen(
        state = PeopleHomeUiState(
            discovery = FaceDiscoveryUiState(FaceDiscoveryPhase.FINISHED, processed = 28, eligible = 28,
                observedPermissionEpoch = "synthetic"),
            profiles = imported.map { PeopleProfileUi(it.id, it.name, it.count, it.count) }),
        onOpenProfile = {},
        currentPermissionEpoch = "synthetic",
        nativePeopleReview = ROSTER, nativePeopleSourceGeneration = ROSTER.sourceGeneration,
        nativePhotoRows = photosOf.mapKeys { PersonKey(it.key) },
        importedPhotoRows = imported.associate { person ->
            person.id to library.filter { it.absolutePath in person.imagePaths }
        },
        photoPreview = Tile,
        search = search,
        albumSearch = rememberPeopleAlbumSearch(search.active, library, imported, named, null, GRANTS, CHANGES))

    /** The stand-in keyboard's window inset, once Compose listens for it. */
    @Composable
    private fun Keyboard() {
        val view = LocalView.current
        val density = LocalDensity.current
        val height = keyboardDp
        LaunchedEffect(view, height) {
            repeat(2) { withFrameNanos { } }
            fun px(dp: Int) = with(density) { dp.dp.roundToPx() }
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, px(24), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, px(24)))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px(height)))
                .setVisible(WindowInsetsCompat.Type.ime(), height > 0)
                .build()
            for (target in listOf(view, view.parent as? View)) {
                if (target != null) ViewCompat.dispatchApplyWindowInsets(target, insets)
            }
        }
    }

    companion object {
        const val HARBOUR = "Pictures/Harbour/"
        const val HILLS = "Pictures/Hills/"
        val GRANTS = GalleryMediaGrant(images = true, videos = true, selected = false)
        private val CHANGES = MutableStateFlow(0L)
        private val ROSTER = PeopleHomeSummary("synthetic", "1", mapOf(
            PersonKey("ada") to PeopleHomePerson("Ada", 5, "a".repeat(64), mediaCount = 5),
            PersonKey("bo") to PeopleHomePerson("Bo", 4, "b".repeat(64), mediaCount = 4)))

        /** A synthetic picture: its own hue, a lighter sky and a darker ground. */
        val Tile: @Composable (MediaRecord, Modifier) -> Unit = { photo, modifier ->
            val hue = photo.id * 47f % 360f
            Box(modifier.background(Brush.verticalGradient(0f to Color.hsv(hue, 0.18f, 0.93f),
                0.55f to Color.hsv(hue, 0.35f, 0.78f), 0.56f to Color.hsv((hue + 140f) % 360f, 0.35f, 0.5f),
                1f to Color.hsv((hue + 140f) % 360f, 0.45f, 0.35f))))
        }
    }
}
