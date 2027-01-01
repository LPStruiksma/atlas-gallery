package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #631 rendered proof at the owner's Galaxy S24+ size (1080×2340): with a few
 * photos that have no fixed MediaStore ID, "Search by what is in a photo" stays
 * on in Settings, counts the rest and says in plain words what was left out and why.
 * The numbers are invented; no photo is read.
 */
@RunWith(AndroidJUnit4::class)
class VisualIndexEvidenceTest {
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun leftOutPhotosAreCountedAndTheSwitchStaysOn() {
        compose.setContent {
            AtlasGalleryTheme(dark = true) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AtlasSettingsScreen(
                        scan = FaceDiscoveryUiState(FaceDiscoveryPhase.SCANNING),
                        onPauseScan = {}, onResumeScan = null,
                        visualIndexOn = true, versionName = "synthetic", onVisualIndex = {}, onDiagnostics = {},
                        scanHasSavedOptIn = true,
                        visualStatus = VisualIndexStatus(
                            enabled = true, mayEnable = true,
                            done = 18_204, total = 251_312, skipped = 3, leftOut = 46))
                }
            }
        }
        compose.waitUntil(20_000) {
            compose.onAllNodes(hasTestTag("atlas-people-visual-index"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("atlas-people-visual-index").assertIsOn()
        assertTrue(compose.onAllNodesWithText("46 photos left out", substring = true)
            .fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("provenance", substring = true)
            .fetchSemanticsNodes().isEmpty())
        compose.waitForIdle()
        saveUiEvidence("visual-index-left-out.png")
    }
}
