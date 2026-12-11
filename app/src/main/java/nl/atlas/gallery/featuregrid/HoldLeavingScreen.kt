package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay

/**
 * #1836: the Pictures layout switch (original-ratio rows <-> square timeline,
 * a separate composable each) disposed the leaving screen at once, and the
 * arriving one drew nothing until its own plan was built: a white body under
 * the Pictures header for several frames in the middle of a pinch.
 *
 * This keeps the last frame the leaving screen drew (a recorded graphics layer,
 * so nothing of the old screen stays composed or alive) on top until the
 * arriving screen reports [arrived], then lets go after two frames so the
 * arriving screen has drawn. Purely visual: the arriving screen is composed
 * and measured underneath from the first frame, and the held frame swallows
 * pointer input only for that short time. A screen that never reports is let
 * go after [HOLD_MAX_MS], so a stuck plan shows the real (possibly empty) state
 * rather than a frozen picture.
 *
 * [screen] identifies which screen [content] currently shows; [arrived] says
 * whether that screen has a layout ready to draw.
 */
@Composable
internal fun HoldLeavingScreen(
    screen: Int,
    arrived: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val layer = rememberGraphicsLayer()
    var shown by remember { mutableIntStateOf(screen) }
    val holding = shown != screen
    // Where this body sits on screen now [0,1] and where it sat when the held frame was drawn [2,3]:
    // the Pictures header is inside the timeline but above the rows (#1836 review), so the body's
    // origin moves with the layout and the held frame is drawn back at its own screen position.
    val origin = remember { FloatArray(4) }
    // A layout that is ready has not drawn photos yet: its tiles load a moment later (run
    // 48798725925, two blank frames after the swap). Wait for one tile to draw after the switch.
    val baseline = remember(screen) { PhotoDrawSignal.count }
    LaunchedEffect(screen, arrived) {
        if (shown == screen) return@LaunchedEffect
        android.util.Log.i("ATLAS_HOLD", "#1836 holding $shown -> $screen arrived=$arrived " +
            "photos=${PhotoDrawSignal.count} baseline=$baseline layer=${layer.size} " +
            "origin=${origin.toList()}")
        if (!arrived) {
            delay(HOLD_MAX_MS)
        } else {
            val start = withFrameNanos { it }
            while (PhotoDrawSignal.count == baseline &&
                withFrameNanos { it } - start < PHOTO_WAIT_MAX_MS * 1_000_000L) { /* next frame */ }
            withFrameNanos { }
            withFrameNanos { }
        }
        android.util.Log.i("ATLAS_HOLD", "#1836 release -> $screen arrived=$arrived " +
            "photos=${PhotoDrawSignal.count} baseline=$baseline origin=${origin.toList()}")
        shown = screen
    }
    Box(modifier.onGloballyPositioned {
        val p = it.positionInRoot()
        origin[0] = p.x; origin[1] = p.y
        if (!holding) { origin[2] = p.x; origin[3] = p.y }
    }) {
        Box(Modifier.fillMaxSize().drawWithContent {
            if (holding) drawContent() else {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            }
        }) { content() }
        if (holding) {
            Box(Modifier.fillMaxSize()
                .drawBehind {
                    translate(origin[2] - origin[0], origin[3] - origin[1]) { drawLayer(layer) }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                        }
                    }
                })
        }
    }
}

internal const val HOLD_MAX_MS = 1_500L

/** Longest wait, after the arriving layout is ready, for its first photo tile to draw. */
internal const val PHOTO_WAIT_MAX_MS = 600L

/**
 * Counts photo tiles that have a picture to draw (main thread only, plain Int: nothing reads it
 * during composition, so a tile drawing never recomposes anything). [HoldLeavingScreen] compares
 * it before and after a layout switch.
 */
internal object PhotoDrawSignal {
    var count = 0
        private set

    fun drawn() { count++ }
}
