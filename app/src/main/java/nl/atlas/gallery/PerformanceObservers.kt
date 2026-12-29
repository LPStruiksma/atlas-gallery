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

/**
 * A10 (open a person) and A11 (open Search), #1020: the tap that opened the page
 * to the page's first frame. Drawn anywhere: [person] is the shown person page's
 * [NavPageState.personKey] or [searching] whether Search is the page shown;
 * neither while [covered] by the viewer or Settings.
 */
@Composable
internal fun ObservePageEntries(entries: PageEntryTimer, person: Any?, searching: Boolean, covered: Boolean) {
    LaunchedEffect(entries, person, searching, covered) {
        if (covered) return@LaunchedEffect
        val personStarted = if (person != null) entries.personStartNs else null
        val searchStarted = if (searching) entries.searchStartNs else null
        if (personStarted == null && searchStarted == null) return@LaunchedEffect
        withFrameNanos { }
        if (personStarted != null) {
            entries.personStartNs = null
            PerformanceSession.recordActionElapsedNs(10, personStarted)
        }
        if (searchStarted != null) {
            entries.searchStartNs = null
            PerformanceSession.recordActionElapsedNs(11, searchStarted)
        }
    }
}

/**
 * When the page now opening was asked for. #1020: three of about twenty places
 * that open a person or Search started a timer by hand, so the others never
 * counted. Every one of them edits the one page stack, so [moved] sees them all
 * ([GalleryViewModel.editNav]). Back pops the stack and starts nothing.
 * Main thread; times only, never who was opened.
 */
internal class PageEntryTimer {
    var personStartNs: Long? = null
    var searchStartNs: Long? = null

    /**
     * One write of an event moved the shown page; [how] is what the event asked of
     * the stack. Results and a person opened from Search keep its tab, so Search
     * counts by the page shown, not by the tab: "Whole library" on such a page opens
     * Search (a jump), closing the page only uncovers it again (a step back).
     */
    fun moved(from: NavPageState, to: NavPageState, how: NavCommit, nowNs: Long) {
        if (to.personKey == null) personStartNs = null
        else if (to.personKey != from.personKey) personStartNs = nowNs
        if (!to.showsSearch) searchStartNs = null
        else if (!from.showsSearch && (how != NavCommit.FOLLOW || to.level >= from.level)) searchStartNs = nowNs
    }
}

/**
 * True while the Search page itself is shown, not a person, results, a Clean up deck
 * or Settings opened from it. Flags of the other tabs' pages may still be set: a jump
 * to Search leaves them, and the Search tab does not look at them.
 */
internal val NavPageState.showsSearch: Boolean
    get() = tab == 3 && personKey == null && !holdsSearch && declutterFolder == null &&
        !settingsOpen && !statusOpen && !insightsOpen && !peopleNumbersOpen

/** Which person's page this entry shows; a rename or a merge keeps the same opening. */
internal val NavPageState.personKey: Any? get() = personFilter ?: nativePersonAlbum?.opening
