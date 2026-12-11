package nl.atlas.gallery

import android.os.SystemClock
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.MotionEvent
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import nl.atlas.gallery.featureorganization.GestureTipInSelectionSlot
import nl.atlas.gallery.featureorganization.SelectionResultMessages

/**
 * TIPS-1 (#1650): one mount point for a contextual gesture tip. Each screen that can be
 * on top (the Pictures scaffold, the photo viewer, Clean up) mounts its own host with the
 * kinds that belong to it, so a tip is only ever scheduled, painted and marked shown by the
 * host the user can actually see. A host that is not composed schedules nothing.
 *
 * [restartKey] changes on foreground/background and on every performed gesture.
 * Keeping this out of AtlasApp matters: that method is at the JVM 64 KB limit.
 */
@Composable
internal fun GestureTipHost(
    tips: GestureTips,
    restartKey: Long,
    foregroundStartMs: Long,
    candidates: () -> List<GestureTips.Kind>,
    blocked: () -> Boolean,
    messages: SelectionResultMessages,
    modifier: Modifier = Modifier,
    onRetryLocation: () -> Unit = {}
) {
    val view = LocalView.current
    val context = LocalContext.current
    var displayed by remember { mutableStateOf<GestureTips.Kind?>(null) }
    val latestCandidates by rememberUpdatedState(candidates)
    val latestBlocked by rememberUpdatedState(blocked)
    val startMs by rememberUpdatedState(foregroundStartMs)
    // Dialogs and sheets come from [blocked]; the keyboard and a screen reader are system state.
    fun obstructed(): Boolean = latestBlocked() ||
        androidx.core.view.ViewCompat.getRootWindowInsets(view)
            ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true ||
        // TalkBack announcements would contend with a transient cue: keep the Gestures page only.
        (context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE)
            as? android.view.accessibility.AccessibilityManager)?.isTouchExplorationEnabled == true
    LaunchedEffect(restartKey) {
        snapshotFlow { Triple(latestCandidates(), obstructed(), messages.current) }
            .collectLatest { (kinds, isBlocked, result) ->
                displayed = null
                if (kinds.isEmpty() || isBlocked || result != null) return@collectLatest
                val now = SystemClock.elapsedRealtime()
                if (tips.choose(kinds, now, true, false) == null) {
                    delay((60_000L - (now - startMs)).coerceAtLeast(0L))
                }
                displayed = tips.choose(kinds, SystemClock.elapsedRealtime(), true, obstructed())
            }
    }
    val shown = displayed?.takeIf { it in latestCandidates() && !obstructed() }
    // Brief rev 2 item 4: the first touch anywhere dismisses the cue. Back and navigation
    // change the candidates, which clears it above. Observing never consumes a touch.
    val window = context.findActivity()?.window
    DisposableEffect(shown != null, window) {
        val stop = if (shown != null && window != null) {
            observeTouchDown(window) { displayed = null }
        } else null
        onDispose { stop?.invoke() }
    }
    GestureTipInSelectionSlot(
        messages = messages, tip = gestureTipCopy(shown), modifier = modifier,
        onRetryLocation = onRetryLocation,
        onActuallyShown = {
            displayed?.let { kind ->
                if (!tips.rendered(kind, SystemClock.elapsedRealtime(), true, obstructed())) displayed = null
            }
        },
        onDismiss = { displayed = null }
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Calls [onTouchDown] for every ACTION_DOWN reaching [window], then lets the event continue
 * exactly as before: the wrapper delegates everything and never consumes. Returns the undo.
 */
internal fun observeTouchDown(window: Window, onTouchDown: () -> Unit): () -> Unit {
    val original = window.callback ?: return {}
    val wrapper = object : Window.Callback by original {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) onTouchDown()
            return original.dispatchTouchEvent(event)
        }
    }
    window.callback = wrapper
    return { if (window.callback === wrapper) window.callback = original }
}
