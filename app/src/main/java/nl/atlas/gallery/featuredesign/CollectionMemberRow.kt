package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.displayAspectRatioOrNull

/** A common height that fits the supplied aspect ratios without stretching short strips. */
internal fun collectionStripHeight(
    ratios: List<Float>, availableWidth: Float, gap: Float, maxHeight: Float
): Float {
    if (ratios.isEmpty()) return 0f
    val usable = (availableWidth - gap * (ratios.size - 1)).coerceAtLeast(0f)
    return (usable / ratios.sum()).coerceAtMost(maxHeight)
}

/**
 * Only real stills, no face crops. A missing aspect is rendered in a neutral
 * square constraint; the caller uses ContentScale.Fit, so no image is
 * stretched or cropped even when metadata is missing.
 *
 * ONE-6A (#1806, ONE_ATLAS §6): while a member's photos are still loading the
 * strip holds [placeholders] quiet square tiles at the strip's own height, so
 * the row keeps its shape and never says "No photo previews" for someone who
 * has photos. 0 draws nothing.
 */
@Composable
internal fun CollectionPhotoStrip(
    photos: List<MediaRecord>,
    modifier: Modifier = Modifier,
    placeholders: Int = COLLECTION_STRIP_PLACEHOLDERS,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    // The upstream projection is bounded to four; preserve order and do not
    // manufacture additional references here.
    if (photos.isEmpty()) {
        if (placeholders > 0) CollectionStripPlaceholders(placeholders, modifier)
        return
    }
    val ratios = photos.map { it.displayAspectRatioOrNull() ?: 1f }
    val gap = 4.dp
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val height = collectionStripHeight(ratios, maxWidth.value, gap.value, 96f).dp
        if (height.value > 0f) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                photos.forEachIndexed { index, photo ->
                    preview(photo, Modifier
                        .width(height * ratios[index])
                        .height(height)
                        .clip(RoundedCornerShape(AtlasTokens.Radii.CollectionStrip)))
                }
            }
        }
    }
}

/** Quiet tiles a loading strip holds; three, like the strip of real photos (EDITORIAL §6). */
internal const val COLLECTION_STRIP_PLACEHOLDERS = 3

@Composable
private fun CollectionStripPlaceholders(count: Int, modifier: Modifier) {
    val gap = 4.dp
    BoxWithConstraints(modifier.fillMaxWidth()
        // Decorative, but findable: the tag is set inside the cleared
        // semantics (a testTag after clearAndSetSemantics is cleared too).
        .clearAndSetSemantics { testTag = "atlas-collection-strip-placeholder" }) {
        val ratios = List(count) { 1f }
        val height = collectionStripHeight(ratios, maxWidth.value, gap.value, 96f).dp
        if (height.value > 0f) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                repeat(count) {
                    Box(Modifier.size(height)
                        .clip(RoundedCornerShape(AtlasTokens.Radii.CollectionStrip))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh))
                }
            }
        }
    }
}
