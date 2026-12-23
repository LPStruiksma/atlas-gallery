package nl.atlas.gallery

import android.os.SystemClock
import android.os.Trace
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import nl.atlas.gallery.featureperf.GridScrollFrameCounter

/**
 * Counts [grid]'s frames while it scrolls (#119: grid_frame_ms and A2, plus A10
 * on a person's photos). Null observes nothing. No idle frame polling, URI
 * retention, or per-frame Compose state/recomposition.
 *
 * #1018: every photo grid on screen passes ITS OWN state here. The page of a
 * discovered person and the pages opened from Details had their own states and
 * were never observed, so their rows said "No data yet" however much they scrolled.
 */
@Composable
internal fun ObserveGridScrollFrames(grid: ScrollableState?, usage: UsageAction?) {
    val view = LocalView.current
    LaunchedEffect(view, grid, usage) {
        if (grid == null) return@LaunchedEffect
        snapshotFlow { grid.isScrollInProgress }.collectLatest { scrolling ->
            if (!scrolling) return@collectLatest
            // PERF-FLING-2 (#2158): each interval is judged against the app's own
            // vsync period (frame timelines), not the panel's top rate; the
            // scroll's blocking GC and named frame-path parts are kept too.
            val counter = GridScrollFrameCounter({ view.display }) { frameMs, budgetMs ->
                // Usage counts only the grid actually scrolled (#119: A2 Pictures, A10 person).
                PerformanceSession.recordGridFrame(frameMs, budgetMs,
                    usageA2 = usage == UsageAction.A2, person = usage == UsageAction.A10)
                if (usage == UsageAction.A10) {
                    UsageRecorder.scrollFrame(10, frameMs, gridFrameOverBudget(frameMs, budgetMs))
                }
            }
            Trace.beginSection("atlas_grid_scroll")
            try {
                counter.start()
                awaitCancellation()
            } finally {
                PerformanceSession.recordGridScrollCost(counter.stop())
                Trace.endSection()
                PerformanceSession.scrollEnded()
            }
        }
    }
}

/**
 * A6: a fresh (never cached) catalogue publication to the next Compose frame
 * that has photos to draw; not MediaStore scan time.
 *
 * #1018: the page's photos are sorted off the main thread, so right after the
 * first publication there are none yet. The old effect looked once, saw none
 * and never came back. The [timer] keeps the publication's start until the
 * photos of the same [scope] arrive.
 */
@Composable
internal fun ObserveCatalogPublication(
    timer: PublicationFrameTimer, epoch: Long, fromCache: Boolean, granted: Boolean, scope: String, hasPhotos: Boolean
) {
    val access = rememberUpdatedState(granted)
    LaunchedEffect(timer, epoch, fromCache, scope, hasPhotos) {
        if (epoch < 0L || fromCache) return@LaunchedEffect
        val started = timer.waiting(epoch, scope, SystemClock.elapsedRealtimeNanos())
        if (started == null || !access.value || !hasPhotos) return@LaunchedEffect
        withFrameNanos { }
        if (timer.finish(epoch)) PerformanceSession.recordActionElapsedNs(6, started)
    }
}

/**
 * One start time per fresh publication, taken once. Lives in the ViewModel that
 * publishes, so a rotation neither repeats nor loses a measurement. Main thread.
 */
internal class PublicationFrameTimer {
    private var epoch = -1L
    private var scope = ""
    private var startedNs: Long? = null

    /**
     * The start of publication [epoch] while its first frame is still due, else
     * null. Moving to another [scope] first (a tab, an album, a query) drops it:
     * photos that appear there later say nothing about this publication.
     */
    fun waiting(epoch: Long, scope: String, nowNs: Long): Long? {
        if (epoch != this.epoch) {
            this.epoch = epoch
            this.scope = scope
            startedNs = nowNs
        } else if (scope != this.scope) startedNs = null
        return startedNs
    }

    /** True for the first frame of [epoch]; it is measured once. */
    fun finish(epoch: Long): Boolean {
        if (epoch != this.epoch || startedNs == null) return false
        startedNs = null
        return true
    }
}
