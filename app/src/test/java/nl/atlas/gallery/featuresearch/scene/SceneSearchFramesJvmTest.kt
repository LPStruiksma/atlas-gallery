package nl.atlas.gallery.featuresearch.scene

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.LocalSearchControls
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchDateWindow
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaTokenizerSetup
import nl.atlas.gallery.featurevisual.nls.tokenizer.TokenizerSetupState
import nl.atlas.gallery.jvmScreenshot
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * NLS-3C (#248) design-preflight frames: the real Search controls and the real
 * scene panel composables, with synthetic stock photos (picsum, Unsplash licence)
 * standing in for the grid tiles. Writes app/build/outputs/roborazzi/scene-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SceneSearchFramesJvmTest {
    private val photos = File("../docs/design/scene-search-248/photos")
    private val mila = SearchPerson("p-mila", "Mila")
    private val daan = SearchPerson("p-daan", "Daan")
    private val query = "on dad\u2019s shoulders at the beach"
    private val summer2023 = SearchDateWindow(millis(2023, Calendar.JUNE, 1), millis(2023, Calendar.SEPTEMBER, 1))
    private val chips = LocalSearchFacets(text = query, nativePersonKeys = setOf(mila.key))
    /** Person + date, as Lukas asked (12-10): today's date chip opens the date row too. */
    private val chipsWithDate = chips.copy(dateWindow = summer2023)
    private val file = GemmaTokenizerSetup.MODEL_SIZE_BYTES

    private fun millis(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance(TimeZone.getDefault()).apply { clear(); set(year, month, day) }.timeInMillis

    private fun record(i: Int, video: Boolean = false) = MediaRecord(i.toLong(), "content://media/external/images/media/$i",
        "IMG_$i.jpg", "DCIM/Camera/", 1L, millis(2023, Calendar.JULY, 1 + i), isVideo = video,
        durationMillis = if (video) 64_000L else 0L)

    private val tiles = listOf(1005, 64, 129, 338, 65, 1011, 1025, 1012, 1027, 1040, 1062, 1074)
        .mapIndexed { i, id -> SceneTile(record(id, video = i == 2), if (i == 2) 42_000L else null, 0.31f - i * 0.01f) }

    @Composable
    private fun Screen(
        facets: LocalSearchFacets = chips,
        panel: @Composable () -> Unit = {},
        grid: List<SceneTile> = emptyList(),
        marked: Set<String> = emptySet(),
        empty: String? = null
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(top = 36.dp)) {
                LocalSearchControls(
                    filters = facets, people = emptyList(), history = EphemeralSearchHistory(),
                    onlyTheseFacesAvailable = false, onFiltersChange = {}, onSubmittedQuery = {},
                    onClearHistory = {}, modifier = Modifier.padding(top = 12.dp),
                    currentPermissionEpoch = "1", namedPeople = listOf(mila, daan),
                    hasResults = grid.isNotEmpty(), onOpenLibraryStatus = {}
                )
                panel()
                if (empty != null) Text(empty, Modifier.fillMaxWidth().padding(32.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 2.dp, end = 2.dp, top = 4.dp, bottom = 120.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(grid) { tile -> Tile(tile, tile.record.uri in marked) }
                }
            }
            AtlasGalleryNavigation(AtlasDestination.SEARCH, {}, Modifier.align(Alignment.BottomCenter))
        }
    }

    @Composable
    private fun Tile(tile: SceneTile, marked: Boolean) {
        val bitmap = BitmapFactory.decodeFile(File(photos, "p${tile.record.id}.jpg").path)
        Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(4.dp))
            .then(if (marked) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)) else Modifier)) {
            if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            tile.frameMs?.let { ms ->
                Text("\u25B6 ${ms / 60_000}:${"%02d".format(ms / 1000 % 60)}",
                    Modifier.align(Alignment.BottomEnd).padding(6.dp)
                        .background(Color(0x99000000), RoundedCornerShape(10.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
    }

    private val noActions = SceneSearchActions()

    private fun frame(name: String, content: @Composable () -> Unit) {
        val pair = jvmScreenshot(name, content)
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }

    @Test fun languageFile() = frame("scene-01-language-file") {
        Screen(panel = { SceneSearchPanel(SceneSearchState.Unavailable(query, SceneSearchProblem.NEEDS_LANGUAGE_FILE),
            SceneLanguageFile(TokenizerSetupState.Absent, file), noActions) })
    }

    @Test fun downloading() = frame("scene-02-downloading") {
        Screen(panel = { SceneSearchPanel(SceneSearchState.Unavailable(query, SceneSearchProblem.NEEDS_LANGUAGE_FILE),
            SceneLanguageFile(TokenizerSetupState.Downloading(1_900_000L), file), noActions) })
    }

    @Test fun downloadFailed() = frame("scene-03-download-failed") {
        Screen(panel = { SceneSearchPanel(SceneSearchState.Unavailable(query, SceneSearchProblem.NEEDS_LANGUAGE_FILE),
            SceneLanguageFile(TokenizerSetupState.Failed(java.net.UnknownHostException(
                "Unable to resolve host \"storage.googleapis.com\": No address associated with hostname")), file), noActions) })
    }

    @Test fun searching() = frame("scene-04-searching") {
        Screen(panel = { SceneSearchPanel(SceneSearchState.Searching(query),
            SceneLanguageFile(TokenizerSetupState.Ready, file), noActions, searchingProgress = 0.4f) })
    }

    @Test fun results() = frame("scene-05-results") {
        Screen(panel = { SceneSearchPanel(SceneSearchState.Results("s", query, tiles, 214),
            SceneLanguageFile(TokenizerSetupState.Ready, file), noActions) }, grid = tiles)
    }

    @Test fun resultsLargeFont() = frame("scene-06-results-font200") {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
            Screen(panel = { SceneSearchPanel(SceneSearchState.Results("s", query, tiles, 214),
                SceneLanguageFile(TokenizerSetupState.Ready, file), noActions) }, grid = tiles)
        }
    }

    @Test fun feedbackConsent() = frame("scene-07-feedback-consent") {
        Screen(panel = {
            SceneSearchPanel(SceneSearchState.Results("s", query, tiles, 214),
                SceneLanguageFile(TokenizerSetupState.Ready, file), noActions)
            SceneFeedbackPanel(SceneFeedbackUi.Consent, SceneFeedbackActions())
        }, grid = tiles)
    }

    @Test fun feedbackChoices() = frame("scene-08-feedback-choices") {
        Screen(panel = {
            SceneSearchPanel(SceneSearchState.Results("s", query, tiles, 214),
                SceneLanguageFile(TokenizerSetupState.Ready, file), noActions)
            SceneFeedbackPanel(SceneFeedbackUi.Choices(notes = 3), SceneFeedbackActions())
        }, grid = tiles)
    }

    @Test fun marking() = frame("scene-09-marking") {
        val marked = setOf(tiles[3].record.uri, tiles[7].record.uri)
        Screen(panel = {
            SceneFeedbackPanel(SceneFeedbackUi.Marking(marked), SceneFeedbackActions())
        }, grid = tiles, marked = marked)
    }

    @Test fun noScenes() = frame("scene-10-no-match") {
        Screen(panel = { SceneSearchPanel(SceneSearchState.Results("s", query, emptyList(), 214),
            SceneLanguageFile(TokenizerSetupState.Ready, file), noActions) },
            empty = "Try fewer words, or remove a person or the date.")
    }

    @Test fun indexOff() = frame("scene-11-index-off") {
        Screen(panel = { SceneSearchPanel(SceneSearchState.Unavailable(query, SceneSearchProblem.INDEX_OFF),
            SceneLanguageFile(TokenizerSetupState.Ready, file), noActions) })
    }

    @Test fun indexBuilding() = frame("scene-12-index-building") {
        Screen(panel = { SceneSearchPanel(SceneSearchState.Unavailable(query, SceneSearchProblem.INDEX_NOT_READY),
            SceneLanguageFile(TokenizerSetupState.Ready, file), noActions, indexProgress = 1_240 to 8_300) })
    }

    @Test fun revoked() = frame("scene-13-revoked") {
        Screen(panel = { SceneSearchPanel(SceneSearchState.Stopped(query, "REVOKED"),
            SceneLanguageFile(TokenizerSetupState.Ready, file), noActions) })
    }

    @Test fun resultsWithDate() = frame("scene-15-results-person-and-date") {
        Screen(facets = chipsWithDate, panel = { SceneSearchPanel(SceneSearchState.Results("s", query, tiles.take(5), 41),
            SceneLanguageFile(TokenizerSetupState.Ready, file), noActions) }, grid = tiles.take(5))
    }

    @Test fun lexicalFallback() = frame("scene-14-lexical-fallback") {
        // "Not now": no card; lexical words still search file, album and date.
        val lexical = tiles.take(4).map { it.copy(frameMs = null) }
        Screen(facets = LocalSearchFacets(text = "beach"), grid = lexical)
    }
}
