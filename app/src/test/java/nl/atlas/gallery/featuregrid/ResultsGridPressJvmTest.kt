package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The press and the drag on face and similar results (#1187, #181), whose grid has headings between the
 * photos. As on every photo page (#2250), a library that changes under the finger takes neither away.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ResultsGridPressJvmTest {
    @get:Rule val compose = createComposeRule()

    private fun photo(id: Int) = MediaRecord(id.toLong(), "content://atlas.test/results/$id", "Result $id",
        "DCIM/ATLAS-TEST/", 1_000L - id, 1_790_000_000_000L - id * 1_000L, isVideo = false,
        providerVersion = "synthetic-results", generationModified = 1L)

    /** Null is a heading over the full width. */
    private var slots by mutableStateOf(listOf(null) + (1..3).map(::photo) + null + (4..6).map(::photo))
    private var selected by mutableStateOf<Set<String>?>(null)
    private var opened: String? = null

    private fun show() = compose.setContent {
        val state = rememberLazyGridState()
        val now = slots
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.size(300.dp, 600.dp)
            .gridSelection(state, selected, { selected = it }, now), state) {
            now.forEachIndexed { slot, photo ->
                if (photo == null) item(key = "h$slot", span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.height(40.dp))
                } else item(key = "p$slot") {
                    Box(Modifier.size(100.dp).clickable { opened = photo.uri }.testTag("photo-${photo.id}"))
                }
            }
        }
    }

    private fun centre(id: Int) = compose.onNodeWithTag("photo-$id").fetchSemanticsNode().boundsInRoot.center
    private fun uris(ids: IntRange) = ids.mapTo(HashSet()) { photo(it).uri }

    private fun press(id: Int, meanwhile: () -> Unit = {}) {
        val at = centre(id)
        compose.onRoot().performTouchInput { down(at) }
        compose.mainClock.advanceTimeBy(200L)
        assertNull("selected before the long press", selected)
        meanwhile()
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
    }

    private fun lift() {
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertNull("the release also opened a photo", opened)
    }

    @Test fun aHeldResultIsSelectedAlsoWhenANewOneMovedIt() {
        show()
        press(2) {
            slots = listOf(null, photo(0)) + slots.drop(1)
            compose.waitForIdle()
        }
        assertEquals("the photo that was pressed, not the one that slid under the finger", uris(2..2), selected)
        lift()
    }

    @Test fun aHeldResultThatLeftIsNotSelected() {
        show()
        press(2) {
            slots = slots.filterNot { it?.id == 2L }
            compose.waitForIdle()
        }
        assertNull(selected)
        compose.onRoot().performTouchInput { up() }
    }

    @Test fun aDragPassesOverAHeadingAndBack() {
        show()
        val (from, far, end) = listOf(2, 6, 4).map(::centre)
        press(2)
        assertEquals(uris(2..2), selected)
        for ((start, to, chosen) in listOf(Triple(from, far, 2..6), Triple(far, end, 2..4))) {
            for (step in 1..8) {
                compose.onRoot().performTouchInput { moveTo(start + (to - start) * (step / 8f)) }
                compose.waitForIdle()
            }
            assertEquals(uris(chosen), selected)
        }
        lift()
    }
}
