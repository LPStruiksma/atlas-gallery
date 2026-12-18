package nl.atlas.gallery

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.ConfigurationRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * EDITORIAL-0 (#2027): the Atlas Editorial look in the real app, light and dark, at the
 * S24+ size. Each state is captured with the shared header's Editorial headline block
 * and rule where the screen uses the shared header: Pictures, Collections, Albums,
 * People, Settings, Search start and a sub-screen with the 32 sp title (Hide albums).
 * In light the page ground is paper #FBFBF8; in dark it stays black. Synthetic
 * fixtures only (ThemeFixtures); the night mode is restored afterwards.
 */
@RunWith(AndroidJUnit4::class)
class Editorial0LightEvidenceTest : Editorial0Evidence(dark = false)

@RunWith(AndroidJUnit4::class)
class Editorial0DarkEvidenceTest : Editorial0Evidence(dark = true)

abstract class Editorial0Evidence(private val dark: Boolean) {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val device = ConfigurationRule()
    // The night mode is set (and later restored by [device]) before the Activity launches.
    private val night = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() { device.night(dark); base.evaluate() }
        }
    }
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(device).around(night).around(ThemeFixtures()).around(compose)

    private val mode = if (dark) "dark" else "light"

    @Test fun editorialLookOnEveryPlaceAndASubScreen() {
        await(hasTestTag("atlas-nav-photos"))
        compose.activityRule.scenario.onActivity {
            assertEquals("activity sees the system $mode setting",
                dark, it.resources.configuration.isNightMode())
        }

        // Pictures.
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        // EDITORIAL-0B (#2044): Pictures now opens with the 52 sp headline too.
        await(hasTestTag("atlas-header-headline") and hasAnyDescendant(hasText("Pictures")))
        capture("pictures")

        // Collections landing.
        compose.tap(hasTestTag("atlas-nav-albums"))
        await(hasTestTag("atlas-collections-landing"))
        await(hasTestTag("atlas-header-headline"))
        capture("collections")

        // Albums.
        compose.openAlbumsSection()
        await(hasTestTag("atlas-header-title") and hasText("Albums"))
        await(hasTestTag("atlas-header-rule"))
        capture("albums")

        // Sub-screen with the 32 sp title: Albums ⋮ → Hide albums.
        compose.tap(hasTestTag("atlas-header-more"))
        compose.awaitThat("Hide albums in the Albums menu") {
            compose.exists(hasTestTag("atlas-albums-menu-hide"))
        }
        compose.tap(hasTestTag("atlas-albums-menu-hide"))
        await(hasTestTag("atlas-hide-albums-grid"))
        // #2044 follow-up: "Hide albums" is also a label on the Albums page, so
        // wait for the headline only the Hide albums screen draws.
        await(hasTestTag("atlas-header-headline") and hasAnyDescendant(hasText("Hide albums")))
        capture("sub-hide-albums")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        await(hasTestTag("atlas-album-grid"))

        // Settings, from the Albums overflow.
        compose.tap(hasTestTag("atlas-header-more"))
        compose.awaitThat("Settings in the Albums menu") {
            compose.exists(hasTestTag("atlas-library-status"))
        }
        compose.tap(hasTestTag("atlas-library-status"))
        await(hasTestTag("atlas-header-title") and hasText("Settings"))
        await(hasTestTag("atlas-settings-screen"))
        capture("settings")
        compose.onNodeWithTag("atlas-header-back").performClick()
        await(hasTestTag("atlas-nav-albums"))

        // People.
        compose.openPeopleSection()
        await(hasTestTag("atlas-people-home"))
        capture("people")

        // Search start.
        compose.tap(hasTestTag("atlas-nav-search"))
        compose.waitForIdle()
        capture("search")
    }

    private fun capture(state: String) {
        compose.waitForIdle()
        compose.awaitWindowSettled()
        saveUiEvidence("editorial0-2027-$state-$mode.png")
    }

    private fun await(matcher: SemanticsMatcher) = compose.waitForNode(matcher)
}
