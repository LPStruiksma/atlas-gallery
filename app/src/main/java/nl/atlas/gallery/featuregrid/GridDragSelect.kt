package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureorganization.DragSelectRange
import nl.atlas.gallery.featureorganization.dragAutoScrollStep

/** One measured grid cell in the grid's own drawn coordinates. */
internal data class DragHitCell(val slotIndex: Int, val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * The slot under ([x], [y]), or null over a gap, a header row or empty space.
 * A cell's own row is found by y first; inside that row the closest cell by x
 * wins, so a few pixels of horizontal content padding never miss a tile.
 */
internal fun dragHitSlot(cells: List<DragHitCell>, x: Float, y: Float): Int? {
    var best: DragHitCell? = null
    var bestDx = Float.MAX_VALUE
    for (cell in cells) {
        if (y < cell.top || y >= cell.top + cell.height) continue
        val inside = x >= cell.left && x < cell.left + cell.width
        val dx = if (inside) 0f else minOf(kotlin.math.abs(x - cell.left),
            kotlin.math.abs(x - (cell.left + cell.width)))
        if (dx < bestDx) { best = cell; bestDx = dx }
    }
    return best?.slotIndex
}

/**
 * Scan current visible geometry without mapping each item to a DragHitCell.
 * The accessors let JVM tests use synthetic grid items; the production call
 * reads layoutInfo afresh on every pointer event and auto-scroll frame.
 */
internal inline fun <T> dragHitVisibleItems(
    cells: List<T>,
    viewportStartOffset: Int,
    x: Float,
    y: Float,
    index: (T) -> Int,
    offset: (T) -> androidx.compose.ui.unit.IntOffset,
    size: (T) -> androidx.compose.ui.unit.IntSize
): Int? {
    var bestIndex: Int? = null
    var bestDx = Float.MAX_VALUE
    for (cell in cells) {
        val position = offset(cell)
        val dimensions = size(cell)
        val top = position.y - viewportStartOffset
        if (y < top || y >= top + dimensions.height) continue
        val left = position.x
        val right = left + dimensions.width
        val inside = x >= left && x < right
        val dx = if (inside) 0f else minOf(kotlin.math.abs(x - left),
            kotlin.math.abs(x - right))
        if (dx < bestDx) {
            bestIndex = index(cell)
            bestDx = dx
        }
    }
    return bestIndex
}

private fun LazyGridState.hitSlot(x: Float, y: Float): Int? {
    val info = layoutInfo
    // Pointer coordinates include before-content padding; item offsets do not.
    return dragHitVisibleItems(info.visibleItemsInfo, info.viewportStartOffset, x, y,
        index = { it.index }, offset = { it.offset }, size = { it.size })
}

/**
 * What of a grid is out of sight though it is not scrolled away, in px: under a bar that lies over its top,
 * or below the end of the window. A drag scrolls at the edges that can be seen.
 */
interface GridCover {
    val coveredTop: Float
    val coveredBottom: Float
}

/**
 * What the shown grid tells a long press: which photo lies where, and what to do
 * with it. Built again with every composition of the grid and handed over with
 * [DragSelectHold.Bind]. [hitSlot] must read live layout geometry on every call.
 */
internal class DragSelectGrid(
    val items: List<MediaRecord>,
    val hitSlot: (x: Float, y: Float) -> Int?,
    /** Index in [items] of the photo at a slot; null for a heading or a gap. */
    val mediaAt: (slotIndex: Int) -> Int?,
    val visibleTop: () -> Float,
    val scrollBy: suspend (Float) -> Float,
    val selected: () -> Set<String>,
    val onStart: () -> Unit,
    val onSelectionChange: (Set<String>) -> Unit,
    val onRangeEnd: ((Set<String>) -> Unit)? = null,
    val cover: GridCover? = null,
    /** The library's list behind [items], when the grid shows it in an order of its own. */
    val source: List<MediaRecord> = items
) {
    fun mediaUnder(x: Float, y: Float): Int? = hitSlot(x, y)?.let(mediaAt)?.takeIf { it in items.indices }
}

/** [DragSelectGrid] for a lazy grid, read from its own measured cells (parity `GRID:S1`, `S2`). */
internal fun gridDragSelect(
    items: List<MediaRecord>,
    gridState: LazyGridState,
    mediaAt: (slotIndex: Int) -> Int?,
    selected: () -> Set<String>,
    onStart: () -> Unit,
    onSelectionChange: (Set<String>) -> Unit,
    onRangeEnd: ((Set<String>) -> Unit)? = null,
    cover: GridCover? = null
) = DragSelectGrid(items, hitSlot = { x, y -> gridState.hitSlot(x, y) }, mediaAt = mediaAt,
    visibleTop = { gridState.layoutInfo.beforeContentPadding + (cover?.coveredTop ?: 0f) },
    scrollBy = { gridState.scrollBy(it) }, selected = selected, onStart = onStart,
    onSelectionChange = onSelectionChange, onRangeEnd = onRangeEnd, cover = cover)

/** A finger that went down on the grid itself, in the grid's own coordinates. */
internal class DragSelectPress(val pointer: PointerId, val at: Offset, val gridHeight: Float, val photo: String?)

/**
 * #2250: every grid is built again when the library publishes a new list, and a
 * node that goes away takes its running gesture with it. So, as for the pinch
 * (#1681), the long press is timed by [dragSelectHold] on a node that stays, and
 * the grid of the moment only says what lies under the finger.
 */
internal class DragSelectHold {
    /** The library's photos now; newer than [grid]'s while a new list is being arranged. */
    var items: List<MediaRecord> = emptyList()
        private set
    /** The grid on screen, or the last one while the next is being arranged. */
    var grid: DragSelectGrid? = null
        private set
    var press: DragSelectPress? = null
    /** A finger is on the page: other photos do not take the place of those under it (#576). */
    var touched by mutableStateOf(false)
    var selecting by mutableStateOf(false)

    @Composable fun Follow(items: List<MediaRecord>, enabled: Boolean) {
        SideEffect {
            this.items = items
            if (!enabled) grid = null
        }
    }

    @Composable fun Bind(grid: DragSelectGrid?) {
        SideEffect { this.grid = grid }
    }

    /** Where the pressed photo is in [grid] now, or null when it left the library. */
    fun pressedMedia(grid: DragSelectGrid, press: DragSelectPress): Int? {
        val photo = press.photo ?: return null
        if (grid.source !== items && items.none { it.uri == photo }) return null
        val under = grid.mediaUnder(press.at.x, press.at.y)
        if (under != null && grid.items[under].uri == photo) return under
        return grid.items.indexOfFirst { it.uri == photo }.takeIf { it >= 0 }
    }
}

/** The [DragSelectHold] of one photo page; [enabled] is false where nothing can be selected. */
@Composable
internal fun rememberDragSelectHold(items: List<MediaRecord>, enabled: Boolean): DragSelectHold {
    val hold = remember { DragSelectHold() }
    hold.Follow(items, enabled)
    return hold
}

/**
 * On the lazy layout: notes a finger that goes down on the grid itself, so a
 * press on something lying over it (header, date slider) never selects a photo.
 */
internal fun Modifier.dragSelectPress(hold: DragSelectHold): Modifier = pointerInput(hold) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val grid = hold.grid
        hold.press = DragSelectPress(down.id, down.position, size.height.toFloat(),
            grid?.mediaUnder(down.position.x, down.position.y)?.let { grid.items[it].uri })
    }
}

