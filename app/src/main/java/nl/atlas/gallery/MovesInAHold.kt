package nl.atlas.gallery

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle

/**
 * #2688: while the main thread is held, Android keeps every Back and every touch, and hands them over one
 * after another as soon as it is free. Three swipes back at a photo that seemed frozen closed the photo, then
 * had nothing left to close and ended on the home screen; three swipes through photos ended three photos on.
 *
 * What counts is what was on the screen when the finger came down. In a hold, a move made before the answer
 * to the one before it was shown is left out. The first one counts, and so does every move, however fast, on
 * a screen that keeps up. Main thread only.
 */
internal class MovesInAHold(
    private val now: () -> Long = SystemClock::uptimeMillis,
    private val nextFrame: (() -> Unit) -> Unit = { then ->
        Choreographer.getInstance().postFrameCallback { then() }
    }
) {
    /** What a move brings on the screen: not before the frame after the one that made it. */
    private inner class Answer {
        private var since = 0L
        private var shownAt = Long.MIN_VALUE
        private var turn = 0

        fun expected(shown: () -> Unit = {}) {
            since = now()
            shownAt = Long.MAX_VALUE
            val mine = ++turn
            nextFrame { nextFrame { if (mine == turn) { shownAt = now(); shown() } } }
        }

        /** A move made at [madeAt] did not see it, in a hold: [lateMs] late itself, or this took that long. */
        fun missedAt(madeAt: Long, lateMs: Long) =
            madeAt < shownAt && maxOf(lateMs, minOf(shownAt, now()) - since) >= HELD_MS
    }

    private val screen = Answer()
    private val swipe = Answer()
    private val back = Answer()

    /** How many moves were left out since Atlas started. */
    var leftOut = 0
        private set

    /** Told of every Back that counts, with the moment it was made, and of every move that was left out (#2689). */
    var backMade: (atMs: Long) -> Unit = {}
    var moveLeftOut: () -> Unit = {}

    private var viewers = 0

    /**
     * On while a finger pages through photos. Elsewhere quick touches are often several moves on purpose,
     * such as tapping five photos to select them, and each of them counts.
     */
    fun paging(on: Boolean) { viewers += if (on) 1 else -1 }

    private var downAt = 0L
    /** How late the moves of one hold came in, at most. */
    private var lateMs = 0L
    private var leavingOut = false

    /** A photo opens or closes: what was touched before that was seen was meant for the screen before it. */
    fun screenChanges() {
        screen.expected(::restSoon)
        keepBack()
    }

    /** False when this touch is left out; a gesture is left out as a whole. */
    fun keeps(event: MotionEvent): Boolean {
        val late = now() - event.eventTime
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // One that comes in on time is a new start: the hold before it is over.
                if (late < HELD_MS && !screen.missedAt(event.eventTime, lateMs) &&
                    !swipe.missedAt(event.eventTime, lateMs) && !back.missedAt(event.eventTime, lateMs)) lateMs = 0L
                downAt = event.eventTime
                lateMs = maxOf(lateMs, late)
                leavingOut = screen.missedAt(downAt, lateMs) || viewers > 0 && swipe.missedAt(downAt, lateMs)
            }
            MotionEvent.ACTION_UP -> if (leavingOut) left("touch", now() - downAt) else {
                lateMs = maxOf(lateMs, late)
                if (viewers > 0) swipe.expected()
            }
            // Android takes the finger away from the app when it sees a swipe back from the edge.
            MotionEvent.ACTION_CANCEL -> {
                lateMs = maxOf(lateMs, late)
                if (lateMs < HELD_MS) edges.clear()
                edges += downAt
                edgeSeenAt = now()
            }
        }
        return !leavingOut
    }

    // ---- Back ------------------------------------------------------------------------------------

    private val handler = Handler(Looper.getMainLooper())
    private var activity: ComponentActivity? = null
    private var kept = false
    private var sameTurn = false
    /** When the fingers of the swipes back came down, until a Back is made of each. */
    private val edges = ArrayDeque<Long>()
    private var edgeSeenAt = 0L
    private var madeAt = 0L
    private val rest = Runnable { kept = false; follow() }

    /** Every Back of the window goes through here, and from here to the page that is open. */
    private val window = object : OnBackPressedCallback(false) {
        private var begun = false
        private var handedOn = false
        private var leaving = false

        override fun handleOnBackStarted(backEvent: BackEventCompat) {
            begun = true
            leaving = madeTooEarly()
            handedOn = !leaving && owner.onBackPressedDispatcher.hasEnabledCallbacks()
            if (!leaving) pages { dispatchOnBackStarted(backEvent) }
        }

        override fun handleOnBackProgressed(backEvent: BackEventCompat) {
            if (!leaving) pages { dispatchOnBackProgressed(backEvent) }
        }

        override fun handleOnBackCancelled() {
            if (!leaving) pages { dispatchOnBackCancelled() }
            over()
        }

        override fun handleOnBackPressed() {
            val leave = if (begun) leaving else madeTooEarly()
            val open = handedOn || owner.onBackPressedDispatcher.hasEnabledCallbacks()
            over()
            if (leave) left("back", now() - madeAt) else {
                // The finger came down some time before; how late Android's word of it came is what the hold took.
                backMade(now() - if (now() - edgeSeenAt < FRESH_MS) lateMs else 0L)
                if (open) acts() else leavesAtlas()
            }
        }

        private fun over() { begun = false; handedOn = false; leaving = false }
    }

    /** Whose Back handlers the pages of the main window register. A dialog is a window with its own. */
    val owner = object : OnBackPressedDispatcherOwner {
        override val lifecycle: Lifecycle get() = checkNotNull(activity).lifecycle
        override val onBackPressedDispatcher = OnBackPressedDispatcher(null, Consumer { follow() })
    }

    fun attach(to: ComponentActivity) {
        activity = to
        to.onBackPressedDispatcher.addCallback(window)
    }

    private fun acts() {
        sameTurn = true
        handler.post { sameTurn = false }
        back.expected(::restSoon)
        keepBack()
        owner.onBackPressedDispatcher.onBackPressed()
    }

    /**
     * A swipe back is known by the touch that Android took away: made before the answer to the last Back, or
     * the screen that came of it, was seen. The Back button has no touch; of those only the ones that waited
     * in the same queue are known.
     */
    private fun madeTooEarly(): Boolean {
        if (now() - edgeSeenAt > FRESH_MS) edges.clear()
        val downAt = edges.removeFirstOrNull()
        madeAt = downAt ?: now()
        return sameTurn || downAt != null && (back.missedAt(downAt, lateMs) || screen.missedAt(downAt, lateMs))
    }

    /** Nothing is open any more: what Android does with a Back then. */
    private fun leavesAtlas() {
        window.isEnabled = false
        try { activity?.onBackPressedDispatcher?.onBackPressed() } finally { follow() }
    }

    /** With no page left to close Android goes home by itself, unless a Back that waits may still come. */
    private fun follow() { window.isEnabled = kept || owner.onBackPressedDispatcher.hasEnabledCallbacks() }

    private fun keepBack() {
        handler.removeCallbacks(rest)
        kept = true
        follow()
    }

    private fun restSoon() {
        handler.removeCallbacks(rest)
        handler.postDelayed(rest, KEPT_MS)
    }

    private fun left(what: String, lateMs: Long) {
        leftOut++
        moveLeftOut()
        Log.i("ATLAS_HOLD", "$what left out: made $lateMs ms ago, before the answer to the last one was on the screen")
    }

    // Public in the library and meant for tests there; it is the only way to hand a swipe back on.
    @SuppressLint("VisibleForTests")
    private inline fun pages(pass: OnBackPressedDispatcher.() -> Unit) = owner.onBackPressedDispatcher.pass()

    companion object {
        /** A screen that answers within this time keeps up. */
        const val HELD_MS = 150L
        /** A swipe back is over within this time after Android took the finger. */
        const val FRESH_MS = 5_000L
        /** How long Backs that were waiting can still come in. */
        const val KEPT_MS = 500L
    }
}

internal val LocalMovesInAHold = staticCompositionLocalOf<MovesInAHold?> { null }
