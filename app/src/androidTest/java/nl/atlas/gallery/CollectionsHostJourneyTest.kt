package nl.atlas.gallery

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Real host route, synthetic MediaStore only. */
@RunWith(AndroidJUnit4::class)
class CollectionsHostJourneyTest {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = listOf(120 to 90, 90 to 120),
        folderOf = { "ATLAS-Collections-658" }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixtures).around(compose)

    @Test fun directAlbumAndCategoryReturnToCollections() {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums")) {
            compose.exists(hasTestTag("atlas-collections-landing"))
        }
        compose.waitForNode(hasText("ATLAS-Collections-658"))
        compose.tap(hasText("ATLAS-Collections-658")) {
            compose.exists(hasTestTag("atlas-header-title") and hasText("ATLAS-Collections-658"))
        }
        back()
        compose.waitForNode(hasTestTag("atlas-collections-landing"))
        compose.onNodeWithTag("atlas-collections-list")
            .performScrollToNode(hasTestTag("atlas-collections-category-albums"))
        compose.tap(hasTestTag("atlas-collections-category-albums")) {
            compose.exists(hasTestTag("atlas-album-grid"))
        }
        back()
        compose.waitForNode(hasTestTag("atlas-collections-landing"))
    }

    private fun back() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }
}
