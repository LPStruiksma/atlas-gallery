package nl.atlas.gallery.featurepeopleui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Review of #1816: the queue counts arrive after the People rows. The help
 * card must then show at the top of the list, not land above the viewport
 * because LazyColumn anchored on the first person row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-480dpi")
class PeopleHelpCardLateArrivalTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cardArrivingAfterRowsIsShownAtTheTop() {
        var queues by mutableStateOf(PeopleHelpQueues())
        val profiles = (1L..12L).map {
            PeopleProfileUi(it, "Synthetic $it", accessiblePhotos = 50, confirmedPhotoReferences = 50)
        }
        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                PeopleHomeScreen(
                    state = PeopleHomeUiState(discovery = FaceDiscoveryUiState(
                        FaceDiscoveryPhase.FINISHED, processed = 10, eligible = 10,
                        observedPermissionEpoch = "synthetic-grant"), profiles = profiles),
                    onOpenProfile = {},
                    currentPermissionEpoch = "synthetic-grant",
                    helpQueues = queues
                )
            }
        }
        compose.onNodeWithText("Synthetic 1").assertIsDisplayed()
        compose.onNodeWithTag("atlas-people-help").assertDoesNotExist()
        compose.runOnIdle {
            queues = PeopleHelpQueues(samePersonCount = 3, onSamePerson = {},
                mixedUpGroups = 1, onMixedUpGroups = {})
        }
        compose.onNodeWithText("Help Atlas get people right").assertIsDisplayed()
        compose.onNodeWithTag("atlas-people-same-open").assertIsDisplayed()
        compose.onNodeWithText("Synthetic 1").assertIsDisplayed()
    }

    @Test fun cardShowsAboveTheEmptyPageWhenNobodyIsNamedYet() {
        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                PeopleHomeScreen(
                    state = PeopleHomeUiState(discovery = FaceDiscoveryUiState(
                        FaceDiscoveryPhase.FINISHED, processed = 10, eligible = 10,
                        unknownObservations = 4, observedPermissionEpoch = "synthetic-grant")),
                    actions = PeopleActionAvailability(mayOpenReview = true),
                    onOpenProfile = {},
                    onOpenReview = {},
                    currentPermissionEpoch = "synthetic-grant"
                )
            }
        }
        compose.onNodeWithText("No people found").assertIsDisplayed()
        compose.onNodeWithTag("atlas-people-review").assertIsDisplayed()
    }
}
