package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #556: the drag finds the tile under the finger; gaps and headers keep the last tile. */
class GridDragSelectTest {
    // Header row (slot 0) spanning the width, then two rows of three 100 px tiles with 6 px gaps.
    private val cells = listOf(
        DragHitCell(0, 0, 0, 318, 40),
        DragHitCell(1, 6, 46, 100, 100), DragHitCell(2, 112, 46, 100, 100), DragHitCell(3, 218, 46, 100, 100),
        DragHitCell(4, 6, 152, 100, 100), DragHitCell(5, 112, 152, 100, 100), DragHitCell(6, 218, 152, 100, 100)
    )

    @Test fun findsTheTileUnderTheFinger() {
        assertEquals(1, dragHitSlot(cells, 50f, 90f))
        assertEquals(5, dragHitSlot(cells, 150f, 200f))
        assertEquals(6, dragHitSlot(cells, 317f, 251f))
    }

    @Test fun horizontalGapOrPaddingPicksTheNearestTileInThatRow() {
        assertEquals(1, dragHitSlot(cells, 2f, 90f))
        assertEquals(2, dragHitSlot(cells, 110f, 90f))
        assertEquals(3, dragHitSlot(cells, 400f, 90f))
    }

    @Test fun verticalGapAndEmptySpaceHitNothing() {
        assertNull(dragHitSlot(cells, 50f, 149f))
        assertNull(dragHitSlot(cells, 50f, 900f))
        assertNull(dragHitSlot(emptyList(), 50f, 90f))
    }

    @Test fun aHeaderRowIsReportedAsItsOwnSlot() {
        assertEquals(0, dragHitSlot(cells, 150f, 20f))
    }
    @Test fun reflowUnderOnePixelOfJitterDoesNotStartRangeExtension() {
        val activation = DragRangeActivation(touchSlop = 22f)
        // The first selected cell has moved up when the selection bars swap.
        val shifted = cells.map { it.copy(top = it.top - 100) }
        assertEquals(1, dragHitSlot(cells, 50f, 90f))
        assertEquals(4, dragHitSlot(shifted, 51f, 90f))
        assertFalse(activation.onMovement(Offset(1f, 0f)))
        assertFalse(activation.onMovement(Offset.Zero))
        assertFalse(activation.onMovement(Offset(-1f, 0f)))
    }

    @Test fun smallCellDragActivatesAndThenTracksEvenSubSlopMovement() {
        // At 1080px / 28 columns, an adjacent-cell centre is ~38px away.
        val activation = DragRangeActivation(touchSlop = 22f)
        assertFalse(activation.onMovement(Offset(12f, 0f)))
        assertTrue(activation.onMovement(Offset(26f, 0f)))
        // Once deliberate drag begins, there is no per-cell slop or dead zone.
        assertTrue(activation.onMovement(Offset(1f, 0f)))
        assertTrue(activation.onMovement(Offset(-39f, 0f)))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GridDragRefreshJvmTest {
    @get:Rule val compose = createComposeRule()

    private fun photo(id: Int) = MediaRecord(id.toLong(), "content://atlas.test/drag/$id", "Photo $id",
        "DCIM/ATLAS-TEST/", 1000L, 1_790_000_000_000L - id * 1000L, isVideo = false,
        widthPixels = 1000, heightPixels = 1000)

    @Test fun selectingAcrossAReplacement() = drag(selecting = true)

    @Test fun deselectingAcrossAReplacement() = drag(selecting = false)

    private fun drag(selecting: Boolean) {
        var items by mutableStateOf((2..13).map(::photo))
        var epoch by mutableStateOf(1L)
        val before = (if (selecting) listOf(5, 9) else listOf(2, 3, 5, 6, 9)).map { photo(it).uri }.toSet()
        var selected by mutableStateOf(before)
        compose.setContent {
            MaterialTheme {
                AtlasFeatureGrid(items = items, state = rememberLazyGridState(), busy = false,
                    onOpen = { error("release opened a photo") }, modifier = Modifier.size(360.dp, 640.dp),
                    viewKey = "drag-jvm", catalogueEpoch = epoch, entryDensity = GridDensity.MEDIUM,
                    selectedMediaUris = selected, onSelectionChange = { selected = it })
            }
        }
        fun tag(id: Int) = "atlas-grid-media-$id-photo"
        fun shown(id: Int) = compose.onAllNodes(hasTestTag(tag(id)), useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
        fun centre(id: Int) = compose.onNodeWithTag(tag(id), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center
        fun move(id: Int) {
            val to = centre(id)
            compose.onRoot().performTouchInput { moveTo(to) }
            compose.waitForIdle()
        }
        fun expect(range: IntRange) {
            val keys = range.map { photo(it).uri }
            assertEquals(if (selecting) before + keys else before - keys, selected)
        }
        compose.waitUntil(20_000L) { shown(6) }
        val from = centre(3)
        compose.onRoot().performTouchInput { down(from) }
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()
        expect(3..3)
        move(4)
        expect(3..4)
        compose.runOnIdle { items = (1..13).map(::photo); epoch++ }
        compose.waitUntil(20_000L) { shown(1) }
        expect(3..4)
        move(6)
        expect(3..6)
        move(4)
        expect(3..4)
        move(2)
        expect(2..3)
        compose.runOnIdle { items = items.filterNot { it.id == 3L }; epoch++ }
        compose.waitUntil(20_000L) { shown(6) && !shown(3) }
        move(6)
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        expect(2..3)
    }
}
