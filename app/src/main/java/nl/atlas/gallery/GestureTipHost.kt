package nl.atlas.gallery

import android.os.SystemClock
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.MotionEvent
import android.view.Window
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import nl.atlas.gallery.featureorganization.SelectionResultMessage
import nl.atlas.gallery.featureorganization.SelectionResultMessages

/**
 * TIPS-1 (#1650): one mount point for a contextual gesture tip. Each screen that can be
 * on top (the Pictures scaffold, the photo viewer, Clean up) mounts its own host with the
 * kinds that belong to it, so a tip is only ever scheduled, painted and marked shown by the
 * host the user can actually see. A host that is not composed schedules nothing.
 *
 * [GestureTipSession.tick] restarts scheduling on foreground/background and every performed gesture.
 * Keeping this out of AtlasApp matters: that method is at the JVM 64 KB limit.
 */
@Composable
internal fun GestureTipHost(
    session: GestureTipSession,
    candidates: () -> List<GestureTips.Kind>,
    blocked: () -> Boolean,
    messages: SelectionResultMessages,
    modifier: Modifier = Modifier,
    onRetryLocation: () -> Unit = {}
) {
    val tips = session.tips
    val view = LocalView.current
    val context = LocalContext.current
    var displayed by remember { mutableStateOf<GestureTips.Kind?>(null) }
    // Cues that did not fit above the slab on this screen: deferred, nothing consumed.
    val unfit = remember { mutableStateListOf<GestureTips.Kind>() }
    val latestCandidates by rememberUpdatedState(candidates)
    val latestBlocked by rememberUpdatedState(blocked)
    val accessibility = remember(context) {
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }
    fun screenReader(): Boolean = accessibility?.isTouchExplorationEnabled == true
    // Dialogs and sheets come from [blocked]; the keyboard is system state. A screen reader
    // is not an obstruction (#1650 item 1): its users get the same once-only polite hint,
    // worded for the control they can use, after navigation has finished announcing.
    fun obstructed(): Boolean = latestBlocked() ||
        androidx.core.view.ViewCompat.getRootWindowInsets(view)
            ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
    LaunchedEffect(session.tick) {
        var lastKinds: List<GestureTips.Kind>? = null
        snapshotFlow { TipInputs(latestCandidates(), obstructed(), messages.current, unfit.toList()) }
            .collectLatest { input ->
                displayed = null
                if (input.kinds != lastKinds) {
                    // Navigation: a different screen may have room for a cue that did not fit here.
                    lastKinds = input.kinds
                    if (unfit.isNotEmpty()) { unfit.clear(); return@collectLatest }
                }
                val kinds = input.kinds.filter { it !in input.unfit && tipCopyFor(it, screenReader()) != null }
                if (kinds.isEmpty() || input.blocked || input.result != null) return@collectLatest
                val now = SystemClock.elapsedRealtime()
                if (tips.choose(kinds, now, true, false) == null) {
                    delay((60_000L - (now - session.startMs)).coerceAtLeast(0L))
                }
                // TalkBack reads the new screen's title or pane first; a polite hint waits its turn.
                if (screenReader()) delay(SCREEN_READER_SETTLE_MS)
                displayed = tips.choose(kinds, SystemClock.elapsedRealtime(), true, obstructed())
                // Raw record of every scheduling decision (no photo data): why a cue did or did not show.
                android.util.Log.i("ATLAS_TIPS", "candidates=${input.kinds} unfit=${input.unfit} " +
                    "entries=${session.entries} screenReader=${screenReader()} chosen=$displayed")
            }
    }
    val shown = displayed?.takeIf { it in latestCandidates() && it !in unfit && !obstructed() }
    // Brief rev 2 item 4: the first touch anywhere dismisses the cue. Back and navigation
    // change the candidates, which clears it above. Observing never consumes a touch.
    // TalkBack exploration arrives as hover, not touch, so it never cuts off the hint;
    // the first double-tap (a real touch) does.
    val window = context.findActivity()?.window
    DisposableEffect(shown != null, window) {
        val stop = if (shown != null && window != null) {
            observeTouchDown(window) { displayed = null }
        } else null
        onDispose { stop?.invoke() }
    }
    GestureTipInSelectionSlot(
        messages = messages, tip = shown?.let { tipCopyFor(it, screenReader()) }, modifier = modifier,
        glyph = gestureTipGlyph(shown),
        onRetryLocation = onRetryLocation,
        onActuallyShown = {
            displayed?.let { kind ->
                if (!tips.rendered(kind, SystemClock.elapsedRealtime(), true, obstructed())) displayed = null
            }
        },
        onDoesNotFit = { displayed?.let { if (it !in unfit) unfit.add(it) }; displayed = null },
        onDismiss = { displayed = null }
    )
}

private data class TipInputs(
    val kinds: List<GestureTips.Kind>,
    val blocked: Boolean,
    val result: SelectionResultMessage?,
    val unfit: List<GestureTips.Kind>
)

/** Long enough for TalkBack to finish a window or pane title before the polite hint. */
internal const val SCREEN_READER_SETTLE_MS = 2_500L

internal fun tipCopyFor(kind: GestureTips.Kind, screenReader: Boolean): String? =
    if (screenReader) gestureTipAccessibleCopy(kind) else gestureTipCopy(kind)

internal tailrec fun Context.findActivity(): Activity? = when (this) {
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
