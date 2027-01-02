package nl.atlas.gallery

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.BackStop
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.backChain
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * NAV-1 (#1808) in the real MainActivity: a jump from one place to another
 * returns there on Back (Samsung's one location stack), and an album opened
 * from Collections lights Collections on the slab.
 *
 * Collections → Albums → album: the slab lights Collections (Done 5).
 * "Whole library" from that album → Search → Back: the same album (Done 4),
 * also after the activity is recreated on the Search page (rotation), and
 * after it is recreated with its ViewModel gone (what process death leaves:
 * only the saved stack) (Done 6). Back again: Albums, then the Collections
 * landing, then Pictures (Done 7). Invented, deleted MediaStore pictures only.
 */
@RunWith(AndroidJUnit4::class)
class NavBackHistoryJourneyTest : NavBackHistoryJourney(dark = false)

@RunWith(AndroidJUnit4::class)
class NavBackHistoryDarkJourneyTest : NavBackHistoryJourney(dark = true)

abstract class NavBackHistoryJourney(private val dark: Boolean) {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(4) { 120 to 90 },
        folderOf = { "ATLAS-Nav-1808" },
        nameOf = { step, _ -> "IMG_NAV_1808_$step.png" }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark)).around(fixtures).around(compose)

    private val albumCard = hasTestTag("atlas-album-card") and hasText("ATLAS-Nav-1808", substring = true)

    private enum class Recreate { NONE, ROTATION, PROCESS }

    @Test fun wholeLibraryFromACollectionsAlbumComesBackToThatAlbum() = runJourney(Recreate.NONE)

    @Test fun theWayBackSurvivesRecreationOnTheSearchPage() = runJourney(Recreate.ROTATION)

    @Test fun theWayBackSurvivesLosingTheViewModelOnTheSearchPage() = runJourney(Recreate.PROCESS)

    private fun runJourney(recreate: Recreate) {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums"))
        compose.waitForNode(hasTestTag("atlas-collections-category-albums"))
        // Run 49018361701 (twice): the landing was still settling, and the Albums row moved
        // 269 px up between DOWN and UP. Tap only once the page holds still.
        compose.awaitScreenStill("nav-1808 Collections landing")
        compose.tap(hasTestTag("atlas-collections-category-albums"))
        compose.waitForNode(albumCard)
        compose.tap(albumCard)
        awaitAlbumOpen()
        // Done 5: a Collections album lights Collections, not Pictures.
        compose.onNodeWithTag("atlas-nav-albums").assertIsSelected()
        saveUiEvidence(if (dark) "nav-1884-collections-album-dark.png"
            else "nav-1808-collections-album.png")

        compose.tap(hasTestTag("atlas-search-expand"))
        compose.waitForNode(hasTestTag("atlas-search-scope-library"))
        freshPerformanceSamples()
        compose.tap(hasTestTag("atlas-search-scope-library"))
        compose.awaitThat("Search is the current place") { selected("atlas-nav-search") }
        // #1020: opening Search this way counts for the Performance page too.
        compose.assertEntryIsCounted("action_a11_ms", "Whole library in an album")
        if (!dark) saveUiEvidence("nav-1808-whole-library.png")
        if (recreate != Recreate.NONE) {
            // Process death keeps only saved state: drop the ViewModel first.
            if (recreate == Recreate.PROCESS) compose.activityRule.scenario.onActivity { it.viewModelStore.clear() }
            compose.activityRule.scenario.recreate()
            compose.awaitThat("Search is still the current place") { selected("atlas-nav-search") }
        }

        systemBack()
        awaitAlbumOpen()
        compose.onNodeWithTag("atlas-nav-albums").assertIsSelected()
        val suffix = when (recreate) {
            Recreate.NONE -> ""
            Recreate.ROTATION -> "-recreated"
            Recreate.PROCESS -> "-restored"
        }
        if (!dark) saveUiEvidence("nav-1808-back-to-album$suffix.png")

        // REAL-USE-1 (#1925): the rest of the way back is real Back keys, one
        // chain across places (Albums → Collections → Pictures), as on a phone.
        // Done 7: Back on a top-level place goes to Pictures.
        compose.backChain(
            BackStop("Albums", isSelected("atlas-nav-albums"), albumCard),
            BackStop("Collections", isSelected("atlas-nav-albums"),
                hasTestTag("atlas-collections-category-albums")),
            BackStop("Pictures", isSelected("atlas-nav-photos"))
        )
    }

    private fun awaitAlbumOpen() {
        compose.awaitThat("the ATLAS-Nav-1808 album is open", 30_000L) {
            !exists(hasTestTag("atlas-album-card")) &&
                exists(hasText("ATLAS-Nav-1808", substring = true)) &&
                exists(hasTestTag("atlas-search-expand"))
        }
    }

    private fun isSelected(tag: String) = hasTestTag(tag) and SemanticsMatcher.expectValue(
        androidx.compose.ui.semantics.SemanticsProperties.Selected, true)

    private fun selected(tag: String): Boolean = compose.onAllNodes(isSelected(tag))
        .fetchSemanticsNodes().isNotEmpty()

    private fun exists(matcher: SemanticsMatcher) = compose.exists(matcher)

    private fun systemBack() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }
}
