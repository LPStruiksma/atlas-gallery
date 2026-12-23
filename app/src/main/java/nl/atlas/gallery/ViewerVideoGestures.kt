package nl.atlas.gallery

import kotlin.math.sqrt

/*
 * VIDEO-1 (#580): which touch on a video does what. Pure (no Android, no
 * Compose), so every rule of docs/design/video-580-target/behavior.md has a JVM
 * test in ViewerVideoGesturesTest. A photo has the same press handler (MOTION-1,
 * #583): there a hold plays the clip inside the picture. ViewerPresses.kt feeds it
 * real fingers.
 */

/** Share of the width, inside the phone's own edges, that seeks on each side; the middle zooms. */
internal const val VIEWER_VIDEO_SIDE_SHARE = 0.35f
/** One double-tap seeks this far (Samsung `VIEW:V18`). */
internal const val VIEWER_VIDEO_SEEK_STEP_MS = 10_000L

/** What a double-tap at one place does. */
internal enum class ViewerVideoZone { BACK, MIDDLE, FORWARD }

/** Where a double-tap counts, in viewport px: clear of the phone's own gesture edges and the controls. */
internal data class ViewerVideoZones(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    /** Share of the width that seeks on each side; 0 on a photo, which zooms wherever it is tapped. */
    val sides: Float = VIEWER_VIDEO_SIDE_SHARE
) {
    /** Null outside: a touch there is only ever a single tap. */
    fun at(x: Float, y: Float): ViewerVideoZone? {
        if (!(right > left) || !(bottom > top)) return null
        if (!(x >= left && x <= right && y >= top && y <= bottom)) return null
        val share = (x - left) / (right - left)
        return when {
            share < sides -> ViewerVideoZone.BACK
            share > 1f - sides -> ViewerVideoZone.FORWARD
            else -> ViewerVideoZone.MIDDLE
        }
    }
}

/** Ten seconds on or back, stopping at the start and at the end. An unknown length only stops at the start. */
internal fun viewerVideoSeekTarget(positionMs: Long, durationMs: Long, forward: Boolean): Long {
    val from = positionMs.coerceAtLeast(0L)
    if (!forward) return (from - VIEWER_VIDEO_SEEK_STEP_MS).coerceAtLeast(0L)
    val to = from + VIEWER_VIDEO_SEEK_STEP_MS
    return if (durationMs > 0L) to.coerceAtMost(durationMs) else to
}

/** The viewer at one instant. The arbiter asks again before every result, so a stale touch never acts. */
internal data class ViewerVideoMoment(
    /** The item on screen; a touch that began on another one is dropped. */
    val item: String?,
    /** That item has stood still for 180 ms. */
    val settled: Boolean,
    /** No sheet over it, and the touches are ours (not TalkBack's). */
    val enabled: Boolean,
    /** A hold has something to do: the video plays, or the photo has a clip. */
    val holdable: Boolean,
    /** The player knows how long the video is. */
    val seekable: Boolean,
    /** A 10-second mark is on screen: a single tap does nothing. */
    val marked: Boolean
)

/** The one result of a touch. */
internal enum class ViewerVideoTouch { NONE, TAP, BACK, FORWARD, ZOOM, HOLD, RELEASE }

/**
 * One finger on a video or a photo: hold, double-tap or single tap, in that order of
 * precedence after everything that takes the finger first (a control, a second
 * finger, a swipe). Times are pointer uptimes in ms, places are viewport px.
 *
 * The rule above all others: a touch remembers the item it began on and acts
 * only while that item is on screen and has settled; else it is dropped, never
 * passed on to the next item.
 */
