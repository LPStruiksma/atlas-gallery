package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureorganization.MediaLocationRetryDialog
import nl.atlas.gallery.featureorganization.MediaLocationSettingsDialog
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import nl.atlas.gallery.testkit.DisplayPrefsRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #1460: the denied-location continuation at S24+ size, light and dark, at 100 %
 * and 200 % font: the copy result with its "Retry location access" action, the
 * retry dialog's "Open Settings" variant and the Settings dialog. These are the
 * production composables MainActivity shows; the journeys
 * (SelectionMoveRepublication*JourneyTest) capture the 100 % "Allow" variant in
 * the real Activity. Synthetic text only.
 */
@RunWith(AndroidJUnit4::class)
class MediaLocationContinuationLight100EvidenceTest : MediaLocationContinuationJourney(false, 1f)

@RunWith(AndroidJUnit4::class)
class MediaLocationContinuationDark100EvidenceTest : MediaLocationContinuationJourney(true, 1f)

@RunWith(AndroidJUnit4::class)
class MediaLocationContinuationLight200EvidenceTest : MediaLocationContinuationJourney(false, 2f)

@RunWith(AndroidJUnit4::class)
class MediaLocationContinuationDark200EvidenceTest : MediaLocationContinuationJourney(true, 2f)

abstract class MediaLocationContinuationJourney(private val dark: Boolean, private val fontScale: Float) {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(compose)

    private val suffix get() = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"
    private var dialog by mutableStateOf(0)

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    @Test fun deniedResultRetryAndSettingsKeepEveryActionVisible() {
        // The result's 8 s timer must not run out between capture looks.
        compose.mainClock.autoAdvance = false
        val messages = SelectionResultMessages()
        messages.show("Copied 2 items to Holiday 2019 · Location may be missing from 2 copied items",
            retryMediaLocation = true)
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                    .systemBarsPadding()) {
                    SelectionResultSnackbarHost(messages, Modifier.align(Alignment.BottomCenter),
                        onRetryLocation = {})
                }
                when (dialog) {
                    1 -> MediaLocationRetryDialog(settings = true, onAllow = {}, onNotNow = {})
                    2 -> MediaLocationSettingsDialog(onOpenSettings = {}, onNotNow = {})
                }
            }
        }
        repeat(3) { frame() }

        // Result: the full text and the action, the action on its own line, a 48 dp target.
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val text = compose.onNodeWithTag("atlas-selection-result-text").assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val retry = compose.onNodeWithTag("atlas-selection-location-retry").assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
        check(retry.top >= text.bottom) { "Retry $retry overlaps the result text $text" }
        check(retry.left >= root.left && retry.right <= root.right) { "Retry $retry outside $root" }
        check(text.left >= root.left && text.right <= root.right) { "Text $text outside $root" }
        saveUiEvidence("media-location-1460-continuation-$suffix-result.png") { frame() }

        dialog = 1
        repeat(3) { frame() }
        compose.onNodeWithTag("atlas-copy-location-retry-allow").assertIsDisplayed()
        compose.onNodeWithTag("atlas-copy-location-retry-not-now").assertIsDisplayed()
        saveUiEvidence("media-location-1460-continuation-$suffix-retry-settings.png") { frame() }

        dialog = 2
        repeat(3) { frame() }
        compose.onNodeWithTag("atlas-copy-location-settings-open").assertIsDisplayed()
        compose.onNodeWithTag("atlas-copy-location-settings-not-now").assertIsDisplayed()
        saveUiEvidence("media-location-1460-continuation-$suffix-settings.png") { frame() }
    }
}
