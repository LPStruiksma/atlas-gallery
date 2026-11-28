package nl.atlas.gallery

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertAboveKeyboard
import nl.atlas.gallery.testkit.awaitKeyboardShown
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.keyboardInsetPx
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * BRAND-L7 (#660): real MainActivity on S24+ (1080 × 2340) over synthetic
 * tiles. The slab's search sphere grows into Pictures' own search, a
 * full-width bar right above the slab, focused with the keyboard up. One
 * journey per theme captures the brief's states: collapsed, keyboard open
 * with history, results, no results with its next step, Back 1 (keyboard
 * hides, query kept), Back 2 (bar collapses, query cleared) and the Whole
 * library handoff to the existing Search tab with a blank query. Separate
 * classes cover 200 % font and "remove animations". No personal media,
 * network or People data.
 */
@RunWith(AndroidJUnit4::class)
class SearchUnderThumbLightJourneyTest : SearchUnderThumbJourney(dark = false)

@RunWith(AndroidJUnit4::class)
class SearchUnderThumbDarkJourneyTest : SearchUnderThumbJourney(dark = true)

/** Same bar at 200 % font, dark: chips wrap, the field stays whole above the keyboard. */
@RunWith(AndroidJUnit4::class)
class SearchUnderThumbLargeFontJourneyTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = true, fontScale = 2f))
        .around(searchFixtures()).around(compose)

    @Test fun barStaysWholeAboveKeyboardAt200PercentFont() {
        compose.waitForNode(hasTestTag("atlas-timeline-grid"))
        openBar(compose)
        compose.assertAboveKeyboard(hasTestTag("atlas-scoped-search-field"))
        compose.assertAboveKeyboard(hasTestTag("atlas-search-scope-library"))
        compose.awaitScreenStill("l7-660-keyboard-font200-dark")
        saveUiEvidence("l7-660-keyboard-font200-dark.png")
    }
}

/** "Remove animations" on: the next frame after the tap is the whole bar. */
@RunWith(AndroidJUnit4::class)
class SearchUnderThumbReducedMotionJourneyTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = false))
        .around(searchFixtures()).around(compose)

    @Test fun barOpensAsACutWithoutAnimation() = withAnimatorScale("0") {
        compose.waitForNode(hasTestTag("atlas-timeline-grid"))
        compose.tap(hasTestTag("atlas-nav-search")) {
            compose.exists(hasTestTag("atlas-scoped-search-field"))
        }
        // Full width at once: the bar spans the slab's width, not a growing sliver.
        val bar = compose.onNodeWithTag("atlas-bottom-search").fetchSemanticsNode().boundsInRoot
        val slab = compose.onNodeWithTag("atlas-nav-pill").fetchSemanticsNode().boundsInRoot
        assertTrue("bar full width at once: $bar vs slab $slab", bar.width >= slab.width - 1f)
        compose.awaitKeyboardShown()
        compose.awaitScreenStill("l7-660-reduced-motion")
        saveUiEvidence("l7-660-reduced-motion.png")
    }
}

abstract class SearchUnderThumbJourney(private val dark: Boolean) {
    private val compose = createAndroidComposeRule<MainActivity>()

