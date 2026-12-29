package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featurealbums.AlbumLoadIssue
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurealbums.AtlasAlbumsScreen
import nl.atlas.gallery.featuresearch.ATLAS_BOTTOM_SEARCH_GROW_MS
import nl.atlas.gallery.featuresearch.AtlasBottomSearchPanel
import nl.atlas.gallery.featuresearch.AtlasBottomSearchState
import nl.atlas.gallery.featuresearch.LocalAtlasBottomSearch
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertAboveKeyboard
import nl.atlas.gallery.testkit.awaitKeyboardShown
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/*
 * BRAND-L7 (#660) recovery matrix (Strategy, PR #1154): the states and
 * handoffs the round-2 review found unproven. Synthetic media only; S24+
 * 1080 x 2340, light theme, the fixed test keyboard.
 */

/** Row 1: Stories leaves for the blank Search tab, through the chip and the no-match step. */
@RunWith(AndroidJUnit4::class)
class SearchUnderThumbStoriesJourneyTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = false))
        .around(SyntheticStoryFixtures()).around(compose)

    @Test fun wholeLibraryLeavesStoriesForBlankSearch() {
        // No match: one sentence, then Search whole library.
        openStories()
        openBar(compose)
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "qqqzzz")
        compose.waitForNode(hasTestTag("atlas-bottom-search-no-results"))
        compose.waitForNode(hasText("No stories match", substring = true))
        compose.awaitScreenStill("l7-660-stories-no-results")
        saveUiEvidence("l7-660-stories-no-results-light.png")
        compose.tap(hasTestTag("atlas-bottom-search-whole-library")) {
            compose.exists(hasTestTag("atlas-search-field"))
        }
        assertArrivedBlank("qqqzzz")
        compose.awaitScreenStill("l7-660-stories-whole-library")
        saveUiEvidence("l7-660-stories-whole-library-light.png")

        // The chip, with a query that still matches a story.
        openStories()
        openBar(compose)
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "day")
        compose.waitForNode(hasTestTag("atlas-story-on_this_day"))
        compose.awaitScreenStill("l7-660-stories-chip")
        compose.tap(hasTestTag("atlas-search-scope-library")) {
            compose.exists(hasTestTag("atlas-search-field"))
        }
        assertArrivedBlank("day")
    }

    private fun openStories() {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums")) { compose.exists(hasTestTag("atlas-header-more")) }
        compose.tap(hasTestTag("atlas-header-more")) { compose.exists(hasTestTag("atlas-albums-menu-stories")) }
        compose.tap(hasTestTag("atlas-albums-menu-stories")) { compose.exists(hasTestTag("atlas-stories-back")) }
        compose.waitForNode(hasTestTag("atlas-stories-grid"))
        compose.awaitScreenStill("Stories open")
    }

    /** The existing Search tab, blank: Stories, its query and the bar are gone. */
    private fun assertArrivedBlank(query: String) {
        compose.awaitThat("the bar closed after the handoff") {
            !compose.exists(hasTestTag("atlas-bottom-search"))
        }
        compose.onNodeWithTag("atlas-nav-search").assertIsSelected()
        assertTrue("Stories closed", !compose.exists(hasTestTag("atlas-stories-back")))
        assertTrue("query '$query' not carried", !compose.exists(hasText(query)))
    }
}

/**
 * Row 2: Faces and With a picture stay inside the filtered page (#181) and say so; Back brings the bar
 * back with its words. Details opens the Search tab, and the page's query resets.
 */
