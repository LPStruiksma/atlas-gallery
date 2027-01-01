package nl.atlas.gallery

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import nl.atlas.gallery.featuregrid.GalleryZoomStop
import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featuregrid.isDayStop

/**
 * How a page of photos is laid out, and where each layout is scrolled to. Pictures has one and the open
 * albums share another (#1439): what one shows never changes what the other opens on.
 */
internal class GridSurface(
    /** Real shapes in day rows, in place of squares. */
    val original: MutableState<Boolean>,
    /** Squares by day, in place of the plain grid. */
    val timeline: MutableState<Boolean>,
    /** The squares a pinch in from day rows enters the timeline at; taken once. */
    val entryDensity: MutableState<GridDensity?>,
    /** A pinch or tap out of day rows goes to the timeline, where the user came from. */
    val returnToTimeline: MutableState<Boolean>,
    /** Which real-shape day stop it shows: ORIGINAL, LARGE or MEDIUM (BRAND-L8 #661). */
    val dayStop: MutableState<GalleryZoomStop>,
    val rows: LazyListState,
    val plainGrid: LazyGridState
) {
    /** "Show dates": days and their headings, in whichever layout. Changing it gives Small squares, as the View sheet does. */
    var dates: Boolean
        get() = if (original.value) returnToTimeline.value else timeline.value
        set(on) {
            entryDensity.value = GridDensity.SMALL
            timeline.value = on
            original.value = false
        }
}

/** Opens on [first] when that is a day stop, else on squares; a rotation finds it as it was. */
@Composable
internal fun rememberGridSurface(first: GalleryZoomStop? = null): GridSurface {
    val day = first?.takeIf { it.isDayStop() }
    val original = rememberSaveable { mutableStateOf(day != null) }
    val timeline = rememberSaveable { mutableStateOf(true) }
    val entryDensity = remember { mutableStateOf<GridDensity?>(null) }
    val returnToTimeline = rememberSaveable { mutableStateOf(true) }
    val dayStop = rememberSaveable { mutableStateOf(day ?: GalleryZoomStop.ORIGINAL) }
    val rows = rememberLazyListState()
    val plainGrid = rememberLazyGridState()
    return remember(rows, plainGrid) {
        GridSurface(original, timeline, entryDensity, returnToTimeline, dayStop, rows, plainGrid)
    }
}
