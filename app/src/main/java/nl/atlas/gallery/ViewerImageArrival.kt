package nl.atlas.gallery

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import nl.atlas.gallery.featuredesign.AtlasMotion

/**
 * FLOW-6 (#715): how a sharper layer arrives over the one already on screen
 * (Samsung VIEW:V10/V17, brief rev 2 on the issue).
 *
 * The lower layer (the borrowed grid bitmap, then the 800 px preview, or a
 * video's poster) stays fully opaque; only the arriving layer's alpha moves.
 * A two-sided crossfade (lower 1 − p under upper p, Coil's default) lets the
 * black viewer ground show through by 1 − (p + (1 − p)²): 25 % at p = 0.5,
 * which reads as a blink. One-sided, coverage is 1 at every p.
 */
internal enum class ViewerArrival {
    /** Nothing has arrived: the upper layer is invisible. */
    WAITING,

    /** Fades in over an opaque, already painted lower layer. */
    DISSOLVE,

    /**
     * Appears at once: nothing was painted underneath (a cold open, where a
     * fade would only start from black), or the system "Remove animations"
     * setting is on. Either way the cut happens only once the layer is ready.
     */
    CUT
}

/** How the upper layer appears when it [arrived]. */
internal fun viewerArrival(arrived: Boolean, lowerPainted: Boolean, animationsDisabled: Boolean): ViewerArrival =
    when {
        !arrived -> ViewerArrival.WAITING
        !lowerPainted || animationsDisabled -> ViewerArrival.CUT
        else -> ViewerArrival.DISSOLVE
    }

/**
 * Share of the photo area that is covered (not showing the black ground)
 * when [upper] is drawn at [upperAlpha] over [lower] at [lowerAlpha].
 */
internal fun viewerArrivalCoverage(lowerAlpha: Float, upperAlpha: Float): Float =
    upperAlpha + lowerAlpha * (1f - upperAlpha)

/**
 * The upper layer's alpha for one arrival. [key] names what is arriving
 * (the request, URI and revision): a new key starts again from 0, so a fade
 * is never finished onto a different photo or attempt. [arrived] false (not
 * loaded yet, failed, or a retry) snaps back to 0, leaving the lower layer
 * alone on screen.
 */
@Composable
internal fun rememberViewerArrivalAlpha(
    key: Any?, arrived: Boolean, lowerPainted: Boolean, durationMs: Int
): State<Float> {
    val context = LocalContext.current
    val alpha = remember(key) { Animatable(0f) }
    // Read at the moment of arrival: a lower layer painted later changes nothing.
    val latestLowerPainted by rememberUpdatedState(lowerPainted)
    LaunchedEffect(key, arrived) {
        when (viewerArrival(arrived, latestLowerPainted, AtlasMotion.animationsDisabled(context))) {
            ViewerArrival.WAITING -> alpha.snapTo(0f)
            ViewerArrival.CUT -> alpha.snapTo(1f)
            ViewerArrival.DISSOLVE -> alpha.animateTo(1f, AtlasMotion.rigid(durationMs))
        }
    }
    return alpha.asState()
}

/**
 * A video poster's alpha: 1 until Media3 reports its first rendered frame,
 * then it dissolves to 0 over the live frame underneath ([firstFrame] false
 * again, on a retry or a new attempt, shows it at once). The poster is the
 * painted layer here, so the dissolve always applies unless motion is off.
 */
@Composable
internal fun rememberViewerPosterAlpha(key: Any?, firstFrame: Boolean, durationMs: Int): State<Float> {
    val live = rememberViewerArrivalAlpha(key, firstFrame, lowerPainted = true, durationMs)
    return remember(live) { androidx.compose.runtime.derivedStateOf { 1f - live.value } }
}
