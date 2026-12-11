package nl.atlas.gallery

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.awaitThat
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
 * also after the activity is recreated on the Search page (Done 6). Back
 * again: Albums. Invented, deleted MediaStore pictures only.
 */
@RunWith(AndroidJUnit4::class)
class NavBackHistoryJourneyTest {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(4) { 120 to 90 },
        folderOf = { "ATLAS-Nav-1808" },
        nameOf = { step, _ -> "IMG_NAV_1808_$step.png" }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixtures).around(compose)

    private val albumCard = hasTestTag("atlas-album-card") and hasText("ATLAS-Nav-1808", substring = true)

    @Test fun wholeLibraryFromACollectionsAlbumComesBackToThatAlbum() = runJourney(recreateOnSearch = false)

    @Test fun theWayBackSurvivesRecreationOnTheSearchPage() = runJourney(recreateOnSearch = true)

    private fun runJourney(recreateOnSearch: Boolean) {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums"))
        compose.waitForNode(hasTestTag("atlas-collections-category-albums"))
        compose.tap(hasTestTag("atlas-collections-category-albums"))
        compose.waitForNode(albumCard)
        compose.tap(albumCard)
        awaitAlbumOpen()
        // Done 5: a Collections album lights Collections, not Pictures.
        compose.onNodeWithTag("atlas-nav-albums").assertIsSelected()
        saveUiEvidence("nav-1808-collections-album.png")

        compose.tap(hasTestTag("atlas-search-expand"))
        compose.waitForNode(hasTestTag("atlas-search-scope-library"))
        compose.tap(hasTestTag("atlas-search-scope-library"))
        compose.awaitThat("Search is the current place") { selected("atlas-nav-search") }
        saveUiEvidence("nav-1808-whole-library.png")
        if (recreateOnSearch) {
            compose.activityRule.scenario.recreate()
            compose.awaitThat("Search is still the current place") { selected("atlas-nav-search") }
        }

        systemBack()
        awaitAlbumOpen()
        compose.onNodeWithTag("atlas-nav-albums").assertIsSelected()
        saveUiEvidence("nav-1808-back-to-album${if (recreateOnSearch) "-recreated" else ""}.png")

        systemBack()
        compose.waitForNode(albumCard)
        compose.onNodeWithTag("atlas-nav-albums").assertIsSelected()
    }

    private fun awaitAlbumOpen() {
        compose.awaitThat("the ATLAS-Nav-1808 album is open", 30_000L) {
            !exists(hasTestTag("atlas-album-card")) &&
                exists(hasText("ATLAS-Nav-1808", substring = true)) &&
                exists(hasTestTag("atlas-search-expand"))
        }
    }

    private fun selected(tag: String): Boolean = compose.onAllNodes(
        hasTestTag(tag) and SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.Selected, true))
        .fetchSemanticsNodes().isNotEmpty()

    private fun exists(matcher: SemanticsMatcher) = compose.exists(matcher)

    private fun systemBack() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }
}
