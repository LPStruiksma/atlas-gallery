package nl.atlas.gallery.featuregrid

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.AtlasEvidenceHarness
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #1441: an overview of 12 or 28 columns without a photo offers no "Select precisely". The same grid first
 * shows the button over invented photos, so its absence says something. Their addresses name nothing on the
 * emulator. A component on purpose: other journeys may leave photos in the library of the whole app.
 */
@RunWith(AndroidJUnit4::class)
class PrecisionEmptyOverviewEvidenceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun anOverviewWithoutPhotosHasNoButton() {
        val photos = List(200) { i ->
            MediaRecord(i.toLong(), "content://media/external/images/media/${9_144_100_000L + i}", "Invented $i",
                "DCIM/ATLAS-TEST/", 100, 1_700_000_000_000L - i * 3_600_000L, isVideo = false)
        }
        var items by mutableStateOf(photos)
        var epoch by mutableStateOf(1L)
        var level by mutableStateOf(GridDensity.MONTH)
        var dark by mutableStateOf(false)
        compose.setContent {
            val screen = LocalDensity.current
            AtlasEvidenceHarness(dark = dark) {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch,
                    LocalDensity provides Density(screen.density, if (dark) 2f else 1f)) {
                    key(level, dark) {
                        AtlasTimelineGallery(items = items, sort = TimelineSort.NEWEST,
                            gridState = rememberLazyGridState(), onOpen = {}, modifier = Modifier.fillMaxSize(),
                            viewKey = "precision-1441-empty-$level-$dark", catalogueEpoch = epoch,
                            selectedMediaUris = null, onSelectionChange = {}, onMediaToggle = {},
                            entryDensity = level)
                    }
                }
            }
        }
        for (look in listOf("light", "dark-200")) for (stop in listOf(GridDensity.MONTH, GridDensity.YEAR)) {
            compose.runOnIdle { items = photos; epoch++; level = stop; dark = look != "light" }
            compose.awaitThat("the button over photos, $stop $look") { buttons() == 1 }
            compose.runOnIdle { items = emptyList(); epoch++ }
            compose.awaitThat("no button without photos, $stop $look") { buttons() == 0 }
            compose.awaitScreenStill("empty $stop $look")
            compose.onNodeWithTag("atlas-timeline-empty", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag(PRECISION_PILL_TAG).assertDoesNotExist()
            saveUiEvidence("precision-1441-${stop.name.lowercase()}-empty-$look.png")
        }
    }

    private fun buttons() = compose.onAllNodes(hasTestTag(PRECISION_PILL_TAG)).fetchSemanticsNodes().size
}
