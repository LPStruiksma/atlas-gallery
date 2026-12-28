package nl.atlas.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import nl.atlas.gallery.featuredesign.AtlasTokens

/*
 * DESIGN-8 (#142): the landscape video transport. It shares the one bottom band
 * with the action slab, on the same scrub bridge as the portrait frame strip,
 * so play, seek and "resume after a scrub" stay one implementation.
 */

private val TRANSPORT_ROW = 48.dp
/** Between the time labels the bar keeps at least this; else the labels go above it. */
internal val VIEWER_SEEK_BESIDE_MIN = 180.dp
private val SEEK_INSET = 8.dp
/** Keeps the thumb off the time beside it at 0 and 100 %. */
private val LABEL_GAP = 4.dp
private val STRIP_GAP = 12.dp

/**
 * The [transport], with the frame [strip] 12 dp above it where both fit in [room]; without
 * that room the seek bar scrubs alone, so nothing stands over the middle of the picture.
 */
@Composable
internal fun ViewerTransportColumn(
    width: Dp, room: Dp, strip: (@Composable () -> Unit)?, stripHeight: Dp,
    /** Told whether the strip stands above it. */
    transport: @Composable (Boolean) -> Unit
) {
    val stripShown = remember { mutableStateOf(false) }
    SubcomposeLayout { _ ->
        val fixed = Constraints.fixedWidth(width.roundToPx())
        val controls = subcompose("transport") { transport(stripShown.value) }.first().measure(fixed)
        val frames = strip?.takeIf { (stripHeight + STRIP_GAP + controls.height.toDp()) <= room }
            ?.let { subcompose("strip", it).first().measure(fixed) }
        stripShown.value = frames != null
        val top = if (frames == null) 0 else frames.height + STRIP_GAP.roundToPx()
        layout(controls.width, top + controls.height) {
            // The run of frames is wider than its place; it ends where the transport does.
            frames?.placeWithLayer(0, 0) { clip = true }
            controls.place(0, top)
        }
    }
}

@Composable
internal fun ViewerVideoTransport(bridge: ViewerVideoScrubBridge, enabled: Boolean, modifier: Modifier = Modifier,
    /** #580: the video whose frames a held seek bar shows; null keeps the plain bar. */
    media: MediaRecord? = null) {
    val style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp, color = Color.White,
        fontFeatureSettings = "tnum")
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // The elapsed label takes the duration's width, so the bar stands still while it counts.
    val label = with(density) {
        measurer.measure(viewerVideoTimecode(bridge.durationMs), style, maxLines = 1).size }
    val labelWidth = with(density) { label.width.toDp() }
    val labelHeight = with(density) { label.height.toDp() }
    // The strip follows the player itself; without it the transport does, only while it is shown.
    LaunchedEffect(bridge) {
        while (true) {
            if (!bridge.scrubbing) bridge.positionMs = bridge.livePositionMs()
            delay(if (bridge.playing) 60L else 180L)
        }
    }
    @Composable fun Elapsed(at: Modifier) = Text(viewerVideoTimecode(bridge.positionMs), at.testTag("atlas-video-time"),
        style = style, textAlign = TextAlign.End, maxLines = 1)
    @Composable fun Duration(at: Modifier) = Text(viewerVideoTimecode(bridge.durationMs),
        at.testTag("atlas-video-duration"), style = style, maxLines = 1)
    BoxWithConstraints(modifier.testTag("atlas-video-controls"), contentAlignment = Alignment.CenterStart) {
        val room = maxWidth - TRANSPORT_ROW - 16.dp
        val beside = room - (labelWidth + LABEL_GAP + SEEK_INSET) * 2 >= VIEWER_SEEK_BESIDE_MIN
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(AtlasTokens.Radii.Slab))
            .background(AtlasTokens.Colors.Viewer.Scrim).padding(start = 4.dp, top = if (beside) 4.dp else 0.dp, end = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.Bottom) {
            ViewerPlayPause(bridge.playing, enabled) { bridge.togglePlay() }
            if (beside) Row(verticalAlignment = Alignment.CenterVertically) {
                Elapsed(Modifier.padding(end = LABEL_GAP).widthIn(min = labelWidth))
                ViewerSeekSlot(bridge, enabled, media, Modifier.weight(1f).height(TRANSPORT_ROW))
                Duration(Modifier.padding(start = LABEL_GAP))
            } else Box(Modifier.fillMaxWidth().height(maxOf(TRANSPORT_ROW, stackedHeight(labelHeight, bridge.framesOpen)))) {
                Row(Modifier.fillMaxWidth().padding(horizontal = SEEK_INSET, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Elapsed(Modifier)
                    // Without room for two times the duration stays in the bar's spoken state.
                    if (room - SEEK_INSET * 2 >= labelWidth * 2 + 12.dp) Duration(Modifier)
                }
                ViewerSeekSlot(bridge, enabled, media, Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .height(TRANSPORT_ROW))
            }
        }
    }
}

