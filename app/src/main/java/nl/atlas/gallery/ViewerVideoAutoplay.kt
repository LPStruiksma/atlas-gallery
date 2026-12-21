package nl.atlas.gallery

import android.content.Context

/**
 * VIDEO-AUTO (#1652): whether a video starts by itself when its viewer page
 * settles. Read once per activation (a new settled page), so a change in
 * Settings applies to the next video, never to the one already on screen.
 *
 * Hosts that show the gallery's own viewer pass [fromPrefs]; a viewer built
 * without one (isolated tests, previews) keeps the old tap-to-play contract.
 */
internal fun interface ViewerVideoAutoplay {
    fun enabled(): Boolean

    companion object {
        /** Opened through applicationContext; warmed off Main by [StartupPreferenceWarmup]. */
        const val PREFS = "atlas_viewer_video"
        const val KEY = "autoplay"

        /**
         * ON by default: an Atlas choice under Latitude: room. The Samsung
         * parity reference does not record Samsung's own default (#1652 brief rev 1).
         */
        const val DEFAULT = true

        fun isOn(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY, DEFAULT)

        fun setOn(context: Context, on: Boolean) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY, on).apply()
        }

        fun fromPrefs(context: Context): ViewerVideoAutoplay {
            val app = context.applicationContext
            return ViewerVideoAutoplay { isOn(app) }
        }
    }
}

/** No page is armed for autoplay. */
internal const val VIEWER_NO_AUTOPLAY_PAGE = -1

/**
 * The page armed to start playing once its player has loaded, after the pager
 * settled on [settledPage] (previously [previousSettledPage]).
 *
 * - The same settled page again (Details closed, back from the background, a
 *   recomposition) keeps [armedPage]: an armed page plays once, then is
 *   disarmed, so a manual Pause or a finished video is never undone.
 * - A new settled page is a new activation: armed when the switch is on,
 *   except in the lock-screen camera review ([ViewerAccess.SECURE]) and for
 *   the entry page of a viewer restored after a rotation, where ROT-1 carries
 *   the play state the user left it in.
 */
internal fun viewerVideoAutoplayArm(
    previousSettledPage: Int,
    settledPage: Int,
    armedPage: Int,
    enabled: Boolean,
    access: ViewerAccess,
    restoredEntry: Boolean
): Int = when {
    settledPage == previousSettledPage -> armedPage
    !enabled || access == ViewerAccess.SECURE -> VIEWER_NO_AUTOPLAY_PAGE
    restoredEntry && previousSettledPage == VIEWER_NO_AUTOPLAY_PAGE -> VIEWER_NO_AUTOPLAY_PAGE
    else -> settledPage
}

/**
 * Whether an armed load may actually start playback: never while the user
 * scrubs the frame strip, is zoomed, or reads Details (#1652 Done 2).
 */
internal fun viewerVideoAutoplayMayStart(
    scrubbing: Boolean, zoomed: Boolean, detailsOpen: Boolean
): Boolean = !scrubbing && !zoomed && !detailsOpen
