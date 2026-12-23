package nl.atlas.gallery

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import java.util.concurrent.atomic.AtomicInteger
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The screen that is mounted again under an open photo comes to rest (#1174), in the real
 * MainActivity. It measures the photo's own tile for the way back; when every measurement counted
 * as a new one, the whole app redrew itself on every frame for as long as the photo was open.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class HeaderSearchUnderPhotoJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(FakeMediaLibrary(List(PICTURES) { step ->
        FakePicture("IMG_1174_${step + 1}_${if (step % 3 == 2) "beach" else "city"}.png", "Pictures/$FOLDER/",
            1_790_000_000_000L - step * 1_000L)
    })).around(compose)

    @Test fun picturesRestUnderAnOpenPhoto() {
        waitFor("Pictures") { tiles().size == PICTURES }
        openFirstPhotoAndAssertRest()
    }

    @Test fun aFolderRestsUnderAnOpenPhoto() {
        openFolder()
        openFirstPhotoAndAssertRest()
    }

    @Test fun aFolderFilteredByItsSearchRestsUnderAnOpenPhotoAndKeepsItsField() {
        openFolder()
        val folder = tiles()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        for (letter in "beach") {
            waitFor("the field before '$letter'") { exists(hasTestTag(FIELD)) }
            compose.onNodeWithTag(FIELD).performTextInput(letter.toString())
        }
        waitFor("the three beaches") { tiles().size == 3 }
        val found = openFirstPhotoAndAssertRest()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor("back on the folder") { !exists(hasTestTag("atlas-viewer")) }
        waitFor("the field with its text") { typed() == "beach" }
        assertEquals("the same photos in the same order", found, tiles())
        compose.onNodeWithTag(FIELD).assertIsNotFocused()
        compose.onNodeWithTag("atlas-search-close").performClick()
        waitFor("the whole folder again") { tiles() == folder }
    }

    private fun openFolder() {
        waitFor("the slab") { exists(hasTestTag("atlas-nav-albums")) }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        val albums = hasTestTag("atlas-album-grid")
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val category = hasTestTag("atlas-collections-category-albums")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(category)
        compose.onNode(category).performClick()
        val card = hasTestTag("atlas-album-card") and hasText(FOLDER, substring = true)
        waitFor("the folder's card") { exists(albums) && exists(card) }
        compose.onNode(card).performClick()
        waitFor("the open folder") { exists(hasTestTag("atlas-header-back")) && tiles().size == PICTURES }
    }

    /** Opens the first photo; its screen mounts under it again and then nothing changes any more. */
    private fun openFirstPhotoAndAssertRest(): List<String> {
        val shown = tiles()
        compose.onNodeWithTag(shown.first()).performTouchInput { click() }
        waitFor("the photo") { exists(hasTestTag("atlas-viewer")) }
        waitFor("the screen under the photo") { tiles() == shown }
        frames(120)
        val changes = AtomicInteger()
        val observer = Snapshot.registerApplyObserver { changed, _ -> if (changed.isNotEmpty()) changes.incrementAndGet() }
        try {
            frames(FRAMES)
        } finally {
            observer.dispose()
        }
        assertTrue("the app changed ${changes.get()} times in $FRAMES frames under a photo at rest",
            changes.get() < FRAMES / 4)
        return shown
    }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; tiles ${tiles()}")
            frames(5)
        }
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun typed(): String? = compose.onAllNodes(hasTestTag(FIELD)).fetchSemanticsNodes().singleOrNull()
        ?.config?.getOrNull(SemanticsProperties.EditableText)?.text

    private fun tiles(): List<String> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.TestTag] }

    private companion object {
        const val PICTURES = 9
        const val FOLDER = "ATLAS-Search-1174"
        const val FIELD = "atlas-scoped-search-field"
        const val FRAMES = 60
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
    }
}
