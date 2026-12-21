package nl.atlas.gallery

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.ConfigurationRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * EDITORIAL-0B (#2044): the Editorial headline on the screens that kept the slim
 * header after EDITORIAL-0: Pictures (52 sp), Search start (52 sp), Stories
 * (52 sp) and a sub-screen (Hidden, 32 sp), in light, dark and light at 200 %
 * font. Synthetic fixtures only (ThemeFixtures); night mode and font scale are
 * restored afterwards.
 */
@RunWith(AndroidJUnit4::class)
class Editorial0bLightEvidenceTest : Editorial0bEvidence(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class Editorial0bDarkEvidenceTest : Editorial0bEvidence(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class Editorial0bLargeFontEvidenceTest : Editorial0bEvidence(dark = false, fontScale = 2f)

abstract class Editorial0bEvidence(private val dark: Boolean, private val fontScale: Float) {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val device = ConfigurationRule()
    private val setup = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                device.night(dark)
                device.fontScale(fontScale)
                base.evaluate()
            }
        }
    }
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(device).around(setup).around(ThemeFixtures()).around(compose)

    private val mode = (if (dark) "dark" else "light") + (if (fontScale > 1f) "-200" else "")

    @Test fun headlineOnPicturesSearchStoriesAndASubScreen() {
        await(hasTestTag("atlas-nav-photos"))

        compose.tap(hasTestTag("atlas-nav-photos"))
        awaitHeadline("Pictures")
        capture("pictures")

        compose.tap(hasTestTag("atlas-nav-search"))
        awaitHeadline("Search")
        capture("search-start")

        // Stories, from the Collections menu.
        compose.tap(hasTestTag("atlas-nav-albums"))
        await(hasTestTag("atlas-collections-landing"))
        compose.tap(hasTestTag("atlas-header-more"))
        compose.awaitThat("Stories in the Collections menu") {
            compose.exists(hasTestTag("atlas-albums-menu-stories"))
        }
        compose.tap(hasTestTag("atlas-albums-menu-stories"))
        awaitHeadline("Stories")
        capture("stories")
        compose.tap(hasTestTag("atlas-stories-back"))
        await(hasTestTag("atlas-collections-landing"))

        // A 32 sp sub-screen: Albums ⋮ → Hide albums.
        compose.openAlbumsSection()
        compose.tap(hasTestTag("atlas-header-more"))
        compose.awaitThat("Hide albums in the Albums menu") {
            compose.exists(hasTestTag("atlas-albums-menu-hide"))
        }
        compose.tap(hasTestTag("atlas-albums-menu-hide"))
        awaitHeadline("Hide albums")
        capture("sub-hide-albums")
    }

    private fun awaitHeadline(title: String) =
        await(hasTestTag("atlas-header-headline") and hasAnyDescendant(hasText(title)))

    private fun capture(state: String) {
        compose.waitForIdle()
        compose.awaitWindowSettled()
        saveUiEvidence("editorial0b-2044-$state-$mode.png")
    }

    private fun await(matcher: SemanticsMatcher) = compose.waitForNode(matcher)
}
