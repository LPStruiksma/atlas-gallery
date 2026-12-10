package nl.atlas.gallery

import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * SORT-1P (#1796): the person page carries the same sort control as Pictures,
 * and its grid follows the choice. Renders the brief's states at Galaxy S24+
 * size: closed, open, after "Size" (largest first), light, dark, 200% font,
 * and a person with one photo. Names and photos are invented; the page gets
 * its photos already ordered, as NativePersonAlbumRoute delivers them.
 */
@RunWith(AndroidJUnit4::class)
class PersonPageSortEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val photos = (1L..30L).map { id ->
        MediaRecord(id, "content://synthetic/person/$id", "IMG_$id.jpg", "DCIM/Camera/",
            sizeBytes = (id * 7_919L % 31L + 1L) * 350_000L,
            takenAtMillis = 1_700_000_000_000L + id * 3L * 86_400_000L,
            isVideo = id % 9 == 0L, modifiedAtSeconds = 1_700_000_000L + (31 - id) * 3_600L)
    }

    @Test fun personPageSortClosedOpenAndBySizeInBothThemesAndLargeFont() {
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        var onePhoto by mutableStateOf(false)
        var sort by mutableStateOf(MediaSort.default)
        var seed by mutableLongStateOf(12345L)
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasEvidenceHarness(dark = dark) {
                    val source = if (onePhoto) photos.take(1) else photos
                    PersonPageScreen(
                        ui = PersonPageUi(name = if (onePhoto) "Noor" else "Sam Verbeek",
                            items = personPageOrder(source.sortedByDescending { it.takenAtMillis },
                                sort, seed),
                            hidden = false, mayHide = true),
                        gridState = rememberLazyGridState(),
                        catalogueEpoch = 1L,
                        portrait = {},
                        onBack = {}, onOpen = {}, onDialog = {}, nameDialog = {},
                        mergePicker = {}, onHide = {}, selectedUris = null,
                        onSelectionChange = {}, onRemoveSelected = null, confirmMerge = {},
                        sort = sort, onSort = { sort = it }, onShuffle = { seed++ }
                    )
                }
            }
        }
        for ((theme, scale) in listOf("light" to 1f, "dark" to 1f, "light-font200" to 2f,
                "dark-font200" to 2f)) {
            compose.runOnIdle {
                dark = theme.startsWith("dark"); fontScale = scale
                onePhoto = false; sort = MediaSort.default
            }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-photos-sort").assertExists()
            saveUiEvidence("sort-1p-person-closed-$theme.png")
            compose.onNodeWithTag("atlas-photos-sort").performClick()
            compose.onNodeWithTag("atlas-photos-sort-sheet").assertExists()
            compose.waitForIdle()
            saveUiEvidence("sort-1p-person-open-$theme.png")
            compose.onNodeWithTag("atlas-media-sort-size").performClick()
            compose.waitForIdle()
            compose.runOnIdle {
                assertEquals(MediaSort(MediaSortKey.SIZE, SortDirection.DESCENDING), sort)
            }
            compose.onNodeWithTag("atlas-photos-sort-sheet").assertDoesNotExist()
            saveUiEvidence("sort-1p-person-size-largest-$theme.png")
        }
        compose.runOnIdle {
            dark = false; fontScale = 1f; onePhoto = true; sort = MediaSort.default
        }
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-photos-sort").assertExists()
        saveUiEvidence("sort-1p-person-one-photo-light.png")
    }
}