@RunWith(AndroidJUnit4::class)
class SearchUnderThumbSuiteJourneyTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = false))
        .around(matrixFixtures()).around(compose)

    @Test fun eachEntryOpensItsFlowAndLeavesNoHiddenFilter() {
        compose.waitForNode(hasTestTag("atlas-timeline-grid"))
        compose.awaitThat("all fixture tiles") { tileCount(compose) == MATRIX_FIXTURES }

        // Faces: the beach pictures stay the place it searches in. People is off here, and the page says so.
        filterThenTap("atlas-bottom-search-faces")
        compose.awaitThat("search by face inside the page") { compose.exists(insidePage()) }
        compose.waitForNode(hasText("Pictures with “beach”", substring = true))
        assertBarAndSlabGone()
        compose.awaitScreenStill("l7-660-suite-faces")
        saveUiEvidence("l7-660-suite-faces-light.png")
        backToTheFilteredPicturesThenClose()

        // With a picture: only the beach pictures are offered to start from.
        filterThenTap("atlas-bottom-search-picture")
        compose.awaitThat("search with a picture inside the page") {
            compose.exists(hasTestTag("atlas-search-inside-photo-${MATRIX_BEACH - 1}"))
        }
        compose.waitForNode(hasText("Pictures with “beach”", substring = true))
        assertTrue("no other picture is offered",
            !compose.exists(hasTestTag("atlas-search-inside-photo-$MATRIX_BEACH")))
        assertBarAndSlabGone()
        compose.awaitScreenStill("l7-660-suite-picture")
        saveUiEvidence("l7-660-suite-picture-light.png")
        backToTheFilteredPicturesThenClose()

        // Details: the Search tab, blank, with its filters open.
        filterThenTap("atlas-bottom-search-details")
        compose.awaitThat("the Search tab open") { compose.exists(hasTestTag("atlas-search-field")) }
        compose.onNodeWithTag("atlas-nav-search").assertIsSelected()
        compose.waitForNode(hasText("Media date", substring = true))
        assertTrue("bar closed", !compose.exists(hasTestTag("atlas-bottom-search")))
        assertTrue("query not carried", !compose.exists(hasText("beach")))
        compose.awaitScreenStill("l7-660-suite-details")
        saveUiEvidence("l7-660-suite-details-light.png")

        // Pictures again: every tile, no filter left behind.
        compose.tap(hasTestTag("atlas-nav-photos")) { compose.exists(hasTestTag("atlas-timeline-grid")) }
        compose.awaitThat("all tiles back") { tileCount(compose) == MATRIX_FIXTURES }
    }

    /** Opens the bar, filters to the beach pictures, then taps the suite entry. */
    private fun filterThenTap(tag: String) {
        openBar(compose)
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "beach")
        compose.awaitThat("the beach pictures") { tileCount(compose) == MATRIX_BEACH }
        compose.awaitScreenStill("before $tag")
        compose.tap(hasTestTag(tag)) { !compose.exists(hasTestTag("atlas-bottom-search")) }
    }

    private fun assertBarAndSlabGone() {
        assertTrue("bar closed", !compose.exists(hasTestTag("atlas-bottom-search")))
        assertTrue("the flow owns the screen", !compose.exists(hasTestTag("atlas-nav-pill")))
    }

    /** The chooser, or the page that says why there is none. */
    private fun insidePage() = hasTestTag("atlas-search-inside") or hasTestTag("atlas-search-inside-results")

    /** Back: the page as it was left, its words visible in the bar. Closing the bar shows everything again. */
    private fun backToTheFilteredPicturesThenClose() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForNode(hasTestTag("atlas-timeline-grid"))
        compose.awaitThat("the beach pictures with their bar") {
            tileCount(compose) == MATRIX_BEACH && compose.exists(hasTestTag("atlas-bottom-search")) &&
                compose.exists(hasTestTag("atlas-scoped-search-field") and hasText("beach"))
        }
        compose.tap(hasTestTag("atlas-search-close")) { !compose.exists(hasTestTag("atlas-bottom-search")) }
        compose.awaitThat("all tiles back") { tileCount(compose) == MATRIX_FIXTURES }
        compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()
    }
}

/**
 * Row 3: an album selection is kept. The selection bar replaces the slab and
 * the search bar, so no scope handoff is reachable while anything is
 * selected; leaving selection gives the bar back with its query.
 */