/**
 * Long-press and drag selection for the results of a face or similar search (SELECT-2 #1187, #181),
 * whose grid stays while its photos change: it times its own press. [slots] holds the photo in each
 * slot, and null for a heading or button between the photos, which a drag passes over. A null
 * [onSelectionChange] turns selecting off.
 */
@Composable
internal fun Modifier.gridSelection(
    gridState: LazyGridState,
    selected: Set<String>?,
    onSelectionChange: ((Set<String>) -> Unit)?,
    slots: List<MediaRecord?>
): Modifier {
    val haptics = LocalHapticFeedback.current
    val frameScope = rememberCoroutineScope()
    val items = remember(slots) { slots.filterNotNull() }
    val places = remember(slots) {
        var next = 0
        IntArray(slots.size) { if (slots[it] == null) -1 else next++ }
    }
    val hold = rememberDragSelectHold(items, enabled = onSelectionChange != null)
    hold.Bind(if (onSelectionChange == null) null else gridDragSelect(
        items = items,
        gridState = gridState,
        mediaAt = { slot -> places.getOrNull(slot)?.takeIf { it >= 0 } },
        selected = { selected.orEmpty() },
        onStart = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
        onSelectionChange = onSelectionChange
    ))
    return dragSelectHold(hold, frameScope).dragSelectPress(hold)
}

