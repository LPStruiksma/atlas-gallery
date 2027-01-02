package nl.atlas.gallery.featuregrid

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.ceil
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.MicroThumbnails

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

/** #603: the small copies of what Pictures is about to show of [photos], at the size it was left at. */
internal fun Context.readFirstCopies(photos: List<MediaRecord>) {
    val screen = resources.displayMetrics
    val side = firstTileSide(PicturesStartupPreferences(this).read(), screen.widthPixels, screen.heightPixels)
    val tiles = ceil(screen.widthPixels / side).toInt() * ceil(screen.heightPixels / side).toInt()
    MicroThumbnails.readFirst(photos.subList(0, minOf(tiles, photos.size)), ceil(side).toInt().let { gridPreviewRequestPixels(it, it) })
}

/** A tile is as large with the phone on its side. In their own proportions, photos are no smaller than the largest tiles. */
internal fun firstTileSide(stop: GalleryZoomStop, widthPx: Int, heightPx: Int): Float =
    minOf(widthPx, heightPx).coerceAtLeast(1) / (stop.squareDensityOrNull() ?: GridDensity.LARGE).columns.toFloat()
