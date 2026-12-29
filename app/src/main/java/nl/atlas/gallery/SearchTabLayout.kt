package nl.atlas.gallery

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.scrolledFromTop
import nl.atlas.gallery.featuregrid.GridCover

/**
 * The Search tab: its [controls], the [orderLine] with the scene [panel], and the [photos].
 *
 * On a phone on its side the controls alone are as high as the window, and so they are upright with large
 * text ([searchControlsFold]). There they scroll away with the photos, and while photos are selected, or marked
 * for "Not right?", only the bar with that count stays ([SearchFold]). SELECT-2 (#1187): the photo under the
 * finger that starts a selection does not move; the controls go once the finger is up.
 */
@Composable
internal fun SearchTabLayout(
    fold: SearchFold,
    grid: LazyGridState,
    /** Words and filters: another search starts with its controls in sight. */
    search: Any,
    /** Null while nothing is asked: there is no list then. */
    photoCount: Int?,
    selection: ResultsSelection,
    /** Photos are being marked: [panel] is then the line that counts and ends it. */
    marking: Boolean,
    controls: @Composable () -> Unit,
    /** Draws [panel] under the order, and the selection bar when it gets a selection. */
    orderLine: @Composable (panel: @Composable () -> Unit, selection: ResultsSelection?) -> Unit,
    panel: @Composable () -> Unit,
    photos: @Composable () -> Unit
) {
    val selecting = selection.selecting
    KeyboardLeavesForSelection(selecting)
    if (!LocalConfiguration.current.let { searchControlsFold(it.screenHeightDp, it.fontScale) }) {
        // SELECT-2 (#1187): the query stays readable, and at rest, while selecting.
        Column(Modifier.restsWhileSelecting(selecting)) { controls() }
        if (photoCount != null) {
            orderLine(panel, selection)
            photos()
        }
        return
    }
    val shown = photoCount != null && photoCount > 0
    val barStays = photoCount != null && (selecting || marking)
    val context = LocalContext.current
    val moves = remember(context) { !AtlasMotion.animationsDisabled(context) }
    var touched by remember { mutableStateOf(false) }
    remember(fold, grid) { fold.also { it.enter(grid, barStays) } }
    DisposableEffect(fold) { onDispose { fold.leave() } }
    SideEffect { fold.follow(search, barStays) }
    LaunchedEffect(fold, barStays, touched) {
        if (!barStays) fold.release(grid, moves) else if (!touched) fold.settle(grid, moves)
    }
    // The controls come before the first photo: a grid that something else scrolled is past them.
    LaunchedEffect(fold, grid, shown) {
        if (shown) snapshotFlow { fold.openAbove(grid) }.collect { if (it) fold.close() }
    }
    val list = grid.takeIf { shown }
    val scroll = rememberScrollableState { fold.scroll(list, it) }
    val beforeTheGrid = remember(fold) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (available.y < 0f) Offset(0f, fold.move(available.y)) else Offset.Zero
        }
    }
    Layout(
        contents = listOf(
            {
                Column(Modifier.fillMaxWidth().restsWhileSelecting(selecting)) {
                    controls()
                    if (photoCount != null) orderLine(if (marking) ({}) else panel, null)
                }
            },
            { if (photoCount != null) photos() },
            {
                if (barStays) Surface(color = MaterialTheme.colorScheme.background) {
                    if (selecting) ResultsSelectionTopBar(selection) else panel()
                }
            }),
        modifier = Modifier.fillMaxSize().clipToBounds().testTag("atlas-search-short-window")
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) touched = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
                }
            }
            .semantics {
                verticalScrollAxisRange = ScrollAxisRange({ fold.scrolled }, { fold.mostScrolled })
                scrollBy { _, y -> fold.scroll(list, -y) != 0f }
            }
            .scrollable(scroll, Orientation.Vertical)
            .nestedScroll(beforeTheGrid)
    ) { (controlsContent, photosContent, barContent), window ->
        val height = window.maxHeight
        val free = window.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val controlsPart = controlsContent.map { it.measure(free) }
        val controlsHeight = controlsPart.maxOfOrNull { it.height } ?: 0
        // Always as high as the window: the grid takes its columns from its height.
        val photosHeight = when {
            photoCount == null -> 0
            shown -> height
            else -> maxOf(height - controlsHeight, minOf(height, NO_RESULTS_HEIGHT.roundToPx()))
        }
        val photosPart = photosContent.map { it.measure(window.copy(minHeight = photosHeight, maxHeight = photosHeight)) }
        val barPart = barContent.map { it.measure(free) }
        val barHeight = barPart.maxOfOrNull { it.height } ?: 0
        fold.measured(controlsHeight, barHeight, least = if (shown) 0 else minOf(controlsHeight, height - photosHeight))
        layout(window.maxWidth, height) {
            val top = fold.top.roundToInt()
            controlsPart.forEach { it.place(0, top - controlsHeight) }
            photosPart.forEach { it.place(0, top) }
            barPart.forEach { it.place(0, (top - barHeight).coerceAtLeast(0)) }
        }
    }
}

/**
 * The controls are mostly text, so what counts is how much text the window holds. A phone of 780 dp upright has
 * room for a row of photos under all of them with 130% text; with 150% they left the photos no height at all.
 */