/** The same on columns of photos in their own shape (Hidden). [before] slots come first and hold no photo. */
@Composable
internal fun Modifier.gridSelection(
    gridState: LazyStaggeredGridState,
    selected: Set<String>?,
    onSelectionChange: ((Set<String>) -> Unit)?,
    items: List<MediaRecord>,
    before: Int = 0
): Modifier {
    val haptics = LocalHapticFeedback.current
    val frameScope = rememberCoroutineScope()
    val hold = rememberDragSelectHold(items, enabled = onSelectionChange != null)
    hold.Bind(if (onSelectionChange == null) null else DragSelectGrid(
        items = items,
        hitSlot = { x, y ->
            val info = gridState.layoutInfo
            dragHitVisibleItems(info.visibleItemsInfo, info.viewportStartOffset, x, y,
                index = { it.index }, offset = { it.offset }, size = { it.size })
        },
        mediaAt = { it - before },
        visibleTop = { gridState.layoutInfo.beforeContentPadding.toFloat() },
        scrollBy = { gridState.scrollBy(it) },
        selected = { selected.orEmpty() },
        onStart = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
        onSelectionChange = onSelectionChange
    ))
    return dragSelectHold(hold, frameScope).dragSelectPress(hold)
}

/**
 * The long press selects its anchor immediately. Range extension begins only
 * after deliberate pointer motion, not when the selection bars reflow cells
 * under a still finger. Use physical deltas in the same event coordinate space,
 * rather than re-hitting changed layout geometry to decide whether a drag began.
 * After activation even tiny moves track the live cells (including dense grids).
 */
internal class DragRangeActivation(private val touchSlop: Float) {
    private var displacement = Offset.Zero
    private var active = false

    fun onMovement(delta: Offset): Boolean {
        if (!active) {
            displacement += delta
            active = displacement.getDistance() > touchSlop
        }
        return active
    }
}

/**
 * Samsung long-press drag selection over any lazy layout. Put it on a node that
 * stays when the photos change, around a layout with [dragSelectPress].
 *
 * A finger held still on a photo for the long-press timeout starts selection
 * with that photo, also when a new list has arrived meanwhile and moved it.
 * After deliberate motion crosses touch slop, every move reports the photo under
 * the finger to the active range; gaps and headers keep the last one.
 * Within 28 dp of the visible top ([DragSelectGrid.visibleTop], below a pinned
 * bar over the top content padding) or the bottom edge the layout scrolls
 * itself, faster the deeper the finger is in the zone, and the range is re-read
 * after every step. A second finger ends the drag. Once selection has started
 * every event is consumed in the Initial pass, so the layout neither scrolls
 * under the finger nor delivers a tap to the tile on release.
 */
