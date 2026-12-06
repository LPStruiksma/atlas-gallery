package nl.atlas.gallery.featuregrid

import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.splineBasedDecay
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// BRAND-L4 (#657): the thumb is the 46 dp held sphere inside a 48 dp target.
// The full-height track that takes every touch stays 28 dp wide, as before,
// so taps on the right-hand grid column still open photos; only at the
// thumb does the touch area widen to the sphere's full 48 dp.
// #1523 diagnostic only. Instrumentation opts in before Activity launch;
// ordinary app execution never installs the passive pointer observers.
internal object L6GestureTrace {
    @Volatile var enabled = false
    private val lines = mutableListOf<String>()
    @Synchronized fun begin() { lines.clear(); enabled = true }
    @Synchronized fun note(message: () -> String) {
        if (enabled) lines += "${android.os.SystemClock.uptimeMillis()} ${message()}"
    }
    @Synchronized fun finish(): String {
        enabled = false
        return lines.joinToString("\n").also { lines.clear() }
    }
}

@Composable
internal fun Modifier.l6TracePointer(label: String): Modifier {
    if (!L6GestureTrace.enabled) return this
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return this.onGloballyPositioned { coordinates[0] = it }
        .pointerInput(label) {
            awaitPointerEventScope {
                while (true) {
                    for (pass in listOf(PointerEventPass.Initial, PointerEventPass.Main, PointerEventPass.Final)) {
                        val event = awaitPointerEvent(pass)
                        L6GestureTrace.note {
                            val c = coordinates[0]?.takeIf { it.isAttached }
                            "$label pass=$pass origin=${c?.localToRoot(androidx.compose.ui.geometry.Offset.Zero)} size=${c?.size} " +
                                event.changes.joinToString { p ->
                                    "id=${p.id} time=${p.uptimeMillis} pressed=${p.previousPressed}->${p.pressed} local=${p.position} root=${c?.localToRoot(p.position)} consumed=${p.isConsumed}"
                                }
                        }
                    }
                }
            }
        }
}

private val TrackTouchWidth = 28.dp
private val ScrubWidth = nl.atlas.gallery.featuredesign.AtlasTokens.Spacing.MinimumTarget
private val ThumbHeight = nl.atlas.gallery.featuredesign.AtlasTokens.Spacing.MinimumTarget
private val SphereSize = nl.atlas.gallery.featuredesign.AtlasTokens.Sphere.FastScroll
private const val HIDE_DELAY_MS = 1_500L
/** Below this the release is a placement, not a throw (ViewConfiguration-like). */
private const val MIN_FLING_PX_PER_S = 400f

/** Track maths, shared with tests: thumb centre follows the finger, clamped. */
internal fun fastScrollFractionForTouch(touchY: Float, trackHeightPx: Float, thumbHeightPx: Float): Float {
    val travel = trackHeightPx - thumbHeightPx
    if (travel <= 0f || !touchY.isFinite()) return 0f
    return ((touchY - thumbHeightPx / 2f) / travel).coerceIn(0f, 1f)
}

/**
 * Samsung-style fast scroll (#514): a thin handle on the right edge that
 * appears while the grid scrolls and fades out after it stops. Dragging it (or
 * touching the track while it shows) jumps straight to that point of the
 * SORTED list, with a bubble beside the thumb. No permanent bar, label or %.
 * Feel (spec §0): a throw carries on with platform fling decay and settles
 * softly; a light haptic tick marks each new date/size bucket.
 *
 * Touch is only taken while the handle shows, so taps on the right column's
 * photos reach the grid while it's hidden. TalkBack can always set progress.
 */