internal fun searchControlsFold(screenHeightDp: Int, fontScale: Float): Boolean =
    screenHeightDp > 0 && screenHeightDp / fontScale.coerceAtLeast(1f) < FIXED_CONTROLS_MIN_HEIGHT_DP

private const val FIXED_CONTROLS_MIN_HEIGHT_DP = 600f

/**
 * How far the controls of the Search tab are scrolled away in a short window. It is kept with the search
 * ([RotationRoutes.searchFold]), so that Back from a photo finds it as it was. All in px.
 */
internal class SearchFold : GridCover {
    /** How much of the controls is above the window; [ALL] once nothing of them is left, however high they get. */
    private var away by mutableFloatStateOf(0f)
    /** While a bar stays: where the photos begin, whatever the controls above them do. */
    private var held by mutableStateOf<Float?>(null)
    private var controls by mutableIntStateOf(0)
    private var bar by mutableIntStateOf(0)
    private var least by mutableIntStateOf(0)
    private var search: Any? = null
    /** Where the photos began before the bar came; [ALL] with every control in sight. */
    private var before = 0f
    private var settled = false

    /** Where the photos begin, below the top of the window. */
    val top: Float get() = held ?: (controls - away).coerceAtLeast(least.toFloat())

    val scrolled: Float get() = (controls - top).coerceAtLeast(0f)
    val mostScrolled: Float get() = (controls - least).toFloat()

    override val coveredTop: Float get() = if (held == null) 0f else (bar - top).coerceAtLeast(0f)
    override val coveredBottom: Float get() = top

    fun measured(controls: Int, bar: Int, least: Int) {
        this.controls = controls
        this.bar = bar
        this.least = least
    }

    /** The page comes on screen; [barStays] when it left with a selection, for the folder picker. */
    fun enter(grid: LazyGridState, barStays: Boolean) {
        if (!barStays) held = null
        if (grid.scrolledFromTop()) close()
    }

    /** Out of sight, or upright: nothing is covered. */
    fun leave() = measured(0, 0, 0)

    fun follow(search: Any, barStays: Boolean) {
        if (this.search != search) {
            if (this.search != null) away = 0f
            this.search = search
        }
        if (barStays && held == null) {
            before = if (away <= 0f) ALL else top
            held = top
            settled = false
        }
    }

    fun close() { away = ALL }

    fun openAbove(grid: LazyGridState): Boolean = held == null && top > 0f && grid.canScrollBackward

    /** Moves the controls with the finger; what this takes of [delta]. */
    fun move(delta: Float): Float {
        val from = top
        val to = if (held != null) (from + delta).coerceIn(0f, maxOf(from, bar.toFloat())).also { held = it }
            else (from + delta).coerceIn(least.toFloat(), maxOf(least, controls).toFloat()).also(::beginAt)
        return to - from
    }

    /** One movement of the page: up, the controls go first; down, they come back after the first photo. */
    fun scroll(grid: LazyGridState?, delta: Float): Float {
        if (delta < 0f) {
            val moved = move(delta)
            return moved - (grid?.dispatchRawDelta(moved - delta) ?: 0f)
        }
        val moved = -(grid?.dispatchRawDelta(-delta) ?: 0f)
        return moved + move(delta - moved)
    }

    /** Once, when the finger that chose the first photo is up: the bar comes to the top, the photos right under it. */
    suspend fun settle(grid: LazyGridState, moves: Boolean) {
        if (settled) return
        val barHeight = snapshotFlow { bar }.first { it > 0 }.toFloat()
        snapshotFlow { grid.isScrollInProgress }.first { !it }
        val from = held ?: return
        glide(from, if (grid.canScrollBackward) minOf(from, barHeight) else barHeight, moves) { held = it }
        settled = true
    }

    /** The bar is gone: the controls come back if they were there; photos that were scrolled stay where they are. */
    suspend fun release(grid: LazyGridState, moves: Boolean) {
        val from = held ?: return
        if (grid.canScrollBackward) {
            val top = from + grid.dispatchRawDelta(-from)
            held = null
            beginAt(top)
            return
        }
        held = null
        beginAt(from)
        glide(from, maxOf(from, minOf(before, controls.toFloat())), moves, ::beginAt)
    }

    /** The photo at [index] is wanted in sight: the controls make room when it lies below the window. */
    fun show(grid: LazyGridState, index: Int) {
        val info = grid.layoutInfo
        val photo = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return
        if (held == null && photo.offset.y + photo.size.height / 2 > info.viewportSize.height - top) close()
    }

    private fun beginAt(top: Float) { away = if (top <= least) ALL else (controls - top).coerceAtLeast(0f) }

    private suspend fun glide(from: Float, to: Float, moves: Boolean, at: (Float) -> Unit) {
        if (from == to) return
        if (moves) animate(from, to, animationSpec = AtlasMotion.rigid()) { value, _ -> at(value) } else at(to)
    }

    private companion object {
        const val ALL = Float.POSITIVE_INFINITY
    }
}

/** What "No results" and its line need below the controls. */
private val NO_RESULTS_HEIGHT = 160.dp
