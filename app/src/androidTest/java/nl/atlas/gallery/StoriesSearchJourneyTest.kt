package nl.atlas.gallery

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertAboveKeyboard
import nl.atlas.gallery.testkit.awaitKeyboardShown
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.keyboardInsetPx
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * FIND-6 (#804) in the real MainActivity with a real keyboard: a search in Stories, from its first
 * word to the blank Search tab and Back into Stories without it. The no-match step in light is
 * SearchUnderThumbStoriesJourneyTest's (#660). Synthetic stories only.
 */
@RunWith(AndroidJUnit4::class)
class StoriesSearchLightJourneyTest : StoriesSearchJourney("light-100")

@RunWith(AndroidJUnit4::class)
class StoriesSearchDarkLargeFontJourneyTest : StoriesSearchJourney("dark-200", dark = true, fontScale = 2f)

@RunWith(AndroidJUnit4::class)
class StoriesSearchLandscapeJourneyTest : StoriesSearchJourney("landscape", landscape = true)

abstract class StoriesSearchJourney(
    private val look: String, dark: Boolean = false, fontScale: Float = 1f, landscape: Boolean = false
) {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule(landscape)).around(DisplayPrefsRule(dark, fontScale))
        .around(SyntheticStoryFixtures()).around(compose)

    @Test fun aSearchInStoriesGoesToABlankSearchTabAndBackIsStories() {
        compose.tap(hasTestTag("atlas-nav-albums")) { compose.exists(hasTestTag(LANDING)) }
        val stories = hasTestTag("atlas-collections-category-stories")
        compose.onNodeWithTag(LANDING).performScrollToNode(stories)
        compose.tap(stories) { compose.exists(hasTestTag("atlas-stories-back")) }
        compose.waitForNode(STORY)

        compose.tap(hasTestTag("atlas-nav-search")) { compose.exists(hasTestTag(FIELD)) }
        compose.awaitKeyboardShown()
        compose.onNodeWithTag("atlas-search-scope-screen").assertIsSelected()
        compose.typeText(hasTestTag(FIELD), "past years") // From the line under "On this day".
        compose.assertAboveKeyboard(hasTestTag(FIELD))
        compose.assertAboveKeyboard(hasTestTag("atlas-search-scope-library"))
        evidence("typing")

        // The Search key hides the keyboard; the words and the story they found stay.
        compose.onNodeWithTag(FIELD).performImeAction()
        compose.awaitThat("the keyboard is away") { compose.keyboardInsetPx() == 0 }
        assertTrue(compose.exists(hasTestTag(FIELD) and hasText("past years")))
        compose.waitForNode(STORY)
        evidence("found")

        compose.tap(hasTestTag("atlas-search-scope-library")) { compose.exists(hasTestTag("atlas-search-field")) }
        compose.awaitThat("Stories and its search are gone") {
            !compose.exists(hasTestTag("atlas-stories-back")) && !compose.exists(hasTestTag(FIELD))
        }
        compose.onNodeWithTag("atlas-nav-search").assertIsSelected()
        assertTrue("no words came along", !compose.exists(hasText("past years")))
        evidence("library")

        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForNode(STORY)
        compose.awaitThat("Stories without a search") {
            compose.exists(hasTestTag("atlas-stories-back")) && !compose.exists(hasTestTag(FIELD))
        }
        evidence("back")
    }

    private fun evidence(state: String) {
        compose.awaitScreenStill("stories-804-$state-$look")
        saveUiEvidence("stories-804-$state-$look.png")
    }

    private companion object {
        const val LANDING = "atlas-collections-list"
        const val FIELD = "atlas-scoped-search-field"
        val STORY = hasTestTag("atlas-story-on_this_day")
    }
}
