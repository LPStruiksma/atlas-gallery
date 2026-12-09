package nl.atlas.gallery

import android.content.Context

/** Constant-sized local history; never keyed by photos or identities. */
internal class GestureTips(private val preferences: android.content.SharedPreferences) {
    enum class Kind {
        GRID_SIZE, ORIGINAL_PROPORTIONS, RANGE_SELECT, DAY_SELECT,
        VIEWER_DETAILS, VIEWER_CLOSE, VIEWER_ZOOM, VIDEO_SCRUB,
        ALBUM_REORDER, CLEAN_UP
    }

    private var sessionShown = false
    private var foregroundStartedAt = 0L
    private var sessionIsActive = false

    /** New foreground session; use elapsedRealtime (not wall clock) as input. */
    fun foreground(startElapsedMs: Long) {
        foregroundStartedAt = startElapsedMs
        sessionShown = false
        sessionIsActive = true
    }

    fun background() {
        sessionIsActive = false
    }

    fun eligible(
        kind: Kind, nowElapsedMs: Long, screenReady: Boolean,
        obstructed: Boolean = false
    ): Boolean = sessionIsActive &&
        nowElapsedMs - foregroundStartedAt >= 60_000L &&
        !sessionShown && screenReady && !obstructed &&
        !preferences.getBoolean("shown_${kind.name}", false) &&
        !preferences.getBoolean("done_${kind.name}", false)

    /** Called only when the cue has actually entered the shared message slot. */
    fun rendered(kind: Kind, nowElapsedMs: Long, screenReady: Boolean, obstructed: Boolean = false): Boolean {
        if (!eligible(kind, nowElapsedMs, screenReady, obstructed)) return false
        preferences.edit().putBoolean("shown_${kind.name}", true).apply()
        sessionShown = true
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

    fun resetShown() {
        val edit = preferences.edit()
        Kind.entries.forEach { edit.remove("shown_${it.name}") }
        edit.apply()
        // Reset takes effect in the next foreground session, never immediately.
    }

    companion object {
        fun from(context: Context): GestureTips = GestureTips(
            context.applicationContext.getSharedPreferences("atlas-gesture-tips", Context.MODE_PRIVATE)
        )
    }
}
