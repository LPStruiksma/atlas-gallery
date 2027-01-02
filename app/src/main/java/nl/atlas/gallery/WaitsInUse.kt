package nl.atlas.gallery

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import nl.atlas.gallery.featureperf.MainThreadWatch
import nl.atlas.gallery.featureperf.WaitLog
import nl.atlas.gallery.featuremedia.runningUnderInstrumentation

/**
 * #2689: measures in normal use how long the screen takes to answer, and what holds it. A move is answered by the
 * second frame after it: the first one is made with it, the second shows that it stands on the screen. Costs two
 * frame callbacks per touch, and while someone uses Atlas one question to the main thread every [ASK_EVERY_MS].
 *
 * Main thread, except what [MainThreadWatch] tells. Silent during the speed test, which has its own report.
 */
internal class WaitsInUse(
    private val log: () -> WaitLog?,
    private val now: () -> Long = SystemClock::uptimeMillis,
    private val nextFrame: (() -> Unit) -> Unit = { then ->
        Choreographer.getInstance().postFrameCallback { then() }
    },
    private val watch: MainThreadWatch? = MainThreadWatch.ofMainThread(WaitLog.HELD_MS, LOOK_MS, ASK_EVERY_MS),
    private val startedAt: Long = Process.getStartUptimeMillis()
) {
    /** The page that is open, in fixed words. Words, not the state they come from: the watch reads them on its own thread. */
    @Volatile var page: String = "a page"
    /** What lies over the page: a photo or the editor. */
    @Volatile var over: String? = null
    private val screen get() = over ?: page

    private val busy get() = SpeedTestSession.state.value.running

    private class Last(val what: String, val at: Long)
    @Volatile private var last: Last? = null

    private var downX = 0f
    private var downY = 0f
    private var downMs = 0L

    fun touch(event: MotionEvent) {
        if (busy) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                downMs = 0L
                shown(event.eventTime) { downMs = it }
            }
            MotionEvent.ACTION_UP -> {
                val far = maxOf(abs(event.rawX - downX), abs(event.rawY - downY))
                last = Last(if (far > FAR_PX) "a swipe" else "a tap", event.eventTime)
                val on = screen
                // A gesture waits twice: for the finger that comes and for the finger that goes.
                shown(event.eventTime) { ms -> log()?.answered(on, maxOf(ms, downMs)) }
            }
        }
    }

    fun back(atMs: Long) {
        if (busy) return
        last = Last("a Back", atMs)
        val on = screen
        shown(atMs) { ms -> log()?.answered("Back from $on", ms) }
    }

    fun leftOut() { if (!busy) log()?.leftOut() }

    private fun shown(madeAt: Long, answer: (Long) -> Unit) =
        nextFrame { nextFrame { answer((now() - madeAt).coerceAtLeast(0L)) } }

    /** Atlas is on the screen. */
    fun start() {
        watch?.follow(inUse = { AtlasInUse.now() && !busy }) {
            val at = now()
            val where = "on $screen" + (last?.let { ", ${at - WaitLog.HELD_MS - it.at} ms after ${it.what}" } ?: "") +
                if (at - startedAt < START_MS) ", while Atlas started" else ""
            { hold -> if (!busy) log()?.held(hold.ms.toLong(), "$where: ${MainThreadWatch.places(hold)}") }
        }
    }

    fun stop() {
        watch?.stop()
        last = null
        log()?.save()
    }

    companion object {
        private const val LOOK_MS = 50L
        private const val ASK_EVERY_MS = 100L
        private const val START_MS = 5_000L
        private const val FAR_PX = 40f

        @Volatile private var shared: WaitLog? = null

        /** Null in Atlas's own tests: what they do is no use of Atlas. */
        fun log(context: Context): WaitLog? = shared ?: if (runningUnderInstrumentation()) null else synchronized(this) {
            shared ?: WaitLog(
                File(context.applicationContext.noBackupFilesDir, "atlas-waits"),
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown",
                Executors.newSingleThreadExecutor { Thread(it, "atlas-waits").apply { isDaemon = true } }
            ).also { shared = it }
        }
    }
}

/** Which page is open, for the record of waits. */
@Composable
internal fun SaysWhichPage(waits: WaitsInUse, page: () -> NavPageState) {
    val words = page().inWords
    SideEffect { waits.page = words }
}

/** What lies over the page, for the record of waits. */
@Composable
internal fun SaysWhatIsOver(what: String) {
    val waits = (LocalContext.current as? MainActivity)?.waits ?: return
    DisposableEffect(waits, what) {
        waits.over = what
        onDispose { if (waits.over == what) waits.over = null }
    }
}

/** The page in the words of the diagnostics: never the name of an album, a person or a search. */
internal val NavPageState.inWords: String
    get() = when {
        declutterFolder != null -> "a clean-up round"
        faceStep != null -> "photos of a face"
        similarStep != null -> "similar photos"
        statusOpen || insightsOpen || settingsOpen -> "Settings"
        album != null || hiddenOpen && tab == 1 -> "an album"
        personFilter != null || nativePersonAlbum != null -> "a person"
        samePersonOpen || peopleReviewOpen || needsSplittingOpen || hiddenNeedsSplittingOpen -> "a review of faces"
        hiddenPeopleOpen -> "hidden people"
        hideAlbumsOpen -> "hide albums"
        photoDnaOpen -> "Photo DNA"
        storiesOpen -> "Stories"
        tab == 1 && cleanUpOpen -> "Clean up"
        tab == 1 -> if (collectionsLandingOpen) "Collections" else "Albums"
        tab == 2 -> "People"
        tab == 3 -> "Search"
        else -> "Pictures"
    }