internal class ViewerVideoGestures(
    private val doubleTapMs: Long,
    private val doubleTapMinMs: Long,
    private val holdMs: Long,
    private val slopPx: Float,
    private val pairSlopPx: Float,
    private val zones: () -> ViewerVideoZones,
    /** A photo: a long press that held nothing is a tap, as it was before there were clips to hold. */
    private val slowTaps: Boolean = false,
    private val now: () -> ViewerVideoMoment
) {
    private enum class Phase { IDLE, FIRST, SECOND, HOLDING, IGNORED }

    private class Tap(val item: String?, val upMs: Long, val x: Float, val y: Float, val silent: Boolean)

    private var phase = Phase.IDLE
    private var item: String? = null
    private var downMs = 0L
    private var downX = 0f
    private var downY = 0f
    /** The hold time passed and nothing could be held (a paused video, a photo without a clip). */
    private var holdPassed = false
    /** A first tap waiting to hear whether a second one follows. */
    private var waiting: Tap? = null
    /** The first tap of the pair now under way. */
    private var paired: Tap? = null
    /** A tap that acted at once (before the settle): a quick second one does nothing. */
    private var spent: Tap? = null

    val holding: Boolean get() = phase == Phase.HOLDING
    /** This finger is still a tap or a hold in the making. */
    val undecided: Boolean get() = phase == Phase.FIRST || phase == Phase.SECOND

    /** When to call [passed], or null when only a finger can change something. */
    fun deadline(): Long? {
        val tap = waiting?.let { it.upMs + doubleTapMs }
        val hold = if (phase == Phase.FIRST && !holdPassed) downMs + holdMs else null
        return if (tap != null && hold != null) minOf(tap, hold) else tap ?: hold
    }

    fun down(atMs: Long, x: Float, y: Float): ViewerVideoTouch {
        val before = waiting
        val done = spent
        spent = null
        item = now().item
        downMs = atMs; downX = x; downY = y
        holdPassed = false
        paired = null
        phase = Phase.FIRST
        // A contact bounce is not a second tap; the first one still stands.
        if (before != null && atMs - before.upMs < doubleTapMinMs) { phase = Phase.IGNORED; return ViewerVideoTouch.NONE }
        if (done != null && done.pairs(atMs, x, y)) { phase = Phase.IGNORED; return ViewerVideoTouch.NONE }
        waiting = null
        if (before == null) return ViewerVideoTouch.NONE
        if (before.pairs(atMs, x, y)) {
            paired = before
            phase = Phase.SECOND
            return ViewerVideoTouch.NONE
        }
        return single(before)
    }

    private fun Tap.pairs(atMs: Long, x: Float, y: Float) =
        atMs - upMs <= doubleTapMs && item == this@ViewerVideoGestures.item && distance(x - this.x, y - this.y) <= pairSlopPx

    fun move(x: Float, y: Float): ViewerVideoTouch {
        if (phase != Phase.FIRST && phase != Phase.SECOND) return ViewerVideoTouch.NONE
        return if (distance(x - downX, y - downY) <= slopPx) ViewerVideoTouch.NONE else drop()
    }

    /** A second finger: the pinch takes over. */
    fun secondFinger(): ViewerVideoTouch = drop()

    /** The system took the touch away, or a control under the finger did. */
    fun cancel(): ViewerVideoTouch = drop()

    /** This finger is no tap and no hold. Only a first tap that had already ended still counts, as itself. */
    private fun drop(): ViewerVideoTouch {
        val held = phase == Phase.HOLDING
        val first = paired
        paired = null
        phase = Phase.IGNORED
        return if (held) ViewerVideoTouch.RELEASE else first?.let(::single) ?: ViewerVideoTouch.NONE
    }

    fun up(atMs: Long): ViewerVideoTouch {
        val was = phase
        val first = paired
        phase = Phase.IDLE
        paired = null
        if (was == Phase.HOLDING) return ViewerVideoTouch.RELEASE
        // On a video a long press that held nothing is nothing, also not a tap.
        if (was != Phase.FIRST && was != Phase.SECOND || !slowTaps && atMs - downMs >= holdMs) return ViewerVideoTouch.NONE
        val at = now()
        if (at.item != item) return ViewerVideoTouch.NONE
        val tap = Tap(item, atMs, downX, downY, silent = at.marked)
        val zone = zones().at(downX, downY).takeIf { at.settled && at.enabled }
            ?.takeIf { it == ViewerVideoZone.MIDDLE || at.seekable }
        if (was == Phase.SECOND) return when (zone) {
            ViewerVideoZone.BACK -> ViewerVideoTouch.BACK
            ViewerVideoZone.FORWARD -> ViewerVideoTouch.FORWARD
            ViewerVideoZone.MIDDLE -> ViewerVideoTouch.ZOOM
            null -> first?.let(::single) ?: ViewerVideoTouch.NONE
        }
        if (zone == null) {
            // No double-tap can follow here, so the single tap need not wait for one.
            spent = tap
            return single(tap)
        }
        waiting = tap
        return ViewerVideoTouch.NONE
    }

    /** The time of [deadline] came and no finger changed anything. */
    fun passed(atMs: Long): ViewerVideoTouch {
        waiting?.let {
            if (atMs >= it.upMs + doubleTapMs) { waiting = null; return single(it) }
        }
        if (phase == Phase.FIRST && !holdPassed && atMs >= downMs + holdMs) {
            holdPassed = true
            val at = now()
            if (at.item == item && at.settled && at.enabled && at.holdable) {
                phase = Phase.HOLDING
                return ViewerVideoTouch.HOLD
            }
        }
        return ViewerVideoTouch.NONE
    }

    /**
     * The item changed, a sheet opened, the video ended or was paused, or the app
     * left. The finger does nothing more until it is lifted.
     */
    fun interrupt(): ViewerVideoTouch {
        val held = phase == Phase.HOLDING
        waiting = null
        paired = null
        spent = null
        if (phase != Phase.IDLE) phase = Phase.IGNORED
        return if (held) ViewerVideoTouch.RELEASE else ViewerVideoTouch.NONE
    }

    /** Every finger is off the glass. */
    fun lifted() { if (phase == Phase.IGNORED) phase = Phase.IDLE }

    private fun single(tap: Tap): ViewerVideoTouch {
        val at = now()
        return if (tap.silent || at.marked || at.item != tap.item) ViewerVideoTouch.NONE else ViewerVideoTouch.TAP
    }

    private fun distance(dx: Float, dy: Float): Float = sqrt(dx * dx + dy * dy)
}
