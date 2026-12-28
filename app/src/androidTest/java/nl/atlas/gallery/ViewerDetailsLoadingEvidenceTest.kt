package nl.atlas.gallery

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.DisplayPrefsRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/*
 * BRAND-V02 (#786): the Resolution row while its dimensions are still being read.
 * The loading arc sits in the value line and the divider stays under the row, so
 * "Reading…" keeps its width. Synthetic record; the provider answer is held open.
 * Renders are declared in scripts/ui-evidence.d/786-details-loading.txt.
 */

@RunWith(AndroidJUnit4::class)
class ViewerDetailsLoadingLightEvidenceTest : ViewerDetailsLoadingEvidence(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class ViewerDetailsLoadingDarkEvidenceTest : ViewerDetailsLoadingEvidence(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class ViewerDetailsLoadingDark200EvidenceTest : ViewerDetailsLoadingEvidence(dark = true, fontScale = 2f)

abstract class ViewerDetailsLoadingEvidence(private val dark: Boolean, private val fontScale: Float) {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(compose)
    private val suffix = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"

    @Test fun resolutionReadingKeepsItsWidth() {
        val one = MediaRecord(
            id = 786, uri = "content://synthetic-atlas-test/images/786",
            name = "Fictional-786.jpg", relativePath = "DCIM/Synthetic/",
            sizeBytes = 2_500_000L, takenAtMillis = 1_600_000_000_000L,
            isVideo = false
        )
        val neverAnswers = CompletableDeferred<ViewerDimensions?>()
        val reader = ViewerDimensionsReader { _, _ -> neverAnswers.await() }
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                CompositionLocalProvider(LocalViewerDimensionsReader provides reader) {
                    GalleryViewer(listOf(one), one.uri, onBack = {})
                }
            }
        }
        compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        compose.onNodeWithTag("atlas-viewer-details").assertExists()
        val reading = compose.onNodeWithText("Reading…", useUnmergedTree = true).performScrollTo()
        reading.assertIsDisplayed().assertWidthIsAtLeast(24.dp)
        compose.onNodeWithTag("atlas-details-resolution-loading", useUnmergedTree = true).assertIsDisplayed()
        // The value sits beside the arc on one line, not squeezed below or beside a divider.
        val arc = compose.onNodeWithTag("atlas-details-resolution-loading", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val text = reading.getUnclippedBoundsInRoot()
        check(text.left >= arc.right) { "Reading… $text starts before the arc ends $arc" }
        check(text.top < arc.bottom && text.bottom > arc.top) { "Reading… $text is not on the arc's line $arc" }
        compose.waitForIdle()
        saveUiEvidence("details-loading-786-$suffix.png") {
            check(compose.onAllNodes(hasText("Reading…")).fetchSemanticsNodes().isNotEmpty()) {
                "Reading… not shown at capture"
            }
        }
        neverAnswers.complete(null)
    }
}
