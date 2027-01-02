package nl.atlas.gallery.featureintents

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.GalleryViewer
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.ViewerAccess
import nl.atlas.gallery.ViewerVideoAutoplay
import nl.atlas.gallery.featuredesign.AtlasQuietState
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasSystemBarIcons

/** Test tags for the external entry (#573). */
internal object ExternalViewerTags {
    const val ROOT = "atlas-external-viewer"
    const val LOADING = "atlas-external-loading"
    const val ERROR = "atlas-external-error"
    /** The error state's Back slab (BRAND-V14). */
    const val ERROR_BACK = "atlas-external-error-back"
    const val ERROR_TITLE = "atlas-external-error-title"
}

/** Plain copy from the #573 brief; one line, no blame, one way out. */
internal const val EXTERNAL_CANT_OPEN = "Can't open this item"

/**
 * BENCH-2 (#573): the single-item viewer for an item another app handed ATLAS
 * (`ACTION_VIEW`, `MediaStore.ACTION_REVIEW`, `MediaStore.ACTION_REVIEW_SECURE`).
 *
 * - The item is probed on IO first: provider type must be image/video and the
 *   grant must open. Anything else is the plain "Can't open this item" state.
 * - It reuses [GalleryViewer] with [ViewerAccess.EXTERNAL] or [ViewerAccess.SECURE]:
 *   same black ground, zoom and video controls, but no favourite, share, trash,
 *   edit or People. Secure review also loses Details.
 * - Ordinary view/review of a MediaStore row that ATLAS can read with its own
 *   grant swipes through that row's folder ([ExternalNeighbours]); a filmstrip
 *   appears only then. Secure review always stays on the one capture.
 * - Nothing here reads the catalogue, starts a full scan or asks for a permission;
 *   the caller's URI is never persisted. [onClose] finishes the Activity, so Back
 *   (button, gesture or swipe-down) returns straight to the caller or camera.
 */
@Composable
internal fun ExternalViewerHost(
    entry: ExternalEntry,
    onClose: () -> Unit
) {
    // The viewer is always on its black ground, whatever the phone's theme.
    AtlasGalleryTheme(dark = true) {
        AtlasSystemBarIcons(dark = true)
        Box(Modifier.fillMaxSize().background(Color.Black).testTag(ExternalViewerTags.ROOT)) {
            when (entry) {
                // Discard the previous probe and pager before switching to a secure capture.
                is ExternalEntry.Viewer -> key(entry) { ProbedExternalViewer(entry, onClose) }
                else -> ExternalCantOpen(onClose)
            }
        }
    }
}

private sealed interface ExternalViewerState {
    data object Probing : ExternalViewerState
    /** [startUri] is the caller's item; with neighbours it is not the first in [items]. */
    class Ready(val items: List<MediaRecord>, val startUri: String) : ExternalViewerState
    data object Failed : ExternalViewerState
}

@Composable
private fun ProbedExternalViewer(entry: ExternalEntry.Viewer, onClose: () -> Unit) {
    val context = LocalContext.current
    val resolver = remember(context) { context.applicationContext.contentResolver }
    val state by produceState<ExternalViewerState>(ExternalViewerState.Probing, entry) {
        value = withContext(Dispatchers.IO) {
            when (val probe = ExternalItemProbe.probe(resolver, entry)) {
                is ExternalItemProbeResult.Readable -> {
                    val opened = externalRecord(probe)
                    // A2: ordinary view/review of a MediaStore row ATLAS can read
                    // itself gets its folder as neighbours; secure review never.
                    ExternalViewerState.Ready(
                        ExternalNeighbours.load(context.applicationContext, entry, opened) ?: listOf(opened),
                        startUri = opened.uri)
                }
                ExternalItemProbeResult.Unreadable -> ExternalViewerState.Failed
            }
        }
    }
    when (val current = state) {
        // Black ground; the quiet indicator appears only if the provider is slow (>300 ms).
        ExternalViewerState.Probing -> {
            BackHandler(onBack = onClose)
            AtlasGalleryLoading(message = "Opening…", bottomInset = 0.dp,
                modifier = Modifier.testTag(ExternalViewerTags.LOADING))
        }
        is ExternalViewerState.Ready -> GalleryViewer(
            items = current.items,
            startUri = current.startUri,
            access = if (entry.kind.secure) ViewerAccess.SECURE else ViewerAccess.EXTERNAL,
            // VIDEO-AUTO (#1652): the user's switch; the viewer never starts a
            // video in the lock-screen camera review (SECURE).
            videoAutoplay = LocalContext.current.let { c ->
                remember(c) { ViewerVideoAutoplay.fromPrefs(c) }
            },
            onBack = onClose
        )
        ExternalViewerState.Failed -> ExternalCantOpen(onClose)
    }
}

/**
 * BRAND-V14: the one-step failure on the viewer's black ground. A 22 dp
 * outline icon, the plain title and one way out: Back on the lapis action
 * slab (brand-fill, 24 dp radius, 48 dp+), which returns to the caller.
 */
@Composable
internal fun ExternalCantOpen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Column(
        Modifier.fillMaxSize().safeDrawingPadding()
            .padding(horizontal = AtlasQuietState.SideMargin, vertical = 24.dp)
            .testTag(ExternalViewerTags.ERROR),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Outlined.BrokenImage, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(AtlasQuietState.IconSize))
        Spacer(Modifier.height(12.dp))
        Text(EXTERNAL_CANT_OPEN, Modifier.semantics { heading() }.testTag(ExternalViewerTags.ERROR_TITLE),
            style = AtlasQuietState.titleStyle(), color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onClose,
            shape = RoundedCornerShape(AtlasTokens.Radii.Slab),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
            contentPadding = PaddingValues(horizontal = 32.dp),
            modifier = Modifier.heightIn(min = 56.dp).widthIn(min = 160.dp)
                .testTag(ExternalViewerTags.ERROR_BACK)) {
            Text("Back", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * A viewer row for one caller-granted item. Id -1 keeps it out of every
 * MediaStore-row path (prefix table, share eligibility, favourite/trash).
 */
internal fun externalRecord(probe: ExternalItemProbeResult.Readable): MediaRecord {
    val isVideo = probe.kind == ExternalMediaKind.VIDEO
    return MediaRecord(
        id = -1L,
        uri = probe.uri,
        name = probe.displayName ?: if (isVideo) "Video" else "Photo",
        relativePath = "",
        sizeBytes = probe.sizeBytes.coerceAtLeast(0L),
        takenAtMillis = 0L,
        isVideo = isVideo
    )
}
