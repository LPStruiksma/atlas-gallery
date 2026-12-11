package nl.atlas.gallery.featurepeopleui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.saveUiEvidence
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

/**
 * Synthetic-only UI regression: X can retain the exact same private face_uid
 * across a revoke/regrant when unchanged source detections remain valid.
 * A preview remembered for the old grant must NEVER survive as the new crop.
 *
 * This test deliberately has no MediaStore grants, user photos, detector or DB.
 */
class UnknownFacesReviewScreenStateTest {
    private val compose = createComposeRule()
    // Match the fixed S24+ dimensions required by the UI-evidence capture helper.
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private fun page(epoch: String, generation: String): NativeFaceReviewQueue {
        val candidate = DetectedFaceReviewCandidate(
            key = DetectedFaceReviewKey(
                nativeFaceUid = "a".repeat(32), // same UID across both grants
                canonicalMediaKey = "atlas-face-media-v1:" + "b".repeat(64),
                sourceRevision = "atlas-face-rev-v1:" + "c".repeat(64),
                detectorVersion = "test-model",
                permissionEpoch = epoch,
                ordinal = 0
            ),
            title = "Unknown face", explanation = "Not identified"
        )
        return NativeFaceReviewQueue(
            epoch, generation, listOf(candidate), 1, hasMore = false
        )
    }

