package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Pure pinch state machine for the gallery zoom ladder (#494), independent of
 * gesture plumbing so the whole ladder is JVM-tested.
 *
 * Input per pointer event: how many fingers are down, their span (mean
 * distance from the centroid) and the centroid. The pinch starts once the
 * span has changed by more than touch slop since the current finger set went
 * down, which is the distance the fingers actually travelled. A change in
 * finger count re-baselines the span, so adding or lifting a finger never
 * reads as a jump in scale. Once started every later sample, including the
 * lifts, belongs to the pinch and must be consumed before children see it.
 */
class GalleryPinchTracker(
    private val initial: GalleryZoomStop,
    private val touchSlopPx: Float,
    allowOriginal: Boolean = true,
    allowOverview: Boolean = true
) {
    private val ladder = GalleryZoomGesture(initial, allowOriginal, allowOverview)
    private var baselineSpan = Float.NaN
    private var lastSpan = Float.NaN
    private var lastCount = 0

    var started: Boolean = false
        private set
    var focusX: Float = 0f
        private set
    var focusY: Float = 0f
        private set

    /** Live ladder progress in stops (negative = towards original rows). */
    val progress: Float get() = ladder.progress

    /**
     * Live visual zoom since the pinch started (finger span ratio, >1 when
     * spreading), clamped to [MIN_ZOOM]..[MAX_ZOOM]. Drives the continuous
     * transition (#507); 1 until the pinch starts.
     */
    var zoom: Float = 1f
        private set

    private fun applyZoom(factor: Float) {
        if (factor.isFinite() && factor > 0f) zoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    /** Returns true when this sample belongs to a started pinch and must be consumed. */
    fun onSample(pressedCount: Int, spanPx: Float, centroidX: Float, centroidY: Float): Boolean {
        if (pressedCount < 2 || !spanPx.isFinite() || spanPx <= 0f) {
            lastCount = pressedCount
            lastSpan = Float.NaN
            return started
        }
        if (centroidX.isFinite() && centroidY.isFinite()) {
            focusX = centroidX
            focusY = centroidY
        }
        if (pressedCount != lastCount || !lastSpan.isFinite()) {
            lastCount = pressedCount
            lastSpan = spanPx
            if (!started) baselineSpan = spanPx
            return started
        }
        if (!started) {
            if (abs(spanPx - baselineSpan) > touchSlopPx) {
                started = true
                ladder.addZoomFactor(spanPx / baselineSpan)
                applyZoom(spanPx / baselineSpan)
            }
        } else {
            ladder.addZoomFactor(spanPx / lastSpan)
            applyZoom(spanPx / lastSpan)
        }
        lastSpan = spanPx
        return started
    }

    /** The stop to switch to on release, or null when nothing should change. */
    fun destination(): GalleryZoomStop? =
        if (!started) null else ladder.settle().takeIf { it != initial }

    companion object {
        const val MIN_ZOOM = 0.4f
        const val MAX_ZOOM = 2.5f
    }
}

/** Mean distance of the points from their centroid, plus the centroid; null when empty. */
internal fun pinchSpan(xs: FloatArray, ys: FloatArray): Triple<Float, Float, Float>? {
    val n = minOf(xs.size, ys.size)
    if (n == 0) return null
    var cx = 0f
    var cy = 0f
    for (i in 0 until n) { cx += xs[i]; cy += ys[i] }
    cx /= n
    cy /= n
    var span = 0f
    for (i in 0 until n) span += hypot(xs[i] - cx, ys[i] - cy)
    return Triple(span / n, cx, cy)
}

/**
 * Plain-value view of one pointer event: index-based, so the measurement
 * below is a pure function testable on the JVM without constructing Compose's
 * `PointerInputChange` (whose full constructor is internal to Compose).
 */
internal interface PinchPointers {
    val size: Int
    fun pressed(index: Int): Boolean
    fun x(index: Int): Float
    fun y(index: Int): Float
}

/** Reusable adapter over a Compose event; one per gesture, never per event. */
internal class PointerChangePointers : PinchPointers {
    var changes: List<PointerInputChange> = emptyList()
    override val size: Int get() = changes.size
    override fun pressed(index: Int): Boolean = changes[index].pressed
    override fun x(index: Int): Float = changes[index].position.x
    override fun y(index: Int): Float = changes[index].position.y
}

/**
 * Reusable pressed-pointer measurement. One instance is allocated per gesture,
 * never per event. The exact mean Euclidean distance from the centroid requires
 * two scans: first find the centroid, then the distances around that centroid.
 * The traversal and Float operation order match the old filter/arrays/Triple
 * implementation, including non-finite coordinates and finger lifts.
 */
internal class PinchEventMeasurement {
    var pressedCount: Int = 0
        private set
    var spanPx: Float = Float.NaN
        private set
    var centroidX: Float = Float.NaN
        private set
    var centroidY: Float = Float.NaN
        private set

    fun read(pointers: PinchPointers) {
        val size = pointers.size
        var count = 0
        var cx = 0f
        var cy = 0f
        var index = 0
        while (index < size) {
            if (pointers.pressed(index)) {
                count++
                cx += pointers.x(index)
                cy += pointers.y(index)
            }
            index++
        }
        pressedCount = count
        if (count == 0) {
            spanPx = Float.NaN
            centroidX = Float.NaN
            centroidY = Float.NaN
            return
        }
        cx /= count
        cy /= count
        var span = 0f
        index = 0
        while (index < size) {
            if (pointers.pressed(index)) span += hypot(pointers.x(index) - cx, pointers.y(index) - cy)
            index++
        }
        spanPx = span / count
        centroidX = cx
        centroidY = cy
    }
}

/**
 * #1681: what one pinch detector calls, swapped in place on every composition.
 * The detector reads these when it needs them instead of keying its
 * `pointerInput` on the catalogue, so a republish mid-gesture (startup
 * publishes 7 to 11 times in about 2 s) never restarts or remounts it and the
 * pinch in flight still completes its ladder step.
 */
internal class GalleryPinchCallbacks(
    val newTracker: (touchSlopPx: Float) -> GalleryPinchTracker,
    /** Every sample of a started pinch: live zoom and focus, for a visual transition. */
    val onZoom: ((zoom: Float, focus: Offset) -> Unit)? = null,
    /**
     * FLOW-1: every sample of a started pinch with the ladder progress (stops,
     * negative toward larger tiles) and the focus, for the two-layer pinch.
     */
    val onProgress: ((progress: Float, focus: Offset) -> Unit)? = null,
    /** A started pinch ended without changing stop (also after a cancel). */
    val onCancelled: ((zoom: Float) -> Unit)? = null,
    val onSettled: (destination: GalleryZoomStop, focus: Offset) -> Unit
)

/**
 * #1681: holder between a detector placed on a node that survives catalogue
 * republishes and the callbacks composed further down (inside the keyed grid).
 * Before the first [bind] the detector ignores gestures. After the inner
 * content leaves composition the last callbacks stay, so a pinch that is
 * already running still settles.
 */
internal class GalleryPinchLadder {
    var callbacks: GalleryPinchCallbacks? = null
        private set

    /** Composes [callbacks] as the ones the detector calls from the next event on. */
    @Composable
    fun Bind(callbacks: GalleryPinchCallbacks) {
        SideEffect { this.callbacks = callbacks }
    }
}

@Composable
internal fun rememberGalleryPinchLadder(): GalleryPinchLadder = remember { GalleryPinchLadder() }

/**
 * Parent-level pinch detector. It observes the Initial pass, before the tile
 * clickables and the lazy list's scrollable see the event, so a child can
 * never consume the second finger (the #465/#475 failure). Single-finger taps
 * and scrolls are left untouched until the pinch starts.
 *
 * #1681: keyed only on [ladder], never on the catalogue or the level; put it
 * on a node outside any `key(...)` or plan-ready branch that a republish
 * replaces, and [GalleryPinchLadder.Bind] the callbacks where they are built.
 */
internal fun Modifier.galleryPinchLadder(ladder: GalleryPinchLadder): Modifier = pointerInput(ladder) {
    awaitEachGesture {
        // The tracker starts from the level shown when the fingers go down, not
        // when the previous gesture ended: a pinch commit changes the level only
        // after its last finger lifts (settle animation and recomposition), and
        // this block restarts straight after that lift. Built any earlier, the
        // next pinch would start from the old level (CI: 4 -> 7 then a spread
        // landed on 3 columns instead of 4, PR #1720).
        var event = awaitPointerEvent(PointerEventPass.Initial)
        val first = ladder.callbacks ?: return@awaitEachGesture
        val tracker = first.newTracker(viewConfiguration.touchSlop)
        val sample = PinchEventMeasurement()
        val pointers = PointerChangePointers()
        try {
        while (true) {
            pointers.changes = event.changes
            sample.read(pointers)
            val consume = tracker.onSample(sample.pressedCount, sample.spanPx,
                sample.centroidX, sample.centroidY)
            if (consume) event.changes.forEach { it.consume() }
            val now = ladder.callbacks ?: first
            if (consume) now.onZoom?.invoke(tracker.zoom, Offset(tracker.focusX, tracker.focusY))
            if (consume) now.onProgress?.invoke(tracker.progress, Offset(tracker.focusX, tracker.focusY))
            if (event.changes.none { it.pressed }) break
            event = awaitPointerEvent(PointerEventPass.Initial)
        }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            if (tracker.started) (ladder.callbacks ?: first).onCancelled?.invoke(tracker.zoom)
            throw cancelled
        }
        val now = ladder.callbacks ?: first
        val destination = tracker.destination()
        if (destination != null) now.onSettled(destination, Offset(tracker.focusX, tracker.focusY))
        else if (tracker.started) now.onCancelled?.invoke(tracker.zoom)
    }
}
