package nl.atlas.gallery.featurealbums

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasSelectionSphere
import nl.atlas.gallery.featuredesign.AtlasSpace

/**
 * Explicit opt-in session-only cover chooser; no saved URI or image decoding.
 *
 * The integrator MUST pass a current authorized inventory and its publication
 * epoch. All preview and selection actions fail closed on a stale source/epoch
 * and the final choice is a typed request, not a database/storage mutation.
 *
 * Rendering requires I's grant/revision-aware MediaPreview implementation.
 * Without that callback, there is no blind "select cover" control.
 */
@Composable
fun AtlasAlbumCoverChooser(
    projection: AlbumCoverChoiceProjection?,
    authorizedSource: List<MediaRecord>,
    accessEpoch: Long,
    route: AlbumRoute,
    onDismiss: () -> Unit,
    onChoose: (AlbumCoverChoice) -> Unit,
    coverRenderer: (@Composable (MediaRecord, Modifier) -> Unit)?,
    modifier: Modifier = Modifier,
    pageCursor: AlbumCoverPageCursor? = null,
    onOlderPage: ((AlbumCoverPageCursor) -> Unit)? = null,
    onPreviousPage: (() -> Unit)? = null,
    isLoading: Boolean = false,
    /** Presentation only: the source-validated custom cover, never an access grant. */
    selectedCoverUri: String? = null,
    /** I must revalidate the live permission generation before clearing a preference. */
    onRestoreAutomatic: (() -> Unit)? = null,
    /**
     * Independent live permission-generation token, not the catalogue epoch.
     * null = conservative epoch-derived default (fails closed on a bad epoch).
     */
    currentPermissionScope: AlbumCoverPermissionScope? = null
) {
    val candidates = currentAlbumCoverChoicesOrNull(
        projection, authorizedSource, accessEpoch, route, pageCursor,
        permissionScope = currentPermissionScope)
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AtlasGalleryHeader(
            title = "Cover photo", headline = AtlasHeadline.Sub, onBack = onDismiss,
            backTag = "atlas-cover-picker-back",
            subtitle = albumCoverRouteContext(route) + when (route.mediaFilter) {
                AlbumMediaFilter.ALL -> ""
                AlbumMediaFilter.PHOTOS -> ", photos only"
                AlbumMediaFilter.VIDEOS -> ", videos only"
            }
        )
        when {
            isLoading -> {
                // Background next-page work has not yet published a complete
                // grant-bound projection. Do not misreport this as revocation.
                AtlasGalleryLoading("Loading covers…", bottomInset = 0.dp)
            }
            // DESIGN-6 #136: one short line and the real way out (close).
            candidates == null -> AtlasEmptyState(
                title = "Album changed",
                explanation = "Open the cover picker again.",
                actionLabel = "Close",
                onAction = onDismiss,
                bottomInset = 0.dp
            )
            coverRenderer == null -> AtlasEmptyState(
                title = "Covers can’t be shown",
                actionLabel = "Close",
                onAction = onDismiss,
                bottomInset = 0.dp
            )
            candidates.isEmpty() -> AtlasEmptyState(
                title = "No covers to choose",
                actionLabel = "Close",
                onAction = onDismiss,
                bottomInset = 0.dp
            )
            else -> {
                // The choice is not saved: it lasts until the library changes or Atlas closes.
                if (selectedCoverUri != null && onRestoreAutomatic != null) Row(
                    Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget)
                        .clickable(role = Role.Button, onClick = onRestoreAutomatic)
                        .testTag("atlas-cover-restore-automatic")
                        .padding(horizontal = AtlasSpace.Gutter, vertical = 10.dp)
                ) {
                    Column {
                        Text("Use automatic cover", style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary)
                        Text("Your choice stays until your library changes or Atlas closes.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                // URI keys can enter Compose's saveable lazy-item registry.
                // Scope numerical slots to the exact completed projection:
                // never persist a private URI or reuse remembered preview state
                // after another page/permission publication is displayed.
                key(projection) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(96.dp),
                    contentPadding = PaddingValues(
                        start = AtlasSpace.Gutter,
                        end = AtlasSpace.Gutter,
                        top = 8.dp,
                        bottom = AtlasSpace.Section
                    ),
                    horizontalArrangement = Arrangement.spacedBy(AtlasSpace.TileGap),
                    verticalArrangement = Arrangement.spacedBy(AtlasSpace.TileGap),
                    modifier = Modifier.weight(1f)
                ) {
                    itemsIndexed(candidates, key = { index, _ -> index }) { _, candidate ->
                        val isSelected = candidate.uri == selectedCoverUri
                        val label = if (candidate.isVideo)
                            "Use video as cover: ${candidate.name}"
                        else "Use photo as cover: ${candidate.name}"
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(1f)
                                .clip(RoundedCornerShape(AtlasSpace.CoverCorner))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = "Use as album cover"
                                ) {
                                    // Re-evaluate the exact source and epoch at
                                    // click time, not merely composition time.
                                    chooseAlbumCoverOrNull(
                                        projection, authorizedSource, accessEpoch,
                                        route, candidate.uri, pageCursor,
                                        permissionScope = currentPermissionScope
                                    )?.let(onChoose)
                                }
                                .semantics {
                                    contentDescription = if (isSelected)
                                        "$label, selected custom cover" else label
                                }
                                .testTag("atlas-cover-choice")
                        ) {
                            coverRenderer(candidate, Modifier.fillMaxSize())
                            // Keep the video glyph visible on the opposite corner.
                            if (isSelected) AtlasSelectionSphere(Modifier.align(Alignment.TopStart).padding(8.dp))
                            if (candidate.isVideo) Icon(
                                Icons.Filled.PlayCircle,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(24.dp)
                            )
                        }
                    }
                }
                }
                val previous = if (pageCursor != null) onPreviousPage else null
                val next = projection?.nextOlderCursor?.takeIf { onOlderPage != null }
                if (previous != null || next != null) {
                    // At large font scales place controls vertically rather than
                    // clipping two long, independently accessible button labels.
                    val largeText = LocalDensity.current.fontScale >= 1.5f
                    if (largeText) {
                        Column(
                            Modifier.fillMaxWidth().padding(
                                horizontal = AtlasSpace.Gutter, vertical = 6.dp)
                        ) {
                            if (previous != null) CoverPageButton(
                                "Newer photos", "atlas-cover-page-back",
                                previous, Modifier.fillMaxWidth()
                            )
                            if (next != null && onOlderPage != null) CoverPageButton(
                                "Older photos", "atlas-cover-page-next",
                                { onOlderPage(next) }, Modifier.fillMaxWidth()
                            )
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth().padding(
                                horizontal = AtlasSpace.Gutter, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (previous != null) CoverPageButton(
                                "Newer photos", "atlas-cover-page-back", previous
                            ) else Spacer(Modifier.width(1.dp))
                            if (next != null && onOlderPage != null) CoverPageButton(
                                "Older photos", "atlas-cover-page-next",
                                { onOlderPage(next) }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Consistent 48dp minimum target across regular and large-text page layouts. */
@Composable
private fun CoverPageButton(
    label: String, testTag: String, onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = AtlasSpace.MinimumTarget).testTag(testTag)
    ) { Text(label) }
}