@RunWith(AndroidJUnit4::class)
class SearchUnderThumbSelectionJourneyTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = false))
        .around(matrixFixtures()).around(compose)

    @Test fun albumSelectionIsKeptAndTheHandoffWaitsForIt() {
        compose.openAlbumsSection()
        compose.waitForNode(hasTestTag("atlas-album-card"))
        // Folder A holds all three beach pictures (every fourth step is even).
        compose.onAllNodes(hasTestTag("atlas-album-card") and
            (hasText("ATLAS-Search-660-A", substring = true) or
                hasContentDescription("ATLAS-Search-660-A", substring = true)))
            .onFirst().performClick()
        compose.waitForNode(hasTestTag("atlas-header-back"))
        compose.awaitThat("the album's six pictures") { tileCount(compose) == MATRIX_FIXTURES / 2 }
        openBar(compose)
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "beach")
        compose.awaitThat("the album's beach pictures") { tileCount(compose) == MATRIX_BEACH }
        compose.awaitScreenStill("before selection")

        val first = firstTileTag(compose)
        compose.onNodeWithTag(first, useUnmergedTree = true).performTouchInput { longClick() }
        compose.waitForNode(hasTestTag("atlas-selection-count"))
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("1", substring = true))
        assertTrue("bar hidden while selecting", !compose.exists(hasTestTag("atlas-bottom-search")))
        assertTrue("no Whole library while selecting", !compose.exists(hasTestTag("atlas-search-scope-library")))
        assertTrue("no sphere while selecting", !compose.exists(hasTestTag("atlas-nav-search")))
        // The selection top bar replaces the album header; the album's three
        // filtered pictures below it show the route is unchanged.
        assertEquals(MATRIX_BEACH, tileCount(compose))
        compose.awaitScreenStill("l7-660-album-selection")
        saveUiEvidence("l7-660-album-selection-light.png")

        // Leaving selection (Back) keeps the album, its query and the bar.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.awaitThat("selection left, bar back with its query") {
            !compose.exists(hasTestTag("atlas-selection-count")) &&
                compose.exists(hasTestTag("atlas-bottom-search")) && compose.exists(hasText("beach"))
        }
        assertTrue("back on the album header after selection", compose.exists(hasTestTag("atlas-header-back")))
        assertEquals(MATRIX_BEACH, tileCount(compose))

        // With nothing selected, Whole library takes the existing handoff.
        compose.awaitScreenStill("before the handoff")
        compose.tap(hasTestTag("atlas-search-scope-library")) {
            compose.exists(hasTestTag("atlas-search-field"))
        }
        assertTrue("album route replaced", !compose.exists(hasTestTag("atlas-header-back")))
        assertTrue("query not carried", !compose.exists(hasText("beach")))
    }
}

/**
 * Row 4: loading, error with retry, missing permission and a grant, in the
 * owning screen (Albums) with the bar open. The host is the same composition
 * MainActivity uses: the screen, then the panel, the column on the keyboard.
 */
