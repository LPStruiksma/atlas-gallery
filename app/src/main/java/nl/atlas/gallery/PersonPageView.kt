package nl.atlas.gallery

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasViewChoice
import nl.atlas.gallery.featuredesign.AtlasViewSection
import nl.atlas.gallery.featuredesign.AtlasViewSheet
import nl.atlas.gallery.featuregrid.GalleryZoomStop
import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featurepeopleui.personPageCount
import nl.atlas.gallery.featuresearch.SearchMediaKind

/** The person page's own key of the shared grid density, as its grid writes it. */
internal const val PERSON_GRID_KEY = "people"

internal fun mediaKindLabel(kind: SearchMediaKind): String = when (kind) {
    SearchMediaKind.ALL -> "Photos and videos"
    SearchMediaKind.PHOTOS -> "Photos"
    SearchMediaKind.VIDEOS -> "Videos"
}

/** PEOPLE-FILTER-1 (#2528): "Show" in a View sheet: photos and videos, or one of them. */
internal fun mediaKindSection(kind: SearchMediaKind, onKind: (SearchMediaKind) -> Unit): AtlasViewSection =
    AtlasViewSection("Show", SearchMediaKind.entries.map { choice ->
        AtlasViewChoice.Radio("atlas-view-show-" + choice.name.lowercase(), mediaKindLabel(choice),
            selected = choice == kind, onSelect = { if (choice != kind) onKind(choice) })
    })

/** The header's View icon, in lapis while the page shows only photos or only videos. */
@Composable
internal fun PersonViewButton(kind: SearchMediaKind, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(AtlasSpace.MinimumTarget).testTag("atlas-person-view")
        .semantics { if (kind != SearchMediaKind.ALL) stateDescription = mediaKindLabel(kind) + " only" }) {
        Icon(Icons.Outlined.GridView, contentDescription = "View",
            tint = if (kind == SearchMediaKind.ALL) LocalContentColor.current else MaterialTheme.colorScheme.primary)
    }
}

/** The person page's View sheet: every pinch stop of its grid by tap, then what it shows. */
@Composable
internal fun PersonViewSheet(
    view: PersonPageView, ratioRows: Boolean, chosen: GridDensity?,
    onOriginal: () -> Unit, onSquare: (GridDensity) -> Unit, onDismiss: () -> Unit
) {
    val square = chosen ?: gridDensity(LocalContext.current, PERSON_GRID_KEY)
    val now = if (ratioRows) GalleryZoomStop.ORIGINAL else GalleryZoomStop.forDensity(square)
    AtlasViewSheet(listOfNotNull(
        AtlasViewSection("Tile size", GalleryZoomStop.entries.map { stop ->
            AtlasViewChoice.Radio("atlas-view-" + stop.name.lowercase(), picturesStopLabel(stop),
                selected = stop == now, onSelect = {
                    if (stop != now) stop.squareDensityOrNull()?.let(onSquare) ?: onOriginal()
                })
        }),
        mediaKindSection(view.kind, view.onKind).takeIf { view.offersKind }
    ), onDismiss)
}

/** The header's count; an empty page of videos counts videos. */
internal fun personPageCountLine(photos: Int, videos: Int, kind: SearchMediaKind): String =
    if (photos + videos == 0 && kind == SearchMediaKind.VIDEOS) "0 videos" else personPageCount(photos, videos)
