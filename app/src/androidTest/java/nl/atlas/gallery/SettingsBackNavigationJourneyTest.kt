package nl.atlas.gallery

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.tap
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #79: exercise MainActivity's actual OnBackPressedDispatcher against the
 * Settings destination, not a stand-alone mocked Settings composable.
 * Invented, deleted MediaStore fixtures; no personal photos or device state.
 */
@RunWith(AndroidJUnit4::class)
class SettingsBackNavigationJourneyTest {
    private val fixtures = SyntheticHeaderFixtures(sizes = listOf(120 to 90))
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixtures).around(compose)

    /** ONE-3 (#1212): the gear of Collections is the one way to Settings, from every tab. */
    @Test fun systemBackClosesSettingsToCollectionsFromEveryTab() {
        for (tab in listOf("photos", "albums", "search")) {
            select(tab)
            if (tab != "albums") select("albums")
            openSettings()
            systemBack()
            assertReturnedTo("albums")
        }
        // The actual visible destination after dismissing Settings.
        saveUiEvidence("settings-back-79-albums.png")
    }

    @Test fun diagnosticsIsDismissedBeforeSettingsAndHeaderBackKeepsCollections() {
        select("albums")
        openSettings()
        compose.openSettingsPages("atlas-settings-help", "atlas-settings-report", "atlas-settings-diagnostics")
        waitFor(hasTestTag("atlas-header-title") and hasText("Diagnostic status"))
        compose.onNodeWithTag("atlas-settings-report-screen").assertDoesNotExist()

        // Every page goes back to the page that opened it (#1213).
        for (page in listOf("atlas-settings-report-screen", "atlas-settings-help-screen", "atlas-settings-screen")) {
            systemBack()
            waitFor(hasTestTag(page))
            compose.onNodeWithTag("atlas-nav-pill").assertDoesNotExist()
        }

        // The header arrow is a second exit route with the same origin.
        compose.onNodeWithTag("atlas-header-back").performClick()
        assertReturnedTo("albums")

        // Outside Settings, Collections returns to Photos.
        systemBack()
        compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()
    }

    @Test fun activityRecreationKeepsTheOriginTabBehindSettings() {
        select("albums")
        openSettings()
        compose.activityRule.scenario.recreate()
        waitFor(hasTestTag("atlas-settings-screen"))
        systemBack()
        assertReturnedTo("albums")
    }

    private fun select(tab: String) {
        waitFor(hasTestTag("atlas-nav-$tab"))
        // BRAND-L7 (#660): the sphere first opens the screen's own search
        // above the slab; Whole library is the handoff to the Search tab.
        if (tab == "search") compose.openGlobalSearch()
        else compose.onNodeWithTag("atlas-nav-$tab").performClick()
        compose.onNodeWithTag("atlas-nav-$tab").assertIsSelected()
    }

    private fun openSettings() {
        // ONE-5 (#1219): Collections has the gear in its header, and no menu.
        compose.tap(hasTestTag("atlas-collections-settings"))
        waitFor(hasTestTag("atlas-settings-screen"))
        compose.onNodeWithTag("atlas-header-back").assertIsDisplayed()
    }

    private fun systemBack() {
        compose.activityRule.scenario.onActivity {
            it.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
    }

    private fun assertReturnedTo(tab: String) {
        compose.onNodeWithTag("atlas-settings-screen").assertDoesNotExist()
        waitFor(hasTestTag("atlas-nav-$tab"))
        compose.onNodeWithTag("atlas-nav-$tab").assertIsSelected()
        compose.onNodeWithTag("atlas-nav-$tab").assertIsDisplayed()
        // Prove actual route content, not merely the selected slab item.
        if (tab == "albums") {
            waitFor(hasTestTag("atlas-collections-landing"))
        }
    }

    private fun waitFor(matcher: SemanticsMatcher) = compose.waitForNode(matcher)
}
