package nl.atlas.gallery.featureperf

import android.app.Activity
import android.app.Application
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.Lifecycle
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.featuregrid.PinchWorkLog
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.SharpThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.WorkOverlap

/**
 * The Activity Atlas shows now, for the Speed test's smoothness journeys.
 * Installed once from [nl.atlas.gallery.AtlasApplication]; holds it weakly.
 */
internal object ForegroundActivity {
    @Volatile private var ref: WeakReference<Activity>? = null

    val current: Activity? get() = ref?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) { ref = WeakReference(activity) }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) { ref = WeakReference(activity) }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) { if (ref?.get() === activity) ref = null }
        })
    }
}

/**
 * FEEL-1-PHONE (#1861): the five FEEL-1 journeys (#1803) measured inside the
 * app, on the real library, with the phone's own animation settings: Pictures
 * grid fling, grid pinch, viewer swipe through the next photos, details open
 * and close, filmstrip scrub. A sixth (#142) opens a photo as it opens now, with its
 * details under it, and swipes on; the others hide the details first.
 *
 * The journeys are driven like a finger would: touch events dispatched into
 * Atlas's own window, at the places the screens' test tags give (the same
 * tags `Feel1FrameBudgetTest` uses). So the real gesture code, flings,
 * snapping and animations run, and nothing in the grid or viewer needed a
 * speed-test hook. Each journey is measured with the platform's FrameMetrics
 * on the Activity window ([FrameStats] has the jank rule). Nothing records the
 * screen: `screenrecord` makes every frame late (FEEL-1 baseline, #1818).
 *
 * Read-only: it opens screens and scrolls, like a person would. The pinch
 * zooms out and back. At the end it closes the viewer and reopens Settings,
 * so the report is on screen.
 */
internal sealed interface ForegroundWaitOutcome {
    data class Ready(val waited: Boolean) : ForegroundWaitOutcome
    data object Stopped : ForegroundWaitOutcome
    data class TimedOut(val reason: String) : ForegroundWaitOutcome
}

/**
 * LIFE-2 (#1794, REAL-USE-1 #1925): waits for Atlas to return to RESUMED
 * foreground before running on-screen smoothness gestures, rather than
 * immediately skipping all five steps when timed steps finish in the background.
 * Pure coroutine loop so JVM tests can exercise resume, stop and timeout paths.
 */
internal suspend fun awaitForegroundReturn(
    notShownReason: () -> String?,
    stopRequested: () -> Boolean,
    timeoutMs: Long,
    pollMs: Long = 250L,
    clockMs: () -> Long = { SystemClock.uptimeMillis() },
    onWaiting: (suspend (String) -> Unit)? = null,
    sleep: suspend (Long) -> Unit = { delay(it) }
): ForegroundWaitOutcome {
    var reason = notShownReason() ?: return ForegroundWaitOutcome.Ready(waited = false)
    if (stopRequested()) return ForegroundWaitOutcome.Stopped
    onWaiting?.invoke(reason)
    val startMs = clockMs()
    while (true) {
        if (stopRequested()) return ForegroundWaitOutcome.Stopped
        val current = notShownReason()
        if (current == null) return ForegroundWaitOutcome.Ready(waited = true)
        reason = current
        if (clockMs() - startMs >= timeoutMs) {
            return ForegroundWaitOutcome.TimedOut("$reason (after waiting ${timeoutMs / 1000} s)")
        }
        sleep(pollMs)
    }
}

