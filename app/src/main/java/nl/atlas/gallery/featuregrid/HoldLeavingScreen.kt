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
    LaunchedEffect(screen, arrived) {
        if (shown == screen) return@LaunchedEffect
        if (!arrived) {
            delay(HOLD_MAX_MS)
        } else {
            withFrameNanos { }
            withFrameNanos { }
        }
        shown = screen
    }
    Box(modifier) {
        Box(Modifier.fillMaxSize().drawWithContent {
            if (holding) drawContent() else {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            }
        }) { content() }
        if (holding) {
            Box(Modifier.fillMaxSize()
                .drawBehind { drawLayer(layer) }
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
