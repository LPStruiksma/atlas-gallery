package nl.atlas.gallery.featuredesign

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.zIndex

/**
 * #2353: how a header that is drawn over a grid leaves the page. Its bar stays; everything under
 * the bar moves up with the photos, exactly as far as they do, until it has [passed] under the bar.
 * So at no scroll position is there an empty strip between the bar and the photos.
 *
 * A scroll is only read where the header is drawn. It composes the bar's title again when the
 * [headline has passed][headlinePassed] and when it comes back, and the parts under the bar when all
 * of them have; nothing in between, and never the header as a whole.
 */
@Stable
class AtlasHeaderMotion internal constructor(private val photos: HeaderScroll, private val open: OpenHeaderHeight) {
    /** The moved part's own coordinates, so a place inside it does not depend on the scroll. */
    internal var body: LayoutCoordinates? = null

    /** More than 0 while a part under the bar must stay in reach; the header then folds at the first pixel. */
    internal var holds by mutableIntStateOf(0)

    /** False while something holds the header in its place. */
    val follows: Boolean get() = holds == 0

    private val leavingPx: Int
        get() = if (!follows || open.barPx <= 0) 0 else (open.px - open.barPx).coerceAtLeast(0)

    internal val barBottomPx: Int get() = open.barPx

    internal val roomPx: Int get() = open.px

    /** True when nothing under the bar is in view any more. */
    internal val passed: Boolean get() = photos.scrolledPx().let { it > 0f && it >= leavingPx }

    /** Where the letters of the headline end under the bar; 0 in a header without one. */
    internal var headlinePx by mutableIntStateOf(0)

    /** True when the page's headline is not in view any more: the bar then says what this page is. */
    internal val headlinePassed: Boolean
        get() = passed || follows && headlinePx > 0 && photos.scrolledPx() >= headlinePx

    /** How far the part under the bar has moved up by now. */
    internal fun shiftPx(): Float = photos.scrolledPx().coerceIn(0f, leavingPx.toFloat())

    /** The lower edge of what the header still covers, counted from the top of the grid. */
    internal fun coveredPx(): Float = open.px - shiftPx()

    /** The upper edge of [part], counted from the lower edge of the bar at the top of the page. */
    internal fun underBarPx(part: LayoutCoordinates): Float =
        (body?.takeIf { it.isAttached }?.localPositionOf(part, Offset.Zero)?.y ?: 0f) - open.barPx

    internal fun barPlaced(bar: LayoutCoordinates) {
        val top = body?.takeIf { it.isAttached }?.localPositionOf(bar, Offset.Zero)?.y ?: return
        // A header taller than its window scrolls by itself: its bar's place counts at rest only.
        if (top >= 0f) open.barPx = (top + bar.size.height).toInt()
    }

    internal fun sizeChanged(size: IntSize, keepsRoom: Boolean) = Snapshot.withoutReadObservation {
        open.shownPx = size.height
        // #1797, #2241: the photos keep the room they had. A header that gets lower while they are
        // scrolled, or while a selection bar stands in its place, may not pull them up.
        // #2436: nor may one that gets higher push them down. The room grows, so that the first
        // photos are whole at the top, and the page is scrolled as much further. Before the header
        // was ever measured a saved place counts from the room it had then: that grows nothing.
        if (photos.scrolledFromTop() && open.px in 1 until size.height) grownPx += size.height - open.px
        if (!photos.scrolledFromTop() && !keepsRoom || size.height > open.px) open.px = size.height
    }

    /** How much [open] has grown over scrolled photos since they were last [kept][keepPhotosInPlace]. */
    private var grownPx = 0

    /** In the frame that gives the photos their new room, before they are laid out in it. */
    internal fun keepPhotosInPlace() = Snapshot.withoutReadObservation {
        val by = grownPx
        grownPx = 0
        if (by > 0) photos.scrollFurther(by)
    }
}

/** The motion of the header this is drawn in; null in one that does not lie over a grid, or stays put. */
val LocalAtlasHeaderMotion = compositionLocalOf<AtlasHeaderMotion?> { null }

/** The motion of a header over a grid while it is pinned, when [LocalAtlasHeaderMotion] is null; it moves nothing. */
private val LocalAtlasHeaderPinned = compositionLocalOf<AtlasHeaderMotion?> { null }

/** Where the photos under a header are: squares in a grid, or rows in a list. */
internal interface HeaderScroll {
    fun scrolledFromTop(): Boolean

    /** How far the first item has moved up from its place at the top; infinite once it is not laid out any more. */
    fun scrolledPx(): Float

    /** The next layout starts [px] further down the page. */
    fun scrollFurther(px: Int)
}

