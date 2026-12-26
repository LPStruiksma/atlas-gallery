package nl.atlas.gallery

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import kotlin.math.abs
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

/** #2353: the face, name and count of a person leave with the photos; the bar then says whose page it is. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonHeaderLeavesJvmTest {
    @get:Rule val compose = createComposeRule()

    private val grid = LazyGridState()
    private var selected by mutableStateOf<Set<String>?>(null)
    private var asked: PersonPageDialog? = null
    private val photos = List(80) { i ->
        MediaRecord(i + 1L, "content://atlas.test/2353/${i + 1}", "Still $i", "DCIM/ATLAS-TEST/", 1_000L,
            1_760_000_000_000L - i * 86_400_000L, isVideo = false, modifiedAtSeconds = 1_760_000_000L,
            widthPixels = 800, heightPixels = 600)
    }

    private fun page(dark: Boolean = false) {
        compose.setContent {
            AtlasGalleryTheme(dark = dark) { Surface(color = MaterialTheme.colorScheme.background) {
                PersonPageScreen(ui = PersonPageUi("Synthetic Ada", photos, hidden = false, mayHide = true),
                    gridState = grid, catalogueEpoch = 1L, portrait = {}, onBack = {}, onOpen = {},
                    onDialog = { asked = it }, nameDialog = {}, mergePicker = {}, onHide = {},
                    selectedUris = selected, onSelectionChange = { selected = it }, onRemoveSelected = null,
                    confirmMerge = {}, sort = MediaSort.default, onSort = {}, onShuffle = {})
            } }
        }
        compose.waitUntil(20_000L) { compose.waitForIdle(); places(TILE).isNotEmpty() }
    }

    private fun places(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced }
            .map { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun room(): Float {
        val shown = (places(hasTestTag("atlas-header")) + places(hasTestTag("atlas-photos-sort"))).maxOf { it.bottom }
        return places(TILE).filter { it.bottom > shown }.minOf { it.top } - shown
    }

    private fun scrollBy(dp: Float) {
        compose.runOnIdle { grid.dispatchRawDelta(dp * compose.density.density) }
        compose.waitForIdle()
    }

    private fun leaves(look: String) {
        val rest = room()
        val text = ArrayList<TextLayoutResult>()
        compose.onNodeWithTag("atlas-person-name").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(text) }
        val letters = text.single().lastBaseline
        val wrong = ArrayList<String>()
        var at = 0f
        for (dp in listOf(0f, 1f, 60f, 200f, 400f, 60f, 0f)) {
            scrollBy(dp - at)
            at = dp
            val now = room()
            if (now > rest + 2f || dp < 100f && abs(now - rest) > 2f) wrong += "$dp dp: $now px, $rest px at the top"
            val bar = places(hasTestTag("atlas-header")).single()
            val named = places(hasTestTag("atlas-person-name")).any { it.top + letters > bar.bottom + 2f }
            val inBar = exists(hasTestTag("atlas-header-title") and hasText("Synthetic Ada"))
            if (named == inBar) wrong += "$dp dp: the name under the bar $named, in the bar $inBar"
            frame("person-$look-${dp.toInt()}")
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun light() { page(); leaves("light") }

    @Test fun darkAt200Percent() {
        RuntimeEnvironment.setFontScale(2f)
        page(dark = true)
        leaves("dark-font200")
    }

    @Test fun theNameStillOpensItsWindowWhileItIsWhole() {
        page()
        scrollBy(8f)
        compose.onNodeWithTag("atlas-person-name").performClick()
        compose.runOnIdle { assertEquals(PersonPageDialog.EditName, asked) }
    }

    @Test fun selectingFarDownKeepsItsBarAndLeavesTheRoomToThePhotos() {
        page()
        scrollBy(900f)
        val before = places(TILE)
        compose.runOnIdle { selected = setOf(photos[30].uri) }
        compose.waitForIdle()
        assertEquals("the photos stay where they are", before, places(TILE))
        val bar = places(hasTestTag("atlas-person-select-close")).single()
        assertTrue("the selection bar is at the top: $bar", bar.top >= 0f && bar.bottom < 80f * compose.density.density)
        assertTrue("no face over the photos", !exists(hasTestTag("atlas-person-portrait-target")))
        frame("person-selecting")
        compose.onNodeWithTag("atlas-person-select-close").performClick()
        compose.runOnIdle { assertEquals(null, selected) }
        assertEquals("and stay after it", before, places(TILE))
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String) {
        val file = File(JVM_SCREENSHOT_DIR, "header-2353-$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        captureScreenRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("${file.name} written", file.length() > 0)
    }

    private companion object {
        val TILE = SemanticsMatcher("a photo") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
    }
}
