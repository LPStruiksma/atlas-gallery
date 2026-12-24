package nl.atlas.gallery

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import nl.atlas.gallery.featuremedia.video.VideoScrubMath

/*
 * VIDEO-1 (#580): the ways to the frame strip that begin with a hold. In portrait
 * the centred video tile opens it (GalleryViewer's filmstrip); in landscape, where
 * no filmstrip fits, the seek bar does and the frames take its place. The strip
 * itself, the seeks and "plays on if it was playing" are those of #961.
 */

/** The finger that opened the frames goes on through them; [onAt] hears every new time. */
internal suspend fun AwaitPointerEventScope.viewerDragFrames(
    bridge: ViewerVideoScrubBridge, finger: PointerId, pass: PointerEventPass, onAt: (Long) -> Unit
) {
    val duration = bridge.durationMs
    val run = VIDEO_STRIP_TILE_WIDTH.toPx() * VideoScrubMath.frameCount(duration)
    if (duration <= 0L || run <= 0f) return
    var offset = VideoScrubMath.offsetForTime(bridge.positionMs, run, duration)
    while (true) {
        val change = awaitPointerEvent(pass).changes.firstOrNull { it.id == finger } ?: return
        change.consume()
        val moved = change.position.x - change.previousPosition.x
        if (moved != 0f) {
            offset = VideoScrubMath.clampOffset(offset - moved, run)
            val at = VideoScrubMath.timeForOffset(offset, run, duration)
            onAt(at)
            bridge.scrubTo(at)
        }
        if (!change.pressed) return
    }
}

/** The held tile of the filmstrip: the video waits while the finger is down and plays on if it was playing. */
internal suspend fun AwaitPointerEventScope.viewerHoldTileFrames(bridge: ViewerVideoScrubBridge, finger: PointerId) {
    var at = bridge.livePositionMs()
    bridge.positionMs = at
    bridge.begin()
    try {
        viewerDragFrames(bridge, finger, PointerEventPass.Initial) { at = it }
    } finally {
        bridge.end(at)
    }
}

/** TalkBack's way to the frames; they are then the slider "Video position". */
internal fun viewerShowFramesAction(onShow: () -> Unit) = CustomAccessibilityAction("Show frames") { onShow(); true }

/** The seek bar of the landscape row, and the frames in its place once it was held. */
@Composable
internal fun ViewerSeekSlot(bridge: ViewerVideoScrubBridge, enabled: Boolean, media: MediaRecord?, modifier: Modifier) {
    val open = remember(media?.uri) { Animatable(0f) }
    val frames by remember(open, bridge) { derivedStateOf { bridge.framesOpen || open.value > 0f } }
    // Controls that go away take the frames with them.
    DisposableEffect(bridge) { onDispose { bridge.closeFrames() } }
    Box(modifier) {
        ViewerSeekBar(bridge, enabled, Modifier.fillMaxSize().graphicsLayer { alpha = 1f - open.value }
            .then(if (frames) Modifier.clearAndSetSemantics { } else Modifier),
            onHold = if (media == null) null else ({ bridge.openFrames() }))
        if (media != null && frames) ViewerVideoFrameStrip(
            items = listOf(media), currentIndex = 0, bridge = bridge, expand = open, onSelect = {},
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = open.value }
                // Only sideways: the line that marks the time may rise a little above the bar.
                .drawWithContent { clipRect(top = -size.height, bottom = size.height * 2f) { this@drawWithContent.drawContent() } },
            inBar = true)
    }
}
