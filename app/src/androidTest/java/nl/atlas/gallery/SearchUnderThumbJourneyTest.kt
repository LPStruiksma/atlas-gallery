package nl.atlas.gallery

import android.accessibilityservice.AccessibilityService
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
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
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * BRAND-L7 (#660): real MainActivity on S24+ (1080 × 2340) over 12 synthetic
 * tiles (3 named "beach") in two folders. The slab's search sphere grows into
 * the current screen's own search, a full-width bar right above the slab,
 * focused with the keyboard up. One journey per theme captures the brief's
 * states: collapsed, keyboard with history and the faces / picture / details
 * entries, exact scoped results, the selection bar hiding the bar and giving
 * it back, real system Back 1 (keyboard only) and Back 2 (collapse, query
 * cleared, every tile back), no results with its next step, Collections and an
 * album route, and the Whole library handoff with a blank query. Separate
 * classes cover 200 % font in both themes and "remove animations". No
 * personal media, network or People data.
 */
@RunWith(AndroidJUnit4::class)
class SearchUnderThumbLightJourneyTest : SearchUnderThumbJourney(dark = false)

@RunWith(AndroidJUnit4::class)
class SearchUnderThumbDarkJourneyTest : SearchUnderThumbJourney(dark = true)

/** The bar at 200 % font: chips wrap, field, chips and slab stay whole above the keyboard. */
abstract class SearchUnderThumbLargeFont(private val dark: Boolean) {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = dark, fontScale = 2f))
        .around(searchFixtures()).around(compose)

    private val mode = if (dark) "dark" else "light"

    @Test fun barStaysWholeAboveKeyboardAt200PercentFont() {
        compose.waitForNode(hasTestTag("atlas-timeline-grid"))
        openBar(compose)
        for (tag in listOf("atlas-scoped-search-field", "atlas-search-scope-library", "atlas-nav-pill")) {
            compose.assertAboveKeyboard(hasTestTag(tag))
        }
        assertTargets(compose)
        compose.awaitScreenStill("l7-660-keyboard-font200-$mode")
        saveUiEvidence("l7-660-keyboard-font200-$mode.png")
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "qqqzzz")
        compose.waitForNode(hasTestTag("atlas-bottom-search-no-results"))
        compose.awaitScreenStill("l7-660-no-results-font200-$mode")
        saveUiEvidence("l7-660-no-results-font200-$mode.png")
    }
}

@RunWith(AndroidJUnit4::class)
class SearchUnderThumbLargeFontDarkJourneyTest : SearchUnderThumbLargeFont(dark = true)

@RunWith(AndroidJUnit4::class)
class SearchUnderThumbLargeFontLightJourneyTest : SearchUnderThumbLargeFont(dark = false)

