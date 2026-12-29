package nl.atlas.gallery.featureperf

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.PerfA1FrameProbe
import nl.atlas.gallery.PathStage
import nl.atlas.gallery.StartupPath
import nl.atlas.gallery.PhotoDraw
import nl.atlas.gallery.StartupTile
import nl.atlas.gallery.StartupPhase
import nl.atlas.gallery.readGalleryMediaGrant
import nl.atlas.gallery.startupTrace

/**
 * PERF-A1A / #1439, synthetic CI witness only: a photo tile of the top-level
 * Pictures page reports that it drew a decoded photo, with the access it was read under.
 * Null in every normal build and on every other page, where a tile then pays
 * one local read and nothing else.
 */
internal val LocalPerfA1PhotoDraw = compositionLocalOf<((PhotoDraw) -> Unit)?> { null }

internal val LocalStartupPath = compositionLocalOf<StartupPath?> { null }

/** True only under the synthetic CI witness: gates the startup plan log. */
internal val LocalPerfA1DebugWitness = compositionLocalOf { false }

internal fun Modifier.photoDrawModifier(
    witness: ((PhotoDraw) -> Unit)?, imageScope: Long,
    tile: StartupTile? = null, layer: Int = 0, generation: Int = 0,
    hasPhoto: () -> Boolean = { true }
): Modifier = if (witness == null) this else drawWithContent {
    drawContent()
    if (size.width > 0f && size.height > 0f && hasPhoto()) {
        witness(PhotoDraw(imageScope, tile, layer,
            if (layer == StartupTile.SHARP) tile?.sharpSuccess ?: 0 else generation))
    }
}

/**
 * Hands each drawn photo of [content] to [probe]. A cached cold start counts
 * only when the drawn list is [cachedOrder]: the sorted, unfiltered catalogue
 * of this publication, whose photos the page shows ([shownEpoch], #1681). The
 * startup matrix additionally logs the first photo of the process with the page
 * ([surface]) and zoom [stop] that drew it.
 */
@Composable
internal fun PicturesPhotoWitness(
    probe: PerfA1FrameProbe,
    publication: GalleryPublishedInventory,
    shownEpoch: Long,
    grants: GalleryMediaGrant,
    surface: String,
    stop: String,
    cachedOrder: () -> Boolean,
    content: @Composable () -> Unit
) {
    val trace = startupTrace
    if (trace != null && shownEpoch == publication.epoch && cachedOrder()) {
        trace.inventory(StartupPhase.WITNESS, publication)
        SideEffect { trace.inventory(StartupPhase.APPLIED, publication) }
    }
    val context = LocalContext.current
    val matrixEnabled = remember(probe) {
        File(context.noBackupFilesDir, "atlas-pictures-startup-matrix").isFile
    }
    val matrixFirstDraw = remember { AtomicBoolean(false) }
    val imageScope = LocalGalleryPublicationEpoch.current
    val photoDraw: (PhotoDraw) -> Unit = photoDraw@{ photo ->
        val tileScope = photo.scope
        // Callback after decoded content, before any eligibility checks.
        if (!probe.isWarm) trace?.inventory(StartupPhase.DECODED, publication, photo = photo)
        // #1045: read in each tile's draw scope, so a warm return (onStarted
        // bumps it) redraws retained tile layers.
        if (probe.drawGeneration < 0) return@photoDraw
        // A tile read under an earlier access, or of the photos before these, counts for nothing.
        if (tileScope < 0L || tileScope != imageScope || shownEpoch != publication.epoch ||
            !publication.showable(grants)) return@photoDraw
        if (matrixEnabled && matrixFirstDraw.compareAndSet(false, true)) {
            probe.noteMatrixPhotoDraw(surface, stop)
            Log.i("ATLAS_PICTURES_STARTUP",
                "pid=${android.os.Process.myPid()} surface=$surface stop=$stop")
        }
        if (!probe.wantsDraws) return@photoDraw
        val cachedPlan = cachedOrder() && readGalleryMediaGrant(context) == grants
        if (cachedPlan || probe.isWarm) {
            // An unchanged, grant-identical scan confirms the cached rows under a new ticket.
            val confirmed = publication.catalogueEpoch != publication.epoch
            val cached = cachedPlan && (publication.fromCache || confirmed)
            probe.noteDraw(cached, if (cached && !publication.fromCache) publication.epoch else null, publication)
        }
    }
    // The empty initial state and the cached inventory can both have ticket zero.
    val path = if (trace != null && !probe.isWarm && publication.observedGrant != null) {
        remember(publication.epoch, publication.catalogueEpoch, surface) {
            val stage = when (surface) {
                "day" -> PathStage.DAY
                "square" -> PathStage.SQUARE
                else -> PathStage.PLAIN
            }
            trace.path(stage, publication.epoch, publication.catalogueEpoch, publication.items.size)
        }
    } else null
    CompositionLocalProvider(LocalPerfA1PhotoDraw provides photoDraw,
        LocalStartupPath provides path,
        LocalPerfA1DebugWitness provides true, content = content)
}
