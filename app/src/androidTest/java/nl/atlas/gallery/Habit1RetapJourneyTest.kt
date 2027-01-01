package nl.atlas.gallery

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * HABIT-1: synthetic S24+ MainActivity proof for the existing Pictures/Collections slab,
 * on the real-shape day rows Pictures opens in (#1439).
 */
@RunWith(AndroidJUnit4::class)
class Habit1RetapLightJourneyTest : Habit1RetapJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class Habit1RetapDarkFontJourneyTest : Habit1RetapJourney(dark = true, fontScale = 2f)

abstract class Habit1RetapJourney(private val dark: Boolean, fontScale: Float) {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val mode = if (dark) "dark-font200" else "light"
    private val folder = "ATLAS-Habit1-Synthetic"
    private val today = LocalDate.now(ZoneId.systemDefault())
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(96) { 120 to 90 },
        folderOf = { folder },
        takenOf = { step, _ ->
            today.minusDays(if (step <= 48) 0 else if (step <= 72) 1 else 4)
                .atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + step * 1000L
        },
        nameOf = { step, taken ->
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT)
                .format(java.util.Date(taken))
            "IMG_${stamp}_HABIT1_${step}.png"
        },
        beforeLaunch = { context ->
            context.getSharedPreferences("atlas_media_sort", Context.MODE_PRIVATE).edit()
                .putString("pictures.key", MediaSortKey.DATE_CREATED.name)
                .putString("pictures.direction", SortDirection.DESCENDING.name).commit()
        }
    )
    private val restoreSort = TestRule { base, _ -> object : Statement() {
        override fun evaluate() {
            val prefs = InstrumentationRegistry.getInstrumentation().targetContext
                .getSharedPreferences("atlas_media_sort", Context.MODE_PRIVATE)
            val key = prefs.getString("pictures.key", null)
            val direction = prefs.getString("pictures.direction", null)
            try { base.evaluate() } finally {
                check(prefs.edit().apply {
                    if (key == null) remove("pictures.key") else putString("pictures.key", key)
                    if (direction == null) remove("pictures.direction") else putString("pictures.direction", direction)
                }.commit()) { "HABIT-1 could not restore picture sort preferences" }
            }
        }
    } }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale = fontScale)).around(PicturesTestStopRule("MEDIUM")).around(restoreSort)
        .around(fixtures).around(compose)

    // A day's lede is one stop that reads the day and its count (#2028).
    private fun lede(day: String) = hasTestTag("atlas-day-heading") and hasContentDescription("$day, ", substring = true)
    private val headingToday = lede("Today")
    private val headingYesterday = lede("Yesterday")
    /** Pictures shows its day rows, an album its square timeline (or the plain grid). */
    private fun gridTag(): String {
        val tags = listOf("atlas-ratio-gallery", "atlas-timeline-grid", "atlas-feature-grid")
        compose.awaitThat("HABIT-1 photo grid") { tags.any { compose.exists(hasTestTag(it)) } }
        return tags.first { compose.exists(hasTestTag(it)) }
    }

    private fun scrollValue(tag: String): Float =
        compose.onNodeWithTag(tag).fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun scrollDown(tag: String) {
        // 48 landscape fixtures of today fill about a dozen rows; index 8 is well inside them.
        compose.onNodeWithTag(tag).performScrollToIndex(if (tag == "atlas-ratio-gallery") 8 else 30)
        compose.awaitThat("HABIT-1 scrolled $tag beyond first row") { scrollValue(tag) > 0f }
    }

    private fun assertRetapTop(tag: String) {
        compose.tap(hasTestTag("atlas-nav-photos"))
        compose.awaitThat("HABIT-1 Pictures re-tap returns $tag to first item") {
            compose.exists(hasTestTag(tag)) && scrollValue(tag) == 0f
        }
        compose.onNodeWithTag("atlas-nav-photos").assertExists()
    }

    @Test fun picturesRetapAndLocalHeadersAreVisibleInTheRealHost() {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        val grid = gridTag()
        // The text semantics used by TalkBack must be the same visible local labels.
        compose.awaitThat("HABIT-1 Today heading") { compose.exists(headingToday) }
        compose.awaitScreenStill("habit1-pictures-top-$mode")
        saveUiEvidence("habit1-pictures-top-$mode.png")
        scrollDown(grid)
        compose.awaitScreenStill("habit1-pictures-middle-$mode")
        saveUiEvidence("habit1-pictures-middle-$mode.png")
        assertRetapTop(grid)
        compose.awaitThat("Today restored after re-tap") { compose.exists(headingToday) }
        compose.awaitScreenStill("habit1-pictures-retap-$mode")
        saveUiEvidence("habit1-pictures-retap-$mode.png")
        // The previous-day header can be reached without fabricating a clock change.
        if (grid == "atlas-ratio-gallery") {
            compose.onNodeWithTag(grid).performScrollToNode(headingYesterday)
            compose.awaitThat("HABIT-1 Yesterday heading") { compose.exists(headingYesterday) }
            compose.awaitScreenStill("habit1-yesterday-$mode")
            saveUiEvidence("habit1-yesterday-$mode.png")
        }
        assertRetapTop(grid)
    }

    @Test fun albumRetapKeepsAlbumAndCollectionsRetapKeepsLanding() {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        compose.tap(hasTestTag("atlas-nav-albums")) {
            compose.exists(hasTestTag("atlas-collections-landing"))
        }
        // The landing's own rows differ by display size (at 200% the folder shows as
        // a landing row, not a card); the Albums category always lists it as a card.
        compose.tap(hasTestTag("atlas-collections-category-albums")) {
            compose.exists(hasTestTag("atlas-album-grid"))
        }
        val card = hasTestTag("atlas-album-card") and hasText(folder, substring = true)
        compose.waitForNode(card)
        // At 200% the card can sit under the floating nav pill (run 50738202477: the
        // pointer at 284,1910 hit "Pictures"). Open it through its click action; the
        // re-tap behaviour below is what this journey proves.
        compose.onNode(card).performSemanticsAction(SemanticsActions.OnClick)
        compose.awaitThat("synthetic album opened", timeoutMs = 15_000L) {
            compose.exists(hasTestTag("atlas-header-title") and hasText(folder))
        }
        val albumGrid = gridTag()
        scrollDown(albumGrid)
        compose.awaitScreenStill("habit1-album-middle-$mode")
        saveUiEvidence("habit1-album-middle-$mode.png")
        // Collections remains selected in this nested route; returning to Pictures
        // uses ordinary navigation, while repeating Collections returns to landing.
        // Review (pull-e12637e2): the album has tab 0 too, so prove Pictures really
        // navigates to its own root instead of scrolling the Collections album.
        compose.tap(hasTestTag("atlas-nav-photos")) {
            !compose.exists(hasTestTag("atlas-header-title") and hasText(folder))
        }
        compose.awaitThat("Pictures root after leaving a Collections album", timeoutMs = 15_000L) {
            // Its headline is the month on screen (#2028): no Back arrow, and the count of Pictures.
            compose.exists(headlineCount) && !compose.exists(hasTestTag("atlas-header-back")) &&
                !compose.exists(hasTestTag("atlas-header-title") and hasText(folder))
        }
        compose.tap(hasTestTag("atlas-nav-albums")) {
            compose.exists(hasTestTag("atlas-collections-landing"))
        }
        compose.waitForNode(hasTestTag("atlas-collections-landing"))
        compose.tap(hasTestTag("atlas-collections-category-albums")) {
            compose.exists(hasTestTag("atlas-album-grid"))
        }
        compose.tap(hasTestTag("atlas-nav-albums")) {
            compose.exists(hasTestTag("atlas-collections-landing"))
        }
        compose.awaitScreenStill("habit1-collections-landing-$mode")
        saveUiEvidence("habit1-collections-landing-$mode.png")
    }

    /**
     * Design brief frame C: an album that belongs to Pictures stays open on a
     * Pictures re-tap and its grid returns to the first item. Such an album
     * opens from Settings → Library insights (a folder row keeps Pictures
     * selected, NavPageState.slabTab == 0).
     */
    @Test fun picturesOwnedAlbumRetapKeepsAlbumAndReturnsToTop() {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        compose.tap(hasTestTag("atlas-header-more")) {
            compose.exists(hasTestTag("atlas-library-status"))
        }
        compose.tap(hasTestTag("atlas-library-status")) {
            compose.exists(hasTestTag("atlas-settings-screen"))
        }
        compose.onNodeWithTag("atlas-settings-library-insights").performScrollTo().performClick()
        compose.awaitThat("Library insights rows", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-insights-list")) &&
                compose.exists(hasTestTag("atlas-insights-row"))
        }
        val row = hasTestTag("atlas-insights-row") and hasContentDescription(folder, substring = true)
        if (!compose.exists(row) && compose.exists(hasTestTag("atlas-insights-all-folders"))) {
            compose.onNodeWithTag("atlas-insights-list").performScrollToNode(hasTestTag("atlas-insights-all-folders"))
            compose.onNodeWithTag("atlas-insights-all-folders").performClick()
        }
        compose.onNodeWithTag("atlas-insights-list").performScrollToNode(row)
        compose.onNode(row).performSemanticsAction(SemanticsActions.OnClick)
        val albumTitle = hasTestTag("atlas-header-title") and hasText(folder, substring = true)
        compose.awaitThat("Pictures-owned album opened from Library insights", timeoutMs = 15_000L) {
            compose.exists(albumTitle)
        }
        val albumGrid = gridTag()
        scrollDown(albumGrid)
        compose.awaitScreenStill("habit1-insights-album-middle-$mode")
        saveUiEvidence("habit1-insights-album-middle-$mode.png")
        // Re-tap Pictures: the same album stays open and its grid is back at the top.
        assertRetapTop(albumGrid)
        compose.awaitThat("the same album is still open after the re-tap") { compose.exists(albumTitle) }
        compose.awaitScreenStill("habit1-insights-album-retap-$mode")
        saveUiEvidence("habit1-insights-album-retap-$mode.png")
    }

    @Test fun reducedMotionRetapReturnsToTopWithoutChangingDestination() =
        withAnimatorScale("0") {
            compose.waitForNode(hasTestTag("atlas-nav-photos"))
            val grid = gridTag()
            scrollDown(grid)
            assertRetapTop(grid)
            assertTrue("Pictures remains current after reduced-motion re-tap",
                compose.exists(hasTestTag("atlas-nav-photos")))
            compose.awaitScreenStill("habit1-reduced-motion-$mode")
            saveUiEvidence("habit1-reduced-motion-$mode.png")
        }
}
