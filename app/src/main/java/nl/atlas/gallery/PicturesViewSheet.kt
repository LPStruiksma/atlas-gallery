package nl.atlas.gallery

import android.content.Context
import androidx.compose.runtime.Composable
import nl.atlas.gallery.featuredesign.AtlasViewChoice
import nl.atlas.gallery.featuredesign.AtlasViewSection
import nl.atlas.gallery.featuredesign.AtlasViewSheet
import nl.atlas.gallery.featuregrid.GalleryZoomStop
import nl.atlas.gallery.featuregrid.GridDensity

/**
 * ONE-2 (#1210) Phase B: Pictures' one View sheet. It replaces the former
 * "Timeline & dates" menu entry and makes every pinch stop reachable by tap.
 * Sort stays on the order line (SORT-UI #1797). This file only maps the
 * host's existing layout state onto the shared [AtlasViewSheet]; the host
 * applies a [PicturesViewMove] with its existing transitions, so no new
 * preference, enum or layout exists.
 */
internal data class PicturesViewState(
    /** The justified real-shape rows (original or a BRAND-L8 day stop) are on screen. */
    val ratioRows: Boolean,
    /** The ratio rows were entered from the timeline (they then show day stops and dates). */
    val ratioFromTimeline: Boolean,
    val ratioDayStop: GalleryZoomStop,
    /** Square grids: the dated timeline (true) or the plain grid (false). */
    val timelineEnabled: Boolean,
    /** The square grid's own remembered density ("photos" key). */
    val squareDensity: GridDensity,
    /** Date headers only mean something for a date sort; otherwise the switch says "Timeline layout". */
    val dateSort: Boolean
) {
    /** Timeline-family layouts offer all six stops; the plain family offers four. */
    val timelineFamily: Boolean get() = if (ratioRows) ratioFromTimeline else timelineEnabled

    /** The stop the user sees now, never a guessed one. */
    val selectedStop: GalleryZoomStop get() = when {
        ratioRows && ratioFromTimeline -> ratioDayStop
        ratioRows -> GalleryZoomStop.ORIGINAL
        timelineEnabled -> GalleryZoomStop.forDensity(squareDensity)
        // The plain grid clamps month and year to small (AtlasFeatureGrid.classic).
        else -> GalleryZoomStop.forDensity(minOf(squareDensity, GridDensity.SMALL))
    }

    /** Timeline Large/Medium restored as square tiles (pre-BRAND-L8): Real shapes is off. */
    val squareDayStop: Boolean get() = !ratioRows && timelineEnabled &&
        (squareDensity == GridDensity.LARGE || squareDensity == GridDensity.MEDIUM)

    val stops: List<GalleryZoomStop> get() =
        if (timelineFamily) GalleryZoomStop.entries
        else listOf(GalleryZoomStop.ORIGINAL, GalleryZoomStop.LARGE,
            GalleryZoomStop.MEDIUM, GalleryZoomStop.SMALL)
}

/** What the host does for one choice; each maps to an existing pinch transition. */
internal sealed interface PicturesViewMove {
    /** Enter the real-shape rows at [stop] (ORIGINAL, or a timeline day stop). */
    data class RatioRows(val stop: GalleryZoomStop, val fromTimeline: Boolean) : PicturesViewMove
    /** Show square tiles at [density] in the timeline or plain grid. */
    data class Square(val density: GridDensity, val timeline: Boolean) : PicturesViewMove
}

/**
 * The legal move for [stop] in the current family. Timeline: Original, Large and
 * Medium are the approved real-shape day rows (BRAND-L8, the pinch stops), and
 * Small, Months and Years the square overviews. Plain: Original proportions is the
 * uncropped rows; Large, Medium and Small stay square. Null: already showing it.
 */
