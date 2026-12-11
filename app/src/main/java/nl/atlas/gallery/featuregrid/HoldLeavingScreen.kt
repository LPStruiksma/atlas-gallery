package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * #1836: the Pictures layout switch (original-ratio rows <-> square timeline,
 * a separate composable each) disposed the leaving screen at once, and the
 * arriving one drew nothing until its plan was built and its first photo
 * decoded: a white body under the Pictures header for several frames in the
 * middle of a pinch.
 *
 * This keeps the leaving screen composed, on top and not touchable, until the
 * arriving screen (composed and measured underneath from the first frame)
 * reports [arrived] and has drawn a photo tile, then lets go after two frames.
 * (A recorded graphics layer of the leaving screen does not work: it only
 * references the screen's own layers, which are released when it leaves the
 * composition; run 48811070013 drew nothing.) A screen that never reports is
 * let go after [HOLD_MAX_MS] so a stuck plan shows its real state, not a
 * frozen picture. Waits use real time: Compose tests pump frames and skip
 * delays much faster than a device draws.
 *
 * [screen] identifies which screen [content] shows now; [arrived] says
 * whether that screen has a layout ready to draw. [content] draws the screen
 * it is given.
 */
@Composable
internal fun HoldLeavingScreen(
    screen: Int,
    arrived: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (screen: Int) -> Unit
) {
    var shown by remember { mutableIntStateOf(screen) }
    val holding = shown != screen
    // Tiles load a moment after their layout is ready (run 48798725925, two blank frames
    // after the swap): wait for one tile to draw after the switch.
    val baseline = remember(screen) { PhotoDrawSignal.count }
    LaunchedEffect(screen, arrived) {
        if (shown == screen) return@LaunchedEffect
        val start = android.os.SystemClock.uptimeMillis()
        android.util.Log.i("ATLAS_HOLD", "#1836 holding $shown -> $screen arrived=$arrived " +
            "photos=${PhotoDrawSignal.count} baseline=$baseline")
        if (!arrived) {
            withContext(Dispatchers.Default) { delay(HOLD_MAX_MS) }
        } else {
            while (PhotoDrawSignal.count == baseline &&
                android.os.SystemClock.uptimeMillis() - start < PHOTO_WAIT_MAX_MS) {
                withFrameNanos { }
            }
            withFrameNanos { }
            withFrameNanos { }
        }
        android.util.Log.i("ATLAS_HOLD", "#1836 release -> $screen arrived=$arrived " +
            "photos=${PhotoDrawSignal.count} baseline=$baseline " +
            "after=${android.os.SystemClock.uptimeMillis() - start}ms")
        shown = screen
    }
    // One stable slot per screen, so the leaving screen keeps its composition (and its plan,
    // scroll and loaded tiles) while it is held: the same screen drawn at another call site
    // would start from nothing and be blank itself (run 48817179291).
    Box(modifier) {
        for (id in 0 until HOLD_SCREENS) key(id) {
            val leaving = holding && id == shown
            if (id == screen || leaving) {
                Box(Modifier.fillMaxSize().zIndex(if (leaving) 1f else 0f)
                    .then(if (!leaving) Modifier else Modifier
                        .background(MaterialTheme.colorScheme.background)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial)
                                        .changes.forEach { it.consume() }
                                }
                            }
                        })) { content(id) }
            }
        }
    }
}

/** Screens [HoldLeavingScreen] can switch between (ids 0 until this). */
internal const val HOLD_SCREENS = 3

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