@Composable
internal fun TimelineFastScroller(
    fraction: Float,
    label: String?,
    enabled: Boolean,
    gridScrolling: Boolean,
    alwaysShown: Boolean,
    onDrag: (Float) -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = 0.dp,
    sphereLabel: String? = null,
    onThumbTap: (() -> Unit)? = null
) {
    var dragging by remember { mutableStateOf(false) }
    var flinging by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    val held = dragging || flinging
    LaunchedEffect(gridScrolling, held) {
        if (gridScrolling || held) shown = true
        else if (shown) { delay(HIDE_DELAY_MS); shown = false }
    }
    val visible = enabled && (shown || held || alwaysShown)
    // §0 motion: chrome fades (200 ms in, 300 ms out), never pops.
    val alpha by animateFloatAsState(if (visible) 1f else 0f,
        tween(if (visible) 200 else 300, easing = FastOutSlowInEasing), label = "fast-scroll-alpha")
    val dragCurrent by rememberUpdatedState(onDrag)
    val releaseCurrent by rememberUpdatedState(onRelease)
    val tapCurrent by rememberUpdatedState(onThumbTap)
    val density = LocalDensity.current
    val thumbPx = with(density) { ThumbHeight.toPx() }
    val decay = remember(density) { splineBasedDecay<Float>(density) }
    val scope = rememberCoroutineScope()
    var flingJob by remember { mutableStateOf<Job?>(null) }
    // §0 haptics: a light tick each time the bubble enters a new date/size
    // bucket while the handle is held or carried by momentum.
    val haptics = LocalHapticFeedback.current
    var tickedLabel by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(label, held) {
        if (!held) { tickedLabel = null; return@LaunchedEffect }
        if (label != null && label != tickedLabel) {
            if (tickedLabel != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            tickedLabel = label
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()
        .padding(top = topInset, bottom = LocalAtlasBottomChrome.current)) {
        val trackPx = constraints.maxHeight.toFloat()
        val travelPx = (trackPx - thumbPx).coerceAtLeast(0f)
        val thumbY = (fraction.coerceIn(0f, 1f) * travelPx).roundToInt()
        val thumbYCurrent by rememberUpdatedState(thumbY)
        AnimatedVisibility(
            visible = held && label != null,
            enter = fadeIn(tween(200, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(300, easing = FastOutSlowInEasing)),
            modifier = Modifier.align(Alignment.TopEnd)
                .offset { IntOffset(-(ScrubWidth + 8.dp).roundToPx(),
                    thumbY + ((thumbPx - 40.dp.toPx()) / 2f).roundToInt()) }
        ) {
            // §0 floating chrome: translucent dark, fully rounded pill.
            Box(
                Modifier.height(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = .70f))
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(label.orEmpty(), style = MaterialTheme.typography.labelLarge, color = Color.White,
                    modifier = Modifier.testTag("atlas-fast-scroll-bubble"))
            }
        }
        // The thumb's extra touch area follows the visible thumb, except while
        // its own finger is down: then it holds still, so that finger's
        // positions stay in track coordinates. A drag from the track, or the
        // momentum after any release, leaves it on the thumb.
        var hitPlacedY by remember { mutableStateOf(0) }
        var hitAnchorY by remember { mutableStateOf(0) }
        var hitPointerDown by remember { mutableStateOf(false) }
        suspend fun PointerInputScope.scrub(
            yOffset: () -> Float, onDown: () -> Unit, onUp: () -> Unit
        ) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                L6GestureTrace.note { "scrub down id=${down.id} time=${down.uptimeMillis} local=${down.position} consumed=${down.isConsumed}" }
                onDown()
                down.consume()
                // The Pictures sphere alone has a tap action. Preserve direct
                // track placement and fling catch; a sphere drag begins at slop.
                val downY = yOffset() + down.position.y
                val tapCandidate = tapCurrent != null && !flinging &&
                    downY >= thumbYCurrent && downY <= thumbYCurrent + thumbPx
                L6GestureTrace.note { "arbitration downY=$downY thumb=$thumbYCurrent thumbPx=$thumbPx offset=${yOffset()} tapCandidate=$tapCandidate flinging=$flinging density=${density.density} fontScale=${density.fontScale}" }
                flingJob?.cancel()
                flingJob = null
                flinging = false
                var scrubbing = !tapCandidate
                dragging = scrubbing
                val tracker = VelocityTracker()
                tracker.addPosition(down.uptimeMillis, down.position)
                var last = fastScrollFractionForTouch(downY, trackPx, thumbPx)
                var completed = false
                try {
                    if (scrubbing) dragCurrent(last)
                    completed = drag(down.id) { change ->
                        L6GestureTrace.note { "scrub move id=${change.id} time=${change.uptimeMillis} local=${change.position} consumed=${change.isConsumed} scrubbing=$scrubbing" }
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (!scrubbing && (change.position - down.position).getDistance() >= viewConfiguration.touchSlop) {
                            scrubbing = true
                            dragging = true
                        }
                        if (scrubbing) {
                            last = fastScrollFractionForTouch(yOffset() + change.position.y, trackPx, thumbPx)
                            dragCurrent(last)
                        }
                    }
                    // drag() reports only moves: add the lift itself, so a
                    // finger that paused before lifting reads as stopped
                    // (no fling) instead of carrying its last motion.
                    currentEvent.changes.firstOrNull { it.id == down.id }
                        ?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                } finally {
                    L6GestureTrace.note { "scrub finally completed=$completed scrubbing=$scrubbing events=${currentEvent.changes.joinToString { "id=${it.id} time=${it.uptimeMillis} local=${it.position} pressed=${it.pressed} consumed=${it.isConsumed}" }}" }
                    onUp()
                    dragging = false
                    val velocityPx = if (completed) tracker.calculateVelocity().y else 0f
                    if (!scrubbing) {
                        if (completed) {
                            L6GestureTrace.note { "scrub invokes tap callback present=${tapCurrent != null}" }
                            tapCurrent?.invoke()
                        }
                    } else if (travelPx > 0f && abs(velocityPx) > MIN_FLING_PX_PER_S) {
                        // §0 fling: the platform spline decay at full
                        // velocity carries the thumb on and settles softly;
                        // the jump is committed only once it has stopped.
                        flinging = true
                        val start = last
                        flingJob = scope.launch {
                            try {
                                val anim = Animatable(start * travelPx)
                                anim.updateBounds(0f, travelPx)
                                anim.animateDecay(velocityPx, decay) { dragCurrent(value / travelPx) }
                            } finally {
                                flinging = false
                                releaseCurrent()
                            }
                        }
                    } else releaseCurrent()
                }
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).width(ScrubWidth).fillMaxHeight()
                .semantics {
                    stateDescription = label.orEmpty()
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f)
                    if (enabled && tapCurrent != null) {
                        customActions = listOf(CustomAccessibilityAction("Open Pictures atlas") {
                            tapCurrent?.invoke()
                            true
                        })
                    }
                    if (enabled) setProgress { target ->
                        dragCurrent(target.coerceIn(0f, 1f)); releaseCurrent(); true
                    }
                }
                .testTag("atlas-timeline-date-scrub")
        ) {
            // The full-height track: the old 28 dp strip at the edge.
            Box(
                Modifier.align(Alignment.TopEnd).width(TrackTouchWidth).fillMaxHeight()
                    .l6TracePointer("track")
                    // Unlike the always-laid-out sphere tag, this tag proves
                    // the physical hit handler is installed right now.
                    .then(if (visible) Modifier.testTag("atlas-fast-scroll-hit-active")
                        .pointerInput(trackPx, thumbPx) {
                            scrub(yOffset = { 0f }, onDown = {}, onUp = {})
                        } else Modifier)
            )
            // The rest of the sphere's 48 dp target, only beside the thumb.
            Box(
                Modifier.align(Alignment.TopStart)
                    .offset { IntOffset(0, if (hitPointerDown) hitAnchorY else thumbY) }
                    .size(ScrubWidth - TrackTouchWidth, ThumbHeight)
                    .onPlaced { hitPlacedY = it.positionInParent().y.roundToInt() }
                    .l6TracePointer("thumb-extra")
                    .then(if (visible) Modifier.pointerInput(trackPx, thumbPx) {
                        scrub(
                            yOffset = { hitAnchorY.toFloat() },
                            // Where the area actually was when this finger landed.
                            onDown = { hitAnchorY = hitPlacedY; hitPointerDown = true },
                            onUp = { hitPointerDown = false }
                        )
                    } else Modifier)
                    .testTag("atlas-fast-scroll-thumb-hit")
            )
            // BRAND-L4: the held sphere at the thumb, showing the month.
            Box(
                Modifier.align(Alignment.TopEnd)
                    .offset { IntOffset(0, thumbY) }
                    .size(ScrubWidth, ThumbHeight)
                    .alpha(alpha)
                    .testTag("atlas-fast-scroll-thumb"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(SphereSize)
                        .graphicsLayer {
                            // Lift: the held sphere rises a hair while held.
                            val grow = if (held) 1.04f else 1f
                            scaleX = grow; scaleY = grow
                        }
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .testTag("atlas-fast-scroll-sphere"),
                    contentAlignment = Alignment.Center
                ) {
                    if (sphereLabel != null) Text(
                        sphereLabel,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        // Fixed inside the fixed 46 dp sphere at every font scale.
                        fontSize = (14f / LocalDensity.current.fontScale.coerceAtLeast(0.01f)).sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.testTag("atlas-fast-scroll-sphere-label")
                    )
                }
            }
        }
    }
}
