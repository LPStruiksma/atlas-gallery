package nl.atlas.gallery.featuregrid

import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureorganization.SelectionCheckCircle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #1912: selecting while pinching to the year may not compose a check circle for each of its 1,700 photos. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PinchCheckCirclesTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()
    private var shots = 0

    private val photos = List(1_700) { MediaRecord(it.toLong(), "content://atlas.test/1912/$it", "Photo $it",
        "DCIM/ATLAS-TEST/", 1L, 1_700_000_000_000L - it, isVideo = false) }

    private fun cells(count: Int, columns: Int, side: Int) = List(count) {
        CrossCell(it, false, (it % columns) * side, (it / columns) * side, side - 8, side - 8) }

    @androidx.compose.runtime.Composable
    private fun Layer(cells: List<CrossCell>, selected: Set<String>, selecting: Boolean) = PinchCrossLayer(cells,
        { photos[it] }, { null }, intArrayOf(96), selected, selecting, Modifier.size(360.dp))

    @Test fun aWholeYearOfSelectedPhotosTakesOneCircle() {
        compose.setContent { MaterialTheme { Layer(cells(1_700, 28, 38), photos.map { it.uri }.toSet(), true) } }
        assertEquals(1, compose.onAllNodesWithTag("atlas-selection-sphere", useUnmergedTree = true)
            .fetchSemanticsNodes().size)
    }

    /** Pixel for pixel the circles the grid itself puts on its photos, empty and checked. */
    @Test fun theyLookLikeTheGridsOwn() {
        val cells = cells(12, 4, 240)
        var chosen by mutableStateOf(setOf(photos[1].uri, photos[6].uri))
        var drawn by mutableStateOf(true)
        compose.setContent { MaterialTheme { Box(Modifier.size(360.dp).testTag("page")) {
            Layer(cells, chosen, selecting = drawn)
            if (!drawn) for (cell in cells) Box(Modifier.offset { IntOffset(cell.left, cell.top) }.padding(5.dp)) {
                SelectionCheckCircle(photos[cell.slotIndex].uri in chosen)
            }
        } } }
        val pictures = mutableListOf<IntArray>()
        for (selection in listOf(chosen, emptySet(), setOf(photos[11].uri))) {
            compose.runOnIdle { chosen = selection; drawn = true }
            val layer = page()
            compose.runOnIdle { drawn = false }
            assertArrayEquals("with ${selection.size} selected", page(), layer)
            assertTrue("the circles show", pictures.none { it.contentEquals(layer) })
            pictures += layer
        }
    }

    /** #796: where the order of choosing matters, a pinch keeps the numbers the grid shows. */
    @Test fun theNumbersOfAnOrderedChoiceStay() {
        val cells = cells(12, 4, 240)
        val numbers = mapOf(photos[6].uri to 1, photos[1].uri to 2, photos[9].uri to 12)
        var drawn by mutableStateOf(true)
        compose.setContent { MaterialTheme { Box(Modifier.size(360.dp).testTag("page")) {
            PinchCrossLayer(cells, { photos[it] }, { null }, intArrayOf(96), numbers.keys, drawn, Modifier.size(360.dp),
                pickNumbers = numbers)
            if (!drawn) for (cell in cells) Box(Modifier.offset { IntOffset(cell.left, cell.top) }.padding(5.dp)) {
                photos[cell.slotIndex].uri.let { SelectionCheckCircle(it in numbers, order = numbers[it]) }
            }
        } } }
        val layer = page()
        compose.runOnIdle { drawn = false }
        assertArrayEquals(page(), layer)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun page(): IntArray {
        compose.waitForIdle()
        val file = folder.newFile("${shots++}.png")
        compose.onNodeWithTag("page").captureRoboImage(file.path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val image = BitmapFactory.decodeFile(file.path)
        return IntArray(image.width * image.height).also { image.getPixels(it, 0, image.width, 0, 0, image.width, image.height) }
    }
}
