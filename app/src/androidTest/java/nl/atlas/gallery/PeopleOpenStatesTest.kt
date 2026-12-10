package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.CollectionPhotoStrip
import nl.atlas.gallery.featurepeopleui.UnknownFacesReviewScreen
import nl.atlas.gallery.testkit.sampleOnFrames
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * PEOPLE-OPEN-1 (#1805): while People photo rows or the Unknown faces page are
 * still arriving, the screens say so; they never claim "No photo previews" or
 * "Faces aren't ready" for content that is only loading. Synthetic only.
 */
@RunWith(AndroidJUnit4::class)
class PeopleOpenStatesTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun loadingStripsShowPlaceholdersNeverNoPhotoPreviews() {
        var dark by mutableStateOf(false)
        var loading by mutableStateOf(true)
        compose.setContent {
            Design6SystemBars(dark)
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(16.dp)) {
                        // As a People row draws it: name and counts, then the strip.
                        androidx.compose.material3.Text("Synthetic Ada",
                            style = MaterialTheme.typography.titleMedium)
                        androidx.compose.material3.Text("1,204 photos · 31 videos",
                            style = MaterialTheme.typography.bodyMedium)
                        CollectionPhotoStrip(emptyList(), preview = { _, m -> Box(m) },
                            loading = loading)
                    }
                }
            }
        }
        for (theme in listOf(false, true)) {
            val mode = if (theme) "dark" else "light"
            compose.runOnIdle { dark = theme; loading = true }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-collection-strip-loading").assertIsDisplayed()
            compose.onNodeWithText("No photo previews").assertDoesNotExist()
            sampleOnFrames(frames = 3) { }
            saveUiEvidence("1805-people-strip-loading-$mode.png")
        }
        // Once loading ends with no accessible photo, the honest line returns.
        compose.runOnIdle { loading = false }
        compose.onNodeWithText("No photo previews").assertIsDisplayed()
    }

    @Test fun unknownFacesSaysLoadingWhileItsFirstPageArrives() {
        var dark by mutableStateOf(false)
        var refreshing by mutableStateOf(true)
        compose.setContent {
            Design6SystemBars(dark)
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        UnknownFacesReviewScreen(
                            queue = null, currentPermissionEpoch = "synthetic-epoch",
                            currentSourceGeneration = null,
                            liveReviewStateAtAction = { null },
                            reviewBackendReady = false, onDecide = {}, onClose = {},
                            refreshing = refreshing)
                    }
                }
            }
        }
        for (theme in listOf(false, true)) {
            val mode = if (theme) "dark" else "light"
            compose.runOnIdle { dark = theme; refreshing = true }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-review-loading").assertIsDisplayed()
            compose.onNodeWithTag("atlas-review-scope-pending").assertDoesNotExist()
            sampleOnFrames(frames = 3) { }
            saveUiEvidence("1805-unknown-faces-loading-$mode.png")
        }
        compose.runOnIdle { refreshing = false }
        compose.onNodeWithTag("atlas-review-scope-pending").assertIsDisplayed()
    }
}
