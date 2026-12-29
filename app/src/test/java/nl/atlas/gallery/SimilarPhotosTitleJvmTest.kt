package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurevisual.search.VisualHit
import nl.atlas.gallery.featurevisual.search.VisualMatchBand
import nl.atlas.gallery.featurevisual.search.VisualQueryResult
import nl.atlas.gallery.featurevisual.search.VisualQueryStatus
import nl.atlas.gallery.featurevisual.search.VisualSearchResultsScreen
import nl.atlas.gallery.featurevisual.search.VisualSearchUiState
import nl.atlas.gallery.featurevisual.store.VisualMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #2303: the title of the similar photos page is whole at every text size: never cut inside a word. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SimilarPhotosTitleJvmTest {
    @get:Rule val compose = createComposeRule()

    private var fontScale by mutableStateOf(1f)
    private val hits = List(9) { i ->
        VisualHit(VisualMedia("content://synthetic/visual/$i", "generation:1", null), .9f - i * .05f,
            if (i < 3) VisualMatchBand.STRONG else VisualMatchBand.RELATED)
    }

    @Test fun theTitleIsNeverCutInsideAWord() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AtlasGalleryTheme {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        VisualSearchResultsScreen(VisualSearchUiState.Results(
                            VisualQueryResult(VisualQueryStatus.OK, hits, 0, 100, false, false)),
                            poseEnabled = false, onPoseToggle = {}, onOpen = {}, onBack = {},
                            thumbnail = { null as ImageBitmap? }, onSearchQueryChange = {})
                    }
                }
            }
        }
        for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
            fontScale = scale
            compose.waitForIdle()
            compose.onNode(isRoot()).captureRoboImage(
                File(JVM_SCREENSHOT_DIR, "polish-2303-14-similar-font${(scale * 100).toInt()}.png").path,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        }
        for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
            fontScale = scale
            val laidOut = mutableListOf<TextLayoutResult>()
            val title = compose.onNode(hasText(TITLE), useUnmergedTree = true).fetchSemanticsNode()
            compose.runOnIdle { title.config[SemanticsActions.GetTextLayoutResult].action!!(laidOut) }
            val lines = laidOut.single()
            assertFalse("all of it at $scale", lines.hasVisualOverflow)
            for (line in 0 until lines.lineCount - 1)
                assertEquals("line $line ends between two words at $scale", ' ', TITLE[lines.getLineEnd(line) - 1])
            for (button in listOf("atlas-visual-search-back", "atlas-search-expand"))
                assertTrue("$button beside the title at $scale", !title.boundsInRoot.overlaps(
                    compose.onNodeWithTag(button).fetchSemanticsNode().boundsInRoot))
        }
    }

    private companion object { const val TITLE = "Similar photos" }
}
