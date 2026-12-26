package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PINCH-ALL review findings at 07d652b (#2095): the anchor must be the item
 * under the fingers with horizontal gutters, may be a leading album card but
 * never a heading, and must stay where it was even on the last row, where
 * scrollToItem can't bring it to the top.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS)
class TileDensityAnchorJvmTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var state: LazyGridState
    private var gutterPx = 0
    private var columns by mutableIntStateOf(3)

    /** Albums-home shape: heading, two leading album cards, heading, 30 folders. */
    private fun grid() {
        compose.setContent {
            state = rememberLazyGridState()
            gutterPx = with(LocalDensity.current) { 16.dp.roundToPx() }
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns), state = state, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(key = TileDensitySkip("albums-heading"), span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().height(40.dp))
                }
                item(key = "album-a") { Box(Modifier.fillMaxWidth().aspectRatio(1f)) }
                item(key = "album-b") { Box(Modifier.fillMaxWidth().aspectRatio(1f)) }
                item(key = TileDensitySkip("folders-heading"), span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().height(40.dp))
                }
                items(30, key = { it }) { Box(Modifier.fillMaxWidth().aspectRatio(1f)) }
            }
        }
        compose.waitForIdle()
    }

    private fun info(index: Int) = state.layoutInfo.visibleItemsInfo.first { it.index == index }

    @Test fun aPinchInsideATilesRightEdgePicksThatTileNotItsNeighbour() {
        grid()
        val album = info(1) // first leading album, left column
        val top = state.layoutInfo.beforeContentPadding
        // 4 px inside the album's right edge, in grid (pointer) coordinates.
        val focus = Offset((gutterPx + album.offset.x + album.size.width - 4).toFloat(),
            (top + album.offset.y + album.size.height / 2).toFloat())
        assertEquals(1, state.tileDensityAnchor(focus, startPaddingPx = gutterPx)?.index)
        // Without the gutter the same point lands in the gap or the next tile.
        val unpadded = state.tileDensityAnchor(focus, startPaddingPx = 0)?.index
        assertTrue("gutter matters here ($unpadded)", unpadded != 1)
    }

    @Test fun leadingAlbumCardsAnchorAndHeadingsNever() {
        grid()
        val heading = info(0)
        val top = state.layoutInfo.beforeContentPadding
        val onHeading = Offset((gutterPx + 20).toFloat(), (top + heading.offset.y + 10).toFloat())
        // The heading itself is skipped: the fallback is the first visible album card.
        assertEquals(1, state.tileDensityAnchor(onHeading, gutterPx)?.index)
        // The View sheet (no focus) anchors on the top album card, not the heading.
        assertEquals(1, state.tileDensityAnchor(null, gutterPx)?.index)
    }

    @Test fun lastRowAnchorStaysWhereItWasThroughAColumnChange() {
        grid()
        runBlocking { compose.awaitIdle() }
        compose.runOnIdle { runBlocking { state.scrollToItem(33) } }
        compose.waitForIdle()
        val last = info(33)
        val before = last.offset.y
        val anchor = TileDensityAnchor(33, before)
        columns = 2
        compose.waitForIdle()
        compose.runOnIdle { runBlocking { state.restoreTileDensityAnchor(anchor) } }
        compose.waitForIdle()
        val after = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 33 }
        assertNotNull("the last album is still on screen", after)
        val viewport = state.layoutInfo.viewportEndOffset - state.layoutInfo.afterContentPadding
        assertTrue("the last album is fully visible (${after!!.offset.y}+${after.size.height} <= $viewport)",
            after.offset.y >= 0 && after.offset.y + after.size.height <= viewport)
    }

    @Test fun midGridAnchorKeepsItsExactTop() {
        grid()
        compose.runOnIdle { runBlocking { state.scrollToItem(10) } }
        compose.waitForIdle()
        val before = info(13).offset.y
        columns = 2
        compose.waitForIdle()
        compose.runOnIdle { runBlocking { state.restoreTileDensityAnchor(TileDensityAnchor(13, before)) } }
        compose.waitForIdle()
        assertTrue("same top (${info(13).offset.y} vs $before)", abs(info(13).offset.y - before) <= 1)
    }
}
