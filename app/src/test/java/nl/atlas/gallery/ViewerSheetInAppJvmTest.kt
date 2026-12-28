package nl.atlas.gallery

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.WindowCompat
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** DESIGN-8 (#142): what MainActivity itself adds to the open sheet, in the real MainActivity. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
class ViewerSheetInAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(FakeMediaLibrary(List(PICTURES) { step ->
        FakePicture("IMG_142_${step + 1}.png", "Pictures/ATLAS-Viewer-142/", 1_790_000_000_000L - step * 1_000L)
    })).around(compose)

    /** Hide from the sheet: the neighbour comes with its sheet, "Photo hidden" and Undo lie over the photo. */
    @Test fun hideKeepsTheSheetAndItsMessageClearOfTheActions() {
        openFirstPhoto()
        assertEquals("1 of $PICTURES", counter())
        compose.onNodeWithTag("atlas-viewer-more").performScrollTo().performClick()
        waitFor("the More menu") { exists("atlas-viewer-hide") }
        compose.onNodeWithTag("atlas-viewer-hide").performScrollTo().performClick()
        waitFor("the message") { exists("atlas-hidden-result") }
        waitFor("the neighbour") { counter() == "1 of ${PICTURES - 1}" }
        assertTrue("its sheet", exists(SHEET))
        assertClear(SHEET)
        compose.onNodeWithTag("atlas-viewer-sheet-handle").performClick()
        waitFor("full screen") { !exists(SHEET) && exists("atlas-viewer-action-slab") }
        assertClear("atlas-viewer-action-slab"); assertClear("atlas-filmstrip")
        compose.onNodeWithTag("atlas-hidden-result-undo").performClick()
        waitFor("the message gone") { !exists("atlas-hidden-result") }
        // Undo is written before the test ends: the hidden list outlives one test.
        back()
        waitFor("every picture again") { !exists("atlas-viewer") && tiles().size == PICTURES }
    }

    /** Edit, then Cancel: the light sheet still has dark navigation buttons. */
    @Test fun editAndCancelLeaveTheNavigationButtonsDark() {
        openFirstPhoto()
        assertEquals(listOf(true, false), look())
        compose.onNodeWithTag("atlas-edit-photo").performScrollTo().performClick()
        waitFor("the editor") { exists("atlas-editor-cancel") }
        assertEquals("the editor's own", listOf(true, true), look())
        compose.onNodeWithTag("atlas-editor-cancel").performClick()
        waitFor("the photo again") { !exists("atlas-editor") }
        assertTrue(exists(SHEET))
        assertEquals("dark buttons on the light sheet, light status icons on black", listOf(true, false), look())
    }

    /** A photo opened from an album comes to rest: with nothing going on, no frame changes any state. */
    @Test fun aPhotoFromAnAlbumComesToRest() {
        waitFor("Pictures") { tiles().size >= PICTURES - 1 }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        val category = hasTestTag("atlas-collections-category-albums")
        waitFor("Collections") { exists("atlas-collections-list") || exists("atlas-album-card") }
        if (!exists("atlas-album-card")) {
            compose.onNodeWithTag("atlas-collections-list").performScrollToNode(category)
            compose.onNode(category).performClick()
        }
        waitFor("the album") { exists("atlas-album-card") }
        compose.onNode(hasTestTag("atlas-album-card") and hasText("ATLAS-Viewer-142", substring = true)).performClick()
        waitFor("its pictures") { exists("atlas-header-back") && tiles().size >= PICTURES - 1 }
        // By hand from here: a page that never rests would hold every wait for idle.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(tiles().first()).performTouchInput { click() }
        fun handFrames(count: Int) = repeat(count) {
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(5)
            ShadowLooper.idleMainLooper()
        }
        handFrames(120)
        assertTrue("the photo with its sheet", exists(SHEET))
        val changed = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val watch = Snapshot.registerApplyObserver { states, _ -> states.forEach { changed += it.toString() } }
        try { handFrames(20) } finally { watch.dispose(); compose.mainClock.autoAdvance = true }
        assertTrue("${changed.size} states changed in 20 frames of rest: ${changed.take(5)}", changed.size < 20)
    }

    /** #2303: AI Edit takes the viewer's place. Back from it the photo looks as it was left: here without its sheet. */
    @Test fun aSheetClosedBeforeAiEditStaysClosed() {
        openFirstPhoto()
        compose.onNodeWithTag("atlas-viewer-sheet-handle").performClick()
        waitFor("full screen") { !exists(SHEET) && exists("atlas-viewer-action-slab") }
        aiEditAndBack()
        assertFalse("the sheet came back", exists(SHEET))
        // The next photo that is opened starts with its sheet, as always.
        back()
        waitFor("every picture again") { !exists("atlas-viewer") && tiles().isNotEmpty() }
        openFirstPhoto()
        aiEditAndBack()
        assertTrue("the open sheet is still there", exists(SHEET))
    }

    private fun aiEditAndBack() {
        compose.onNodeWithTag("atlas-viewer-more").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("the More menu") { exists("atlas-viewer-ai-edit") }
        compose.onNodeWithTag("atlas-viewer-ai-edit").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("AI Edit") { exists("atlas-ai-edit-screen") && !exists("atlas-viewer") }
        back()
        waitFor("the photo again") { !exists("atlas-ai-edit-screen") && exists("atlas-viewer") }
        frames(60)
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    /** Navigation buttons, then status icons: true is dark on light. */
    private fun look() = compose.runOnIdle {
        val window = compose.activity.window
        WindowCompat.getInsetsController(window, window.decorView)
            .let { listOf(it.isAppearanceLightNavigationBars, it.isAppearanceLightStatusBars) }
    }

    private fun openFirstPhoto() {
        waitFor("Pictures") { tiles().size >= PICTURES - 1 }
        compose.onNodeWithTag(tiles().first()).performTouchInput { click() }
        waitFor("the photo with its sheet") { exists(SHEET) && exists("atlas-viewer-sheet-handle") }
        frames(60)
    }

    private fun assertClear(tag: String) {
        frames(30)
        val message = bounds("atlas-hidden-result")
        assertFalse("$message over $tag ${bounds(tag)}", message.overlaps(bounds(tag)))
    }

    private fun counter() = compose.onAllNodes(hasTestTag("atlas-photo-counter")).fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString()

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun tiles(): List<String> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.TestTag] }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; tiles ${tiles()}, " +
                "counter ${counter()}, sheet ${exists(SHEET)}")
            frames(5)
        }
    }

    private companion object {
        const val PICTURES = 6
        const val SHEET = "atlas-viewer-details"
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
    }
}