    // The fixed test keyboard so the bar above the keyboard is a stable height.
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark)).around(searchFixtures()).around(compose)

    private val mode = if (dark) "dark" else "light"

    @Test fun sphereGrowsIntoBarAboveSlabWithEveryState() {
        // Collapsed: the sphere sits in the slab, no bar.
        compose.waitForNode(hasTestTag("atlas-timeline-grid"))
        compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()
        assertTrue(!compose.exists(hasTestTag("atlas-bottom-search")))
        compose.awaitScreenStill("l7-660-collapsed-$mode")
        saveUiEvidence("l7-660-collapsed-$mode.png")

        // Tap the sphere: the bar opens focused with the keyboard, right above
        // the slab, and the sphere leaves the slab. Pictures stays current.
        openBar(compose)
        assertBarAboveSlab()
        assertTrue("the sphere becomes the bar", !compose.exists(hasTestTag("atlas-nav-search")))
        compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()
        compose.awaitScreenStill("l7-660-keyboard-$mode")
        saveUiEvidence("l7-660-keyboard-$mode.png")

        // Results: the Search key keeps the query and hides the keyboard; the
        // matching pictures fill the screen above the bar.
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "L660_1")
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        compose.hideKeyboard()
        compose.awaitThat("scoped results on Pictures, bar still open") {
            compose.exists(hasTestTag("atlas-bottom-search")) &&
                compose.exists(hasTestTag("atlas-timeline-grid")) &&
                !compose.exists(hasTestTag("atlas-bottom-search-no-results"))
        }
        compose.awaitScreenStill("l7-660-results-$mode")
        saveUiEvidence("l7-660-results-$mode.png")

        // Back 2 collapses the bar into the sphere and clears the query.
        systemBack()
        compose.awaitThat("the bar collapsed into the sphere") {
            !compose.exists(hasTestTag("atlas-bottom-search")) &&
                compose.exists(hasTestTag("atlas-nav-search"))
        }
        compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()
        compose.awaitScreenStill("l7-660-back2-$mode")
        saveUiEvidence("l7-660-back2-$mode.png")

        // Reopen: the remembered search is offered as history, keyboard up.
        openBar(compose)
        compose.waitForNode(hasText("L660_1"))
        compose.awaitScreenStill("l7-660-history-$mode")
        saveUiEvidence("l7-660-history-$mode.png")

        // No results: one sentence and one next step.
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "qqqzzz")
        compose.waitForNode(hasTestTag("atlas-bottom-search-no-results"))
        compose.waitForNode(hasTestTag("atlas-bottom-search-whole-library"))
        compose.awaitScreenStill("l7-660-no-results-$mode")
        saveUiEvidence("l7-660-no-results-$mode.png")

        // Back 1 with the keyboard up hides only the keyboard: bar and query stay.
        openKeyboard()
        compose.awaitKeyboardShown()
        compose.hideKeyboard()
        compose.waitForNode(hasTestTag("atlas-bottom-search"))
        compose.waitForNode(hasText("qqqzzz"))
        compose.awaitScreenStill("l7-660-back1-$mode")
        saveUiEvidence("l7-660-back1-$mode.png")

        // Whole library: the existing Search tab opens with a blank query.
        compose.tap(hasTestTag("atlas-bottom-search-whole-library")) {
            compose.exists(hasTestTag("atlas-search-field"))
        }
        assertTrue("bar closed after the handoff", !compose.exists(hasTestTag("atlas-bottom-search")))
        assertTrue("query not carried", !compose.exists(hasText("qqqzzz")))
        compose.onNodeWithTag("atlas-nav-search").assertIsSelected()
        compose.awaitScreenStill("l7-660-whole-library-$mode")
        saveUiEvidence("l7-660-whole-library-$mode.png")
    }

    private fun assertBarAboveSlab() {
        val bar = compose.onNodeWithTag("atlas-bottom-search").fetchSemanticsNode().boundsInRoot
        val slab = compose.onNodeWithTag("atlas-nav-pill").fetchSemanticsNode().boundsInRoot
        assertTrue("bar directly above the slab: $bar / $slab",
            bar.bottom <= slab.top + 1f && slab.top - bar.bottom <= 40f)
        val screen = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode().boundsInRoot
        assertTrue("bar is full width: $bar on $screen", bar.width >= screen.width * 0.9f)
        compose.assertAboveKeyboard(hasTestTag("atlas-nav-pill"))
    }

    private fun openKeyboard() {
        compose.tap(hasTestTag("atlas-scoped-search-field"))
    }

    private fun systemBack() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }
}

/** Taps the sphere and waits for the bar, focused, with the keyboard shown. */
private fun openBar(compose: androidx.compose.ui.test.junit4.ComposeTestRule) {
    compose.tap(hasTestTag("atlas-nav-search")) {
        compose.exists(hasTestTag("atlas-scoped-search-field"))
    }
    compose.awaitKeyboardShown()
    assertTrue("keyboard up with the bar", compose.keyboardInsetPx() > 0)
    compose.assertAboveKeyboard(hasTestTag("atlas-scoped-search-field"))
}

/** 36 synthetic tiles, six a day; names carry L660_<n> so a scoped query can match. */
private fun searchFixtures() = SyntheticHeaderFixtures(
    sizes = List(36) { 120 to 90 },
    folderOf = { "ATLAS-Search-660" },
    takenOf = { step, now -> now - ((step - 1) / 6 + 1) * 86_400_000L - ((step - 1) % 6) * 1_000L },
    nameOf = { step, _ -> "IMG_L660_$step.png" }
)
