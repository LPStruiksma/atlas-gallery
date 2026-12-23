package nl.atlas.gallery

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasTokens

/*
 * VIDEO-1 (#580): the state behind the touches on a video (speed, 2x while held,
 * ten seconds back or on, zoom), the modifier that feeds ViewerVideoGestures real
 * fingers, and the two marks. Design: docs/design/video-580-target.
 */

/** Double-tap zoom on a video (Samsung `VIEW:V20`). */
internal const val VIEWER_VIDEO_ZOOM = 2.31f
/** How long "−10 s" or "+10 s" stays. */
internal const val VIEWER_VIDEO_MARK_MS = 600L
/** The words for TalkBack leave again, so nobody can land on them later. */
private const val SAID_MS = 2_000L
/** Two taps further apart than this are two taps. */
private val PAIR_SLOP = 100.dp
private val MARK_GROUND = AtlasTokens.Colors.Dark.Surface.copy(alpha = .8f)
private val MARK_INK = AtlasTokens.Colors.Dark.Ink

internal data class ViewerSeekMark(val forward: Boolean, val number: Int)

/** One per open viewer; [zoom] and the player belong to the video on screen. Main thread only. */
@Stable
internal class ViewerVideoControls(
    private val memory: ViewerSpeedMemory,
    onZoomChanged: (Float) -> Unit = {}
) {
    private var item: String? = null
    private var port: ViewerVideoPort? = null
    private var portItem: String? = null
    internal var gestures: ViewerVideoGestures? = null
    val zoom = ViewerVideoZoom(onZoomChanged) { port?.pictureSize ?: IntSize.Zero }

    /** Playing at 2x now, by a finger or by the TalkBack action. */
    var fast by mutableStateOf(false)
        private set
    /** A finger holds the 2x: the controls make room. The TalkBack action keeps them. */
    var held by mutableStateOf(false)
        private set
    var mark by mutableStateOf<ViewerSeekMark?>(null)
        private set
    /** Read out once, never drawn. */
    var said by mutableStateOf("")
        private set
    /** A sheet lies over the video: no touch on it counts. */
    var covered by mutableStateOf(false)
        private set
    var zones = ViewerVideoZones(0f, 0f, 0f, 0f)
        internal set

    val playing: Boolean get() = port?.playing == true
    val seekable: Boolean get() = (port?.durationMs ?: 0L) > 0L
    fun speedOf(uri: String): Float = memory.of(uri)

    /** This item is on screen now. 2x ends before anything of the next one plays. */
    fun show(uri: String) {
        if (item == uri) return
        interrupt()
        mark = null
        zoom.clear()
        item = uri
        memory.keepOnly(uri)
    }

    fun cover(on: Boolean) {
        if (covered == on) return
        covered = on
        if (on) interrupt()
    }

    fun bind(uri: String, next: ViewerVideoPort) {
        unbind()
        port = next
        portItem = uri
        next.setSpeed(memory.of(uri))
    }

    fun unbind() {
        interrupt()
        port?.release()
        port = null
        portItem = null
    }

    fun choose(uri: String, speed: Float) {
        memory.choose(uri, speed)
        if (portItem == uri && !fast) port?.setSpeed(speed)
        say(viewerSpeedSpoken(speed))
    }

    /** The video ended, was paused or lost the sound. */
    fun stopped() { if (fast) interrupt() }

    /** Ends 2x whatever caused it; the finger does nothing more until it is lifted. */
    fun interrupt() {
        gestures?.interrupt()
        endFast()
    }

    internal fun startFast(byFinger: Boolean) {
        val player = port ?: return
        if (fast || !player.playing) return
        fast = true
        held = byFinger
        player.setSpeed(VIEWER_VIDEO_HOLD_SPEED)
    }

    internal fun endFast() {
        if (!fast) return
        fast = false
        held = false
        port?.setSpeed(portItem?.let(memory::of) ?: VIEWER_VIDEO_NORMAL)
    }

    fun seek(forward: Boolean) {
        val player = port ?: return
        player.seekTo(viewerVideoSeekTarget(player.positionMs, player.durationMs, forward))
        mark = ViewerSeekMark(forward, (mark?.number ?: 0) + 1)
    }

    internal fun clearMark(of: ViewerSeekMark) { if (mark == of) mark = null }

    fun say(text: String) { said = if (said == text) "$text\u00a0" else text }
    internal fun clearSaid(of: String) { if (said == of) said = "" }

    /** The same results for TalkBack; none depends on where the finger is. */
    fun actions(
        uri: String, playing: Boolean, ready: Boolean, scope: CoroutineScope, cut: Boolean
    ): List<CustomAccessibilityAction> = buildList {
        fun add(label: String, act: () -> Unit) { add(CustomAccessibilityAction(label) { act(); true }) }
        if (fast) add("Play at ${viewerSpeedLabel(memory.of(uri))}") {
            endFast(); say(viewerSpeedSpoken(memory.of(uri)))
        } else if (playing) add("Play at ${viewerSpeedLabel(VIEWER_VIDEO_HOLD_SPEED)}") {
            startFast(byFinger = false)
            if (fast) say(viewerSpeedSpoken(VIEWER_VIDEO_HOLD_SPEED))
        }
        if (ready) for (forward in listOf(false, true)) {
            val label = if (forward) "Forward 10 seconds" else "Back 10 seconds"
            add(label) { seek(forward); say(label) }
        }
        val zoomed = zoom.zoomed
        add(if (zoomed) "Zoom out" else "Zoom in") {
            zoom.toggle(null, scope, cut)
            say(if (zoomed) "Zoomed out" else "Zoomed in")
        }
    }
}

