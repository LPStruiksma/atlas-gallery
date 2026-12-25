package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.JVM_SCREENSHOT_DIR
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #2303: "This screen" and "Whole library" stay on one line, whole, wherever a search shows them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SearchScopeChipsJvmTest {
    @get:Rule val compose = createComposeRule()

    /** The phone's own text size: the small window of a page without a header reads it too. */
    private fun show(fontScale: Float, page: @Composable () -> Unit) {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent { AtlasGalleryTheme { Column(Modifier.fillMaxSize()) { page() } } }
    }

    private fun assertWhole(name: String) {
        compose.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "polish-2303-12-$name.png")
        val roots = compose.onAllNodes(isRoot())
        roots[roots.fetchSemanticsNodes().lastIndex].captureRoboImage(file.path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        for ((label, tag) in listOf("This screen" to "screen", "Whole library" to "library")) {
            val text = compose.onNode(hasText(label), useUnmergedTree = true).fetchSemanticsNode()
            val laidOut = mutableListOf<TextLayoutResult>()
            compose.runOnIdle { text.config[SemanticsActions.GetTextLayoutResult].action!!(laidOut) }
            assertEquals("$name: lines of $label", 1, laidOut.single().lineCount)
            val chip = compose.onNodeWithTag("atlas-search-scope-$tag").fetchSemanticsNode()
            val width = laidOut.single().multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue("$name: $label needs $width, sees ${text.boundsInRoot}", text.boundsInRoot.width >= width - 1)
            assertTrue("$name: $label ${text.boundsInRoot} in its chip ${chip.boundsInRoot}",
                text.boundsInRoot.right <= chip.boundsInRoot.right)
        }
    }

    private fun header(name: String, fontScale: Float) {
        show(fontScale) { AtlasGalleryHeader(title = "Folder", actions = { AtlasSearch("", {}) }) }
        compose.onNodeWithTag("atlas-search-expand").performClick()
        assertWhole(name)
    }

    /** A page without the shared header: the search opens as a small window at its icon. */
    private fun popup(name: String, fontScale: Float) {
        show(fontScale) { Row(Modifier.width(360.dp)) { AtlasSearch("", {}) } }
        compose.onNodeWithTag("atlas-search-expand").performClick()
        assertWhole(name)
    }

    private fun bar(name: String, fontScale: Float) {
        show(fontScale) {
            val state = remember { AtlasBottomSearchState(reopen = true) }
            CompositionLocalProvider(LocalAtlasBottomSearch provides state) {
                AtlasGalleryHeader(title = "Pictures", actions = { AtlasSearch("", {}) })
                AtlasBottomSearchPanel(state)
            }
        }
        assertWhole(name)
    }

    @Test fun inTheHeaderAt100() = header("header-font100", 1f)
    @Test fun inTheHeaderAt200() = header("header-font200", 2f)
    @Test fun inThePopupAt100() = popup("popup-font100", 1f)
    @Test fun inThePopupAt200() = popup("popup-font200", 2f)
    @Test fun inTheBarAt100() = bar("bar-font100", 1f)
    @Test fun inTheBarAt200() = bar("bar-font200", 2f)
    @Test @Config(qualifiers = LANDSCAPE) fun inTheBarSidewaysAt100() = bar("bar-landscape-font100", 1f)
    @Test @Config(qualifiers = LANDSCAPE) fun inTheBarSidewaysAt200() = bar("bar-landscape-font200", 2f)

    private companion object { const val LANDSCAPE = "w780dp-h360dp-land-480dpi" }
}
