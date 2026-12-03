package nl.atlas.gallery.featurealbums

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.AtlasEvidenceHarness
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.awaitStatusBarIconInk
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.PeopleProfileUi
import nl.atlas.gallery.featurepeopleui.PeopleSortChoice
import nl.atlas.gallery.featurepeopleui.PeopleSortKey
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Existing People category screen, with a 500-member synthetic metadata roster. */
@RunWith(AndroidJUnit4::class)
class CollectionsRosterEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule())
        .around(S24DisplayRule()).around(compose)

    @Test fun countRecentAndScopedSearchKeepPortraitCompositionLazy() {
        val profiles = (1L..500L).map { id ->
            PeopleProfileUi(id, "Synthetic member $id", id.toInt(), id.toInt(),
                firstAppearanceMs = 1L, mostRecentAppearanceMs = 501L - id)
        }
        val sort = mutableStateOf(PeopleSortChoice(PeopleSortKey.MEDIA_COUNT, true))
        val drawn = mutableSetOf<Long>()
        val opened = mutableListOf<Long>()
        compose.setContent {
            AtlasEvidenceHarness(dark = false) {
                PeopleHomeScreen(
                    state = PeopleHomeUiState(profiles = profiles),
                    onOpenProfile = { opened += it },
                    sortChoice = sort.value, onSortChoice = { sort.value = it },
                    portrait = { person ->
                        SideEffect { drawn += person.personId }
                        Box(Modifier.fillMaxSize())
                    }
                )
            }
        }
        compose.onNodeWithTag("atlas-people-profile-500").assertExists()
        compose.runOnIdle { assertTrue(drawn.size in 1 until 500) }
        capture("l5f-roster-count-light.png")

        compose.onNodeWithTag("atlas-people-sort-open").performClick()
        compose.onNodeWithTag("atlas-people-sort-MOST_RECENT-desc")
            .performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(PeopleSortChoice(PeopleSortKey.MOST_RECENT, true), sort.value)
        }
        // The lazy list may keep its old keyed first row across a sort.
        // Return to index zero to assert the first result of the new order.
        compose.onNodeWithTag("atlas-people-home")
            .performScrollToIndex(0)
        compose.onNodeWithTag("atlas-people-profile-1").assertExists()
        capture("l5f-roster-recent-light.png")

        compose.onNodeWithTag("atlas-search-expand").performClick()
        compose.typeText(hasTestTag("atlas-scoped-search-field"),
            "Synthetic member 487", KeyboardAfter.Hidden)
        compose.onNodeWithTag("atlas-people-profile-487").assertExists()
        compose.onNodeWithTag("atlas-people-profile-1").assertDoesNotExist()
        capture("l5f-roster-search-light.png")
        compose.onNodeWithTag("atlas-people-profile-487").performClick()
        compose.runOnIdle {
            assertEquals(listOf(487L), opened)
            assertTrue("The entire roster was composed", drawn.size < 500)
        }
        compose.onNodeWithTag("atlas-search-close").performClick()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        compose.typeText(hasTestTag("atlas-scoped-search-field"),
            "nonexistent synthetic member", KeyboardAfter.Hidden)
        compose.onNodeWithTag("atlas-people-no-match").assertExists()
        capture("l5f-roster-empty-light.png")
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        compose.awaitStatusBarIconInk(dark = false)
        saveUiEvidence(name)
    }
}
