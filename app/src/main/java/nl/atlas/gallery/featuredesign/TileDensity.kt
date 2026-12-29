package nl.atlas.gallery.featuredesign

import android.content.Context
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import kotlinx.coroutines.launch
import nl.atlas.gallery.featuregrid.PinchEventMeasurement
import nl.atlas.gallery.featuregrid.PointerChangePointers
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sign

/**
 * PINCH-ALL (#1643, brief r3b, frames docs/design/pinch-all-preflight/):
 * a screen's tile sizes as an ordered ladder, largest first. People has
 * Expanded and Compact, Albums Large, Medium and Small. A pinch moves one
 * screen along its own ladder; the View sheet offers the same stops.
 *
 * The ladder follows the Pictures zoom ladder (GalleryZoomGesture): one
 * stop per 1.5x of finger span, at most one capped step per sample, at
 * most one stop per gesture, and Samsung's release rule (commit past 20 % of the next stop, 80 % when the
 * fingers were last moving back).
 */
class TileDensityLadder(private val stops: Int, private val initial: Int) {
    init { require(stops >= 1 && initial in 0 until stops) { "stop $initial of $stops" } }

    /** Live progress in stops: positive toward smaller tiles (pinch in). */
    var progress: Float = 0f
        private set
    private var lastDirection = 0

    fun addZoomFactor(factor: Float) {
        if (!factor.isFinite() || factor <= 0f) return
        val maxStep = if (factor < 0.5f || factor > 2f) 0.2f else 0.5f
        val step = (-ln(factor.toDouble()) / ln(1.5)).toFloat().coerceIn(-maxStep, maxStep)
        val before = progress
        // One stop per gesture (frames 02, 14): a strong pinch never skips Medium.
        progress = (progress + step).coerceIn(-minOf(initial, 1).toFloat(),
            minOf(stops - 1 - initial, 1).toFloat())
        if (progress != before) lastDirection = (progress - before).sign.toInt()
    }

    fun settle(): Int {
        val direction = progress.sign.toInt()
        val whole = abs(progress).toInt()
        val fraction = abs(progress) - whole
        val back = direction != 0 && lastDirection == -direction
        val commit = fraction > COMMIT_FRACTION && !(back && fraction < COMMIT_FRACTION_BACK)
        return (initial + (whole + if (commit) 1 else 0) * direction).coerceIn(0, stops - 1)
    }

    companion object {
        const val COMMIT_FRACTION = 0.2f
        const val COMMIT_FRACTION_BACK = 0.8f
    }
}

/**
 * Pure pinch state machine (as GalleryPinchTracker): the pinch is claimed
 * once the span moved more than touch slop since the current finger set went
 * down; a change in finger count re-baselines. [canStart] false (a held album
 * being dragged, the keyboard open) never claims a new pinch.
 */
class TileDensityPinchTracker(
    stops: Int,
    private val initial: Int,
    private val touchSlopPx: Float
) {
    private val ladder = TileDensityLadder(stops, initial)
    private var baseline = Float.NaN
    private var last = Float.NaN
    private var lastCount = 0

    var started = false
        private set
    var focus = Offset.Zero
        private set
    /** Finger span ratio since the pinch started (>1 spreading), for the live scale. */
    var zoom = 1f
        private set
    val progress: Float get() = ladder.progress

    /** True when this sample belongs to a claimed pinch and must be consumed. */
    fun onSample(pressed: Int, span: Float, cx: Float, cy: Float, canStart: Boolean = true): Boolean {
        if (pressed < 2 || !span.isFinite() || span <= 0f) {
            lastCount = pressed
            last = Float.NaN
            return started
        }
        if (cx.isFinite() && cy.isFinite()) focus = Offset(cx, cy)
        if (pressed != lastCount || !last.isFinite()) {
            lastCount = pressed
            last = span
            if (!started) baseline = span
            return started
        }
        if (!started) {
            if (!canStart) { baseline = span; last = span; return false }
            if (abs(span - baseline) > touchSlopPx) {
                started = true
                step(span / baseline)
            }
        } else step(span / last)
        last = span
        return started
    }

    private fun step(factor: Float) {
        ladder.addZoomFactor(factor)
        if (factor.isFinite() && factor > 0f) zoom = (zoom * factor).coerceIn(0.4f, 2.5f)
    }

    /** The stop to switch to on release, or null when nothing changes. */
    fun destination(): Int? = if (!started) null else ladder.settle().takeIf { it != initial }
}

/**
 * One screen's chosen tile size, persisted per screen ("people", "albums")
 * in its own preferences file; Pictures keeps its own (atlas_featuregrid_density).
 * Only the stop index is stored.
 */