internal class GridScroll(private val grid: LazyGridState) : HeaderScroll {
    override fun scrolledFromTop() = grid.scrolledFromTop()
    override fun scrolledPx(): Float = scrolledPx(scrolledFromTop(),
        grid.layoutInfo.visibleItemsInfo.firstOrNull()?.takeIf { it.index == 0 }?.offset?.y,
        grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
    override fun scrollFurther(px: Int) =
        grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset + px)
}

private class RowsScroll(private val rows: LazyListState) : HeaderScroll {
    override fun scrolledFromTop() = rows.scrolledFromTop()
    override fun scrolledPx(): Float = scrolledPx(scrolledFromTop(),
        rows.layoutInfo.visibleItemsInfo.firstOrNull()?.takeIf { it.index == 0 }?.offset,
        rows.firstVisibleItemIndex, rows.firstVisibleItemScrollOffset)
    override fun scrollFurther(px: Int) =
        rows.requestScrollToItem(rows.firstVisibleItemIndex, rows.firstVisibleItemScrollOffset + px)
}

private fun scrolledPx(offTop: Boolean, firstItemY: Int?, firstIndex: Int, firstOffset: Int): Float = when {
    !offTop -> 0f
    firstItemY != null -> (-firstItemY).coerceAtLeast(0).toFloat()
    firstIndex == 0 -> firstOffset.toFloat()
    else -> Float.POSITIVE_INFINITY
}

@Composable
internal fun rememberAtlasHeaderMotion(grid: LazyGridState, open: OpenHeaderHeight): AtlasHeaderMotion =
    remember(grid, open) { AtlasHeaderMotion(GridScroll(grid), open) }

@Composable
internal fun rememberAtlasHeaderMotion(rows: LazyListState, open: OpenHeaderHeight): AtlasHeaderMotion =
    remember(rows, open) { AtlasHeaderMotion(RowsScroll(rows), open) }

/**
 * Touches on the open header reach the photos' layout too, so a drag or a pinch that begins on a
 * large picture in it moves the page. What the header itself uses (a tap, a sideways scroll) it
 * has consumed by then. Only while no photo lies under the header: a press on a button of the bar
 * never selects what is behind it.
 */
private object TouchesReachPhotos : ModifierNodeElement<TouchesReachPhotos.Node>() {
    class Node : Modifier.Node(), PointerInputModifierNode {
        override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) = Unit
        override fun onCancelPointerInput() = Unit
        override fun sharePointerInputWithSiblings() = true
    }
    override fun create() = Node()
    override fun update(node: Node) = Unit
    override fun InspectorInfo.inspectableProperties() { name = "touchesReachPhotos" }
    override fun hashCode() = 1
    override fun equals(other: Any?) = other === this
}

/**
 * The bar takes a touch on it before what lies behind it in the same header: a small button there
 * also answers a tap just beside it. The header shares the touch, so a drag still moves the page.
 */
private object BarTakesTouches : ModifierNodeElement<BarTakesTouches.Node>() {
    class Node : Modifier.Node(), PointerInputModifierNode {
        override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) = Unit
        override fun onCancelPointerInput() = Unit
    }
    override fun create() = Node()
    override fun update(node: Node) = Unit
    override fun InspectorInfo.inspectableProperties() { name = "barTakesTouches" }
    override fun hashCode() = 2
    override fun equals(other: Any?) = other === this
}

/**
 * Draws [header] over the top of a grid whose content starts [OpenHeaderHeight.px] lower. [pinned]:
 * the photos are on their way and nothing moves. [keepsRoom]: a selection bar stands in the header's
 * place (ONE-9 #1226). It is lower, and the photos stay where they were; its count leaves with them.
 * Put it right beside the grid, in the same parent.
 */
@Composable
internal fun AtlasHeaderOverGrid(
    motion: AtlasHeaderMotion, pinned: Boolean, modifier: Modifier = Modifier, keepsRoom: Boolean = false,
    header: @Composable () -> Unit
) {
    val passed by remember(motion) { derivedStateOf { motion.passed } }
    // Composed again with the photos when their room grows, and so in time for their layout.
    val roomPx = motion.roomPx
    SideEffect { if (roomPx > 0) motion.keepPhotosInPlace() }
    Box(modifier.fillMaxWidth()
        .then(if (passed || pinned || keepsRoom) Modifier else TouchesReachPhotos)
        .onSizeChanged { motion.sizeChanged(it, pinned || keepsRoom) }
        .testTag("atlas-scrolling-header")) {
        CompositionLocalProvider(
            LocalAtlasHeaderCollapsed provides (passed && !pinned),
            LocalAtlasHeaderMotion provides motion.takeUnless { pinned },
            LocalAtlasHeaderPinned provides motion.takeIf { pinned }
        ) {
            Box(Modifier.fillMaxWidth()
                .graphicsLayer { translationY = if (pinned) 0f else -motion.shiftPx() }
                .onPlaced { motion.body = it }) { header() }
        }
    }
}