internal fun PicturesViewState.moveFor(stop: GalleryZoomStop): PicturesViewMove? {
    require(stop in stops) { "$stop is not offered here" }
    // A legacy square Large/Medium stays as it is on reselect; "Real shapes" moves it.
    if (squareDayStop && stop == selectedStop) return null
    val move = if (timelineFamily) {
        when (stop) {
            GalleryZoomStop.ORIGINAL, GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM ->
                PicturesViewMove.RatioRows(stop, fromTimeline = true)
            else -> PicturesViewMove.Square(stop.squareDensityOrNull()!!, timeline = true)
        }
    } else {
        when (stop) {
            GalleryZoomStop.ORIGINAL -> PicturesViewMove.RatioRows(stop, fromTimeline = false)
            else -> PicturesViewMove.Square(stop.squareDensityOrNull()!!, timeline = false)
        }
    }
    return move.takeUnless { it == currentMove() }
}

/** The move that would describe today's layout, so a reselect does nothing. */
private fun PicturesViewState.currentMove(): PicturesViewMove = when {
    ratioRows -> PicturesViewMove.RatioRows(selectedStop, ratioFromTimeline)
    else -> PicturesViewMove.Square(selectedStop.squareDensityOrNull() ?: GridDensity.LARGE, timelineEnabled)
}

internal fun picturesStopLabel(stop: GalleryZoomStop): String = when (stop) {
    GalleryZoomStop.ORIGINAL -> "Original proportions"
    GalleryZoomStop.LARGE -> "Large"
    GalleryZoomStop.MEDIUM -> "Medium"
    GalleryZoomStop.SMALL -> "Small"
    GalleryZoomStop.MONTH -> "Months"
    GalleryZoomStop.YEAR -> "Years"
}

/** The sheet's sections for [state]. Tags: `atlas-view-<stop>`, `atlas-timeline-toggle`, `atlas-view-real-shapes`. */
internal fun picturesViewSections(
    state: PicturesViewState,
    onMove: (PicturesViewMove) -> Unit,
    onToggleTimeline: () -> Unit,
    /** An album's photos, videos or both (#2529); null without that choice. */
    show: AtlasViewSection? = null
): List<AtlasViewSection> {
    val sizes = state.stops.map { stop ->
        AtlasViewChoice.Radio("atlas-view-" + stop.name.lowercase(), picturesStopLabel(stop),
            selected = stop == state.selectedStop,
            onSelect = { state.moveFor(stop)?.let(onMove) })
    }
    val layout = buildList {
        // A legacy square Large/Medium timeline: the same size uncropped is the day stop.
        if (state.squareDayStop) add(AtlasViewChoice.Command("atlas-view-real-shapes",
            "Real shapes, no cropping") {
            onMove(PicturesViewMove.RatioRows(state.selectedStop, fromTimeline = true))
        })
        // The existing layout switch, on the square grids only: in the real-shape rows
        // the size choice above already says where you go, and no second control may
        // claim a state the rows cannot show.
        if (!state.ratioRows) add(AtlasViewChoice.Toggle("atlas-timeline-toggle",
            if (state.dateSort) "Show dates" else "Timeline layout",
            checked = state.timelineEnabled, onChange = { onToggleTimeline() }))
    }
    return listOfNotNull(AtlasViewSection("Tile size", sizes), AtlasViewSection(null, layout), show)
}

/**
 * The square grid's remembered density, read where AtlasTimelineGallery and
 * AtlasFeatureGrid write it (same file, same "photos" key, same default).
 */
internal fun picturesSquareDensity(context: Context): GridDensity = gridDensity(context, "photos")

/** The square density a grid last wrote under [viewKey]. */
internal fun gridDensity(context: Context, viewKey: String): GridDensity = GridDensity.fromColumns(
    context.applicationContext.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
        .getInt(viewKey, GridDensity.MEDIUM.columns))

@Composable
internal fun PicturesViewSheet(
    state: PicturesViewState,
    onMove: (PicturesViewMove) -> Unit,
    onToggleTimeline: () -> Unit,
    show: AtlasViewSection? = null,
    onDismiss: () -> Unit
) = AtlasViewSheet(picturesViewSections(state, onMove, onToggleTimeline, show), onDismiss)
