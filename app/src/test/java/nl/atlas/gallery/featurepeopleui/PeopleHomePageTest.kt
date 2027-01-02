package nl.atlas.gallery.featurepeopleui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import java.util.Locale
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.TileDensityControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The People page of #1221: one person large, the questions side by side, a row per person, an arrow back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-480dpi")
class PeopleHomePageTest {
    @get:Rule val compose = createComposeRule()

    private val july = 1_783_000_000_000L
    private val day = 86_400_000L
    private var order by mutableStateOf(PeopleSortChoice())
    private var size by mutableStateOf(TileDensityControl("people", PEOPLE_TILE_LABELS, PEOPLE_EXPANDED))
    private var people by mutableStateOf(listOf("Synthetic Ada" to 20, "Synthetic Ben" to 50, "Synthetic Cas" to 30)
        .mapIndexed { i, (name, photos) ->
            PeopleProfileUi(i + 1L, name, accessiblePhotos = photos, confirmedPhotoReferences = photos,
                firstAppearanceMs = july - i * 400 * day, mostRecentAppearanceMs = july + i * day)
        })
    private var fontScale by mutableStateOf(1f)
    private var opened = ""

    private fun show() = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            AtlasGalleryTheme(dark = false) {
                PeopleHomeScreen(
                    state = PeopleHomeUiState(discovery = FaceDiscoveryUiState(
                        FaceDiscoveryPhase.FINISHED, processed = 10, eligible = 10,
                        observedPermissionEpoch = "synthetic-grant"), profiles = people),
                    onOpenProfile = { opened = "person $it" },
                    currentPermissionEpoch = "synthetic-grant",
                    sortChoice = order, tileDensity = size,
                    helpQueues = PeopleHelpQueues(samePersonCount = null, onSamePerson = { opened = "same" },
                        newFaces = 0, mixedUpGroups = 1_200, onMixedUpGroups = { opened = "mixed" }),
                    onBack = { opened = "back" }
                )
            }
        }
    }

    private fun top(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    @Test fun theFirstPersonOfTheOrderIsTheLargeOneAndIsNotRepeated() {
        show()
        compose.onNodeWithText("Most pictured", useUnmergedTree = true).assertIsDisplayed()
        for (i in 1..3) compose.onAllNodesWithTag("atlas-people-profile-$i").assertCountEquals(1)
        assertTrue("Ben is the large one", top("atlas-people-profile-2").height > 2 * top("atlas-people-profile-3").height)
        assertTrue("Ben, then Cas, then Ada", top("atlas-people-profile-2").top < top("atlas-people-profile-3").top &&
            top("atlas-people-profile-3").top < top("atlas-people-profile-1").top)
        compose.onNodeWithTag("atlas-people-profile-2").performClick()
        compose.runOnIdle { assertEquals("person 2", opened) }
    }

    @Test fun aDateOrderSaysTheDateAndNamesSayNothing() {
        show()
        val line = { key: PeopleSortKey, i: Int ->
            peopleDateLine(key, PeopleSortStats(1, july - i * 400 * day, july + i * day), Locale.getDefault())!! }
        compose.runOnIdle { order = PeopleSortChoice(PeopleSortKey.MOST_RECENT, descending = true) }
        for (i in 0..2) compose.onNodeWithText(line(PeopleSortKey.MOST_RECENT, i), useUnmergedTree = true).assertExists()
        assertTrue("Cas was pictured last", top("atlas-people-profile-3").top < top("atlas-people-profile-2").top)
        compose.runOnIdle { order = PeopleSortChoice(PeopleSortKey.NAME, descending = false) }
        compose.onNodeWithText("Most pictured", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(line(PeopleSortKey.MOST_RECENT, 0), useUnmergedTree = true).assertDoesNotExist()
        // The fewest photos first: the first one is not the most pictured.
        compose.runOnIdle { order = PeopleSortChoice(PeopleSortKey.MEDIA_COUNT, descending = false) }
        compose.onNodeWithText("Most pictured", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun smallerSizesHaveNoLargePhoto() {
        show()
        compose.runOnIdle { size = TileDensityControl("people", PEOPLE_TILE_LABELS, PEOPLE_COMPACT) }
        compose.onNodeWithText("Most pictured", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(top("atlas-people-profile-2").height, top("atlas-people-profile-3").height, 1f)
    }

    @Test fun theQuestionsStandSideBySideAndUnderEachOtherInLargeText() {
        show()
        assertEquals("one line", top("atlas-people-same-open").top, top("atlas-people-needs-splitting-open").top, 1f)
        compose.onNodeWithTag("atlas-people-same-open-count", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("atlas-people-needs-splitting-open-count", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("atlas-people-review").assertDoesNotExist()
        compose.onNodeWithTag("atlas-people-same-open").performClick()
        compose.runOnIdle { assertEquals("same", opened) }
        compose.runOnIdle { fontScale = 2f }
        assertTrue("under each other", top("atlas-people-same-open").bottom <= top("atlas-people-needs-splitting-open").top + 2f)
    }

    @Test fun theArrowGoesBackAndThereIsNoMenu() {
        show()
        compose.onNodeWithTag("atlas-header-more").assertDoesNotExist()
        compose.onNodeWithTag("atlas-header-back").performClick()
        compose.runOnIdle { assertEquals("back", opened) }
    }

    @Test fun whoOvertakesTheFirstPersonShowsLargeAtTheTop() {
        show()
        compose.runOnIdle {
            people = people.map { if (it.personId == 1L) it.copy(accessiblePhotos = 90, confirmedPhotoReferences = 90) else it }
        }
        compose.onNodeWithText("Most pictured", useUnmergedTree = true).assertIsDisplayed()
        assertTrue("Ada is the large one", top("atlas-people-profile-1").height > 2 * top("atlas-people-profile-2").height)
    }

    @Test fun aSinglePersonIsTheLargeOneAndNobodyFollows() {
        people = people.take(1)
        show()
        compose.onNodeWithText("Most pictured", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithTag("atlas-people-profile-1").assertCountEquals(1)
    }
}
