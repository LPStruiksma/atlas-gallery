package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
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
 * Shared L5 named-member row. The host supplies only current, authorized,
 * distinct full-photo records from its grant-fenced projection; it must
 * recheck the grant and member identity before opening the existing detail.
 * Neither the row nor the renderer owns, saves, or resolves a media key.
 *
 * The whole row is one accessible button with name, count and date text;
 * previews are decorative (the renderer must not add click actions or labels).
 */
@Composable
internal fun CollectionMemberRow(
    name: String,
    countLabel: String,
    latestDateLabel: String?,
    photos: List<MediaRecord>,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    Column(
        modifier.fillMaxWidth()
            .heightIn(min = AtlasSpace.MinimumTarget)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(name, style = MaterialTheme.typography.titleMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            listOfNotNull(countLabel, latestDateLabel).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        CollectionPhotoStrip(photos, preview = preview)
    }
}

/**
 * Only real stills, no filler tiles or face crops. A missing aspect is rendered
 * in a neutral square constraint; the caller uses ContentScale.Fit, so no
 * image is stretched or cropped even when metadata is missing.
 */
@Composable
internal fun CollectionPhotoStrip(
    photos: List<MediaRecord>,
    modifier: Modifier = Modifier,
    preview: @Composable (MediaRecord, Modifier) -> Unit,
    /** PEOPLE-OPEN-1 (#1805): rows still arriving: placeholders, not "No photo previews". */
    loading: Boolean = false
) {
    // The upstream projection is bounded to four; preserve order and do not
    // manufacture additional references here.
    if (photos.isEmpty() && loading) {
        // Neutral, decorative tiles in the strip's own height; no media reference.
        Row(modifier.fillMaxWidth().testTag("atlas-collection-strip-loading"),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(4) {
                Box(Modifier.weight(1f).height(96.dp)
                    .clip(RoundedCornerShape(AtlasTokens.Radii.CollectionStrip))
                    // Surface equals Ground in the light scheme: a faint ink tint stays
                    // visible as a quiet tile in both themes.
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)))
            }
        }
        return
    }
    if (photos.isEmpty()) {
        Text("No photo previews", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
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
