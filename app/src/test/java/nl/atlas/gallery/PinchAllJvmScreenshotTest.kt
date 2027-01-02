package nl.atlas.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.PeopleActionAvailability
import nl.atlas.gallery.featurepeopleui.PeopleHelpQueues
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.PeopleProfileUi
import nl.atlas.gallery.featurepeopleui.UnknownFacesReviewScreen
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurealbums.ALBUMS_TILE_LABELS
import nl.atlas.gallery.featurealbums.AtlasAlbumsScreen
import nl.atlas.gallery.featuredesign.AtlasViewSheetContent
import nl.atlas.gallery.featuredesign.TileDensityControl
import nl.atlas.gallery.featuredesign.tileDensitySection
import nl.atlas.gallery.featurepeopleui.PEOPLE_TILE_HINTS
import nl.atlas.gallery.featurepeopleui.PEOPLE_TILE_LABELS
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PINCH-ALL (#1643): JVM renders (1080 x 2340, light and dark) of People
 * Expanded and Compact, the People View sheet and Albums Large, Medium and
 * Small, under app/build/outputs/roborazzi/. The emulator journey
 * (PinchAllEvidenceTest) is the Android proof of the pinch and anchor; these
 * let any seat see the stops without KVM. Synthetic names and painted stills.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PinchAllJvmScreenshotTest {
    private val names = listOf("Mila Jansen", "Daan de Vries", "Mum and Dad", "Sanne",
        "Joris Bakker", "Noor", "Ravi", "", "Eva", "Fien Willemsen-van der Berg")
    private val profiles = names.mapIndexed { i, name ->
        PeopleProfileUi(i + 1L, name, accessiblePhotos = 1240 - i * 97,
            confirmedPhotoReferences = 1240 - i * 97)
    }

    private fun stills(person: Long): List<MediaRecord> = listOf(4 to 3, 3 to 4, 1 to 1)
        .mapIndexed { i, (w, h) ->
            MediaRecord(person * 10 + i, "content://synthetic/${person * 10 + i}",
                "Synthetic still", "DCIM/ATLAS-SYNTHETIC/", 1L, 0L, false,
                widthPixels = w * 400, heightPixels = h * 400)
        }

    private val albums = listOf("Camera", "Screenshots", "Weekend", "Garden", "Family", "Bikes",
        "Kitchen", "Snow", "Beach days", "Market", "Concerts", "Museum", "Harbour", "Forest walks",
        "Birthdays", "Rooftops").mapIndexed { i, title ->
        AlbumSummary("Pictures/Synthetic/$title/", title, 40 + i * 7, 40 + i * 7, 0, null, false, 100L - i)
    }

    @Composable
    private fun Phone(fontScale: Float, destination: AtlasDestination, content: @Composable (Modifier) -> Unit) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().statusBarsPadding()) { content(Modifier.weight(1f)) }
                Box(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth()) {
                    AtlasGalleryNavigation(destination, onSelect = {})
                }
            }
        }
    }

    @Composable
    private fun People(stop: Int, modifier: Modifier) = PeopleHomeScreen(
        state = PeopleHomeUiState(profiles = profiles),
        onOpenProfile = {},
        importedPhotoRows = profiles.associate { it.personId to stills(it.personId) },
        photoPreview = { photo, m -> PaintedStill(photo.id, m) },
        tileDensity = TileDensityControl("people", PEOPLE_TILE_LABELS, stop),
        modifier = modifier)

    @Test fun recordsPeopleAndAlbumsStops() {
        val shots = mutableListOf<JvmScreenshotPair>()
        for (scale in listOf(1f, 2f)) {
            val pct = (scale * 100).toInt()
            shots += jvmScreenshot("pinch-1643-people-expanded-$pct") {
                Phone(scale, AtlasDestination.PEOPLE) { People(0, it) } }
            shots += jvmScreenshot("pinch-1643-people-compact-$pct") {
                Phone(scale, AtlasDestination.PEOPLE) { People(1, it) } }
            shots += jvmScreenshot("people-2527-medium-$pct") {
                Phone(scale, AtlasDestination.PEOPLE) { People(2, it) } }
            shots += jvmScreenshot("people-2527-small-$pct") {
                Phone(scale, AtlasDestination.PEOPLE) { People(3, it) } }
            shots += jvmScreenshot("pinch-1643-people-view-sheet-$pct") {
                Phone(scale, AtlasDestination.PEOPLE) { m ->
                    val control = TileDensityControl("people", PEOPLE_TILE_LABELS, 1)
                    AtlasViewSheetContent(listOf(tileDensitySection(control, PEOPLE_TILE_HINTS) {}), {}, m)
                }
            }
        }
        // As the catalogue orders them: Camera and Screenshots keep their place at the top.
        val pinned = listOf("Camera", "Screenshots")
        val lastNameFirst = albums.sortedWith(compareBy<AlbumSummary> { it.title !in pinned }
            .thenBy { if (it.title in pinned) pinned.indexOf(it.title) else 0 }.thenByDescending { it.title })
        for (stop in ALBUMS_TILE_LABELS.indices) {
            shots += jvmScreenshot("pinch-1643-albums-${ALBUMS_TILE_LABELS[stop].lowercase()}") {
                Phone(1f, AtlasDestination.ALBUMS) { m ->
                    AtlasAlbumsScreen(albums = if (stop == 1) lastNameFirst else albums,
                        sort = if (stop == 1) AlbumSort.NAME_REVERSED else AlbumSort.CUSTOM, onSort = {},
                        onOpenAlbum = {}, mediaFilter = AlbumMediaFilter.ALL, onMediaFilterChange = {},
                        coverIllustration = { a -> PaintedStill(a.latestAtMillis, Modifier.fillMaxSize()) },
                        onReorderAlbums = {}, columnsMinSize = 96.dp,
                        tileDensity = TileDensityControl("albums", ALBUMS_TILE_LABELS, stop),
                        modifier = m)
                }
            }
        }
        shots.forEach { assertTrue(it.light.exists() && it.dark.exists()) }
    }
}

/** A painted still that reads as a photo at strip size; invented, never a real photo. */
@Composable
private fun PaintedStill(seed: Long, modifier: Modifier) {
    val skies = listOf(0xFF9CC3E6 to 0xFFF4D9B0, 0xFF6F8FB8 to 0xFFE9B58E,
        0xFFB8D4E8 to 0xFFF0EEE6, 0xFF3D5A80 to 0xFFE08E6D)
    val hills = listOf(0xFF4E7D5B, 0xFF6B8F4E, 0xFF5D6E7E, 0xFF8A6D4B)
    val (top, horizon) = skies[(seed % skies.size).toInt()]
    val hill = Color(hills[((seed / 3) % hills.size).toInt()])
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(Color(top), Color(horizon))))
        drawCircle(Color(0xFFFFF3D6), size.minDimension * 0.09f,
            Offset(size.width * (0.25f + (seed % 5) * 0.12f), size.height * 0.32f))
        drawOval(hill.copy(alpha = 0.85f), Offset(-size.width * 0.2f, size.height * 0.58f),
            Size(size.width * 0.9f, size.height * 0.7f))
        drawOval(hill, Offset(size.width * 0.35f, size.height * 0.66f),
            Size(size.width * 0.95f, size.height * 0.6f))
    }
}
