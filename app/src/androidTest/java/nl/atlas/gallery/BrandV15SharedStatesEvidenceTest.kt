package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import nl.atlas.gallery.testkit.captureWhole
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.atlasLoadingCount
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * BRAND-V15 (#801): the shared empty, failed-retrieval and loading states on
 * S24+ (1080 x 2340), light and dark at 100 % and 200 % font. Each state is
 * the real shared component, full width, half the screen each. Synthetic
 * copy and counts only; no photos.
 */
@RunWith(AndroidJUnit4::class)
class BrandV15SharedStatesLight100EvidenceTest : BrandV15SharedStatesJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class BrandV15SharedStatesDark100EvidenceTest : BrandV15SharedStatesJourney(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class BrandV15SharedStatesLight200EvidenceTest : BrandV15SharedStatesJourney(dark = false, fontScale = 2f)

@RunWith(AndroidJUnit4::class)
class BrandV15SharedStatesDark200EvidenceTest : BrandV15SharedStatesJourney(dark = true, fontScale = 2f)

abstract class BrandV15SharedStatesJourney(private val dark: Boolean, private val fontScale: Float) {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(compose)

    private val suffix get() = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"

    @Test fun emptyAndFailedRetrieval() {
        var browsed = 0
        var retried = 0
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                    .systemBarsPadding()) {
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        AtlasEmptyState(title = "No photos in this album yet",
                            actionLabel = "Browse photos", onAction = { browsed++ },
                            bottomInset = 0.dp, titleTag = "v15-empty-title")
                    }
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        AtlasEmptyState(title = "Couldn’t load albums",
                            actionLabel = "Try again", onAction = { retried++ },
                            bottomInset = 0.dp, titleTag = "v15-error-title")
                    }
                }
            }
        }
        compose.waitForIdle()
        // One sentence, one next step; each sentence is a heading stop for TalkBack.
        for (tag in listOf("v15-empty-title", "v15-error-title")) {
            compose.onNodeWithTag(tag).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        }
        val actions = compose.onAllNodesWithTag("atlas-empty-action")
        assertEquals(2, actions.fetchSemanticsNodes().size)
        for (i in 0..1) actions[i].assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Browse photos").performClick()
        compose.onNodeWithText("Try again").performClick()
        compose.runOnIdle { assertEquals(1, browsed); assertEquals(1, retried) }
        saveUiEvidence("v15-801-empty-error-$suffix.png") { compose.waitForIdle() }
    }

    @Test fun loadingIndeterminateAndCounted() = withAnimatorScale("0") {
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                    .systemBarsPadding()) {
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        AtlasGalleryLoading("Loading albums…", bottomInset = 0.dp)
                    }
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        AtlasGalleryLoading("Finding faces", bottomInset = 0.dp,
                            done = 7_140, total = 12_305)
                    }
                }
            }
        }
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag("atlas-quiet-loading-line").fetchSemanticsNodes().size == 2
        }
        val count = requireNotNull(atlasLoadingCount(7_140, 12_305))
        compose.onNodeWithText("Finding faces, $count").assertExists()
        compose.onNodeWithText("Loading albums…").assertExists()
        // Unknown total: indeterminate. Real count: the sphere sits at 58 %.
        val arcs = compose.onAllNodesWithTag("atlas-loading-arc", useUnmergedTree = true)
        assertEquals(2, arcs.fetchSemanticsNodes().size)
        arcs[0].assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,
            ProgressBarRangeInfo.Indeterminate))
        val known = arcs[1].fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(7_140f / 12_305f, known.current, 0.001f)
        // The whole loading state announces its line, count included.
        val states = compose.onAllNodesWithTag("atlas-quiet-loading").fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.StateDescription] }
        assertEquals(listOf("Loading albums…", "Finding faces, $count"), states)
        // Remove animations: nothing moves on its own.
        val first = arcs[0].captureWhole().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(800L)
        val second = arcs[0].captureWhole().asAndroidBitmap()
        assertTrue("the indeterminate sphere moved with animations removed", first.sameAs(second))
        saveUiEvidence("v15-801-loading-$suffix.png") { compose.waitForIdle() }
    }
}
