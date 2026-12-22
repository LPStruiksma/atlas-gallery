package nl.atlas.gallery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.delay

/**
 * HABIT-1: a single host clock pulse keeps relative-date labels ("Today",
 * "Yesterday") current without rebuilding the catalogue. It ticks at the next
 * local midnight, and the receivers also catch manual clock and time-zone edits.
 * Kept out of MainActivity's AtlasApp, which sits at the JVM 64 KB method limit.
 */
@Composable
internal fun rememberRelativeDayRevision(context: Context): Int {
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { revision++ }
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    LaunchedEffect(revision) {
        val zone = ZoneId.systemDefault()
        val now = ZonedDateTime.now(zone)
        val next = now.toLocalDate().plusDays(1).atStartOfDay(zone)
        delay(Duration.between(now, next).toMillis().coerceAtLeast(1L))
        revision++
    }
    return revision
}

/**
 * HABIT-1: re-tapping Pictures moves the active grid to its first item. Very
 * large jumps snap near the top first so the animation stays short; reduced
 * motion (animator scale 0) jumps straight there.
 */
internal suspend fun scrollPicturesToTop(
    context: Context,
    originalProportions: Boolean,
    ratioListState: LazyListState,
    timelineEnabled: Boolean,
    timelineGridState: LazyGridState,
    photosGridState: LazyGridState,
) {
    val reduceMotion = Settings.Global.getFloat(
        context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    if (originalProportions) {
        if (ratioListState.firstVisibleItemIndex == 0 &&
            ratioListState.firstVisibleItemScrollOffset == 0) return
        if (reduceMotion) ratioListState.scrollToItem(0)
        else {
            if (ratioListState.firstVisibleItemIndex > 80) ratioListState.scrollToItem(60)
            ratioListState.animateScrollToItem(0)
        }
        return
    }
    val grid = if (timelineEnabled) timelineGridState else photosGridState
    if (grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0) return
    if (reduceMotion) grid.scrollToItem(0)
    else {
        if (grid.firstVisibleItemIndex > 80) grid.scrollToItem(60)
        grid.animateScrollToItem(0)
    }
}