@Stable
class TileDensityControl(
    val screen: String,
    /** Stop labels, largest tiles first, as the View sheet shows them. */
    val labels: List<String>,
    stop: Int,
    private val persist: (Int) -> Unit = {}
) {
    init { require(labels.isNotEmpty()) }

    var stop by mutableIntStateOf(stop.coerceIn(0, labels.lastIndex))
        private set

    /** Bumped on every change, so the screen re-anchors and announces it. */
    var changes by mutableIntStateOf(0)
        private set

    val label: String get() = labels[stop]

    /** Applies [next] (clamped); returns false when it is already shown. */
    fun select(next: Int): Boolean {
        val clamped = next.coerceIn(0, labels.lastIndex)
        if (clamped == stop) return false
        stop = clamped
        changes++
        persist(clamped)
        return true
    }

    /** One step toward larger (-1) or smaller (+1) tiles, for the TalkBack actions. */
    fun step(direction: Int): Boolean = select(stop + direction.sign)
}

internal const val TILE_DENSITY_PREFS = "atlas_tile_density"

/** Reads [screen]'s stored stop, falling back to [default] for a missing or out-of-range value. */
fun storedTileDensity(context: Context, screen: String, stops: Int, default: Int): Int {
    val stored = context.applicationContext.getSharedPreferences(TILE_DENSITY_PREFS, Context.MODE_PRIVATE)
        .getInt(screen, default)
    return if (stored in 0 until stops) stored else default
}

@Composable
fun rememberTileDensity(screen: String, labels: List<String>, default: Int): TileDensityControl {
    val context = LocalContext.current.applicationContext
    return remember(screen) {
        TileDensityControl(screen, labels, storedTileDensity(context, screen, labels.size, default)) { stop ->
            context.getSharedPreferences(TILE_DENSITY_PREFS, Context.MODE_PRIVATE)
                .edit().putInt(screen, stop).apply()
        }
    }
}

/** The View sheet's "Tile size" section; tags `atlas-view-<screen>-<stop index>`. */
fun tileDensitySection(control: TileDensityControl, hints: List<String?> = emptyList(),
    onSelect: (Int) -> Unit): AtlasViewSection =
    AtlasViewSection("Tile size", control.labels.mapIndexed { index, label ->
        AtlasViewChoice.Radio("atlas-view-${control.screen}-$index", label,
            selected = index == control.stop, onSelect = { onSelect(index) }, hint = hints.getOrNull(index))
    })

/** TalkBack twin of the pinch on the list itself (frame 18). */
fun Modifier.tileDensityActions(control: TileDensityControl?, onStep: (Int) -> Unit): Modifier =
    if (control == null || control.labels.size < 2) this else semantics {
        customActions = buildList {
            if (control.stop > 0) add(CustomAccessibilityAction("Make tiles larger") { onStep(-1); true })
            if (control.stop < control.labels.lastIndex)
                add(CustomAccessibilityAction("Make tiles smaller") { onStep(1); true })
        }
    }

/**
 * Parent-level pinch on a lazy grid, in the Initial pass so a tile's
 * clickable or the album hold never sees a claimed pinch. One-finger taps,
 * scrolls and holds are untouched until the pinch is claimed.
 */
fun Modifier.tileDensityPinch(
    control: TileDensityControl?,
    canStart: () -> Boolean = { true },
    onZoom: (zoom: Float, focus: Offset) -> Unit = { _, _ -> },
    onEnd: (destination: Int?, focus: Offset) -> Unit
): Modifier = if (control == null || control.labels.size < 2) this else pointerInput(control) {
    awaitEachGesture {
        var event = awaitPointerEvent(PointerEventPass.Initial)
        val tracker = TileDensityPinchTracker(control.labels.size, control.stop, viewConfiguration.touchSlop)
        val sample = PinchEventMeasurement()
        val pointers = PointerChangePointers()
        try {
            while (true) {
                pointers.changes = event.changes
                sample.read(pointers)
                val consume = tracker.onSample(sample.pressedCount, sample.spanPx,
                    sample.centroidX, sample.centroidY, canStart())
                if (consume) {
                    event.changes.forEach { it.consume() }
                    onZoom(tracker.zoom, tracker.focus)
                }
                if (event.changes.none { it.pressed }) break
                event = awaitPointerEvent(PointerEventPass.Initial)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            if (tracker.started) onEnd(null, tracker.focus)
            throw cancelled
        }
        if (tracker.started) onEnd(tracker.destination(), tracker.focus)
    }
}

/** Where an item sat before a size change: its index and its top in the grid's item space. */
data class TileDensityAnchor(val index: Int, val top: Int)

/**
 * Key for a grid item that is never a size-change anchor (a heading, a help
 * card, a "New album" card). Anything else under the fingers, a person or an
 * album of either kind, can anchor.
 */
@Suppress("FunctionName")
fun TileDensitySkip(id: String): String = TILE_DENSITY_SKIP_PREFIX + id

/** A string key, because lazy keys must be saveable in a Bundle. */
private const val TILE_DENSITY_SKIP_PREFIX = "atlas-tile-skip:"

/** Default anchor rule: every item but those keyed [TileDensitySkip]. */
val TileDensityAnchorable: (LazyGridItemInfo) -> Boolean =
    { (it.key as? String)?.startsWith(TILE_DENSITY_SKIP_PREFIX) != true }

/**
 * The item under [focus] (grid coordinates, padding included), else the first
 * visible anchorable item (the View sheet's anchor: the top visible person or
 * album). Item offsets exclude the content padding on both axes, so the
 * pointer is moved into item space by the top padding and [startPaddingPx].
 */
fun LazyGridState.tileDensityAnchor(
    focus: Offset?,
    startPaddingPx: Int = 0,
    eligible: (LazyGridItemInfo) -> Boolean = TileDensityAnchorable,
): TileDensityAnchor? {
    val items = layoutInfo.visibleItemsInfo.filter(eligible)
    val at = focus?.let { it - Offset(startPaddingPx.toFloat(), layoutInfo.beforeContentPadding.toFloat()) }
    val hit = at?.let { p ->
        items.firstOrNull {
            p.x >= it.offset.x && p.x < it.offset.x + it.size.width &&
                p.y >= it.offset.y && p.y < it.offset.y + it.size.height
        }
    } ?: items.firstOrNull { it.offset.y >= 0 } ?: items.firstOrNull()
    return hit?.let { TileDensityAnchor(it.index, it.offset.y) }
}

/**
 * Puts [anchor]'s item back at its old top after the columns changed, moved
 * up just enough that a taller tile still ends above the bottom padding (the
 * nav bar). Near the end of the grid scrollToItem stops short of putting the
 * item at the top, so the correction is measured from where it actually landed.
 */
suspend fun LazyGridState.restoreTileDensityAnchor(anchor: TileDensityAnchor) {
    scrollToItem(anchor.index)
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == anchor.index } ?: return
    val bottom = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
    val wanted = anchor.top.coerceAtMost(bottom - item.size.height).coerceAtLeast(0)
    val delta = item.offset.y - wanted
    if (delta != 0) scrollBy(delta.toFloat())
}

