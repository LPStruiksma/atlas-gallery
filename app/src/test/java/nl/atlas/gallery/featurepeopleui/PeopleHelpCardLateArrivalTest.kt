package nl.atlas.gallery.featurepeopleui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import nl.atlas.gallery.PeopleDiscoveryStatus
import nl.atlas.gallery.SamePersonCount
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.MixedGroup
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster
import nl.atlas.gallery.holdFacesToName
import nl.atlas.gallery.rememberPeopleHelpQueues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
     * so the row "New faces to name" must stay, and the people below it must not move. Nor when a photo
     * was added in between (#2676): the scan then has a new epoch, and the page still has the old people.
     */
    @Test fun groupingBetweenTwoScanStepsMovesNothing() {
        fun scanning(processed: Int, epoch: String) = PeopleDiscoveryStatus(
            FaceDiscoveryUiState(FaceDiscoveryPhase.SCANNING, processed = processed, eligible = 100,
                unknownObservations = 6, observedPermissionEpoch = epoch),
            epoch, PeopleActionAvailability(mayPauseScan = true, mayOpenReview = true), photoAccess = "full")
        fun uncounted(phase: FaceDiscoveryPhase, epoch: String) = PeopleDiscoveryStatus(
            FaceDiscoveryUiState(phase, observedPermissionEpoch = epoch),
            epoch, PeopleActionAvailability(), photoAccess = "full")
        var shown by mutableStateOf<PeopleDiscoveryStatus?>(scanning(10, "one"))
        val profiles = twoPeople
        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                val status = requireNotNull(shown)
                PeopleHomeScreen(
                    state = PeopleHomeUiState(discovery = status.ui, profiles = profiles),
                    actions = status.actions,
                    onOpenProfile = {},
                    onOpenReview = {},
                    currentPermissionEpoch = "one",
                    scanPermissionEpoch = status.displayEpoch
                )
            }
        }
        fun place() = placeBelowTheCard()
        compose.onNodeWithTag("atlas-people-review").assertIsDisplayed()
        val before = place()
        val grouping = uncounted(FaceDiscoveryPhase.GROUPING, "one")
        // Twice: the second one follows a status that was itself held.
        for (next in listOf(grouping, grouping, scanning(18, "one"), grouping,
            uncounted(FaceDiscoveryPhase.GROUPING, "two"), uncounted(FaceDiscoveryPhase.QUEUED, "three"),
            scanning(20, "three"), uncounted(FaceDiscoveryPhase.QUEUED, "three"))) {
            compose.runOnIdle { shown = holdFacesToName(shown, next) }
            compose.onNodeWithTag("atlas-people-review").assertIsDisplayed()
            assertEquals("the person below the card during ${next.ui.phase} of ${next.displayEpoch}", before, place(), 1f)
        }
        // Another photo access never shows the count of the one before; a count that was read wins.
        for (access in listOf("another", null)) assertEquals(0,
            holdFacesToName(shown, grouping.copy(photoAccess = access))!!.ui.unknownObservations)
        assertEquals(0, holdFacesToName(shown, grouping.copy(counted = true))!!.ui.unknownObservations)
        // Without photo access, or switched off, nothing is kept.
        for (phase in listOf(FaceDiscoveryPhase.PERMISSION_REQUIRED, FaceDiscoveryPhase.READY, FaceDiscoveryPhase.FAILED))
            assertEquals(uncounted(phase, "three"), holdFacesToName(shown, uncounted(phase, "three")))
    }

    /**
     * #2676: a new or deleted photo makes a new list of people. Until its groups are read and counted, the
     * rows "Same person?" and "Mixed-up groups" stay, and the people below them do not move.
     */
    @Test fun aChangeOfTheLibraryMovesNothing() {
        fun groups(epoch: String, mixed: Boolean = true) = PeopleClusterReviewState(epoch, "generation-$epoch",
            FaceClusterState("m", 4, ClusterPolicy.SFACE_MEASURED.copy(metric = null),
                (1..9).associate { face(it) to FaceEmbedding(face(it), "m", look(it), 0f, it.toLong()) },
                listOf(1..3, 4..6, 7..9).map { ids ->
                    UnknownFaceCluster(FaceClusterId(face(ids.first)), ids.map(::face), null) },
                ClusterReviewFacts(mixedGroups = if (mixed) setOf(MixedGroup.of((7..9).map(::face))) else emptySet())),
            emptyMap())
        val count = SamePersonCount()
        var state by mutableStateOf<PeopleClusterReviewState?>(groups("one"))
        var access by mutableStateOf<String?>("full")
        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                PeopleHomeScreen(
                    state = PeopleHomeUiState(discovery = FaceDiscoveryUiState(
                        FaceDiscoveryPhase.FINISHED, processed = 10, eligible = 10,
                        observedPermissionEpoch = "synthetic-grant"), profiles = twoPeople),
                    onOpenProfile = {},
                    currentPermissionEpoch = "synthetic-grant",
                    helpQueues = rememberPeopleHelpQueues(count, state, access, {}, {})
                )
            }
        }
        fun place() = placeBelowTheCard()
        fun counted() = compose.waitUntil(20_000) {
            compose.onAllNodesWithTag("atlas-people-same-open").fetchSemanticsNodes().isNotEmpty() &&
                count.of(state, access) == 1
        }
        counted()
        compose.onNodeWithTag("atlas-people-needs-splitting-open").assertIsDisplayed()
        val before = place()
        // No list, then the new one of which nothing is counted yet, twice: photos come one after another.
        for (next in listOf(null, groups("two"), null, null, groups("three"))) {
            compose.mainClock.autoAdvance = false
            compose.runOnUiThread { state = next }
            repeat(3) {
                compose.mainClock.advanceTimeByFrame()
                compose.onNodeWithTag("atlas-people-same-open").assertIsDisplayed()
                compose.onNodeWithTag("atlas-people-needs-splitting-open").assertIsDisplayed()
                assertEquals("the person below the card with the list ${next?.permissionEpoch}", before, place(), 1f)
            }
            compose.mainClock.autoAdvance = true
        }
        counted()
        assertEquals(before, place(), 1f)
        // What was read wins, and no number outlives the photo access it was counted under.
        compose.runOnIdle { state = groups("four", mixed = false) }
        compose.onNodeWithTag("atlas-people-needs-splitting-open").assertDoesNotExist()
        compose.runOnIdle { state = null }
        compose.onNodeWithTag("atlas-people-needs-splitting-open").assertDoesNotExist()
        compose.onNodeWithTag("atlas-people-same-open").assertIsDisplayed()
        compose.runOnIdle { access = "another" }
        compose.onNodeWithTag("atlas-people-help").assertDoesNotExist()
        compose.runOnIdle { access = null }
        compose.onNodeWithTag("atlas-people-help").assertDoesNotExist()
    }

    /** The first one is the large photo above the card, the second one the first row below it. */
    private val twoPeople = (1L..2L).map {
        PeopleProfileUi(it, "Synthetic $it", accessiblePhotos = 50, confirmedPhotoReferences = 50)
    }

    private fun placeBelowTheCard(): Float {
        val card = compose.onNodeWithTag("atlas-people-help").fetchSemanticsNode().boundsInRoot
        val person = compose.onNodeWithTag("atlas-people-profile-2").fetchSemanticsNode().boundsInRoot
        assertTrue("$person is below $card", person.top >= card.bottom)
        return person.top
    }

    private fun face(number: Int) = NativeFaceObservationId("%032x".format(number))

    /** Faces 1 to 6 look alike, in two groups; 7 to 9 are somebody else. */
    private fun look(number: Int) = FloatArray(4) { if (it == (number - 1) / 6) 1f else 0f }
}
