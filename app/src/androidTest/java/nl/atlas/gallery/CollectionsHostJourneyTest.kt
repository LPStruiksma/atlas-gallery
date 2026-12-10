package nl.atlas.gallery

import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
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
        // #1407: the synthetic MediaStore rows set off a burst of catalogue
        // republishes (20+ in a few seconds) that re-lays the landing and can
        // replace the row under the pointer. Tap once it has held still.
        awaitSteady(hasText("ATLAS-Collections-658"))
        compose.tap(hasText("ATLAS-Collections-658")) {
            compose.exists(hasTestTag("atlas-header-title") and hasText("ATLAS-Collections-658"))
        }
        back()
        compose.waitForNode(hasTestTag("atlas-collections-landing"))
        compose.onNodeWithTag("atlas-collections-list")
            .performScrollToNode(hasTestTag("atlas-collections-category-albums"))
        awaitSteady(hasTestTag("atlas-collections-category-albums"))
        compose.tap(hasTestTag("atlas-collections-category-albums")) {
            compose.exists(hasTestTag("atlas-album-grid"))
        }
        back()
        compose.waitForNode(hasTestTag("atlas-collections-landing"))
    }

    /**
     * Waits until the node matched by [matcher] is the same semantics node at
     * the same place for [quietMs] of real time, so a republish that is still
     * re-laying or replacing it cannot take the tap. Logs how long it waited.
     */
    private fun awaitSteady(matcher: SemanticsMatcher, quietMs: Long = 1_000L,
        timeoutMs: Long = 30_000L) {
        val start = SystemClock.uptimeMillis()
        var last: Pair<Int, androidx.compose.ui.geometry.Rect>? = null
        var since = start
        while (true) {
            compose.waitForIdle()
            val node: SemanticsNode? = compose.onAllNodes(matcher).fetchSemanticsNodes()
                .singleOrNull()
            val now = SystemClock.uptimeMillis()
            val seen = node?.let { it.id to it.boundsInRoot }
            if (seen == null || seen != last) {
                last = seen
                since = now
            } else if (now - since >= quietMs) {
                Log.i("ATLAS_1407", "steady ${matcher.description} after ${now - start} ms")
                return
            }
            if (now - start > timeoutMs) throw AssertionError("#1407: ${matcher.description} " +
                "did not hold still for $quietMs ms within $timeoutMs ms (last $last)")
            SystemClock.sleep(50L)
        }
    }

    private fun back() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }
}