/** Live pinch feedback: the grid's scale and pivot while the fingers move. */
@Stable
class TileDensityLiveZoom {
    var scale by mutableStateOf(1f)
    var pivot by mutableStateOf(Offset.Zero)
    fun follow(zoom: Float, focus: Offset) {
        // A hint of the coming size, never a jump: at most 12 % either way.
        scale = zoom.coerceIn(0.88f, 1.12f)
        pivot = focus
    }
    fun reset() { scale = 1f }
}

@Composable
fun rememberTileDensityLiveZoom(): TileDensityLiveZoom = remember { TileDensityLiveZoom() }

/**
 * The motion and anchoring shared by pinch, View sheet and TalkBack actions:
 * remember the item under the fingers (or the top visible one), switch the
 * stop, put that item's top back where it was, tick once and announce the
 * new size. Reduced motion skips the live scale and the fade.
 */
class TileDensityMotion(
    val modifier: Modifier,
    val select: (Int, Offset?) -> Unit,
    val Announcement: @Composable () -> Unit
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun rememberTileDensityMotion(
    control: TileDensityControl?,
    gridState: LazyGridState,
    startPadding: Dp = 0.dp,
    eligible: (LazyGridItemInfo) -> Boolean = TileDensityAnchorable,
    canStart: () -> Boolean = { true }
): TileDensityMotion {
    val startPaddingPx = with(LocalDensity.current) { startPadding.roundToPx() }
    val reduced = AtlasMotion.animationsDisabled(LocalContext.current)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val live = rememberTileDensityLiveZoom()
    val fade = remember { Animatable(1f) }
    val imeOpen by rememberUpdatedState(WindowInsets.isImeVisible)
    val extra by rememberUpdatedState(canStart)
    var pending by remember { mutableStateOf<TileDensityAnchor?>(null) }
    val select: (Int, Offset?) -> Unit = remember(control, gridState, startPaddingPx, eligible) {
        { next, focus ->
            val anchor = gridState.tileDensityAnchor(focus, startPaddingPx, eligible)
            if (control != null && control.select(next)) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                pending = anchor
            }
        }
    }
    LaunchedEffect(control?.changes) {
        val anchor = pending ?: return@LaunchedEffect
        pending = null
        if (!reduced) scope.launch {
            fade.snapTo(0.55f)
            fade.animateTo(1f, AtlasMotion.layout())
        }
        gridState.restoreTileDensityAnchor(anchor)
    }
    val modifier = Modifier
        .tileDensityPinch(control, canStart = { !imeOpen && extra() },
            onZoom = { zoom, focus -> if (!reduced) live.follow(zoom, focus) },
            onEnd = { destination, focus ->
                live.reset()
                if (destination != null) select(destination, focus)
            })
        .tileDensityActions(control) { step -> control?.let { select(it.stop + step, null) } }
        .graphicsLayer {
            scaleX = live.scale
            scaleY = live.scale
            if (size.width > 0f && size.height > 0f) transformOrigin =
                TransformOrigin(live.pivot.x / size.width, live.pivot.y / size.height)
            alpha = fade.value
        }
    val announcement: @Composable () -> Unit = {
        // TalkBack says the new size in the View sheet's words after each change.
        if (control != null && control.changes > 0) Box(Modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = control.label
        }.testTag("atlas-tile-density-announce"))
    }
    return TileDensityMotion(modifier, select, announcement)
}

