package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * VIEW-R2 (#2241): the header over Albums is folded while the grid is scrolled, so a grid that
 * comes back scrolled can only know the open height from before it left.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenHeaderHeightJvmTest {
    @get:Rule val compose = createComposeRule()

    private var shown by mutableStateOf(true)
    private var state by mutableStateOf(LazyGridState())
    private val given = ArrayList<Dp>()

    private fun mount() = compose.setContent {
        Box(Modifier.size(360.dp, 720.dp)) {
            if (shown) AtlasScrollAwayHeader(state, header = {
                Box(Modifier.fillMaxWidth().height(if (LocalAtlasHeaderCollapsed.current) 60.dp else 240.dp))
            }) { headerHeight ->
                given += headerHeight
                LazyVerticalGrid(GridCells.Fixed(2), state = state,
                    contentPadding = PaddingValues(top = headerHeight)) {
                    items(80) { Box(Modifier.height(100.dp)) }
                }
            }
        }
    }

    private fun leaveScrolledAndReturn(restore: (LazyGridState) -> LazyGridState): Pair<Int, Int> {
        mount()
        compose.waitForIdle()
        compose.runOnIdle { state.dispatchRawDelta(1_000f) }
        compose.waitForIdle()
        assertTrue("scrolled away", state.scrolledFromTop())
        val before = compose.runOnIdle { state.layoutInfo.visibleItemsInfo.first().offset.y }
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        given.clear()
        compose.runOnIdle { state = restore(state); shown = true }
        compose.waitForIdle()
        assertEquals("the open height from the first frame on", listOf(240.dp), given.distinct())
        return before to compose.runOnIdle { state.layoutInfo.visibleItemsInfo.first().offset.y }
    }

    @Test fun aScrolledGridComesBackUnderTheSameHeaderHeight() {
        val (before, after) = leaveScrolledAndReturn { it }
        assertEquals(before, after)
    }

    /** #2529: photos laid out before the header lost a row, and shown after it. */
    @Test fun photosThatOpenAtTheTopFollowAHeaderThatHasBecomeLower() {
        val header = OpenHeaderHeight(0, 0, false) {}
        header.landOn(700, atTop = true)
        assertEquals("nothing is measured yet", 700, header.px)
        header.shownPx = 500
        header.px = 500
        header.landOn(700, atTop = true)
        assertEquals("no gap where the row was", 500, header.px)
        header.landOn(700, atTop = false)
        assertEquals("scrolled photos keep their place", 700, header.px)
    }

    /** A rotation there and back restores the position in a new state object. */
    @Test fun aRecreatedScreenKnowsTheHeightToo() {
        val (before, after) = leaveScrolledAndReturn {
            LazyGridState(it.firstVisibleItemIndex, it.firstVisibleItemScrollOffset)
        }
        assertEquals(before, after)
    }
}