@RunWith(AndroidJUnit4::class)
class SearchUnderThumbRecoveryJourneyTest {
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = false)).around(compose)

    @Test fun recoveryStatesKeepTheBarAndItsQuerySafe() {
        val state = AtlasBottomSearchState()
        var loading by mutableStateOf(true)
        var issue by mutableStateOf<AlbumLoadIssue?>(null)
        var albums by mutableStateOf(emptyList<AlbumSummary>())
        var retries = 0
        var statusOpened = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalAtlasBottomSearch provides state) {
                    Column(Modifier.fillMaxSize().imePadding()) {
                        Box(Modifier.weight(1f)) {
                            AtlasAlbumsScreen(
                                albums = albums, sort = AlbumSort.NAME, onSort = {},
                                onOpenAlbum = {}, mediaFilter = AlbumMediaFilter.ALL,
                                onMediaFilterChange = {}, isLoading = loading, loadIssue = issue,
                                onRetry = { retries++ }, onOpenLibraryStatus = { statusOpened++ }
                            )
                        }
                        AtlasBottomSearchPanel(state)
                    }
                }
            }
        }

        // Loading: the header's search is registered, so the bar opens over it.
        compose.waitForNode(hasText("Loading albums", substring = true))
        compose.runOnIdle { assertTrue("the screen offers its search", state.requestOpen()) }
        compose.waitForNode(hasTestTag("atlas-scoped-search-field"))
        compose.awaitKeyboardShown()
        compose.assertAboveKeyboard(hasTestTag("atlas-scoped-search-field"))
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "cam")
        compose.awaitScreenStill("l7-660-recovery-loading")
        saveUiEvidence("l7-660-recovery-loading-light.png")

        // Error: the screen's own retry; the bar and its query stay.
        compose.runOnIdle { loading = false; issue = AlbumLoadIssue.READ_FAILED }
        compose.waitForNode(hasText("Couldn’t load albums", substring = true))
        assertBarHolds("cam")
        compose.tap(hasText("Try again")) { retries == 1 }
        compose.awaitScreenStill("l7-660-recovery-error")
        saveUiEvidence("l7-660-recovery-error-light.png")

        // No permission: the screen's Library status action, no stale covers.
        compose.runOnIdle { issue = AlbumLoadIssue.ACCESS_NOT_GRANTED }
        compose.waitForNode(hasText("Albums need photo access", substring = true))
        assertBarHolds("cam")
        assertTrue("no covers without access", !compose.exists(hasTestTag("atlas-album-card")))
        compose.tap(hasText("Library status")) { statusOpened == 1 }
        compose.awaitScreenStill("l7-660-recovery-permission")
        saveUiEvidence("l7-660-recovery-permission-light.png")

        // Granted: the albums arrive and the open query applies to them.
        compose.runOnIdle {
            issue = null
            albums = listOf(
                AlbumSummary("DCIM/Camera/", "Camera", 4, 4, 0, null, false, 10L),
                AlbumSummary("Pictures/Beach/", "Beach", 2, 2, 0, null, false, 20L)
            )
        }
        compose.awaitThat("only the matching album") {
            compose.onAllNodes(hasTestTag("atlas-album-card")).fetchSemanticsNodes().size == 1
        }
        compose.awaitScreenStill("l7-660-recovery-granted")
        saveUiEvidence("l7-660-recovery-granted-light.png")

        // A later grant reset is a host route change: the bar closes and the
        // query is cleared, so no filter is left that nobody can see.
        compose.runOnIdle { state.dismissForRoute() }
        compose.awaitThat("bar closed, every album back") {
            !compose.exists(hasTestTag("atlas-bottom-search")) &&
                compose.onAllNodes(hasTestTag("atlas-album-card")).fetchSemanticsNodes().size == 2
        }
    }

    private fun assertBarHolds(query: String) {
        assertTrue("bar still open", compose.exists(hasTestTag("atlas-bottom-search")))
        assertTrue("query '$query' kept", compose.exists(hasTestTag("atlas-scoped-search-field") and hasText(query)))
    }
}

/**
 * Row 5: the bar's normal growth (animations on) caught mid-way with the
 * clock held, then settled; and the bar's accessibility contract: names,
 * roles, states, actions and the configured traversal order. This is the
 * semantics TalkBack reads, not a TalkBack run.
 */