/** Zoom and pan of the video on screen, with the same rules as a photo's. */
@Stable
internal class ViewerVideoZoom(
    private val onScale: (Float) -> Unit, private val playerSize: () -> IntSize
) {
    var pose by mutableStateOf(ViewerZoomPosition())
        private set
    private var viewport = IntSize.Zero
    private var catalogueSize = IntSize.Zero
    private var job: Job? = null
    val zoomed: Boolean get() = pose.scale > 1.01f

    /** What the player shows once it is known, else what the catalogue says. */
    val source: IntSize get() = playerSize().takeIf { it != IntSize.Zero } ?: catalogueSize

    fun measured(size: IntSize, catalogue: IntSize) {
        catalogueSize = catalogue
        if (size == viewport) return
        viewport = size
        if (zoomed) put(viewerReboundZoom(pose, size.width, size.height, source.width, source.height))
    }

    fun clear() { job?.cancel(); put(ViewerZoomPosition()) }

    /** A new finger takes over wherever the zoom has got to. */
    fun hold() { job?.cancel() }

    fun step(change: Float, pan: Offset, centre: Offset) = put(viewerZoomGesture(pose, change, pan.x, pan.y,
        centre.x, centre.y, viewport.width, viewport.height, source.width, source.height))

    /** Into the video around [at] (its middle for TalkBack), or back to the whole picture. */
    fun toggle(at: Offset?, scope: CoroutineScope, cut: Boolean) {
        job?.cancel()
        val from = pose
        val point = at ?: Offset(viewport.width / 2f, viewport.height / 2f)
        val to = if (zoomed) ViewerZoomPosition() else viewerZoomGesture(from, VIEWER_VIDEO_ZOOM / from.scale, 0f, 0f,
            point.x, point.y, viewport.width, viewport.height, source.width, source.height)
        if (cut || to == from) { put(to); return }
        // Zooming in locks the pager at once; zooming out unlocks it at the end.
        if (to.scale > from.scale) onScale(to.scale)
        job = scope.launch {
            try {
                animate(0f, 1f, animationSpec = AtlasMotion.rigid(AtlasMotion.DOUBLE_TAP_ZOOM_MS)) { done, _ ->
                    pose = viewerDoubleTapFrame(from, to, point.x, point.y, viewport.width, viewport.height,
                        source.width, source.height, done)
                }
            } finally { onScale(pose.scale) }
        }
    }

    private fun put(next: ViewerZoomPosition) {
        if (next == pose) return
        pose = next
        onScale(next.scale)
    }
}

