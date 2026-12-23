package nl.atlas.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasHeadline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #1779: the line under a page's headline is read in full at every text size, on the normal
 * phone width (360 dp) and at the largest display size (320 dp). The scale is linear here,
 * which is at least as wide as Android 14's own curve.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class HeaderSubtitleTextSizeTest {
    @get:Rule val compose = createComposeRule()
    private var width by mutableStateOf(360)
    private var scale by mutableStateOf(1f)
    private var line by mutableStateOf("-")

    private fun open() = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
            AtlasGalleryTheme(dark = true) {
                Column(Modifier.width(width.dp)) {
                    AtlasGalleryHeader("Pictures", subtitle = line, headline = AtlasHeadline.Page)
                }
            }
        }
    }

    /** The number of lines [text] takes, after checking that all of it is on screen above the rule. */
    private fun linesOf(text: String, atWidth: Int, atScale: Float): Int {
        compose.runOnIdle { line = text; width = atWidth; scale = atScale }
        compose.waitForIdle()
        val where = "'$text' at $atWidth dp and ${atScale}x"
        val node = compose.onNode(hasTestTag("atlas-header-subtitle"), useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        checkNotNull(node.config[SemanticsActions.GetTextLayoutResult].action)(layouts)
        val layout = layouts.single()
        val last = layout.lineCount - 1
        assertEquals("$where is cut", text.length, layout.getLineEnd(last, visibleEnd = true))
        assertTrue("$where ends in …", !layout.isLineEllipsized(last))
        val rule = compose.onNode(hasTestTag("atlas-header-rule"), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("$where runs into the rule: ${node.boundsInRoot} and $rule",
            node.boundsInRoot.bottom <= rule.top && layout.getLineBottom(last) <= node.boundsInRoot.height + 1f)
        return layout.lineCount
    }

    @Test fun thePicturesCountIsWholeAndStaysOneLineAtTheNormalSize() {
        open()
        for (count in listOf(6, 48_213, 150_000)) for (w in listOf(360, 320)) {
            val text = photosHeaderStatus(isSorting = false, isFiltering = false, count = count)
            assertEquals(1, linesOf(text, w, 1f))
            assertEquals(1, linesOf(text, w, 1.3f))
            assertTrue(linesOf(text, w, 2f) <= 2)
        }
        // While it loads, the header is not taller than with the count that follows.
        for (text in listOf(photosHeaderStatus(true, false, 0), photosHeaderStatus(false, true, 0)))
            assertEquals(1, linesOf(text, 320, 2f))
    }

    @Test fun albumCountsAndTheirNotesAreWhole() {
        open()
        for (text in listOf("12,305 photos and 1,045 videos",
            "12,305 photos and 45 videos. 3 photos are not on this phone",
            "Living album · 12,305 photos and 1,045 videos · 12 photos are not on this phone"))
            for (w in listOf(360, 320)) for (s in listOf(1f, 1.3f, 2f)) linesOf(text, w, s)
        assertEquals("a plain album count stays one line", 1, linesOf("12,305 photos and 1,045 videos", 360, 1f))
    }
}
