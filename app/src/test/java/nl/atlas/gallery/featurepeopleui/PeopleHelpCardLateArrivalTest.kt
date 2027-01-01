package nl.atlas.gallery.featurepeopleui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import nl.atlas.gallery.PeopleDiscoveryStatus
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.holdFacesToName
import org.junit.Assert.assertEquals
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

    /**
     * #2571: the host's status while it groups the faces has no counts. Nobody was named in that moment,
     * so the row "New faces to name" must stay, and the people below it must not move.
     */
    @Test fun groupingBetweenTwoScanStepsMovesNothing() {
        fun scanning(processed: Int) = PeopleDiscoveryStatus(
            FaceDiscoveryUiState(FaceDiscoveryPhase.SCANNING, processed = processed, eligible = 100,
                unknownObservations = 6, observedPermissionEpoch = "synthetic-grant"),
            "synthetic-grant", PeopleActionAvailability(mayPauseScan = true, mayOpenReview = true))
        val grouping = PeopleDiscoveryStatus(
            FaceDiscoveryUiState(FaceDiscoveryPhase.GROUPING, observedPermissionEpoch = "synthetic-grant"),
            "synthetic-grant", PeopleActionAvailability())
        var shown by mutableStateOf<PeopleDiscoveryStatus?>(scanning(10))
        val profiles = listOf(PeopleProfileUi(1, "Synthetic 1", accessiblePhotos = 50, confirmedPhotoReferences = 50))
        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                val status = requireNotNull(shown)
                PeopleHomeScreen(
                    state = PeopleHomeUiState(discovery = status.ui, profiles = profiles),
                    actions = status.actions,
                    onOpenProfile = {},
                    onOpenReview = {},
                    currentPermissionEpoch = "synthetic-grant"
                )
            }
        }
        fun place() = compose.onNodeWithTag("atlas-people-profile-1").fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithTag("atlas-people-review").assertIsDisplayed()
        val before = place()
        // Twice: the second one follows a status that was itself held.
        for (next in listOf(grouping, grouping, scanning(18), grouping)) {
            compose.runOnIdle { shown = holdFacesToName(shown, next) }
            compose.onNodeWithTag("atlas-people-review").assertIsDisplayed()
            assertEquals("the first person during ${next.ui.phase}", before, place(), 1f)
        }
        // Another photo access never shows the count of the one before; a count that was read wins.
        assertEquals(0, holdFacesToName(shown, grouping.copy(displayEpoch = "another-grant"))!!.ui.unknownObservations)
        val read = grouping.copy(ui = grouping.ui.copy(eligible = 100))
        assertEquals(0, holdFacesToName(shown, read)!!.ui.unknownObservations)
    }
}