/** The picture only; fingers are measured on the page around it, which stands still. */
internal fun Modifier.viewerVideoZoomLayer(controls: ViewerVideoControls?): Modifier =
    if (controls == null) this else graphicsLayer {
        val at = controls.zoom.pose
        scaleX = at.scale; scaleY = at.scale
        translationX = at.translationX; translationY = at.translationY
    }

/**
 * Feeds one page's fingers to [ViewerVideoGestures] and carries out its answers.
 * It sits on the page itself, so the change from poster to player never cuts a
 * touch in two. Nothing is consumed before a hold, a pinch or a pan has begun:
 * the pager and the viewer's own drag keep every ordinary swipe.
 */
internal fun Modifier.viewerVideoGestures(
    uri: String,
    catalogueSize: IntSize,
    controls: ViewerVideoControls,
    /** This page is the one on screen and has stood still for 180 ms. */
    settled: Boolean,
    onScreen: Boolean,
    onTap: () -> Unit,
    /** Tells the viewer's vertical drag that this touch is taken. */
    onClaimed: () -> Unit,
    /** A zoomed video pulled this far past its edge, in px. */
    onEdgePull: (Float, Int) -> Unit
): Modifier = composed {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val talkBack = remember(context) { context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager }
    val latestSettled by rememberUpdatedState(settled)
    val latestOnScreen by rememberUpdatedState(onScreen)
    val latestTap by rememberUpdatedState(onTap)
    val latestClaimed by rememberUpdatedState(onClaimed)
    val latestPull by rememberUpdatedState(onEdgePull)
    onSizeChanged { if (latestOnScreen) controls.zoom.measured(it, catalogueSize) }
        .pointerInput(uri, controls) {
            val gestures = ViewerVideoGestures(viewConfiguration.doubleTapTimeoutMillis,
                viewConfiguration.doubleTapMinTimeMillis, viewConfiguration.longPressTimeoutMillis,
                viewConfiguration.touchSlop, PAIR_SLOP.toPx(), { controls.zones }) {
                ViewerVideoMoment(item = uri.takeIf { latestOnScreen }, settled = latestSettled,
                    enabled = !controls.covered && talkBack?.isTouchExplorationEnabled != true,
                    playing = controls.playing, seekable = controls.seekable, marked = controls.mark != null)
            }
            var place = Offset.Zero
            fun act(touch: ViewerVideoTouch) {
                when (touch) {
                    ViewerVideoTouch.NONE -> Unit
                    ViewerVideoTouch.TAP -> latestTap()
                    ViewerVideoTouch.BACK -> controls.seek(forward = false)
                    ViewerVideoTouch.FORWARD -> controls.seek(forward = true)
                    ViewerVideoTouch.ZOOM -> controls.zoom.toggle(place, scope, AtlasMotion.animationsDisabled(context))
                    ViewerVideoTouch.HOLD -> { controls.startFast(byFinger = true); latestClaimed() }
                    ViewerVideoTouch.RELEASE -> controls.endFast()
                }
            }
            try {
                awaitPointerEventScope {
                    var last = 0L
                    var finger = PointerId(-1L)
                    var mine = false
                    // Taken until every finger is off: by a hold, or by a pinch or pan.
                    var heldNow = false
                    var moving = false
                    var pinched = false
                    var atDown = ViewerZoomPosition()
                    var pull = 0f
                    while (true) {
                        val until = gestures.deadline()
                        val event: PointerEvent = if (until == null) awaitPointerEvent() else {
                            withTimeoutOrNull((until - last).coerceAtLeast(1L)) { awaitPointerEvent() } ?: run {
                                last = until
                                val touch = gestures.passed(until)
                                if (touch == ViewerVideoTouch.HOLD) heldNow = true
                                act(touch)
                                null
                            } ?: continue
                        }
                        last = event.changes.maxOf { it.uptimeMillis }
                        val down = event.changes.count { it.pressed }
                        val fresh = event.changes.firstOrNull { it.changedToDownIgnoreConsumed() }
                        if (fresh != null && event.changes.none { it.id != fresh.id && (it.pressed || it.previousPressed) }) {
                            controls.gestures = gestures
                            controls.zoom.measured(size, catalogueSize)
                            controls.zoom.hold()
                            finger = fresh.id
                            place = fresh.position
                            heldNow = false; moving = false; pinched = false; pull = 0f
                            atDown = controls.zoom.pose
                            act(gestures.down(fresh.uptimeMillis, place.x, place.y))
                            // A button, a bar or a strip under the finger owns this touch.
                            mine = !fresh.isConsumed
                            if (!mine) act(gestures.cancel())
                            continue
                        }
                        val change = event.changes.firstOrNull { it.id == finger }
                        val lifted = event.liftsFinger()
                        if (mine && down > 1 && !pinched) {
                            pinched = true; moving = true; heldNow = false
                            act(gestures.secondFinger())
                            latestClaimed()
                        }
                        when {
                            !mine -> Unit
                            moving -> {
                                if (down > 0) {
                                    val before = controls.zoom.pose
                                    val pan = event.calculatePan()
                                    if (!pinched) {
                                        val way = viewerEdgeSwipeDirection(atDown, before, pan.x, pan.y, size.width,
                                            size.height, controls.zoom.source.width, controls.zoom.source.height)
                                        pull = if (way == 0) 0f else (if (pull * pan.x < 0f) 0f else pull) + pan.x
                                    }
                                    controls.zoom.step(event.calculateZoom(), pan, event.calculateCentroid(useCurrent = false))
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                            change == null -> Unit
                            change.changedToUpIgnoreConsumed() -> {
                                val taken = change.isConsumed
                                if (heldNow) change.consume()
                                act(if (taken) gestures.cancel() else gestures.up(change.uptimeMillis))
                            }
                            // Moving during a hold neither ends it nor swipes, also not after it was ended.
                            heldNow -> event.changes.forEach { it.consume() }
                            else -> {
                                act(gestures.move(change.position.x, change.position.y))
                                // Past the touch slop a zoomed video pans.
                                if (!gestures.undecided && controls.zoom.zoomed && !change.isConsumed) moving = true
                            }
                        }
                        if (down == 0) {
                            if (lifted && moving && !pinched && pull != 0f) latestPull(pull, size.width)
                            gestures.lifted()
                            heldNow = false; moving = false
                        }
                    }
                }
            } finally {
                // The page went away under the finger.
                act(gestures.interrupt())
                if (controls.gestures === gestures) controls.gestures = null
            }
        }
}

/**
 * A finger was lifted here. Compose hands out a touch that the system takes away (a Back
 * swipe, a call) as a lift already consumed. Ask before consuming anything of the event.
 */
internal fun PointerEvent.liftsFinger(): Boolean = changes.any { it.changedToUp() }

/** Where double-taps count and marks may stand, from the phone's edges and the controls on screen. */
@OptIn(ExperimentalLayoutApi::class) // systemBarsIgnoringVisibility
@Composable
private fun rememberVideoZones(size: IntSize, controlsShown: Boolean, topRow: Dp, bottomControls: Dp): ViewerVideoZones {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val bars = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    val edges = WindowInsets.systemGestures.union(bars)
    return with(density) {
        val top = edges.getTop(density).toFloat()
        val bottom = size.height - edges.getBottom(density).toFloat()
        ViewerVideoZones(edges.getLeft(density, direction).toFloat(),
            if (controlsShown) max(top, bars.getTop(density) + topRow.toPx()) else top,
            size.width - edges.getRight(density, direction).toFloat(),
            if (controlsShown) minOf(bottom, size.height - bars.getBottom(density) - bottomControls.toPx()) else bottom)
    }
}

/**
 * The marks over the video on screen: "2×" while it runs at twice the speed, and
 * "−10 s" or "+10 s" on the side that was tapped. They take no touch and TalkBack
 * cannot land on them; what it says stands apart, for a moment only.
 */
@OptIn(ExperimentalLayoutApi::class) // systemBarsIgnoringVisibility
@Composable
internal fun BoxScope.ViewerVideoMarks(
    controls: ViewerVideoControls,
    size: IntSize,
    controlsShown: Boolean,
    /** Height of the top row under the status bar, and of everything above the lower safe edge. */
    topRow: Dp, bottomControls: Dp
) {
    val zones = rememberVideoZones(size, controlsShown, topRow, bottomControls)
    SideEffect { controls.zones = zones }
    val density = LocalDensity.current
    val edgeTop = WindowInsets.systemGestures.union(WindowInsets.systemBarsIgnoringVisibility)
        .union(WindowInsets.displayCutout).getTop(density)
    AnimatedVisibility(controls.fast, Modifier.align(Alignment.TopCenter)
        // TalkBack's 2x keeps the controls, so the mark goes under the top row.
        .padding(top = with(density) { edgeTop.toDp() } + if (controlsShown) topRow else 8.dp),
        enter = fadeIn(AtlasMotion.quickIn()), exit = fadeOut(AtlasMotion.quickOut())) {
        Row(Modifier.testTag("atlas-video-mark-2x").clearAndSetSemantics { }
            .background(MARK_GROUND, RoundedCornerShape(22.dp)).heightIn(min = 40.dp)
            .padding(start = 14.dp, top = 4.dp, end = 16.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.FastForward, null, Modifier.size(22.dp), tint = MARK_INK)
            MarkText(viewerSpeedLabel(VIEWER_VIDEO_HOLD_SPEED))
        }
    }
    val mark = controls.mark
    if (mark != null) LaunchedEffect(mark) {
        delay(VIEWER_VIDEO_MARK_MS)
        controls.clearMark(mark)
    }
    // The last mark keeps its words while it fades.
    val shown = remember { mutableStateOf(ViewerSeekMark(false, 0)) }
    if (mark != null) shown.value = mark
    AnimatedVisibility(mark != null, Modifier.fillMaxSize(),
        enter = fadeIn(AtlasMotion.quickIn()), exit = fadeOut(AtlasMotion.quickOut())) {
        val forward = shown.value.forward
        Box(Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
            layout(constraints.maxWidth, constraints.maxHeight) {
                val half = (zones.right - zones.left) * VIEWER_VIDEO_SIDE_SHARE / 2f
                val x = if (forward) zones.right - half else zones.left + half
                val y = (constraints.maxHeight / 2f - placeable.height / 2f)
                    .coerceAtMost(zones.bottom - placeable.height).coerceAtLeast(zones.top)
                placeable.place((x - placeable.width / 2f).roundToInt(), y.roundToInt())
            }
        }) {
            Column(Modifier.testTag(if (forward) "atlas-video-mark-forward" else "atlas-video-mark-back").clearAndSetSemantics { }
                .background(MARK_GROUND, RoundedCornerShape(22.dp)).widthIn(min = 64.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Icon(if (forward) Icons.Filled.FastForward else Icons.Filled.FastRewind, null, Modifier.size(22.dp),
                    tint = MARK_INK)
                MarkText(if (forward) "+10 s" else "−10 s")
            }
        }
    }
    val said = controls.said
    if (said.isNotEmpty()) LaunchedEffect(said) { delay(SAID_MS); controls.clearSaid(said) }
    Box(Modifier.align(Alignment.TopStart).size(1.dp).testTag("atlas-video-said")
        .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = said })
}

@Composable
private fun MarkText(text: String) = Text(text, color = MARK_INK, maxLines = 1, softWrap = false,
    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold))