/** "Remove animations" on: the bar is whole within three frames of the tap (a cut). */
@RunWith(AndroidJUnit4::class)
class SearchUnderThumbReducedMotionJourneyTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = false))
        .around(searchFixtures()).around(compose)

    @Test fun barOpensAsACutWithoutAnimation() = withAnimatorScale("0") {
        compose.waitForNode(hasTestTag("atlas-timeline-grid"))
        compose.awaitScreenStill("l7-660-reduced-motion-before")
        val slab = compose.onNodeWithTag("atlas-nav-pill").fetchSemanticsNode().boundsInRoot
        // Hold the clock: the tap, then three frames (the bar enters, then
        // snaps whole; animated, it would take 12 frames).
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("atlas-nav-search").performTouchInput { click() }
            repeat(3) { compose.mainClock.advanceTimeByFrame() }
            val bar = compose.onNodeWithTag("atlas-bottom-search-frame").fetchSemanticsNode().boundsInRoot
            assertTrue("bar full width within three frames: $bar vs slab $slab", bar.width >= slab.width - 1f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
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
        compose.awaitThat("all fixture tiles") { tileCount() == FIXTURES }
        compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()
        assertTrue(!compose.exists(hasTestTag("atlas-bottom-search")))
        compose.awaitScreenStill("l7-660-collapsed-$mode")
        saveUiEvidence("l7-660-collapsed-$mode.png")

        // Tap the sphere: the bar opens focused with the keyboard, right above
        // the slab; the sphere leaves the slab; Pictures stays current; the
        // faces / picture / details entries are there.
        openBar(compose)
        assertBarAboveSlab()
        assertTrue("the sphere becomes the bar", !compose.exists(hasTestTag("atlas-nav-search")))
        compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()
        for (tag in listOf("faces", "picture", "details")) compose.waitForNode(hasTestTag("atlas-bottom-search-$tag"))
        assertTargets(compose)
        compose.awaitScreenStill("l7-660-keyboard-$mode")
        saveUiEvidence("l7-660-keyboard-$mode.png")

        // Results: exactly the three "beach" pictures, above the bar.
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "beach")
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        compose.awaitThat("exactly the beach pictures") { tileCount() == BEACH }
        assertTrue(compose.exists(hasTestTag("atlas-bottom-search")))
        compose.awaitScreenStill("l7-660-results-$mode")
        saveUiEvidence("l7-660-results-$mode.png")

        // A photo from the results, long enough for the filtered grid to be mounted under it:
        // one system Back closes the photo, and the bar, its word and the results are still there.
        val results = tiles()
        compose.tap(hasTestTag(results.first())) { compose.exists(hasTestTag("atlas-viewer")) }
        compose.awaitThat("the filtered grid under the photo") { tiles() == results }
        systemBack()
        compose.awaitThat("one Back closed the photo", timeoutMs = 30_000L) {
            !compose.exists(hasTestTag("atlas-viewer"))
        }
        compose.waitForNode(hasTestTag("atlas-bottom-search"))
        compose.waitForNode(hasText("beach"))
        assertEquals("the same results", results, tiles())
        assertEquals("no keyboard after a photo", 0, compose.keyboardInsetPx())
        compose.awaitScreenStill("l7-660-after-photo-$mode")
        saveUiEvidence("l7-660-after-photo-$mode.png")

        // Selection on the results: the selection bar replaces the slab and
        // the search bar; leaving selection gives both back, query and results intact.
        val first = compose.onAllNodes(tileMatcher, useUnmergedTree = true).fetchSemanticsNodes()
            .minBy { it.boundsInRoot.top }.config[SemanticsProperties.TestTag]
        compose.onNodeWithTag(first, useUnmergedTree = true).performTouchInput { longClick() }
        compose.waitForNode(hasTestTag("atlas-selection-count"))
        assertTrue("bar hidden during selection", !compose.exists(hasTestTag("atlas-bottom-search")))
        assertEquals(BEACH, tileCount())
        compose.awaitScreenStill("l7-660-selection-$mode")
        saveUiEvidence("l7-660-selection-$mode.png")
        systemBack()
        compose.awaitThat("selection left, bar back with its query") {
            !compose.exists(hasTestTag("atlas-selection-count")) &&
                compose.exists(hasTestTag("atlas-bottom-search")) && compose.exists(hasText("beach"))
        }
        assertEquals(BEACH, tileCount())

        // Real system Back 1 with the keyboard up: only the keyboard goes.
        // Focusing raises the keyboard, which lifts the field mid-tap: a
        // semantics click, not a pointer tap that checks the node held still.
        compose.onNodeWithTag("atlas-scoped-search-field").performClick()
        compose.awaitKeyboardShown()
        systemBack()
        compose.awaitThat("Back 1 hid the keyboard only") {
            compose.keyboardInsetPx() == 0 && compose.exists(hasTestTag("atlas-bottom-search"))
        }
        compose.waitForNode(hasText("beach"))
        assertEquals(BEACH, tileCount())
        compose.awaitScreenStill("l7-660-back1-$mode")
        saveUiEvidence("l7-660-back1-$mode.png")

        // Real system Back 2: the bar collapses into the sphere, the query is
        // cleared and every tile is back.
        systemBack()
        compose.awaitThat("the bar collapsed and the filter cleared") {
            !compose.exists(hasTestTag("atlas-bottom-search")) &&
                compose.exists(hasTestTag("atlas-nav-search")) && tileCount() == FIXTURES
        }
        compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()
        compose.awaitScreenStill("l7-660-back2-$mode")
        saveUiEvidence("l7-660-back2-$mode.png")

        // Reopen: the remembered search is offered as history, keyboard up.
        openBar(compose)
        compose.waitForNode(hasText("beach"))
        compose.awaitScreenStill("l7-660-history-$mode")
        saveUiEvidence("l7-660-history-$mode.png")

        // No results: one sentence and one next step.
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "qqqzzz")
        compose.waitForNode(hasTestTag("atlas-bottom-search-no-results"))
        compose.waitForNode(hasTestTag("atlas-bottom-search-whole-library"))
        compose.awaitScreenStill("l7-660-no-results-$mode")
        saveUiEvidence("l7-660-no-results-$mode.png")

        // Whole library: the existing Search tab opens with a blank query.
        compose.tap(hasTestTag("atlas-bottom-search-whole-library")) {
            compose.exists(hasTestTag("atlas-search-field"))
        }
        assertTrue("bar closed after the handoff", !compose.exists(hasTestTag("atlas-bottom-search")))
        assertTrue("query not carried", !compose.exists(hasText("qqqzzz")))
        compose.onNodeWithTag("atlas-nav-search").assertIsSelected()
        compose.awaitScreenStill("l7-660-whole-library-$mode")
        saveUiEvidence("l7-660-whole-library-$mode.png")

        // Collections → Albums: "This screen" is now Albums; the same bar, the same place.
        compose.openAlbumsSection()
        openBar(compose)
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "qqqzzz")
        compose.waitForNode(hasText("No albums match", substring = true))
        compose.awaitScreenStill("l7-660-collections-$mode")
        saveUiEvidence("l7-660-collections-$mode.png")
        systemBack() // typeText already hid the keyboard: this Back closes the bar
        compose.awaitThat("Collections bar closed") { !compose.exists(hasTestTag("atlas-bottom-search")) }

        // An album route: its own search in the bar; Whole library replaces
        // the album route with the Search tab, blank.
        // Two synthetic folders, so two album cards: open the first.
        compose.bringAlbumCard(hasTestTag("atlas-album-card"))
        compose.onAllNodes(hasTestTag("atlas-album-card")).onFirst().performClick()
        compose.waitForNode(hasTestTag("atlas-header-back"))
        openBar(compose)
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "beach")
        compose.awaitScreenStill("l7-660-album-$mode")
        saveUiEvidence("l7-660-album-$mode.png")
        compose.tap(hasTestTag("atlas-search-scope-library")) {
            compose.exists(hasTestTag("atlas-search-field"))
        }
        assertTrue("album route replaced", !compose.exists(hasTestTag("atlas-header-back")))
        assertTrue("query not carried", !compose.exists(hasText("beach")))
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

    private fun tileCount(): Int = tiles().size

    /** The composed tiles, top to bottom and left to right; also those under an open photo. */
    private fun tiles(): List<String> =
        compose.onAllNodes(tileMatcher, useUnmergedTree = true).fetchSemanticsNodes()
            .sortedWith(compareBy({ it.boundsInRoot.top }, { it.boundsInRoot.left }))
            .map { it.config[SemanticsProperties.TestTag] }

    /** The real system Back key, through the window (the keyboard takes it first). */
    private fun systemBack() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitForIdle()
    }
}