@RunWith(AndroidJUnit4::class)
class SearchUnderThumbExpandingJourneyTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = false))
        .around(matrixFixtures()).around(compose)

    @Test fun barGrowsFromTheSphereAndReadsInOrder() = withAnimatorScale("1") {
        compose.waitForNode(hasTestTag("atlas-timeline-grid"))
        compose.awaitScreenStill("l7-660-expanding-before")
        val screen = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("atlas-nav-search").performTouchInput { click() }
            compose.mainClock.advanceTimeBy(ATLAS_BOTTOM_SEARCH_GROW_MS / 4L)
            val mid = compose.onNodeWithTag("atlas-bottom-search-frame").fetchSemanticsNode().boundsInRoot
            saveUiEvidence("l7-660-expanding-light.png")
            compose.mainClock.advanceTimeBy(ATLAS_BOTTOM_SEARCH_GROW_MS * 2L)
            val done = compose.onNodeWithTag("atlas-bottom-search-frame").fetchSemanticsNode().boundsInRoot
            assertTrue("mid-growth is part of the way: $mid vs $done",
                mid.width > 0f && mid.width < done.width * 0.9f)
            assertTrue("grows from the sphere's end: $mid vs $done", mid.right >= done.right - 2f)
            assertTrue("settled full width: $done on $screen", done.width >= screen.width * 0.9f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.awaitKeyboardShown()
        assertAccessibilityContract()
        compose.awaitScreenStill("l7-660-expanded")
        saveUiEvidence("l7-660-expanded-light.png")
    }

    private fun assertAccessibilityContract() {
        fun config(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config
        val field = config("atlas-scoped-search-field")
        assertEquals("the field opens focused", true, field.getOrNull(SemanticsProperties.Focused))
        assertTrue("the field is editable", field.getOrNull(SemanticsProperties.EditableText) != null)
        assertEquals("field first", -3f, field.getOrNull(SemanticsProperties.TraversalIndex))

        compose.onNodeWithTag("atlas-search-scope-screen").assertIsSelected()
        compose.onNodeWithTag("atlas-search-scope-library").assertIsNotSelected()
        val chipRow = compose.onNodeWithTag("atlas-search-scope-screen").fetchSemanticsNode().parent?.config
        assertEquals("scope chips read as one group, second", -1f,
            chipRow?.getOrNull(SemanticsProperties.TraversalIndex))
        assertEquals(true, chipRow?.getOrNull(SemanticsProperties.IsTraversalGroup))

        val close = compose.onNodeWithTag("atlas-search-close", useUnmergedTree = false).fetchSemanticsNode()
        assertEquals("Close after the scope chips", -0.5f, close.config.getOrNull(SemanticsProperties.TraversalIndex))
        assertTrue("Close is named", hasDescription(close.config, "Close search"))
        for (tag in listOf("atlas-search-scope-screen", "atlas-search-scope-library", "atlas-search-close",
            "atlas-bottom-search-faces", "atlas-bottom-search-picture", "atlas-bottom-search-details")) {
            assertTrue("$tag has a click action",
                config(tag).getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick) != null)
        }
        for ((tag, label) in listOf("atlas-bottom-search-faces" to "Faces",
            "atlas-bottom-search-picture" to "With a picture", "atlas-bottom-search-details" to "Details")) {
            assertTrue("$tag reads '$label'", compose.exists(hasTestTag(tag) and hasText(label)))
        }
    }

    private fun hasDescription(config: androidx.compose.ui.semantics.SemanticsConfiguration, text: String) =
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == text }
}

private val matrixTileMatcher = SemanticsMatcher("media tile") { node ->
    val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
    tag.startsWith("atlas-timeline-media-") || tag.startsWith("atlas-grid-media-")
}

private fun tileCount(compose: ComposeTestRule): Int =
    compose.onAllNodes(matrixTileMatcher, useUnmergedTree = true).fetchSemanticsNodes().size

private fun firstTileTag(compose: ComposeTestRule): String =
    compose.onAllNodes(matrixTileMatcher, useUnmergedTree = true).fetchSemanticsNodes()
        .minBy { it.boundsInRoot.top }.config[SemanticsProperties.TestTag]

/** Taps the sphere and waits for the bar, focused, with the keyboard shown. */
private fun openBar(compose: ComposeTestRule) {
    compose.tap(hasTestTag("atlas-nav-search")) {
        compose.exists(hasTestTag("atlas-scoped-search-field"))
    }
    compose.awaitKeyboardShown()
    compose.assertAboveKeyboard(hasTestTag("atlas-scoped-search-field"))
    compose.awaitScreenStill("the bar open")
}

private const val MATRIX_FIXTURES = 12
private const val MATRIX_BEACH = 3

/** The 660 journey's set: 12 tiles in two folders; steps 4, 8 and 12 are "beach", all in folder A. */
private fun matrixFixtures() = SyntheticHeaderFixtures(
    sizes = List(MATRIX_FIXTURES) { 120 to 90 },
    folderOf = { step -> if (step % 2 == 0) "ATLAS-Search-660-A" else "ATLAS-Search-660-B" },
    takenOf = { step, now -> now - ((step - 1) / 6 + 1) * 86_400_000L - ((step - 1) % 6) * 1_000L },
    nameOf = { step, _ -> if (step % 4 == 0) "IMG_L660_${step}_beach.png" else "IMG_L660_${step}_city.png" }
)
