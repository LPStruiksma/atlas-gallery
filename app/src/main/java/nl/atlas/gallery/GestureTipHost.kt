package nl.atlas.gallery

import android.os.SystemClock
import androidx.compose.runtime.Composable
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