private val tileMatcher = SemanticsMatcher("media tile") { node ->
    val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
    tag.startsWith("atlas-timeline-media-") || tag.startsWith("atlas-grid-media-")
}

/** Every bar control is a 48 dp target. */
private fun assertTargets(compose: ComposeTestRule) {
    // The rule's density, which follows the S24 display override.
    val min = with(compose.density) { 48.dp.toPx() } - 1f
    for (tag in listOf("atlas-search-scope-screen", "atlas-search-scope-library", "atlas-search-close",
        "atlas-bottom-search-faces", "atlas-bottom-search-picture", "atlas-bottom-search-details")) {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        assertTrue("$tag is a 48 dp target: ${node.size}", node.size.height >= min && node.size.width >= min)
    }
}

/** Taps the sphere and waits for the bar, focused, with the keyboard shown. */
private fun openBar(compose: ComposeTestRule) {
    compose.tap(hasTestTag("atlas-nav-search")) {
        compose.exists(hasTestTag("atlas-scoped-search-field"))
    }
    compose.awaitKeyboardShown()
    assertTrue("keyboard up with the bar", compose.keyboardInsetPx() > 0)
    compose.assertAboveKeyboard(hasTestTag("atlas-scoped-search-field"))
    compose.assertSlabOnKeyboard()
}

/** The slab rests right above the keyboard: the system did not push the window up as well. */
private fun ComposeTestRule.assertSlabOnKeyboard() {
    var windowTop = 0
    var keyboardTop = 0
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
        val decor = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .single { it is MainActivity }.window.decorView
        windowTop = IntArray(2).also(decor::getLocationInWindow)[1]
        keyboardTop = decor.height
    }
    keyboardTop -= keyboardInsetPx()
    val slab = onNodeWithTag("atlas-nav-pill").fetchSemanticsNode().boundsInRoot
    val margin = with(density) { 24.dp.toPx() }
    assertEquals("the window was pushed up", 0, windowTop)
    assertTrue("slab $slab, keyboard from $keyboardTop", slab.bottom in (keyboardTop - margin)..keyboardTop.toFloat())
}

private const val FIXTURES = 12
private const val BEACH = 3

/** 12 synthetic tiles, six a day, in two folders; every fourth is named "beach". */
private fun searchFixtures() = SyntheticHeaderFixtures(
    sizes = List(FIXTURES) { 120 to 90 },
    folderOf = { step -> if (step % 2 == 0) "ATLAS-Search-660-A" else "ATLAS-Search-660-B" },
    takenOf = { step, now -> now - ((step - 1) / 6 + 1) * 86_400_000L - ((step - 1) % 6) * 1_000L },
    nameOf = { step, _ -> if (step % 4 == 0) "IMG_L660_${step}_beach.png" else "IMG_L660_${step}_city.png" }
)
