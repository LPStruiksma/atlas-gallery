package nl.atlas.gallery.featuregrid

import android.content.Context
import android.content.SharedPreferences

// A valid new stop is both the migration marker and the saved user choice.
internal const val PICTURES_ZOOM_KEY = "photos.zoom.v1"

internal fun resolvePicturesStartupStop(
    versionedPresent: Boolean,
    versionedValue: Any?,
    legacyValue: Any?
): GalleryZoomStop {
    if (versionedPresent) {
        return GalleryZoomStop.entries.firstOrNull { it.name == versionedValue }
            ?: GalleryZoomStop.MEDIUM
    }
    return if (legacyValue == 3) GalleryZoomStop.LARGE else GalleryZoomStop.MEDIUM
}

/** Shares the existing warmed file but never rewrites another grid's integer key. */
internal class PicturesStartupPreferences(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences(
        "atlas_featuregrid_density", Context.MODE_PRIVATE))

    /** Read one preference snapshot so marker and stop cannot disagree. */
    fun read(): GalleryZoomStop {
        val values = prefs.all
        return resolvePicturesStartupStop(values.containsKey(PICTURES_ZOOM_KEY),
            values[PICTURES_ZOOM_KEY], values["photos"])
    }

    /** Persist the resolved stop once, repairing invalid versioned data without legacy fallback. */
    fun migrate(): GalleryZoomStop {
        val values = prefs.all
        val stop = resolvePicturesStartupStop(values.containsKey(PICTURES_ZOOM_KEY),
            values[PICTURES_ZOOM_KEY], values["photos"])
        if (values[PICTURES_ZOOM_KEY] != stop.name) save(stop)
        return stop
    }

    fun save(stop: GalleryZoomStop) {
        prefs.edit().putString(PICTURES_ZOOM_KEY, stop.name).apply()
    }
}
