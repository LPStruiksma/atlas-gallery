package nl.atlas.gallery

import android.content.Context
import nl.atlas.gallery.featuregrid.DayHeroes
import nl.atlas.gallery.featureplaces.DayPlaces
import nl.atlas.gallery.featureplaces.hasMediaLocationAccess

/**
 * #435 (PERF-7b): the first Photos grid reads these app-private preference
 * files on Main to pick its initial sort, album order, timeline density and
 * People opt-in. Android caches an opened file per name for the application
 * context and loads it on a background thread, so opening each one here, off
 * Main, at process start means the grid's own synchronous reads find it
 * loaded instead of waiting on the disk.
 *
 * Callers must open these names through `applicationContext`: an Activity's
 * own context resolves the file path again, which checks the preferences
 * directory on disk.
 */
internal object StartupPreferenceWarmup {
    val NAMES = listOf(
        "atlas_album_order",
        "atlas_media_sort",
        "atlas_featuregrid_density",
        "atlas_people_discovery",
        // VIDEO-AUTO (#1652): read on Main when a viewer page settles.
        ViewerVideoAutoplay.PREFS,
        // ONE-4 (#1213): the root theme of the first frame.
        AtlasThemePreference.PREFS,
    )

    /** Blocking; call from a background thread. */
    fun warm(context: Context) {
        val app = context.applicationContext
        for (name in NAMES) {
            // Any read waits for the background load to finish.
            app.getSharedPreferences(name, Context.MODE_PRIVATE).contains("")
        }
        // #2028: the photos that open the big days, for the rows of the first screens.
        DayHeroes.forApp(app).load()
        // #2569: where the days of Pictures were. Taking the permission away ends the app.
        DayPlaces.forApp(app).run { if (hasMediaLocationAccess(app)) load() else clear() }
    }
}
