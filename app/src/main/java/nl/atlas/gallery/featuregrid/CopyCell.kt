package nl.atlas.gallery.featuregrid

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featureperf.LocalPerfA1PhotoDraw
import nl.atlas.gallery.featureperf.StartStep
import nl.atlas.gallery.featureperf.startSteps
import nl.atlas.gallery.gridTileMicroMemoryKey
import nl.atlas.gallery.presentationCacheKeyPrefixOrNull
import kotlin.math.max

/** The corner of a photo in the squares. */
internal val GridTileCorner = 3.dp
internal val GridTileShape = RoundedCornerShape(GridTileCorner)

/**
 * A cell of the year whose small copy is in memory: the cell draws it itself. The year has over a
 * thousand cells on screen and all of them come in one frame when a pinch ends there. With a layer
 * that cuts the corners, a box and an image for each, that frame took a third of a second.
 */
internal class CopyCell(
    private val copy: Bitmap, private val drawn: PhotoDrawSignal?
) : RememberObserver {
    private var shader: Shader? = null
    private var brush: ShaderBrush? = null
    private var drawnSize = Size.Unspecified

    /** The middle of the copy over the whole cell, as ContentScale.Crop has it. The cell is too small for a video mark. */
    fun DrawScope.draw() {
        if (size.isEmpty()) return
        val photo = brush?.takeIf { drawnSize == size } ?: fitted(size)
        drawRoundRect(photo, cornerRadius = CornerRadius(GridTileCorner.toPx()))
    }

    private fun fitted(size: Size): ShaderBrush {
        val image = shader ?: ImageShader(copy.asImageBitmap()).also { shader = it }
        val scale = max(size.width / copy.width, size.height / copy.height)
        image.setLocalMatrix(Matrix().apply {
            setScale(scale, scale)
            postTranslate((size.width - copy.width * scale) / 2f, (size.height - copy.height * scale) / 2f)
        })
        drawnSize = size
        return ShaderBrush(image).also { brush = it }
    }

    override fun onRemembered() {
        startSteps.reached(StartStep.PICTURE)
        drawn?.drawn()
    }

    override fun onForgotten() = Unit
    override fun onAbandoned() = Unit
}

/**
 * The [CopyCell] of [media], or null when its copy is not in memory: MediaPreview then loads it, or the photo.
 * A cell keeps what it started with, so a copy that comes in later does not build it a second time.
 */
@Composable
internal fun rememberCopyCell(media: MediaRecord, mediaUri: String, pixels: Int): CopyCell? {
    // The synthetic start measurement follows every layer of a tile.
    if (LocalPerfA1PhotoDraw.current != null) return null
    val epoch = LocalGalleryPublicationEpoch.current
    val signal = LocalPhotoDrawSignal.current
    val cell = remember(media, mediaUri, epoch) {
        if (!MicroThumbnails.active) null
        else gridTileMicroMemoryKey(media.presentationCacheKeyPrefixOrNull(epoch, mediaUri = mediaUri))
            ?.let(MicroThumbnails::cached)?.takeIf { MicroThumbnails.fits(it, pixels) }
            ?.let { copy ->
                ThumbnailPipeline.stats.tilesReady.incrementAndGet()
                CopyCell(copy, signal)
            }
    }
    val probe = ThumbnailPipeline.probe
    if (cell != null && probe != null) SideEffect {
        probe.record(mediaUri, isMicroLayer = true, hasImage = true)
        probe.recordFallback(mediaUri, hasImage = false)
    }
    return cell
}
