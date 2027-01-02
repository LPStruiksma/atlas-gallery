package nl.atlas.gallery.featurepeopleui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.TileDensityControl
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.SearchPeople
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** GROUPS-1C (#2519): People narrowed to one association, over forty invented people. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w384dp-h832dp-xxhdpi")
class PeopleByAssociationTest {
    @get:Rule val compose = createComposeRule()

    private val roster = PeopleHomeSummary(GRANT, "generation", (1..40).associate { i ->
        PersonKey("person-$i") to PeopleHomePerson("Person %02d".format(i), 5, "%064x".format(i), mediaCount = 100 - i)
    }, unnamed = listOf(PeopleHomeGroup("%064x".format(99), 9)))
    private val family = mapOf("person-3" to PersonGroups("Mother", setOf("Family")),
        "person-30" to PersonGroups("Brother", setOf("Family", "Rowing Club")), "person-7" to PersonGroups("Friend"))
    private var groups: PersonGroupState? by mutableStateOf(PersonGroupState(family))
    private val grid = LazyGridState()
    private val choice = PeopleGroupChoice()
    private val search = ScopedSearchState()

    private fun open(size: Int = 2) = compose.setContent {
        AtlasGalleryTheme(dark = false) {
            PeopleHomeScreen(
                state = PeopleHomeUiState(discovery = FaceDiscoveryUiState(FaceDiscoveryPhase.FINISHED,
                    processed = 10, eligible = 10, observedPermissionEpoch = GRANT)),
                onOpenProfile = {}, currentPermissionEpoch = GRANT, gridState = grid,
                nativePeopleReview = roster, nativePeopleSourceGeneration = "generation",
                helpQueues = PeopleHelpQueues(samePersonCount = 3, onSamePerson = {}),
                tileDensity = TileDensityControl("people", PEOPLE_TILE_LABELS, size),
                search = search, group = choice,
                peopleWords = SearchPeople(emptyList(), groups))
        }
    }

    private fun shown(): List<String> = compose.onAllNodes(hasTestTag("atlas-native-person-album"))
        .fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.ContentDescription)!!.joinToString().substringBefore(",") }

    private fun show(what: String) {
        compose.onNodeWithTag("atlas-people-view").performClick()
        compose.onNodeWithTag("atlas-people-show-$what").performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun onlyItsPeopleShowAndEverybodyComesBackAtTheSamePlace() {
        open()
        compose.onNodeWithTag("atlas-people-home").performScrollToIndex(20)
        val place = compose.runOnIdle { grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset }
        show("group:label:family")
        assertEquals(listOf("Person 03", "Person 30"), shown())
        compose.onNodeWithTag("atlas-people-help").assertDoesNotExist()
        compose.onNodeWithTag("atlas-people-unnamed").assertDoesNotExist()
        compose.onNodeWithText("Family \u00B7 2", useUnmergedTree = true).assertIsDisplayed()
        // Another one, from its own chip; the place to come back to is still that of the whole list.
        // At its words: letters have no real width here, so its middle is already the cross.
        compose.onNodeWithTag("atlas-search-group-chip").performTouchInput { click(centerLeft + Offset(8f, 0f)) }
        compose.onNodeWithTag("atlas-people-show-group:label:rowing club").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf("Person 30"), shown())
        compose.onNodeWithTag("atlas-search-group-remove", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-search-group-chip").assertDoesNotExist()
        assertEquals(place, compose.runOnIdle { grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset })
    }

    /** As rows the first person is one large photo, which is another person in the association. */
    @Test fun theRowsComeBackAtTheSamePlaceToo() {
        open(PEOPLE_EXPANDED)
        compose.onNodeWithText("40").assertIsDisplayed()
        compose.onNodeWithTag("atlas-people-home").performScrollToIndex(12)
        val place = compose.runOnIdle { grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset }
        show("group:label:family")
        assertEquals(listOf("Person 03", "Person 30"), shown())
        compose.onNodeWithText("2").assertIsDisplayed()
        show("everyone")
        assertEquals(place, compose.runOnIdle { grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset })
        compose.onNodeWithText("40").assertIsDisplayed()
    }

    @Test fun theListIsSearchedByRoleAndAssociationToo() {
        open()
        compose.runOnIdle { search.query = "my fam" }
        compose.waitForIdle()
        assertEquals(listOf("Person 03", "Person 30"), shown())
        compose.runOnIdle { search.query = "mother" }
        compose.waitForIdle()
        assertEquals(listOf("Person 03"), shown())
        compose.runOnIdle { search.query = "" }
        show("group:label:rowing club")
        compose.runOnIdle { search.query = "mother" }
        compose.waitForIdle()
        assertEquals("she does not row", emptyList<String>(), shown())
    }

    @Test fun anAssociationNobodyHasAnyMoreShowsEverybodyAgain() {
        open()
        show("group:label:rowing club")
        assertEquals(1, shown().size)
        compose.runOnIdle { groups = null }
        compose.waitForIdle()
        assertEquals("not read yet: nobody is shown in its name", emptyList<String>(), shown())
        compose.runOnIdle { groups = PersonGroupState(family - "person-30") }
        compose.waitForIdle()
        assertNull(choice.id)
        assertEquals("Person 01", shown().first())
    }

    @Test fun withoutAssociationsTheSheetOffersNothingMore() {
        groups = PersonGroupState(mapOf("person-7" to PersonGroups("Friend")))
        open()
        compose.onNodeWithTag("atlas-people-view").performClick()
        compose.onNodeWithTag("atlas-view-people-0").assertIsDisplayed()
        compose.onNodeWithText("Show").assertDoesNotExist()
    }

    private companion object { const val GRANT = "synthetic-grant" }
}
