package nl.atlas.gallery.featurealbums

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.assertHasClickAction
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.awaitScreenStill
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.SyntheticHeaderFixtures
import nl.atlas.gallery.waitForNode
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/** Actual host, short viewport so the two real synthetic album rows require scrolling. */
@RunWith(AndroidJUnit4::class)
class CollectionsHostAnchorJourneyTest {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(4) { 120 to 90 },
        folderOf = { step -> if (step <= 2) "ATLAS-L5F-A" else "ATLAS-L5F-B" }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule(landscape = true))
        .around(fixtures).around(compose)

    @Test fun categoryBackAndActivityRecreationKeepNonzeroAnchor() {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums")) {
            compose.exists(hasTestTag("atlas-collections-landing"))
        }
        compose.waitForNode(hasText("ATLAS-L5F-A"))
        val category = hasTestTag("atlas-collections-category-albums")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(category)
        val before = scrollValue()
        assertTrue("Expected a nonzero host anchor, got $before", before > 0f)
        compose.tap(category) { compose.exists(hasTestTag("atlas-album-grid")) }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForNode(hasTestTag("atlas-collections-landing"))
        awaitAnchor(before, "category Back")
        compose.activityRule.scenario.recreate()
        compose.awaitWindowSettled()
        compose.waitForNode(hasTestTag("atlas-collections-landing"))
        awaitAnchor(before, "Activity recreation")
    }

    @Test fun directAlbumBackKeepsNonzeroAnchor() {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums")) {
            compose.exists(hasTestTag("atlas-collections-landing"))
        }
        compose.waitForNode(hasText("ATLAS-L5F-A"))
        compose.waitForNode(hasText("ATLAS-L5F-B"))
        compose.awaitScreenStill("l5f-host-landing-loaded")
        // #1622: both synthetic albums carry the same date, so their order on the landing is
        // not fixed. When B sorted first, scrolling to it brought the list back to the top
        // (anchor 0.0, axis max 100). Open whichever album row sits lower, so reaching it
        // always leaves the list scrolled.
        val name = listOf("ATLAS-L5F-A", "ATLAS-L5F-B")
            .maxBy { compose.onNode(hasText(it)).fetchSemanticsNode().boundsInRoot.top }
        val row = hasText(name)
        val list = compose.onNodeWithTag("atlas-collections-list")
        list.performScrollToIndex(1)
        list.performScrollToNode(row)
        compose.onNode(row).assertHasClickAction()
        val settled = runCatching {
            compose.awaitThat("nonzero direct album anchor after scrolling to $name", 10_000L) {
                scrollValue() > 0f
            }
        }
        val before = scrollValue()
        assertTrue(
            "Expected a nonzero direct album anchor for $name, got $before (axis max ${scrollMax()}, " +
                "wait: ${settled.exceptionOrNull()?.message ?: "held"})",
            before > 0f,
        )
        compose.tap(row) {
            compose.exists(hasTestTag("atlas-header-title") and hasText(name))
        }
        compose.awaitScreenStill("l5f-host-direct-album")
        saveUiEvidence("l5f-host-direct-album.png")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForNode(hasTestTag("atlas-collections-landing"))
        awaitAnchor(before, "direct album Back")
        compose.onNode(row).assertHasClickAction()
        compose.awaitScreenStill("l5f-host-direct-album-restored")
        saveUiEvidence("l5f-host-direct-album-restored.png")
    }

    private fun scrollValue(): Float = compose.onNodeWithTag("atlas-collections-list")
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun scrollMax(): Float = compose.onNodeWithTag("atlas-collections-list")
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()

    private fun awaitAnchor(expected: Float, stage: String) {
        compose.awaitThat("Collections anchor $expected after $stage") {
            compose.exists(hasTestTag("atlas-collections-list")) &&
                abs(scrollValue() - expected) < 0.02f
        }
    }
}
