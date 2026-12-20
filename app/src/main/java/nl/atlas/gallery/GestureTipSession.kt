package nl.atlas.gallery

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * TIPS-1 (#1650): everything the app shell needs for gesture tips in one object, so
 * `AtlasApp` (already at the JVM 64 KB method limit) holds one value, not six.
 * [tick] changes on foreground, background and every performed gesture and restarts
 * each host's scheduling; [entries] counts real Pictures entries this foreground session.
 */
@Stable
internal class GestureTipSession(val tips: GestureTips) {
    var tick by mutableLongStateOf(0L)
    var startMs by mutableLongStateOf(0L)
    var entries by mutableIntStateOf(0)

    fun complete(kind: GestureTips.Kind) {
        tips.performed(kind)
        tick++
    }

    fun foregrounded(resetEntries: Boolean) {
        tips.foreground(SystemClock.elapsedRealtime())
        // The session (and its 60-second guard) carries over a recreated activity.
        startMs = tips.sessionStartedAt
        if (resetEntries) entries = 0
        tick++
    }

    fun backgrounded() {
        tips.background()
        tick++
    }
}

@Composable
internal fun rememberGestureTipSession(): GestureTipSession {
    val context = LocalContext.current
    val session = remember(context) { GestureTipSession(GestureTips.from(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, session) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> session.foregrounded(resetEntries = true)
                // A rotation or theme change stops the activity too; it is not a background.
                Lifecycle.Event.ON_STOP ->
                    if (context.findActivity()?.isChangingConfigurations != true) session.backgrounded()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        // A restored STARTED lifecycle may not dispatch ON_START again.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) session.foregrounded(resetEntries = false)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return session
}
