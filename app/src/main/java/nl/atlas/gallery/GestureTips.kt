package nl.atlas.gallery

import android.content.Context

/** Constant-sized local history; never keyed by photos or identities. */
class GestureTips(
    private val preferences: android.content.SharedPreferences,
    /** One per process in the app (see [from]), so recreating the activity is not a new session. */
    private val session: Session = Session()
) {
    enum class Kind {
        GRID_SIZE, ORIGINAL_PROPORTIONS, RANGE_SELECT, DAY_SELECT,
        VIEWER_DETAILS, VIEWER_CLOSE, VIEWER_ZOOM, VIDEO_SCRUB,
        ALBUM_REORDER, CLEAN_UP
    }

    /** The foreground session: survives a rotation or theme change, ends only on a real background. */
    class Session {
        internal var shown = false
        internal var startedAt = 0L
        internal var active = false
    }

    /** When the current foreground session began (elapsedRealtime). */
    val sessionStartedAt: Long get() = session.startedAt

    /**
     * Starts a foreground session; use elapsedRealtime (not wall clock) as input.
     * Calling it again inside the same session (activity recreated, a second ON_START)
     * changes nothing, so a rotation never refreshes the one-per-session quota.
     * A pending "Show tips again" applies here, at the start of a later session, never
     * inside the session in which it was pressed (#1650 item 3).
     */
    fun foreground(startElapsedMs: Long) {
        if (session.active) return
        if (preferences.getBoolean(RESET_PENDING, false)) {
            val edit = preferences.edit()
            Kind.entries.forEach { edit.remove("shown_${it.name}") }
            edit.remove(RESET_PENDING)
            edit.apply()
        }
        session.startedAt = startElapsedMs
        session.shown = false
        session.active = true
    }

    fun background() {
        session.active = false
    }

    fun eligible(
        kind: Kind, nowElapsedMs: Long, screenReady: Boolean,
        obstructed: Boolean = false
    ): Boolean = session.active &&
        nowElapsedMs - session.startedAt >= 60_000L &&
        !session.shown && screenReady && !obstructed &&
        !preferences.getBoolean("shown_${kind.name}", false) &&
        !preferences.getBoolean("done_${kind.name}", false)

    /** Called only when the cue has actually entered the shared message slot. */
    fun rendered(kind: Kind, nowElapsedMs: Long, screenReady: Boolean, obstructed: Boolean = false): Boolean {
        if (!eligible(kind, nowElapsedMs, screenReady, obstructed)) return false
        preferences.edit().putBoolean("shown_${kind.name}", true).apply()
        session.shown = true
        return true
    }

    fun performed(kind: Kind) {
        preferences.edit().putBoolean("done_${kind.name}", true).apply()
    }

    /** The shared host can defer a tip until it has space; no state is consumed here. */
    fun choose(
        candidates: List<Kind>, nowElapsedMs: Long, screenReady: Boolean,
        obstructed: Boolean = false
    ): Kind? = candidates.firstOrNull { eligible(it, nowElapsedMs, screenReady, obstructed) }

    /**
     * "Show tips again": shown tips become eligible from the next foreground session on.
     * Nothing changes now, even when this session has shown no tip yet, so a cue the user
     * has already seen can never come straight back on the screen they return to.
     * Completed gestures stay suppressed.
     */
    fun resetShown() {
        preferences.edit().putBoolean(RESET_PENDING, true).apply()
    }

    /** True while a "Show tips again" waits for the next foreground session. */
    val resetPending: Boolean get() = preferences.getBoolean(RESET_PENDING, false)

    companion object {
        private const val RESET_PENDING = "reset_pending"
        private val processSession = Session()

        /**
         * Emulator journeys only (GestureTipsJourneyTest): start the process session as if it
         * began at [startElapsedMs], so a test need not sit out the real 60-second guard.
         */
        @androidx.annotation.VisibleForTesting
        internal fun startProcessSessionForTest(startElapsedMs: Long) {
            processSession.active = true
            processSession.shown = false
            processSession.startedAt = startElapsedMs
        }

        /** Emulator journeys only: end the process session so the next activity starts a fresh one. */
        @androidx.annotation.VisibleForTesting
        internal fun endProcessSessionForTest() {
            processSession.active = false
        }

        fun from(context: Context): GestureTips = GestureTips(
            context.applicationContext.getSharedPreferences("atlas-gesture-tips", Context.MODE_PRIVATE),
            processSession
        )
    }
}