internal class FrameBudgetJourneys(
    private val foregroundWaitTimeoutMs: Long = DEFAULT_FOREGROUND_WAIT_MS,
    private val foregroundPollMs: Long = FOREGROUND_POLL_MS,
    private val frames: (Activity) -> FrameFeed = ::WindowFrames,
    private val activity: () -> Activity?
) {

    /** One journey's outcome: numbers, or why it did not run, or the whole record of what stopped it. */
    data class Outcome(
        val stats: FrameStats? = null,
        val skipped: String? = null,
        val failed: String? = null,
        /** Something the numbers alone don't say, e.g. how the journey had to end. */
        val note: String? = null,
        /** How long the screen took to answer each move (#2689). */
        val answers: List<MoveAnswer> = emptyList()
    )

    /** Set by a journey while it runs; read into its [Outcome]. */
    private var journeyNote: String? = null
    private var journeyAnswers: List<MoveAnswer> = emptyList()
    /** What the finger did since the measurement began. Main thread. */
    private val moves = ArrayList<Move>()
    /** When the last touch or Back was given, on [SystemClock.uptimeMillis]. */
    @Volatile private var touchedAt = 0L

    private fun made(kind: MoveKind, what: String? = null, atNs: Long = System.nanoTime()) { moves += Move(kind, atNs, what) }

    /** A journey could not start or finish for a known reason; the reason is the report text. */
    internal class Skip(reason: String) : Exception(reason)

    /** Keeps the screen on while the Speed test runs, so the journeys still find Atlas on screen. */
    suspend fun holdScreenOn(): () -> Unit = withContext(Dispatchers.Main) {
        val window = activity()?.window ?: return@withContext {}
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val release: () -> Unit = { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        release
    }

    /**
     * One outcome per journey that ran, how the run left the screen ([note],
     * one line), and when reopening Settings threw, its whole record.
     */
    data class Run(val outcomes: Map<String, Outcome>, val note: String, val noteFailure: String? = null)

    /**
     * Runs [ids] in order (ids from [nl.atlas.gallery.SpeedTestSteps]).
     * [mediaCount] is what the grid shows (photos and videos).
     * When Atlas is in the background, waits until the user returns to foreground
     * (or cancels) rather than marking all five journeys skipped immediately.
     */
    suspend fun run(
        ids: List<String>,
        mediaCount: Int,
        stopRequested: () -> Boolean,
        onWaitingForForeground: (suspend (String) -> Unit)? = null,
        onJourney: suspend (String) -> Unit
    ): Run = withContext(Dispatchers.Main) {
        val out = LinkedHashMap<String, Outcome>()
        when (val initial = awaitForegroundReturn(
            notShownReason = { notOnScreen(activity()) },
            stopRequested = stopRequested,
            timeoutMs = foregroundWaitTimeoutMs,
            pollMs = foregroundPollMs,
            onWaiting = onWaitingForForeground
        )) {
            ForegroundWaitOutcome.Stopped -> return@withContext Run(out, "stopped while waiting for Atlas")
            is ForegroundWaitOutcome.TimedOut -> {
                ids.forEach { out[it] = Outcome(skipped = initial.reason) }
                return@withContext Run(out, "not started")
            }
            is ForegroundWaitOutcome.Ready -> {
                if (initial.waited) delay(FOREGROUND_SETTLE_MS)
            }
        }
        var act = activity()
        val initialNotShown = notOnScreen(act)
        if (act == null || initialNotShown != null) {
            ids.forEach { out[it] = Outcome(skipped = initialNotShown ?: "Atlas not on screen (no activity)") }
            return@withContext Run(out, "not started")
        }
        val releaseReturnScreen = holdScreenOn()
        var recorder = FrameRecorder(act, frames(act))
        recorder.attach()
        try {
            for (id in ids) {
                if (stopRequested()) break
                when (val wait = awaitForegroundReturn(
                    notShownReason = { notOnScreen(activity()) },
                    stopRequested = stopRequested,
                    timeoutMs = foregroundWaitTimeoutMs,
                    pollMs = foregroundPollMs,
                    onWaiting = onWaitingForForeground
                )) {
                    ForegroundWaitOutcome.Stopped -> break
                    is ForegroundWaitOutcome.TimedOut -> {
                        out[id] = Outcome(skipped = wait.reason)
                        continue
                    }
                    is ForegroundWaitOutcome.Ready -> {
                        if (wait.waited) delay(FOREGROUND_SETTLE_MS)
                    }
                }
                val currentAct = activity()
                if (currentAct != null && currentAct !== act) {
                    recorder.detach()
                    act = currentAct
                    recorder = FrameRecorder(act, frames(act))
                    recorder.attach()
                }
                onJourney(id)
                out[id] = recorder.recording.run {
                    notOnScreen(activity())?.let { throw Skip(it) }
                    journeyNote = null
                    journeyAnswers = emptyList()
                    recorder.lastDetail = null
                    val stats = journey(id, act!!, recorder, mediaCount)
                    Outcome(stats = stats, note = listOfNotNull(journeyNote, recorder.lastDetail)
                        .joinToString("; ").ifEmpty { null }, answers = journeyAnswers)
                }
            }
        } finally {
            recorder.detach()
            releaseReturnScreen()
        }
        val returnAct = activity() ?: act ?: return@withContext Run(out, "Settings not reopened (no activity)")
        try {
            // Some journeys leave a page open; back to Pictures first.
            if (ids.any { it in LEAVE_A_PAGE_OPEN && out.containsKey(it) }) {
                runCatching { showPictures(returnAct) }.onFailure { if (it is CancellationException) throw it }
            }
            Run(out, returnToSettings(returnAct))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // The line points to the whole record (class, message, trace, causes), which the report keeps.
            val record = e.stackTraceToString()
            Run(out, "could not reopen Settings: ${record.lineSequence().first()} (see Smoothness run record)", record)
        }
    }

    private fun notOnScreen(act: Activity?): String? {
        if (act == null) return "Atlas not on screen (no activity)"
        val state = (act as? ComponentActivity)?.lifecycle?.currentState
            ?: return "Atlas not on screen (${act.javaClass.simpleName} has no lifecycle)"
        return if (state.isAtLeast(Lifecycle.State.RESUMED)) null
            else "Atlas not on screen (state=$state: screen off or another app in front)"
    }

    private suspend fun journey(id: String, act: Activity, rec: FrameRecorder, mediaCount: Int): FrameStats =
        when (id) {
            GRID_FLING -> {
                need(mediaCount, MIN_FLING_ITEMS)
                val grid = showPictures(act)
                // The first fling is the result: it is kept as it is, with what ran beside it.
                val first = measure(rec) { flingBothWays(rec, grid) }
                addNote("startup work during the first fling: ${rec.overlap}")
                rec.lastDetail?.let { addNote(it) }
                addNote(repeatAfterSettling(act, rec, grid))
                rec.lastDetail = null
                first
            }
            GRID_PINCH -> {
                need(mediaCount, 1)
                val grid = showPictures(act)
                val work = PinchWorkLog()
                work.during {
                    measure(rec) {
                        // Pinch in (smaller tiles), then spread back out.
                        pinch(grid, inward = true)
                        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                        pinch(grid, inward = false)
                    }
                }.also { journeyNote = work.summary() }
            }
            VIEWER_SWIPE -> {
                need(mediaCount, 2)
                val pager = openViewer(act, rec, mediaCount)
                measure(rec) {
                    repeat(minOf(VIEWER_SWIPES, mediaCount - 1)) {
                        swipe(pager, from = .85f, to = .15f, vertical = false, durationMs = 160L)
                        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    }
                }
            }
            DETAILS -> {
                need(mediaCount, 1)
                val pager = openViewer(act, rec, mediaCount)
                measure(rec) {
                    // Start above the filmstrip and action bar, as Feel1FrameBudgetTest does.
                    swipe(pager, from = .6f, to = .2f, vertical = true, durationMs = 250L)
                    // The open spring can take seconds on a slow device: settle first, then look.
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    val details = awaitNode(TAG_DETAILS, 5_000L) ?: run {
                        // Strategy (#1861, option A): the swipe stays the measured gesture; when it
                        // leaves details shut, open with the viewer's Info button and say so on the row.
                        val info = awaitNode(TAG_DETAILS_INFO, 2_000L)
                            ?: throw Skip("details did not open (swipe up; Info button not shown)")
                        tap(info)
                        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                        addNote("swipe up left details shut; opened with Info")
                        awaitNode(TAG_DETAILS, SETTLE_TIMEOUT_MS) ?: throw Skip("details did not open (swipe up, then Info)")
                    }
                    // The handle hides them; the rows under it only scroll (#142).
                    val handle = awaitNode(TAG_DETAILS_HANDLE, 2_000L) ?: throw Skip("details show no $TAG_DETAILS_HANDLE")
                    swipe(details, from = (handle.bounds.center.y - details.bounds.top) / details.bounds.height,
                        to = .9f, vertical = true, durationMs = 250L)
                    // The close animation can take seconds on a slow device: settle first, then look.
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    val open = setOf(TAG_DETAILS, TAG_DETAILS_DRAG)
                    if (!awaitGone(open, SETTLE_TIMEOUT_MS)) {
                        // Keep the numbers, but say so: a swipe down that leaves details open is itself a finding.
                        back(act)
                        if (!awaitGone(open, SETTLE_TIMEOUT_MS)) throw Skip("details did not close (swipe down, then Back)")
                        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                        addNote("swipe down left details open; closed with Back")
                    }
                }
            }
            FILMSTRIP -> {
                need(mediaCount, 2)
                openViewer(act, rec, mediaCount)
                val strip = awaitNode(TAG_FILMSTRIP, 2_000L)
                    ?: throw Skip("filmstrip not shown in the viewer")
                measure(rec) {
                    swipe(strip, from = .85f, to = .15f, vertical = false, durationMs = 140L)
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    swipe(strip, from = .2f, to = .8f, vertical = false, durationMs = 600L)
                }
            }
            VIEWER_SHEET -> {
                need(mediaCount, 2)
                val tile = firstTile(act, mediaCount) { awaitQuiet(rec, SETTLE_MS, 5_000L) }
                measure(rec) {
                    tap(tile)
                    val pager = awaitNode(TAG_PAGER, 5_000L) ?: throw Skip("viewer did not open")
                    awaitNode(TAG_DETAILS, 5_000L)
                        ?: throw Skip("the first item opened without its details (a video, or landscape; tapped ${tile.tag} at ${tile.bounds})")
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    repeat(minOf(SHEET_SWIPES, mediaCount - 1)) {
                        // On the photo: the middle of the screen belongs to the details.
                        swipe(pager, from = .85f, to = .15f, vertical = false, durationMs = 160L, across = .25f)
                        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    }
                }
            }
            PEOPLE_TAB -> {
                val category = collectionsCategory(act, "people") { awaitQuiet(rec, SETTLE_MS, 5_000L) }
                measure(rec) {
                    addNote(openPeople(tapCategory = { tap(node(category.tag) ?: category) }))
                }
            }
            PERSON_PAGE -> {
                val category = collectionsCategory(act, "people") { awaitQuiet(rec, SETTLE_MS, 5_000L) }
                val opened = openPeople(tapCategory = { tap(category) })
                addNote(opened)
                awaitQuiet(rec, SETTLE_MS, 5_000L)
                // The first person tile on screen, in People's own order.
                val person = nodes().filter { it.tag == TAG_PERSON_TILE && it.bounds.width > 0f && it.bounds.height > 0f }
                    .minWithOrNull(compareBy<Node>({ it.bounds.top }, { it.bounds.left }))
                    ?: throw Skip("no named people on the People page; $opened")
                tap(person)
                awaitNode(TAG_PERSON_PAGE, SETTLE_TIMEOUT_MS) ?: throw Skip("person page did not open; $opened")
                val grid = awaitNode(GRID_TAGS, 5_000L) ?: throw Skip("person page shows no photo grid; $opened")
                measure(rec) {
                    repeat(2) {
                        swipe(grid, from = .8f, to = .2f, vertical = true, durationMs = 120L)
                        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    }
                    repeat(2) {
                        swipe(grid, from = .2f, to = .8f, vertical = true, durationMs = 120L)
                        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    }
                }
            }
            STORIES -> {
                val category = collectionsCategory(act, "stories") { awaitQuiet(rec, SETTLE_MS, 5_000L) }
                var openMs = 0.0
                var shown = ""
                val stats = measure(rec) {
                    val t0 = SystemClock.elapsedRealtimeNanos()
                    tap(node(category.tag) ?: category)
                    val first = awaitNode(STORIES_STATES, SETTLE_TIMEOUT_MS)
                        ?: throw Skip("Stories did not open (no grid, empty or planning state)")
                    // Planning is a real state; wait for the deck it plans, as a person would.
                    val final = if (first.tag == TAG_STORIES_PLANNING)
                        awaitNode(setOf(TAG_STORIES_GRID, TAG_STORIES_EMPTY), SETTLE_TIMEOUT_MS) ?: first else first
                    openMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
                    shown = when (final.tag) {
                        TAG_STORIES_GRID -> "stories"
                        TAG_STORIES_EMPTY -> "the empty state"
                        else -> "still planning after ${SETTLE_TIMEOUT_MS / 1000} s"
                    }
                }
                addNote("Stories showed $shown after ${String.format(java.util.Locale.US, "%.0f", openMs)} ms")
                stats
            }
            VIEWER_BACK -> {
                need(mediaCount, BACK_SWIPES + 2)
                firstTile(act, mediaCount) { awaitQuiet(rec, SETTLE_MS, 5_000L) }
                measure(rec) {
                    // From the photo it was opened on, from one further on, and before it has settled.
                    for ((swipes, settled) in listOf(0 to true, BACK_SWIPES to true, 0 to false)) {
                        tap(photoTile() ?: throw Skip("no photo tile on screen after going back"))
                        val pager = awaitNode(TAG_PAGER, 5_000L) ?: throw Skip("viewer did not open")
                        if (settled) awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                        repeat(swipes) {
                            swipe(pager, from = .85f, to = .15f, vertical = false, durationMs = 160L, across = .25f)
                            awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                        }
                        leavePhoto(act, when { swipes > 0 -> "after $swipes swipes"; settled -> "from a photo"
                            else -> "right after opening" })
                        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    }
                }
            }
            QUICK_SWIPES -> {
                need(mediaCount, QUICK_TIMES + 2)
                val photo = firstTile(act, mediaCount) { awaitQuiet(rec, SETTLE_MS, 5_000L) }
                tap(photo)
                awaitNode(TAG_PAGER, 5_000L) ?: throw Skip("viewer did not open")
                awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                leavePhoto(act, null)
                awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                val before = leftOut(act)
                measure(rec) {
                    tap(node(photo.tag) ?: throw Skip("the photo opened before is not on screen any more"), "opened again")
                    val pager = awaitNode(TAG_PAGER, 5_000L) ?: throw Skip("viewer did not open again")
                    val from = awaitPhotoNumber()
                    val b = pager.bounds
                    val y = b.top + b.height * .25f
                    strokes(pager.root, List(QUICK_TIMES) { n ->
                        Stroke(n * QUICK_EVERY_MS, 90L, Offset(b.left + b.width * .85f, y), Offset(b.left + b.width * .15f, y))
                    })
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    val to = awaitPhotoNumber()
                    addNote("$QUICK_TIMES swipes, one every $QUICK_EVERY_MS ms, went " +
                        (if (from == null || to == null) "an unknown number of photos on (no counter)" else "${to - from} photos on") +
                        leftOutSince(act, before))
                }
            }
            QUICK_BACK -> {
                openAlbum(act, rec)
                // An album can hold only videos.
                val photo = photoTile()
                val item = photo ?: tappableTile { true } ?: throw Skip("the first album shows nothing to open")
                tap(item)
                awaitNode(TAG_PAGER, 5_000L) ?: throw Skip("viewer did not open from the album")
                awaitQuiet(rec, SETTLE_MS, if (photo != null) SETTLE_TIMEOUT_MS else VIDEO_MS)
                val before = leftOut(act)
                measure(rec) {
                    // Three pages can close: the photo, the album and Albums. Atlas stays open whatever happens.
                    val edge = act.window.decorView
                    strokes(edge, List(QUICK_BACKS) { n ->
                        Stroke(n * QUICK_EVERY_MS, 120L, Offset(2f, edge.height * .5f), Offset(edge.width * .2f, edge.height * .5f),
                            back = act as ComponentActivity)
                    })
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    val now = when {
                        node(TAG_PAGER) != null -> "the photo"
                        nodeOf(COLLECTIONS_LISTS) != null -> "Collections"
                        node(TAG_ALBUM_CARD) != null -> "Albums"
                        else -> "the album"
                    }
                    addNote("$QUICK_BACKS swipes back, one every $QUICK_EVERY_MS ms, from a ${if (photo != null) "photo" else "video"} " +
                        "in an album ended on $now" +
                        leftOutSince(act, before))
                }
            }
            ZOOM -> {
                need(mediaCount, 1)
                val pager = openViewer(act, rec, mediaCount)
                measure(rec) {
                    doubleTap(pager, "zoom in")
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    swipe(pager, from = .7f, to = .3f, vertical = false, durationMs = 250L)
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    doubleTap(pager, "zoom out")
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    pinch(pager, inward = false)
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    doubleTap(pager, "zoom out")
                }
            }
            VIDEO -> {
                need(mediaCount, 2)
                val video = firstVideoTile(act) { awaitQuiet(rec, SETTLE_MS, 5_000L) }
                measure(rec) {
                    tap(video, "a video")
                    val pager = awaitNode(TAG_PAGER, 5_000L) ?: throw Skip("viewer did not open on the video")
                    // A video that plays draws on and on: its screen never stands still.
                    awaitQuiet(rec, SETTLE_MS, VIDEO_MS)
                    swipe(pager, from = .85f, to = .15f, vertical = false, durationMs = 160L, across = .25f)
                    awaitQuiet(rec, SETTLE_MS, VIDEO_MS)
                    swipe(pager, from = .15f, to = .85f, vertical = false, durationMs = 160L, across = .25f)
                    awaitQuiet(rec, SETTLE_MS, VIDEO_MS)
                    leavePhoto(act, "from a video")
                }
            }
            EDITOR -> {
                need(mediaCount, 1)
                openViewer(act, rec, mediaCount)
                measure(rec) {
                    val edit = node(TAG_EDIT)?.takeIf { it.bounds.width > 0f } ?: run {
                        tap(node(TAG_VIEWER_MORE) ?: throw Skip("the viewer shows no $TAG_VIEWER_MORE"), "More")
                        awaitNode(TAG_EDIT, 3_000L) ?: throw Skip("this photo has no Edit")
                    }
                    tap(edit, "Edit")
                    awaitNode(TAG_EDITOR_PHOTO, SETTLE_TIMEOUT_MS) ?: throw Skip("the editor did not show the photo")
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    // Nothing was changed, so nothing is asked and nothing is saved.
                    back(act, "from the editor")
                    if (!awaitGone(setOf(TAG_EDITOR), CLOSE_TIMEOUT_MS)) {
                        addNote("Back left the editor open; closed with Cancel")
                        tap(node(TAG_EDITOR_CANCEL) ?: throw Skip("the editor did not close"))
                        if (!awaitGone(setOf(TAG_EDITOR), CLOSE_TIMEOUT_MS)) throw Skip("the editor did not close")
                    }
                }
            }
            DATE_SCRUB -> {
                need(mediaCount, MIN_FLING_ITEMS)
                val grid = picturesAtTheTop(act) { awaitQuiet(rec, SETTLE_MS, 5_000L) }
                measure(rec) {
                    for ((from, to) in listOf(0f to .6f, .6f to .1f)) {
                        // The sphere at the edge shows while the grid moves.
                        swipe(grid, from = .5f, to = if (from == 0f) .4f else .45f, vertical = true, durationMs = 200L, holdMs = HOLD_MS)
                        if (awaitNode(TAG_DATE_ACTIVE, 2_000L) == null) throw Skip("no date scrubber at the edge of the grid")
                        val sphere = node(TAG_DATE_SPHERE) ?: throw Skip("no date scrubber at the edge of the grid")
                        val at = sphere.bounds.center
                        made(MoveKind.SWIPE, if (from == 0f) "dates down" else "dates up")
                        move(sphere.root, listOf(at to Offset(at.x, at.y + (to - from) * grid.bounds.height)), 900L, HOLD_MS)
                        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    }
                }
            }
            SEARCH -> {
                openTab(act, TAG_NAV_SEARCH, SEARCH_FIELDS) ?: throw Skip("Search did not open")
                awaitQuiet(rec, SETTLE_MS, 5_000L)
                try {
                    measure(rec) {
                        for (n in 1..SEARCH_WORDS.length) {
                            val field = nodeOf(SEARCH_FIELDS) ?: throw Skip("the search field left after ${n - 1} letters")
                            made(MoveKind.LETTER)
                            if (!field.type(SEARCH_WORDS.take(n))) throw Skip("the search field takes no text")
                            awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                        }
                    }
                } finally {
                    nodeOf(SEARCH_FIELDS)?.type("")
                    // Search lies over Pictures: left open, it would take the next journey's touches.
                    repeat(3) {
                        if (nodeOf(SEARCH_FIELDS) == null) return@repeat
                        back(act)
                        awaitGone(SEARCH_FIELDS, CLOSE_TIMEOUT_MS)
                    }
                }
            }
            ALBUMS -> {
                val row = collectionsCategory(act, "albums") { awaitQuiet(rec, SETTLE_MS, 5_000L) }
                measure(rec) {
                    tap(row, "Albums")
                    val list = awaitNode(TAG_ALBUMS, SETTLE_TIMEOUT_MS) ?: throw Skip("Albums did not open")
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    upAndDown(rec, list)
                    tap(albumCard(), "an album")
                    if (!awaitGone(setOf(TAG_ALBUM_CARD), SETTLE_TIMEOUT_MS)) throw Skip("the first album did not open")
                    val grid = awaitNode(GRID_TAGS, SETTLE_TIMEOUT_MS) ?: throw Skip("the first album shows no photo grid")
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    upAndDown(rec, grid)
                }
            }
            PAGES -> {
                showPictures(act)
                val stats = measure(rec) {
                    val list = openTab(act, TAG_NAV_ALBUMS, COLLECTIONS_LISTS) ?: throw Skip("Collections did not open")
                    awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                    val left = PAGES_OF_COLLECTIONS.toMutableList()
                    while (left.isNotEmpty()) {
                        val next = left.firstNotNullOfOrNull { place -> rowOnScreen(list, place.second)?.let { place to it } }
                        if (next == null) {
                            val at = scrolledCollections()
                            swipe(list, from = .7f, to = .4f, vertical = true, durationMs = 300L)
                            awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                            if (scrolledCollections() == at) break
                            continue
                        }
                        val (place, row) = next
                        val name = place.first
                        left -= place
                        tap(row, name)
                        // Without a page over Collections, Back would leave it, and the next one Atlas.
                        if (!awaitGone(COLLECTIONS_LISTS, SETTLE_TIMEOUT_MS)) { addNote("$name did not open"); continue }
                        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                        back(act, "from $name")
                        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                        // While the speed test runs, Settings opens on the page of the test, and Back goes through
                        // the pages above it. Never where the nav pill shows: Back from Pictures leaves Atlas.
                        var more = 0
                        while (more < PAGES_OVER_THE_TEST && nodeOf(COLLECTIONS_LISTS) == null && node(TAG_NAV_PILL) == null) {
                            back(act)
                            more++
                            awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
                        }
                        if (more > 0) addNote("$name took ${more + 1} Backs to leave")
                        awaitNode(COLLECTIONS_LISTS, SETTLE_TIMEOUT_MS) ?: throw Skip("Back from $name did not show Collections")
                    }
                    if (left.isNotEmpty()) addNote("not in Collections: " + left.joinToString(", ") { it.first })
                }
                addNote("page shown and still after: " + journeyAnswers.filter { it.what != null }.joinToString(", ") {
                    (if (it.kind == MoveKind.BACK) "Back " else "") + it.what + " " +
                        (it.stillMs?.let { ms -> String.format(java.util.Locale.US, "%.0f ms", ms) } ?: "not seen")
                })
                stats
            }
            else -> throw Skip("unknown journey $id")
        }

    /** Time from the category tap through restoration. Only the home tag means content is ready. */
    internal suspend fun openPeople(
        tapCategory: suspend () -> Unit,
        tags: () -> List<String> = { nodes().map { it.tag } },
        clockMs: () -> Long = { SystemClock.elapsedRealtime() },
        sleep: suspend (Long) -> Unit = { delay(it) }
    ): String {
        val start = clockMs()
        tapCategory()
        while (true) {
            val shown = tags()
            val elapsed = clockMs() - start
            if (TAG_PEOPLE_HOME in shown) return "People shown after $elapsed ms"
            if (elapsed >= PEOPLE_HOME_TIMEOUT_MS) {
                throw Skip("People did not open (no $TAG_PEOPLE_HOME) after $elapsed ms " +
                    "(restoring=${TAG_PEOPLE_RESTORING in shown})")
            }
            sleep(minOf(POLL_MS, PEOPLE_HOME_TIMEOUT_MS - elapsed))
        }
    }

    private fun need(have: Int, needs: Int) {
        if (have < needs) throw Skip("too few photos ($have, needs $needs)")
    }

    private suspend fun measure(rec: FrameRecorder, gesture: suspend () -> Unit): FrameStats {
        // Start from a still screen: thumbnails that are still loading would count otherwise.
        awaitQuiet(rec, SETTLE_MS, 5_000L)
        val thumbnails = ThumbnailPipeline.stats.snapshot()
        val sharp = SharpThumbnails.stats.snapshot()
        rec.begin()
        moves.clear()
        gesture()
        // Flings and settles are part of the journey: done when no frame has been drawn for SETTLE_MS.
        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
        val (totals, deadlines) = rec.end()
        val answers = MoveAnswers.of(moves, rec.taken, rec.endedNs)
        if (journeyAnswers.isEmpty()) journeyAnswers = answers
        for (note in listOfNotNull(MoveAnswers.describe(answers), thumbnailNote(thumbnails), sharpNote(sharp)))
            rec.lastDetail = listOfNotNull(rec.lastDetail, note).joinToString(" · ")
        return FrameStats.of(totals, deadlines) ?: throw Skip("no frames drawn")
    }

    /** Each throw flings and settles before the next, so the inertial scroll is measured. */
    private suspend fun flingBothWays(rec: FrameRecorder, grid: Node) {
        repeat(3) {
            swipe(grid, from = .8f, to = .2f, vertical = true, durationMs = 120L)
            awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
        }
        repeat(3) {
            swipe(grid, from = .2f, to = .8f, vertical = true, durationMs = 120L)
            awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
        }
    }

    /**
     * The same fling once the library refresh and the store sizing have settled, as its own
     * line beside the first; the reason when it cannot be had. Never replaces the first result.
     */
    private suspend fun repeatAfterSettling(act: Activity, rec: FrameRecorder, grid: Node): String {
        val until = SystemClock.uptimeMillis() + SETTLE_WORK_TIMEOUT_MS
        fun settled() = WorkOverlap.shared.idle() &&
            (!ThumbnailPipeline.autoWarm || !MicroThumbnails.active || (MicroThumbnails.store?.bytesUsed ?: 0L) >= 0L)
        while (!settled() && SystemClock.uptimeMillis() < until) delay(POLL_MS)
        if (!settled()) {
            val open = if (WorkOverlap.shared.idle()) "thumbnail store size still not read" else "startup work still running"
            return "settled repeat unavailable: $open after ${SETTLE_WORK_TIMEOUT_MS / 1000} s"
        }
        return try {
            notOnScreen(activity())?.let { throw Skip(it) }
            if (activity() !== act) throw Skip("activity changed")
            val repeatGrid = if (grid.scrolled == 0f) picturesAtTheTop(act) {
                awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
            } else showPictures(act)
            if (repeatGrid.tag != grid.tag || repeatGrid.bounds.size != grid.bounds.size ||
                repeatGrid.scrolled != grid.scrolled) throw Skip("Pictures grid or scroll position changed")
            val stats = measure(rec) { flingBothWays(rec, repeatGrid) }
            val label = if (rec.workDuringCapture) "settled repeat unavailable: startup work restarted; repeat"
                else "settled repeat"
            listOfNotNull("$label: ${FrameStats.line(stats)}", "startup work: ${rec.overlap}",
                rec.lastDetail).joinToString("; ")
        } catch (skip: Skip) {
            rec.recording.abort()
            "settled repeat unavailable: ${skip.message}"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
            // The first fling stays the result; the whole record of why the repeat failed goes with it.
            rec.recording.abort()
            "settled repeat failed: ${e.stackTraceToString()}"
        }
    }

    /** What the grid's small thumbnails did in this journey, and how full their store is; null when it showed none. */
    private fun thumbnailNote(before: LongArray): String? {
        val stats = ThumbnailPipeline.stats
        if (stats.snapshot().contentEquals(before)) return null
        val store = MicroThumbnails.store ?: return stats.describeSince(before)
        val used = if (store.bytesUsed < 0L) "size not read yet" else "${store.bytesUsed / 1_000_000} MB"
        val files = store.copies?.let { " in $it files" } ?: ""
        return "${stats.describeSince(before)}; store $used$files, room for ${store.room() / 1_000_000} MB"
    }

    /** The same for the sharp pictures (#1229): from a copy or from the photo, and how long each took. */
    private fun sharpNote(before: LongArray): String? {
        val stats = SharpThumbnails.stats
        if (stats.snapshot().contentEquals(before)) return null
        val store = SharpThumbnails.store ?: return stats.describeSince(before)
        // Its size is read with the first copy a process makes.
        val used = store.files.bytesUsed.let { if (it < 0L) "size not read yet" else "${it / 1_000_000} MB" }
        return "${stats.describeSince(before)}; store $used of ${store.budgetBytes / 1_000_000} MB"
    }

    private suspend fun awaitQuiet(rec: FrameRecorder, quietMs: Long, timeoutMs: Long) {
        val until = SystemClock.uptimeMillis() + timeoutMs
        // Also after the last touch: a list that is too short to move draws nothing for it.
        while (!(rec.quietFor(quietMs) && SystemClock.uptimeMillis() - touchedAt >= quietMs) &&
            SystemClock.uptimeMillis() < until) delay(POLL_MS)
    }

    // ---- Screens -------------------------------------------------------------------------------

    /** Pictures with its grid on screen, from wherever the app is (Settings, the viewer). */
    internal suspend fun showPictures(act: Activity): Node {
        // #2237: Pictures and its nav pill are mounted under a settled photo, for the way back,
        // and the screen tree still lists them there. Close the photo first: a tap on the pill
        // would land on the viewer's own controls.
        closeViewer(act)
        // HABIT-1 (#1825): tapping Pictures while it is showing now scrolls the
        // grid back to the top with an animation, and a tile tapped while that
        // scroll runs only stops it (the viewer never opens). Already on the
        // grid: use it as it is, as every journey did before HABIT-1.
        picturesGrid()?.let { grid ->
            closePicturesAtlas()
            return grid
        }
        repeat(6) {
            val nav = node(TAG_NAV_PHOTOS)
            if (nav != null) {
                tap(nav)
                val until = SystemClock.uptimeMillis() + 3_000L
                while (picturesGrid() == null && SystemClock.uptimeMillis() < until) delay(POLL_MS)
                picturesGrid()?.let { grid ->
                    closePicturesAtlas()
                    return grid
                }
            } else {
                picturesGrid()?.let { return it }
                back(act)
                delay(400L)
            }
        }
        throw Skip("Pictures grid not reached")
    }

    /**
     * The grid of Pictures itself. An album and a person's page show the same kind of grid, but there the nav pill
     * lights Collections: a step that left one open would otherwise let every later step run inside it.
     */
    private fun picturesGrid(): Node? =
        if (node(TAG_PAGER) == null && node(TAG_NAV_PHOTOS)?.selected != false) nodeOf(GRID_TAGS) else null

    /**
     * EDITORIAL-0B (#2044): with the taller headline a short library reaches the
     * grid's top during the fling journey, and a pull at the top opens the
     * Pictures atlas (the designed gesture). Its month panel covers the first
     * tiles, so the next journey's tap would open a month, not the viewer.
     */
    private suspend fun closePicturesAtlas() {
        val close = node("pictures-atlas-close") ?: return
        tap(close)
        awaitGone(setOf("pictures-atlas-months"), 3_000L)
    }

    /**
     * SPEED-TEST-4 (#2156): Collections on screen and the named category row
     * (`people`, `stories`) visible above the floating nav pill, scrolling the
     * list like a finger when it is further down. Collections is opened from
     * Pictures, so a journey starts from the same place every run. The albums above the rows
     * load after Collections is shown and push them down, so a row is looked up after [quiet].
     */
    internal suspend fun collectionsCategory(act: Activity, name: String, quiet: suspend () -> Unit): Node {
        val list = openTab(act, TAG_NAV_ALBUMS, COLLECTIONS_LISTS)
            ?: throw Skip("Collections did not open ($TAG_NAV_ALBUMS tapped $TAB_TAPS times)")
        return rowInCollections(list, "$CATEGORY_PREFIX$name", quiet) ?: throw Skip("Collections row $name not reached")
    }

    /** The page behind a button of the nav pill, from Pictures; null when it did not open. */
    private suspend fun openTab(act: Activity, tag: String, shown: Set<String>): Node? {
        val grid = showPictures(act)
        // Never Back from here: on Pictures, Back leaves Atlas (CI run 51067257857 lost the
        // activity that way when the first tap on Collections did not land).
        for (attempt in 0 until TAB_TAPS) {
            val button = node(tag)?.takeIf { it.bounds.width > 0f && it.bounds.height > 0f }
            if (button == null) {
                // The nav pill hides while the grid scrolls down; a small pull shows it again.
                swipe(grid, from = .45f, to = .55f, vertical = true, durationMs = 200L)
                delay(400L)
                continue
            }
            tap(button)
            awaitNode(shown, 5_000L)?.let { return it }
        }
        return null
    }

    /** Scrolls [list] down until the row stands above the nav pill; null when it has none. */
    private suspend fun rowInCollections(list: Node, tag: String, quiet: suspend () -> Unit): Node? {
        repeat(ROW_SCROLLS) {
            quiet()
            rowOnScreen(list, tag)?.let { return it }
            swipe(list, from = .7f, to = .4f, vertical = true, durationMs = 300L)
        }
        return null
    }

    /** The page that holds the list does not scroll itself. */
    private fun scrolledCollections() = nodes().filter { it.tag in COLLECTIONS_LISTS }.firstNotNullOfOrNull { it.scrolled }

    private fun rowOnScreen(list: Node, tag: String): Node? {
        val pillTop = node(TAG_NAV_PILL)?.bounds?.top ?: Float.MAX_VALUE
        return node(tag)?.takeIf { it.bounds.height > 0f && it.bounds.bottom <= minOf(pillTop, list.bounds.bottom) }
    }

    /** The first album of Albums, open on its photos. */
    private suspend fun openAlbum(act: Activity, rec: FrameRecorder) {
        tap(collectionsCategory(act, "albums") { awaitQuiet(rec, SETTLE_MS, 5_000L) })
        awaitNode(TAG_ALBUMS, SETTLE_TIMEOUT_MS) ?: throw Skip("Albums did not open")
        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
        tap(albumCard())
        if (!awaitGone(setOf(TAG_ALBUM_CARD), SETTLE_TIMEOUT_MS)) throw Skip("the first album did not open")
        awaitNode(GRID_TAGS, SETTLE_TIMEOUT_MS) ?: throw Skip("the first album shows no photo grid")
        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
    }

    private suspend fun albumCard(): Node = awaitNode(TAG_ALBUM_CARD, 5_000L)?.let {
        nodes().filter { it.tag == TAG_ALBUM_CARD && it.bounds.width > 0f && it.bounds.height > 0f }
            .minWithOrNull(compareBy({ it.bounds.top }, { it.bounds.left }))
    } ?: throw Skip("no album in Albums")

    private suspend fun upAndDown(rec: FrameRecorder, list: Node) {
        for ((from, to) in listOf(.8f to .2f, .8f to .2f, .2f to .8f, .2f to .8f)) {
            swipe(list, from, to, vertical = true, durationMs = 120L)
            awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
        }
    }

    /**
     * The first photo of Pictures, for a journey that opens it (#2316). A video opens without details and
     * with its own bar in place of the filmstrip, and the photo after it then shows its details, which take
     * the swipes: "swipe to the next 10 photos" reported 47 frames of standing still instead of 400. So
     * videos are passed over, by scrolling when they fill the screen: the pinch journey leaves Pictures
     * with one item per row.
     */
    internal suspend fun firstTile(act: Activity, mediaCount: Int, quiet: suspend () -> Unit): Node {
        closeViewer(act)
        var grid = picturesAtTheTop(act, quiet)
        val videos = HashSet<String>()
        for (scroll in 0..TO_PHOTO_SCROLLS) {
            val tiles = tilesOf(grid)
            val photo = tiles.firstOrNull { !it.isVideoTile && it.canBeTapped(grid) }
            tiles.takeWhile { it !== photo }.filter { it.isVideoTile }.mapTo(videos) { it.tag }
            // Enough items must follow the photo to swipe to.
            if (videos.size > mediaCount - 1 - VIEWER_SWIPES) break
            if (photo != null) return photo
            swipe(grid, from = .65f, to = .35f, vertical = true, durationMs = 400L, holdMs = HOLD_MS)
            quiet()
            grid = nodeOf(GRID_TAGS) ?: grid
        }
        return tilesOf(picturesAtTheTop(act, quiet)).firstOrNull() ?: throw Skip("no photo tile on screen")
    }

    /** Its middle inside the grid and above the nav pill, where the tap lands on it. */
    private fun Node.canBeTapped(grid: Node): Boolean {
        val end = minOf(grid.bounds.bottom, node(TAG_NAV_PILL)?.bounds?.takeIf { it.height > 0f }?.top ?: Float.MAX_VALUE)
        return middleY in grid.bounds.top..end
    }

    /** The first photo of the grid as it stands, in an album too. */
    private fun photoTile(): Node? = tappableTile { !it.isVideoTile }

    private fun tappableTile(wanted: (Node) -> Boolean): Node? = nodeOf(GRID_TAGS)?.let { grid ->
        tilesOf(grid).firstOrNull { wanted(it) && it.canBeTapped(grid) }
    }

    private suspend fun firstVideoTile(act: Activity, quiet: suspend () -> Unit): Node {
        closeViewer(act)
        var grid = picturesAtTheTop(act, quiet)
        repeat(TO_PHOTO_SCROLLS) {
            tilesOf(grid).firstOrNull { it.isVideoTile && it.canBeTapped(grid) }?.let { return it }
            swipe(grid, from = .8f, to = .2f, vertical = true, durationMs = 400L, holdMs = HOLD_MS)
            quiet()
            grid = nodeOf(GRID_TAGS) ?: grid
        }
        throw Skip("no video in the first $TO_PHOTO_SCROLLS screens of Pictures")
    }

    /** The tiles on screen in reading order. */
    private fun tilesOf(grid: Node): List<Node> {
        val g = grid.bounds
        return nodes().filter {
            it.tag.startsWith(TILE_PREFIXES) && it.bounds.width > 0f && it.bounds.height > 0f &&
                it.bounds.left >= g.left && it.bounds.top >= g.top &&
                it.bounds.right <= g.right && it.bounds.bottom <= g.bottom
        }.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
    }

    /** Scrolled there as a person does it: a tap on Pictures while it is showing (HABIT-1). */
    private suspend fun picturesAtTheTop(act: Activity, quiet: suspend () -> Unit): Node {
        var grid = showPictures(act)
        quiet()
        repeat(TO_TOP_TRIES) {
            grid = showPictures(act)
            if ((grid.scrolled ?: 0f) == 0f) return grid
            node(TAG_NAV_PHOTOS)?.takeIf { it.bounds.width > 0f && it.bounds.height > 0f }?.let { tap(it) }
            quiet()
        }
        grid = showPictures(act)
        // The numbers still count, but they began somewhere else than in every other run.
        if ((grid.scrolled ?: 0f) != 0f) addNote("began where the grid stood, not at the top of Pictures " +
            "(grid still scrolled by ${grid.scrolled} after $TO_TOP_TRIES tries to reach the top)")
        return grid
    }

    private fun addNote(note: String) {
        journeyNote = listOfNotNull(journeyNote, note).joinToString("; ")
    }

    /**
     * The viewer freshly opened on the first photo of Pictures, as each FEEL-1
     * viewer journey starts (its chrome and filmstrip shown, details closed).
     */
    private suspend fun openViewer(act: Activity, rec: FrameRecorder, mediaCount: Int): Node {
        tap(firstTile(act, mediaCount) { awaitQuiet(rec, SETTLE_MS, 5_000L) })
        val pager = awaitNode(TAG_PAGER, 5_000L) ?: throw Skip("viewer did not open")
        // Ready like Feel1FrameBudgetTest's openFirstPhoto: counter and filmstrip shown, opening settled.
        awaitNode(TAG_COUNTER, 5_000L) ?: throw Skip("viewer chrome not shown")
        // #142: a photo opens with its details; these journeys measure it full screen.
        if (node(TAG_DETAILS_HANDLE) != null) hideDetails { awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS) }
        awaitNode(TAG_FILMSTRIP, 5_000L)
        awaitQuiet(rec, SETTLE_MS, SETTLE_TIMEOUT_MS)
        return pager
    }

    /**
     * Taps the details' handle where it rests: the sheet's top follows the photo's shape, which
     * a photo that is still opening may not know yet, so the handle is looked up after [quiet].
     */
    internal suspend fun hideDetails(quiet: suspend () -> Unit) {
        val open = setOf(TAG_DETAILS, TAG_DETAILS_DRAG)
        val taps = ArrayList<Rect>()
        repeat(HIDE_DETAILS_TAPS) {
            quiet()
            if (nodeOf(open) == null) return
            val handle = node(TAG_DETAILS_HANDLE) ?: throw Skip("details show no $TAG_DETAILS_HANDLE")
            taps += handle.bounds
            tap(handle)
            if (awaitGone(open, CLOSE_TIMEOUT_MS)) return
        }
        throw Skip("details did not close (tapped $TAG_DETAILS_HANDLE at ${taps.joinToString()}; " +
            "it is now at ${node(TAG_DETAILS_HANDLE)?.bounds})")
    }

    /** Back until neither the viewer nor its details are on screen. */
    private suspend fun closeViewer(act: Activity) {
        val details = setOf(TAG_DETAILS, TAG_DETAILS_DRAG)
        repeat(4) {
            val top = if (nodeOf(details) != null) details else setOf(TAG_PAGER)
            if (nodeOf(top) == null) return
            back(act)
            // One Back per layer: a second one while the photo is still closing would leave Atlas.
            awaitGone(top, CLOSE_TIMEOUT_MS)
        }
    }

    /** One Back, as a person goes back to the page a photo was opened from. */
    private suspend fun leavePhoto(act: Activity, what: String?) {
        back(act, what)
        if (awaitGone(setOf(TAG_PAGER), CLOSE_TIMEOUT_MS)) return
        addNote("one Back left the photo open")
        closeViewer(act)
    }

    /** "12" of "12 of 90", once the viewer says it. */
    private suspend fun awaitPhotoNumber(): Int? =
        awaitNode(TAG_COUNTER, 2_000L)?.text?.substringBefore(" of ")?.toIntOrNull()

    private fun leftOut(act: Activity) = (act as? MainActivity)?.moves?.leftOut ?: 0

    private fun leftOutSince(act: Activity, before: Int) = (leftOut(act) - before).let {
        if (it == 0) "" else "; $it made while the screen stood still were left out"
    }

    private suspend fun returnToSettings(act: Activity): String {
        closeViewer(act)
        val more = awaitNode(TAG_HEADER_MORE, 2_000L) ?: return "could not reopen Settings: $TAG_HEADER_MORE not found"
        tap(more)
        val item = awaitNode(TAG_SETTINGS_ITEM, 2_000L) ?: return "could not reopen Settings: $TAG_SETTINGS_ITEM not found"
        tap(item)
        return "Settings reopened"
    }

    // ---- Semantics (the screens' test tags) ----------------------------------------------------

    internal class Node(val root: View, val tag: String, val bounds: Rect, private val semantics: SemanticsNode) {
        /** The middle of the whole node, which [bounds] cuts off where it leaves the screen. */
        val middleY get() = semantics.positionInWindow.y + semantics.size.height / 2f

        val text: String? get() = semantics.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }

        /** Puts [words] in a text field; false when it takes none. */
        fun type(words: String): Boolean =
            semantics.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(words)) ?: false

        /** How far a list or grid is scrolled down: 0 at its top, null for a node that does not scroll. */
        val scrolled: Float? = semantics.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke()

        /** Whether a place in the nav pill is the current one; null for a node that cannot be. */
        val selected: Boolean? get() = semantics.config.getOrNull(SemanticsProperties.Selected)

        /** TalkBack reads "Video" on a video's tile: on its mark (VideoTileMark), or on a small tile itself. */
        val isVideoTile by lazy(LazyThreadSafetyMode.NONE) {
            (semantics.children + semantics).any {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Video") == true
            }
        }
    }

    /** Every tagged node in every Atlas window (menus are their own windows). Main thread. */
    private fun nodes(): List<Node> {
        val out = ArrayList<Node>()
        fun collect(v: View) {
            if (!v.isShown) return
            if (v is ViewRootForTest) {
                for (n in v.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)) {
                    // A list composes its next row before it shows it. Such a tile says it stands at the top
                    // of the grid, and a tap there opened the video on that place (#2316).
                    if (!n.layoutInfo.isPlaced) continue
                    val tag = n.config.getOrNull(SemanticsProperties.TestTag) ?: continue
                    // Zero-size nodes count too: the viewer's photo counter is a 0 dp marker.
                    out += Node(v.view.rootView, tag, n.boundsInWindow, n)
                }
                return
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
        }
        WindowInspector.getGlobalWindowViews().forEach(::collect)
        return out
    }

    /** The largest node with the tag: a laid-out screen beats a zero-size copy of the same tag. */
    private fun node(tag: String) = nodeOf(setOf(tag))
    private fun nodeOf(tags: Set<String>) =
        nodes().filter { it.tag in tags }.maxByOrNull { it.bounds.width * it.bounds.height }

    internal suspend fun awaitNode(tag: String, timeoutMs: Long) = awaitNode(setOf(tag), timeoutMs)

    private suspend fun awaitNode(tags: Set<String>, timeoutMs: Long): Node? {
        val until = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            nodeOf(tags)?.let { return it }
            if (SystemClock.uptimeMillis() >= until) return null
            delay(POLL_MS)
        }
    }

    private suspend fun awaitGone(tags: Set<String>, timeoutMs: Long): Boolean {
        val until = SystemClock.uptimeMillis() + timeoutMs
        while (nodeOf(tags) != null) {
            if (SystemClock.uptimeMillis() >= until) return false
            delay(POLL_MS)
        }
        return true
    }

    // ---- Touch ---------------------------------------------------------------------------------

    private suspend fun tap(n: Node, what: String? = null) {
        touch(n, what)
        delay(250L)
    }

    /** A tap asks for something when the finger leaves the screen, also when Atlas sees that later. */
    private suspend fun touch(n: Node, what: String? = null, forMs: Long = 60L) {
        val at = n.bounds.center
        val down = SystemClock.uptimeMillis()
        val upNs = System.nanoTime() + forMs * 1_000_000L
        send(n.root, down, MotionEvent.ACTION_DOWN, listOf(at))
        delay(forMs)
        send(n.root, down, MotionEvent.ACTION_UP, listOf(at))
        made(MoveKind.TAP, what, upNs)
    }

    private suspend fun doubleTap(n: Node, what: String) {
        touch(n, forMs = 40L)
        // One move to the person who makes it.
        moves.removeLastOrNull()
        delay(80L)
        touch(n, what, forMs = 40L)
    }

    private fun back(act: Activity, what: String? = null) {
        touchedAt = SystemClock.uptimeMillis()
        made(MoveKind.BACK, what)
        (act as ComponentActivity).onBackPressedDispatcher.onBackPressed()
    }

    /** One finger that starts [atMs] after the first; for [back] a swipe that Android takes over from the edge. */
    private class Stroke(
        val atMs: Long, val durationMs: Long, val from: Offset, val to: Offset, val back: ComponentActivity? = null
    )

    /**
     * Fingers that do not wait for the screen: every touch comes at its own time and waits in the main
     * thread's queue while that is held, as Android's own do. What stands on the screen after it shows
     * whether moves made in a hold pile up (#2688).
     */
    private suspend fun strokes(root: View, strokes: List<Stroke>) {
        val main = Handler.createAsync(Looper.getMainLooper())
        val startMs = SystemClock.uptimeMillis() + 50L
        val startNs = System.nanoTime() + 50L * 1_000_000L
        var failure: Throwable? = null
        val touches = strokes.flatMap { s ->
            val down = startMs + s.atMs
            val steps = maxOf(1, (s.durationMs / EVENT_MS).toInt())
            made(if (s.back != null) MoveKind.BACK else MoveKind.SWIPE,
                atNs = startNs + (s.atMs + if (s.back != null) s.durationMs else 0L) * 1_000_000L)
            fun at(step: Int) = s.from + (s.to - s.from) * (step.toFloat() / steps)
            fun touch(action: Int, step: Int): Pair<Long, () -> Unit> = (down + s.durationMs * step / steps).let { due ->
                due to { send(root, down, action, listOf(at(step)), due) }
            }
            // Android takes the finger away from Atlas as soon as it sees the swipe back.
            val own = if (s.back != null) steps / 4 else steps
            listOf(touch(MotionEvent.ACTION_DOWN, 0)) + (1..own).map { touch(MotionEvent.ACTION_MOVE, it) } +
                touch(if (s.back != null) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, own) +
                listOfNotNull(s.back?.let { activity ->
                    down + s.durationMs to { activity.onBackPressedDispatcher.onBackPressed() }
                })
        }.sortedBy { it.first }
        withContext(Dispatchers.Default) {
            for ((due, touch) in touches) {
                val wait = due - SystemClock.uptimeMillis()
                if (wait > 0) delay(wait)
                // An error here is the journey's, not the end of Atlas.
                main.post { if (failure == null) try { touch() } catch (e: Throwable) { failure = e } }
            }
        }
        kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont -> main.post { cont.resumeWith(Result.success(Unit)) } }
        failure?.let { throw it }
    }

    /**
     * One finger from [from] to [to] (fractions of the node) along its width or height, [across] the other.
     * Resting there for [holdMs] before it lifts, it moves the grid without a fling. Without that rest a
     * phone that stutters sends the last part of the swipe at once, and the grid flies on for seconds.
     */
    private suspend fun swipe(
        n: Node, from: Float, to: Float, vertical: Boolean, durationMs: Long, across: Float = .5f, holdMs: Long = 0L
    ) {
        val b = n.bounds
        fun at(f: Float) = if (vertical) Offset(b.left + b.width * across, b.top + b.height * f)
            else Offset(b.left + b.width * f, b.top + b.height * across)
        made(MoveKind.SWIPE)
        move(n.root, listOf(at(from) to at(to)), durationMs, holdMs)
    }

    /** Two fingers on the node's middle row: together ([inward]) or apart. */
    private suspend fun pinch(n: Node, inward: Boolean) {
        val mid = n.bounds.center
        val reach = n.bounds.width * .4f
        val near = 40f
        val (a, b) = if (inward) reach to near else near to reach
        made(MoveKind.PINCH)
        move(n.root, listOf(
            Offset(mid.x - a, mid.y) to Offset(mid.x - b, mid.y),
            Offset(mid.x + a, mid.y) to Offset(mid.x + b, mid.y)
        ), 400L)
    }

    /** Pointers move in a straight line over [durationMs], one event every [EVENT_MS], in real time. */
    private suspend fun move(root: View, paths: List<Pair<Offset, Offset>>, durationMs: Long, holdMs: Long = 0L) {
        val down = SystemClock.uptimeMillis()
        val starts = paths.map { it.first }
        send(root, down, MotionEvent.ACTION_DOWN, starts.take(1))
        if (paths.size > 1) send(root, down, pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), starts)
        val steps = maxOf(1, (durationMs / EVENT_MS).toInt())
        var last = starts
        for (i in 1..steps) {
            val wake = down + durationMs * i / steps
            val wait = wake - SystemClock.uptimeMillis()
            if (wait > 0) delay(wait)
            val t = i.toFloat() / steps
            last = paths.map { (a, b) -> Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t) }
            send(root, down, MotionEvent.ACTION_MOVE, last)
        }
        if (holdMs > 0) {
            delay(holdMs)
            send(root, down, MotionEvent.ACTION_MOVE, last)
        }
        if (paths.size > 1) send(root, down, pointerAction(MotionEvent.ACTION_POINTER_UP, 1), last)
        send(root, down, MotionEvent.ACTION_UP, last.take(1))
    }

    private fun pointerAction(action: Int, index: Int) = action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    private fun send(
        root: View, downTime: Long, action: Int, points: List<Offset>, atMs: Long = SystemClock.uptimeMillis()
    ) {
        val props = Array(points.size) {
            MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }
        val coords = Array(points.size) {
            MotionEvent.PointerCoords().apply { x = points[it].x; y = points[it].y; pressure = 1f; size = 1f }
        }
        val event = MotionEvent.obtain(downTime, atMs, action, points.size, props, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        touchedAt = SystemClock.uptimeMillis()
        try {
            root.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    // ---- Frames --------------------------------------------------------------------------------

    /** Per-recorder trace state shared by successive journeys on the same activity. */
    internal class JourneyRecording(private val watch: MainThreadWatch? = MainThreadWatch.ofMainThread()) {
        private var measuring = false
        /** The grid's named parts report their wall time here while a journey records; put back at [end]. */
        private var previousGridSink: ((String, Long) -> Unit)? = null

        inline fun run(journey: () -> Outcome): Outcome = try {
            journey()
        } catch (e: CancellationException) {
            throw e
        } catch (skip: Skip) {
            abort()
            Outcome(skipped = skip.message)
        } catch (e: Throwable) {
            if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
            abort()
            // Whole record: class, message and trace.
            Outcome(failed = e.stackTraceToString())
        }

        /** What held the main thread in the journey that ended last (#2606). */
        var holds: List<MainThreadWatch.Hold> = emptyList()
            private set

        fun begin() {
            AppTraceSpans.start()
            holds = emptyList()
            watch?.start()
            val previous = GridFramePath.sink
            previousGridSink = previous
            measuring = true
            val main = Looper.getMainLooper()?.thread
            GridFramePath.sink = { part, wall ->
                val endNs = System.nanoTime()
                // #2323: work beside a janky frame is not work in it; say where it ran.
                val name = if (main == null || Thread.currentThread() === main) part else "$part (worker)"
                AppTraceSpans.record(name, endNs - wall, endNs)
                previous?.invoke(part, wall)
            }
        }

        fun end(): Pair<List<AppTraceSpans.Span>, Int> {
            measuring = false
            GridFramePath.sink = previousGridSink
            previousGridSink = null
            holds = watch?.stop().orEmpty()
            return AppTraceSpans.stop()
        }

        fun abort() {
            if (measuring) end()
        }
    }

    /** The pictures a window shows; a JVM test, where Android measures none, has its own. */
    internal interface FrameFeed {
        /** [frame] is called on [handler] for every frame; its sample is null where the times say nothing. */
        fun start(handler: Handler, frame: (FrameSample?) -> Unit)
        fun stop()
    }

    /** FrameMetrics of the Activity window. */
    internal class WindowFrames(act: Activity) : FrameFeed {
        private val window: Window = act.window
        private val fallbackDeadlineMs: Double = run {
            val hz = refreshHz(act)
            if (hz != null && hz > 1f) 1000.0 / hz else FrameStats.FALLBACK_DEADLINE_MS
        }
        private var listener: Window.OnFrameMetricsAvailableListener? = null

        override fun start(handler: Handler, frame: (FrameSample?) -> Unit) {
            val own = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                // The first frame after a window change includes layout of the whole tree.
                frame(if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) null else sample(metrics))
            }
            listener = own
            window.addOnFrameMetricsAvailableListener(own, handler)
        }

        override fun stop() {
            listener?.let { runCatching { window.removeOnFrameMetricsAvailableListener(it) } }
            listener = null
        }

        private fun sample(m: FrameMetrics) = FrameSample(
            vsyncNs = m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
            totalMs = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000.0,
            deadlineMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                m.getMetric(FrameMetrics.DEADLINE) / 1_000_000.0 else fallbackDeadlineMs,
            stagesMs = stages(m), hdr = window.colorMode == ActivityInfo.COLOR_MODE_HDR)

        /** FrameMetrics stages in [FrameAttribution.STAGES] order, in ms. */
        private fun stages(m: FrameMetrics): DoubleArray {
            fun ms(id: Int) = m.getMetric(id) / 1_000_000.0
            val gpu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ms(FrameMetrics.GPU_DURATION) else 0.0
            return doubleArrayOf(ms(FrameMetrics.INPUT_HANDLING_DURATION), ms(FrameMetrics.ANIMATION_DURATION),
                ms(FrameMetrics.LAYOUT_MEASURE_DURATION), ms(FrameMetrics.DRAW_DURATION),
                ms(FrameMetrics.SYNC_DURATION), ms(FrameMetrics.COMMAND_ISSUE_DURATION),
                ms(FrameMetrics.SWAP_BUFFERS_DURATION), gpu, ms(FrameMetrics.UNKNOWN_DELAY_DURATION))
        }
    }

    /**
     * The frames of [feed], on a thread of their own. Always notes when
     * a frame was drawn (for the settle waits); keeps frame times only between
     * [begin] and [end].
     */
    private class FrameRecorder(private val act: Activity, private val feed: FrameFeed) {
        private val thread = HandlerThread("atlas-speed-test-frames")
        private lateinit var handler: Handler
        /** Every reported frame since [begin], by its intended vsync; touched only on [thread]. */
        private val samples = ArrayList<FrameSample>()
        @Volatile private var lastFrameAt = 0L
        @Volatile private var beginNs = Long.MAX_VALUE
        val recording = JourneyRecording()
        private lateinit var workAtBegin: WorkOverlap.Snapshot
        private var gcAtBegin: BlockingGc? = null
        private var threadsAtBegin: FrameThreads? = null
        var overlap = ""
            private set
        var workDuringCapture = false
            private set

        /** The frames of the journey that ended last, and when it ended. */
        var taken: List<FrameSample> = emptyList()
            private set
        var endedNs = 0L
            private set

        /** SPEED-TEST-4 (#2156): cadence and janky-stage split of the last [end]. */
        @Volatile var lastDetail: String? = null
        @Volatile private var hzAtBegin: Float? = null
        @Volatile private var modeAtBegin: String? = null

        /** e.g. `2 of 3: 1080x2340 at 120 Hz`; null where the display has no modes. */
        private fun displayMode(): String? = runCatching {
            @Suppress("DEPRECATION")
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) act.display else act.windowManager.defaultDisplay
            val mode = display?.mode ?: return@runCatching null
            val modes = display.supportedModes
            "${mode.modeId} of ${modes.size}: ${mode.physicalWidth}x${mode.physicalHeight} at " +
                "${Math.round(mode.refreshRate)} Hz"
        }.getOrNull()

        private fun onFrame(frame: FrameSample?) {
            lastFrameAt = SystemClock.uptimeMillis()
            // Cheap early drop; the window in end() is what decides.
            if (frame != null && frame.vsyncNs >= beginNs) samples += frame
        }

        fun attach() {
            thread.start()
            handler = Handler(thread.looper)
            lastFrameAt = SystemClock.uptimeMillis()
            feed.start(handler, ::onFrame)
        }

        fun detach() {
            recording.abort()
            feed.stop()
            thread.quitSafely()
        }

        /**
         * Opens the window at now (System.nanoTime, the FrameMetrics vsync
         * clock). A frame is in the journey by when its vsync was intended,
         * not by when its metrics arrive: a setup frame reported after this
         * call stays out, wherever the callback lands.
         */
        suspend fun begin() {
            workAtBegin = WorkOverlap.shared.snapshot()
            val at = workAtBegin.atNs
            hzAtBegin = refreshHz(act)
            modeAtBegin = displayMode()
            onMetricsThread { samples.clear(); beginNs = at }
            gcAtBegin = BlockingGc.read()
            threadsAtBegin = FrameThreads.read()
            recording.begin()
            lastFrameAt = SystemClock.uptimeMillis()
        }

        /**
         * Closes the window at now, then waits for every metrics callback
         * already queued on the metrics thread (the caller has waited for a
         * still screen first, so the journey's frames have been rendered), and
         * keeps the frames whose vsync falls inside [begin, end].
         */
        suspend fun end(): Pair<DoubleArray, DoubleArray> {
            val workAtEnd = WorkOverlap.shared.snapshot()
            val at = workAtEnd.atNs
            workDuringCapture = WorkOverlap.shared.overlaps(workAtBegin, workAtEnd)
            overlap = WorkOverlap.shared.describe(workAtBegin, workAtEnd)
            val picked = onMetricsThread {
                val inside = FrameSample.window(samples, beginNs, at)
                beginNs = Long.MAX_VALUE
                samples.clear()
                inside
            }
            taken = picked
            endedNs = at
            val (spans, dropped) = recording.end()
            val collections = BlockingGc.read()?.since(gcAtBegin)
            val threads = FrameThreads.read()?.since(threadsAtBegin, picked.size)
            lastDetail = runCatching {
                listOfNotNull(FrameAttribution.describe(picked, hzAtBegin, modeAtBegin), threads,
                    AppTraceSpans.describe(spans, dropped, picked),
                    FrameAttribution.slowest(picked, workAtBegin.atNs),
                    MainThreadWatch.describe(recording.holds),
                    collections?.describe()).joinToString(" · ").ifEmpty { null }
            }.getOrNull()
            return picked.map { it.totalMs }.toDoubleArray() to picked.map { it.deadlineMs }.toDoubleArray()
        }

        /** Runs [block] on the metrics thread after the callbacks queued before it. */
        private suspend fun <T> onMetricsThread(block: () -> T): T =
            kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                handler.post { cont.resumeWith(runCatching(block)) }
            }

        /** True once no frame has been drawn for [ms]: the movement has settled. */
        fun quietFor(ms: Long) = SystemClock.uptimeMillis() - lastFrameAt >= ms
    }

    companion object {
        const val GRID_FLING = "feel_grid_fling"
        const val GRID_PINCH = "feel_grid_pinch"
        const val VIEWER_SWIPE = "feel_viewer_swipe"
        const val DETAILS = "feel_details"
        const val FILMSTRIP = "feel_filmstrip"
        const val VIEWER_SHEET = "feel_viewer_sheet"
        // SPEED-TEST-4 (#2156): the screens the original five do not reach.
        const val PEOPLE_TAB = "people_tab_open"
        const val PERSON_PAGE = "person_page_scroll"
        const val STORIES = "stories_open"
        // #2689: what the steps above leave out.
        const val VIEWER_BACK = "feel_viewer_back"
        const val QUICK_SWIPES = "feel_quick_swipes"
        const val QUICK_BACK = "feel_quick_back"
        const val ZOOM = "feel_zoom"
        const val VIDEO = "feel_video"
        const val EDITOR = "feel_editor"
        const val DATE_SCRUB = "feel_date_scrub"
        const val SEARCH = "feel_search"
        const val ALBUMS = "feel_albums"
        const val PAGES = "feel_pages"
        private val LEAVE_A_PAGE_OPEN = setOf(PEOPLE_TAB, PERSON_PAGE, STORIES, QUICK_BACK, SEARCH, ALBUMS, PAGES)

        private const val BACK_SWIPES = 3
        private const val QUICK_TIMES = 6
        private const val QUICK_BACKS = 3
        /** As fast as a person who believes that the first swipe was not seen. */
        private const val QUICK_EVERY_MS = 300L
        private const val VIDEO_MS = 2_000L
        /** A year: the same in every library, typed a figure at a time. */
        private const val SEARCH_WORDS = "2024"
        private const val TAB_TAPS = 3
        private const val ROW_SCROLLS = 6

        private fun refreshHz(act: Activity): Float? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) act.display?.refreshRate
            else @Suppress("DEPRECATION") act.windowManager.defaultDisplay.refreshRate
        }.getOrNull()

        /** Fewer items than this fill less than a few screens, so a fling has nowhere to go. */
        const val MIN_FLING_ITEMS = 40
        /** Spec: the pager moves to the next 10 photos. */
        const val VIEWER_SWIPES = 10
        const val SHEET_SWIPES = 5

        private const val SETTLE_MS = 400L
        private const val SETTLE_TIMEOUT_MS = 10_000L
        private const val SETTLE_WORK_TIMEOUT_MS = 60_000L
        private const val PEOPLE_HOME_TIMEOUT_MS = 30_000L
        private const val CLOSE_TIMEOUT_MS = 3_000L
        private const val HIDE_DETAILS_TAPS = 3
        private const val TO_TOP_TRIES = 6
        /** Three screens of videos. */
        private const val TO_PHOTO_SCROLLS = 10
        /** Compose takes a finger for still after 40 ms without a move. */
        private const val HOLD_MS = 120L
        private const val POLL_MS = 50L
        /** LIFE-2: wait up to 10 min for the owner to return to Atlas for on-screen steps. */
        internal const val DEFAULT_FOREGROUND_WAIT_MS = 600_000L
        private const val FOREGROUND_POLL_MS = 250L
        private const val FOREGROUND_SETTLE_MS = 300L
        /** A touchscreen reports at 120 Hz or more. */
        private const val EVENT_MS = 8L

        // The same tags Feel1FrameBudgetTest and the journey tests use.
        private const val TAG_NAV_PHOTOS = "atlas-nav-photos"
        private const val TAG_PAGER = "atlas-main-pager"
        private const val TAG_DETAILS = "atlas-viewer-details"
        // The same surface while a drag has not committed (opening or closing).
        private const val TAG_DETAILS_DRAG = "atlas-details-drag-preview"
        private const val TAG_DETAILS_HANDLE = "atlas-viewer-sheet-handle"
        private const val TAG_FILMSTRIP = "atlas-filmstrip"
        private const val TAG_COUNTER = "atlas-photo-counter"
        private const val TAG_DETAILS_INFO = "atlas-viewer-details-open"
        private const val TAG_HEADER_MORE = "atlas-header-more"
        private const val TAG_SETTINGS_ITEM = "atlas-library-status"
        private const val TAG_NAV_ALBUMS = "atlas-nav-albums"
        private const val TAG_NAV_PILL = "atlas-nav-pill"
        private const val TAG_COLLECTIONS_LIST = "atlas-collections-list"
        private val COLLECTIONS_LISTS = setOf(TAG_COLLECTIONS_LIST, "atlas-collections-landing")
        private const val CATEGORY_PREFIX = "atlas-collections-category-"
        /** From top to bottom, as the page shows them. */
        private val PAGES_OF_COLLECTIONS = listOf(
            "Settings" to "atlas-collections-settings", "Favourites" to "atlas-collections-favourites",
            "Albums" to "${CATEGORY_PREFIX}albums", "People" to "${CATEGORY_PREFIX}people",
            "Stories" to "${CATEGORY_PREFIX}stories", "Videos" to "atlas-collections-type-video",
            "Screenshots" to "atlas-collections-type-screenshot",
            "Clean up" to "atlas-collections-clean-up", "Trash" to "atlas-collections-trash-row")
        /** Speed, Help and diagnostics, Settings: the first Back leaves one of them. */
        private const val PAGES_OVER_THE_TEST = 2
        private const val TAG_ALBUMS = "atlas-album-grid"
        private const val TAG_ALBUM_CARD = "atlas-album-card"
        private const val TAG_NAV_SEARCH = "atlas-nav-search"
        /** The search over the page, and the one of the whole library. */
        private val SEARCH_FIELDS = setOf("atlas-scoped-search-field", "atlas-search-field")
        private const val TAG_VIEWER_MORE = "atlas-viewer-more"
        private const val TAG_EDIT = "atlas-edit-photo"
        private const val TAG_EDITOR = "atlas-editor"
        private const val TAG_EDITOR_PHOTO = "atlas-editor-preview"
        private const val TAG_EDITOR_CANCEL = "atlas-editor-cancel"
        private const val TAG_DATE_ACTIVE = "atlas-fast-scroll-hit-active"
        private const val TAG_DATE_SPHERE = "atlas-fast-scroll-thumb-hit"
        private const val TAG_PEOPLE_HOME = "atlas-people-home"
        private const val TAG_PEOPLE_RESTORING = "atlas-people-restoring"
        private const val TAG_PERSON_TILE = "atlas-native-person-album"
        private const val TAG_PERSON_PAGE = "atlas-person-page"
        private const val TAG_STORIES_GRID = "atlas-stories-grid"
        private const val TAG_STORIES_EMPTY = "atlas-stories-empty"
        private const val TAG_STORIES_PLANNING = "atlas-stories-planning"
        private val STORIES_STATES = setOf(TAG_STORIES_GRID, TAG_STORIES_EMPTY, TAG_STORIES_PLANNING)
        // A pinch can leave Pictures in the original-ratio rows.
        private val GRID_TAGS = setOf("atlas-timeline-grid", "atlas-feature-grid", "atlas-ratio-gallery")
        private val TILE_PREFIXES = arrayOf("atlas-timeline-media-", "atlas-grid-media-", "atlas-ratio-media-")

        private fun String.startsWith(prefixes: Array<String>) = prefixes.any { startsWith(it) }
    }
}