/**
 * The row of a page header that stays while the rest leaves: its bar, or a selection bar in its
 * place. What has passed is not seen behind it. [overBar]: this one is drawn over the bar, which is
 * still there and says where the photos pass (two that say so in turn never come to rest).
 */
@Composable
fun Modifier.atlasHeaderBar(overBar: Boolean = false): Modifier {
    val motion = LocalAtlasHeaderMotion.current ?: return this
    val page = MaterialTheme.colorScheme.background
    return this.zIndex(1f)
        .then(if (overBar) Modifier else Modifier.onPlaced(motion::barPlaced))
        .graphicsLayer { translationY = motion.shiftPx() }
        // Once the rest has passed nothing of the header lies behind it, and the photos get the drag.
        .then(if (LocalAtlasHeaderCollapsed.current) Modifier else BarTakesTouches)
        .drawBehind {
            // Up to the top of the page: the status bar may lie over the header.
            val above = (motion.barBottomPx - size.height).coerceAtLeast(0f)
            drawRect(page, Offset(0f, -above), Size(size.width, size.height + above))
        }
}

/** [draw] gets how much of the upper side of this part lies behind the bar by now; 0 or less: nothing. */
@Composable
private fun Modifier.behindAtlasBar(draw: GraphicsLayerScope.(coveredPx: Float) -> Unit): Modifier {
    val motion = LocalAtlasHeaderMotion.current ?: return this
    val top = remember(motion) { mutableFloatStateOf(0f) }
    return this.onPlaced { top.floatValue = motion.underBarPx(it) }
        .graphicsLayer { draw(motion.shiftPx() - top.floatValue) }
}

/** Fades as it goes under the bar, by as much of it as the bar covers. */
@Composable
fun Modifier.fadesUnderAtlasBar(): Modifier = behindAtlasBar { covered ->
    alpha = if (size.height > 0f) (1f - covered / size.height).coerceIn(0f, 1f) else 1f
}

/**
 * The name of the page under its bar: once its letters have passed, it stands in the bar. The empty
 * space under the last line does not count: a page at rest there would have no name at all.
 */
@Composable
fun Modifier.atlasHeadlineTitle(): Modifier {
    val motion = LocalAtlasHeaderMotion.current ?: return this
    return onPlaced {
        val letters = it[LastBaseline].takeIf { line -> line != AlignmentLine.Unspecified } ?: it.size.height
        motion.headlinePx = (motion.underBarPx(it) + letters).toInt()
    }
}

/** [AtlasHeaderMotion.headlinePassed]; in a header that folds, whether it has. */
@Composable
internal fun atlasHeadlinePassed(): Boolean {
    val motion = LocalAtlasHeaderMotion.current ?: return LocalAtlasHeaderCollapsed.current
    val passed by remember(motion) { derivedStateOf { motion.headlinePassed } }
    return passed
}

/** A tap on the bar does not reach the button that lies behind it. */
private class BelowBar(private val coveredPx: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Rectangle(Rect(0f, coveredPx.coerceAtMost(size.height), size.width, size.height))
}

/** For what a page draws under the bar by itself: once passed it stays composed, but is not drawn, touched or read out. */
@Composable
fun Modifier.leavesWithAtlasHeader(): Modifier =
    if (LocalAtlasHeaderCollapsed.current && LocalAtlasHeaderMotion.current?.follows == true) atlasHeaderRowHidden()
    else behindAtlasBar { covered ->
        clip = covered > 0f
        shape = if (covered > 0f) BelowBar(covered) else RectangleShape
    }

/** Keeps the header in its place while this is composed: an open search field, a question's last step. */
@Composable
internal fun HoldAtlasHeader() {
    val motion = LocalAtlasHeaderMotion.current ?: LocalAtlasHeaderPinned.current ?: return
    DisposableEffect(motion) {
        motion.holds++
        onDispose { motion.holds-- }
    }
}

/**
 * A part of a page header under its bar. Over a grid it leaves with the photos and is gone once it
 * has passed under the bar. In a header that folds it folds, unless it [stays].
 */
@Composable
fun AtlasHeaderPart(modifier: Modifier = Modifier, stays: Boolean = false, content: @Composable () -> Unit) {
    val folded = LocalAtlasHeaderCollapsed.current && !stays
    // The same place in the page while the header is pinned: an open menu stays open, and a tap goes on.
    val motion = LocalAtlasHeaderMotion.current ?: LocalAtlasHeaderPinned.current
    if (motion?.follows == true) {
        if (!folded) Box(Modifier.leavesWithAtlasHeader().then(modifier)) { content() }
    } else AnimatedVisibility(
        visible = !folded,
        modifier = modifier,
        enter = fadeIn(AtlasMotion.rigid(200)) + expandVertically(AtlasMotion.rigid(200)),
        exit = fadeOut(AtlasMotion.rigid(200)) + shrinkVertically(AtlasMotion.rigid(200))
    ) { content() }
}