internal fun Modifier.dragSelectHold(hold: DragSelectHold, frameScope: CoroutineScope): Modifier = pointerInput(hold) {
    try {
        awaitPointerEventScope {
            while (true) hold.touched = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
        }
    } finally {
        hold.touched = false
    }
}.pointerInput(hold) {
    val edge = 28.dp.toPx()
    val maxStep = 10.dp.toPx()
    awaitEachGesture {
        android.util.Log.i("ATLAS_TESTKIT", "P2690 hold waits for a finger")
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        android.util.Log.i("ATLAS_TESTKIT", "P2690 hold down ${down.id} ${down.position} timeout=${viewConfiguration.longPressTimeoutMillis}")
        try {
        val slop = viewConfiguration.touchSlop
        // Wait out the long-press timeout without moving or a second finger.
        var abandoned = false
        val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (!abandoned) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id }
                android.util.Log.i("ATLAS_TESTKIT", "P2690 event pressed=${change?.pressed} consumed=${change?.isConsumed} moved=${change?.let { it.position - down.position }}")
                abandoned = change == null || !change.pressed || change.isConsumed ||
                    event.changes.count { it.pressed } > 1 ||
                    (change.position - down.position).getDistance() > slop
            }
        }
        android.util.Log.i("ATLAS_TESTKIT", "P2690 press ended=$ended abandoned=$abandoned down=${down.position} id=${down.id} press=${hold.press?.pointer} photo=${hold.press?.photo} at=${hold.press?.at} grid=${hold.grid != null} gridItems=${hold.grid?.items?.size} holdItems=${hold.items.size}")
        // Non-null means the loop ended before the timeout: tap, scroll or pinch.
        if (ended != null) return@awaitEachGesture
        val press = hold.press?.takeIf { it.pointer == down.id } ?: return@awaitEachGesture
        val started = hold.grid ?: return@awaitEachGesture
        val first = hold.pressedMedia(started, press) ?: return@awaitEachGesture
        val anchor = started.items[first].uri
        var order = started.items
        var range = DragSelectRange.start(first, started.selected()) { started.items.getOrNull(it)?.uri }
            ?: return@awaitEachGesture
        started.onStart()
        android.util.Log.i("ATLAS_TESTKIT", "P2690 hold selects ${range.selection}")
        started.onSelectionChange(range.selection)
        hold.selecting = true
        // This node and the grid may start at another corner.
        val toGrid = press.at - down.position
        var finger: Offset = press.at
        val activation = DragRangeActivation(slop)
        var last = first
        var lastPhoto = anchor
        var missingFrom: List<MediaRecord>? = null
        var extended = false
        var selection = range.selection
        // A rebind alone must never publish a different selection. Rebuild the
        // delta on the next hit, with the same mode and pre-press snapshot.
        fun grid(): DragSelectGrid? {
            val current = hold.grid ?: return null
            val items = current.items
            if (items === missingFrom) return null
            if (items !== order) {
                val index = if (items.getOrNull(range.anchor)?.uri == anchor) range.anchor
                    else items.indexOfFirst { it.uri == anchor }
                range = range.rebase(index) { items.getOrNull(it)?.uri } ?: run {
                    missingFrom = items
                    return null
                }
                order = items
                last = -1
            }
            return current
        }
        fun extend() {
            val current = grid() ?: return
            val media = current.mediaUnder(finger.x, finger.y) ?: return
            if (media == last) return
            val photo = current.items[media].uri
            val samePhoto = last == -1 && photo == lastPhoto
            last = media
            lastPhoto = photo
            if (samePhoto) return
            if (media != range.anchor) extended = true
            selection = range.extendTo(media)
            current.onSelectionChange(selection)
        }
        fun scrollStep(): Float = grid()?.let {
            dragAutoScrollStep(finger.y, press.gridHeight - (it.cover?.coveredBottom ?: 0f), edge, maxStep,
                top = it.visibleTop())
        } ?: 0f
        var scrollJob: Job? = null
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
                if (event.changes.count { it.pressed } > 1) break
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                finger = change.position + toGrid
                // Layout-only displacement and tiny held-finger jitter must not
                // change the initial range or start edge auto-scroll.
                val delta = change.position - change.previousPosition
                if (delta == Offset.Zero || !activation.onMovement(delta)) continue
                extend()
                if (scrollStep() != 0f && scrollJob?.isActive != true) {
                    scrollJob = frameScope.launch {
                        while (isActive) {
                            withFrameNanos { }
                            val now = scrollStep()
                            if (now == 0f) break
                            val moved = grid()?.scrollBy?.invoke(now) ?: break
                            if (moved == 0f) break
                            extend()
                        }
                    }
                }
            }
        } finally {
            scrollJob?.cancel()
            hold.selecting = false
            if (extended) (hold.grid ?: started).onRangeEnd?.invoke(selection)
        }
        } catch (e: kotlinx.coroutines.CancellationException) {
            android.util.Log.i("ATLAS_TESTKIT", "P2690 hold taken away", e)
            throw e
        }
    }
}