    @Test fun absentOrStalePageShowsUsefulReturnPathWithoutLeakingRows() {
        var displayedPage by mutableStateOf<NativeFaceReviewQueue?>(null)
        var activeEpoch by mutableStateOf("grant-A")
        var dark by mutableStateOf(false)
        var backedOut = false
        compose.setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    UnknownFacesReviewScreen(
                        queue = displayedPage,
                        currentPermissionEpoch = activeEpoch,
                        currentSourceGeneration = "index-A",
                        liveReviewStateAtAction = { null },
                        reviewBackendReady = false,
                        onDecide = {},
                        onClose = { backedOut = true }
                    )
                }
            }
        }
        // ONE-6A (#1806): the shared loading state, and no explainer paragraph.
        val message = "Getting faces ready"
        compose.onNodeWithText(message).assertExists()
        compose.onNodeWithTag("atlas-review-loading-arc", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("atlas-unknown-faces-safety-note").assertDoesNotExist()
        compose.onNodeWithText("Check face discovery", substring = true).assertDoesNotExist()
        compose.onNodeWithText(
            "Review is unavailable until the current photo selection and face index are confirmed."
        ).assertDoesNotExist()
        compose.waitForIdle()
        saveUiEvidence("people-260-pending-light.png")

        compose.runOnIdle { displayedPage = page("grant-A", "index-A") }
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.onNodeWithText("Unknown face").assertExists()
        compose.waitForIdle()
        saveUiEvidence("people-260-ready-light.png")
        compose.runOnIdle { dark = true }
        compose.waitForIdle()
        saveUiEvidence("people-260-ready-dark.png")

        // A replaced grant must suppress every row, not keep a stale thumbnail.
        compose.runOnIdle { activeEpoch = "grant-B" }
        compose.onNodeWithText(message).assertExists()
        compose.onNodeWithText("Unknown face").assertDoesNotExist()
        compose.onNodeWithTag("atlas-review-scope-pending").assertExists()
        compose.waitForIdle()
        saveUiEvidence("people-260-pending-dark.png")
        compose.onNodeWithText("Back to People").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to People").performClick()
        compose.runOnIdle { assertTrue(backedOut) }
    }

    @Test fun regrantWithSameNativeUidDropsOldRememberedPreview() {
        var livePage by mutableStateOf(page("grant-A", "index-A"))
        compose.setContent {
            MaterialTheme {
                UnknownFacesReviewScreen(
                    queue = livePage,
                    currentPermissionEpoch = livePage.permissionEpoch,
                    currentSourceGeneration = livePage.sourceGeneration,
                    liveReviewStateAtAction = { null },
                    reviewBackendReady = false,
                    onDecide = {},
                    onClose = {},
                    // Simulate a decoder/crop with remembered source-bound state:
                    // a reused LazyColumn slot would incorrectly show grant A.
                    sourcePreview = { candidate ->
                        val firstSeenGrant = remember { candidate.key.permissionEpoch }
                        Text("Preview authorized by $firstSeenGrant")
                    }
                )
            }
        }
        compose.onNodeWithText("Preview authorized by grant-A").assertExists()
        compose.runOnIdle {
            livePage = page("grant-B", "index-B")
        }
        compose.onNodeWithText("Preview authorized by grant-B").assertExists()
        compose.onNodeWithText("Preview authorized by grant-A").assertDoesNotExist()
    }

    @Test fun nextPageWithReusedUidDropsOldRememberedPreviewInSameGrant() {
        var livePage by mutableStateOf(page("grant-C", "index-C"))
        var revision by mutableStateOf("review-page-one")
        compose.setContent {
            MaterialTheme {
                UnknownFacesReviewScreen(
                    queue = livePage,
                    currentPermissionEpoch = "grant-C",
                    currentSourceGeneration = "index-C",
                    liveReviewStateAtAction = { null },
                    reviewBackendReady = false,
                    onDecide = {},
                    onClose = {},
                    sourcePreview = {
                        // A distinct read-only page, even in one grant, must
                        // get its own remembered crop/preview scope.
                        val initialRevision = remember { revision }
                        Text("Preview $initialRevision")
                    }
                )
            }
        }
        compose.onNodeWithText("Preview review-page-one").assertExists()
        compose.runOnIdle {
            revision = "review-page-two"
            livePage = page("grant-C", "index-C")
        }
        compose.onNodeWithText("Preview review-page-two").assertExists()
        compose.onNodeWithText("Preview review-page-one").assertDoesNotExist()
    }

    @Test fun emptyNativePageDistinguishesZeroPendingFromLastPaginationPage() {
        var current by mutableStateOf(
            NativeFaceReviewQueue("grant-D", "index-D", emptyList(), 0, false)
        )
        compose.setContent {
            MaterialTheme {
                UnknownFacesReviewScreen(
                    queue = current,
                    currentPermissionEpoch = "grant-D",
                    currentSourceGeneration = "index-D",
                    liveReviewStateAtAction = { null },
                    reviewBackendReady = false,
                    onDecide = {},
                    onClose = {}
                )
            }
        }
        compose.onNodeWithText(
            "0 faces to review"
        ).assertExists()
        compose.onNodeWithText(
            "No unknown-face observations are awaiting review."
        ).assertExists()
        compose.runOnIdle {
            // An exhausted terminal page can be empty even though the current
            // authorized index still contains pending observations elsewhere.
            current = NativeFaceReviewQueue(
                "grant-D", "index-D", emptyList(), 5, false
            )
        }
        compose.onNodeWithText(
            "5 faces to review"
        ).assertExists()
        compose.onNodeWithText("No more unknown faces on this page.").assertExists()
        compose.onNodeWithText(
            "No unknown-face observations are awaiting review."
        ).assertDoesNotExist()
    }

    @Test fun copyJ1ReadOnlyCountAndUnavailableMoreFaces() {
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        val seed = page("grant-A", "index-A")
        val queue = NativeFaceReviewQueue("grant-A", "index-A", seed.candidates,
            123456, hasMore = true)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    Surface(Modifier.fillMaxSize()) {
                        UnknownFacesReviewScreen(
                            queue = queue,
                            currentPermissionEpoch = "grant-A",
                            currentSourceGeneration = "index-A",
                            liveReviewStateAtAction = { null },
                            reviewBackendReady = false,
                            onDecide = { error("View-only must not allow review") },
                            onClose = {}
                        )
                    }
                }
            }
        }
        val count = "123456 faces to review"
        val unavailable = "More faces to review, but you can't view them right now."
        val list = compose.onNodeWithTag("atlas-unknown-face-review-screen")
        for (theme in listOf(false, true)) {
            for (scale in listOf(1f, 2f)) {
                compose.runOnIdle { dark = theme; fontScale = scale }
                val suffix = "${if (theme) "dark" else "light"}-${(scale * 100).toInt()}"
                compose.onNodeWithText("New faces").assertIsDisplayed()
                compose.onNodeWithTag("atlas-unknown-faces-safety-note").assertDoesNotExist()
                list.performScrollToNode(hasText(count))
                compose.onNodeWithText(count).assertIsDisplayed()
                compose.onNodeWithTag("atlas-review-read-only").assertIsDisplayed()
                compose.onNodeWithText("You can look at faces, but can't review them right now.").assertIsDisplayed()
                compose.waitForIdle()
                saveUiEvidence("copy-j1-unknown-count-$suffix.png")
                list.performScrollToNode(hasText(unavailable))
                compose.onNodeWithText(unavailable).assertIsDisplayed()
                compose.onNodeWithText("View only").assertIsDisplayed()
                compose.onNodeWithText("More unknown faces").assertDoesNotExist()
                compose.waitForIdle()
                saveUiEvidence("copy-j1-unknown-more-$suffix.png")
            }
        }
    }

}