/** Labels above the bar may cover the empty top of its 48 dp target, never the thumb, and never the frames. */
private fun stackedHeight(label: Dp, frames: Boolean): Dp = 4.dp + label + TRANSPORT_ROW + if (frames) 4.dp else (-14).dp

/**
 * The accepted seek treatment (#2148): a 4 dp played and a 2 dp unplayed line on
 * an opaque 8 dp black backing, and a 16 dp thumb whose 2 dp black rim keeps its
 * light centre off both lines. A press seeks there; a drag follows the finger.
 * Held still for 180 ms it calls [onHold] and the same finger moves through the frames (#580).
 */
@Composable
internal fun ViewerSeekBar(bridge: ViewerVideoScrubBridge, enabled: Boolean, modifier: Modifier = Modifier,
    onHold: (() -> Unit)? = null) {
    val latestHold by rememberUpdatedState(onHold)
    val usable = enabled && bridge.durationMs > 0L
    val latestDuration by rememberUpdatedState(bridge.durationMs)
    Box(modifier
        .testTag("atlas-video-seek")
        .semantics {
            contentDescription = "Seek video"
            stateDescription = "${viewerVideoTimecode(bridge.positionMs)} of ${viewerVideoTimecode(bridge.durationMs)}"
            progressBarRangeInfo = ProgressBarRangeInfo(bridge.positionMs.toFloat(),
                0f..bridge.durationMs.coerceAtLeast(1L).toFloat())
            if (usable && onHold != null) customActions = listOf(viewerShowFramesAction(onHold))
            if (usable) setProgress { target ->
                bridge.begin()
                bridge.end(target.toLong().coerceIn(0L, latestDuration))
                true
            }
        }
        .pointerInput(bridge, usable) {
            if (!usable) return@pointerInput
            val inset = SEEK_INSET.toPx()
            fun at(x: Float) = viewerVideoSeekPosition(latestDuration,
                (x - inset) / (size.width - inset * 2f).coerceAtLeast(1f))
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                var last = at(down.position.x)
                bridge.begin()
                try {
                    bridge.scrubTo(last)
                    var holdLeft = if (latestHold != null) VIDEO_SEEKER_PRESS_MS else 0L
                    while (true) {
                        val event = if (holdLeft <= 0L) awaitPointerEvent()
                            else withTimeoutOrNull(holdLeft) { awaitPointerEvent() }
                        if (event == null) {
                            latestHold?.invoke()
                            viewerDragFrames(bridge, down.id, PointerEventPass.Main) { last = it }
                            break
                        }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        holdLeft = if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) 0L
                            else if (holdLeft > 0L) (VIDEO_SEEKER_PRESS_MS - (change.uptimeMillis - down.uptimeMillis))
                                .coerceAtLeast(1L) else 0L
                        last = at(change.position.x)
                        if (!change.pressed) break
                        bridge.scrubTo(last)
                    }
                } finally {
                    // Also when the gesture is taken away: the player never stays in scrubbing.
                    bridge.end(last)
                }
            }
        }) {
        Canvas(Modifier.fillMaxSize()) {
            val inset = SEEK_INSET.toPx()
            val y = size.height / 2f
            val end = size.width - inset
            val fraction = if (bridge.durationMs > 0L)
                (bridge.positionMs.toFloat() / bridge.durationMs).coerceIn(0f, 1f) else 0f
            val x = inset + (end - inset) * fraction
            fun line(from: Float, to: Float, height: Float, color: Color) = drawRoundRect(color,
                Offset(from, y - height / 2f), Size((to - from).coerceAtLeast(0f), height), CornerRadius(height / 2f))
            line(inset - 2.dp.toPx(), end + 2.dp.toPx(), 8.dp.toPx(), Color.Black)
            line(x, end, 2.dp.toPx(), AtlasTokens.Colors.Dark.Ink.copy(alpha = .6f))
            line(inset, x, 4.dp.toPx(), AtlasTokens.Colors.Dark.BrandText)
            drawCircle(Color.Black, 8.dp.toPx(), Offset(x, y))
            drawCircle(AtlasTokens.Colors.Dark.Ink, 6.dp.toPx(), Offset(x, y))
        }
    }
}
