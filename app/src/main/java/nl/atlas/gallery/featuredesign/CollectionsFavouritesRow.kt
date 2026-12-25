package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuretrash.TrashPlan

/**
 * FAV-1 (#1189): the first row of Collections, in the same style as the rows below it. It draws
 * nothing without favourites, and nothing during the first count: that takes milliseconds and a
 * line would only blink. Later counts keep the last row ([CollectionSourceState.READY]).
 */
internal fun LazyListScope.favouritesRow(
    favourites: CollectionLandingMember?,
    state: CollectionSourceState,
    failure: String?,
    onRetry: () -> Unit,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    if (state == CollectionSourceState.FAILED) item(key = "collections-source-favourites") {
        CollectionsSourceFailed("favourites", "Favourites", onRetry, failure)
    } else if (favourites != null) item(key = "collections-favourites") {
        CollectionMixedRow(favourites, Modifier.testTag("atlas-collections-favourites"), preview)
    }
}

/** A row whose strip can hold videos too: Favourites, and every type (CollectionsTypeRows.kt). */
@Composable
internal fun CollectionMixedRow(
    member: CollectionLandingMember, modifier: Modifier, preview: @Composable (MediaRecord, Modifier) -> Unit
) = CollectionMemberRow(
    name = member.name,
    countLabel = member.countLabel,
    latestDateLabel = member.latestDateLabel,
    photos = member.photos,
    onOpen = member.onOpen,
    modifier = modifier
) { media, tile ->
    Box(tile) {
        preview(media, Modifier.fillMaxSize())
        if (media.isVideo) StripVideoBadge(media.durationMillis)
    }
}

/** Play sign and length on a video in the strip; the length only where it fits. The row speaks for TalkBack. */
@Composable
private fun StripVideoBadge(durationMillis: Long) {
    BoxWithConstraints(Modifier.fillMaxSize().clearAndSetSemantics {},
        contentAlignment = Alignment.BottomEnd) {
        val showLength = durationMillis > 0L && maxWidth >= 64.dp * LocalDensity.current.fontScale
        Row(Modifier.padding(4.dp)
            .background(Color.Black.copy(alpha = .6f), CircleShape)
            .padding(horizontal = if (showLength) 6.dp else 3.dp, vertical = if (showLength) 0.dp else 3.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White,
                modifier = Modifier.size(14.dp))
            if (showLength) Text(TrashPlan.durationLabel(durationMillis), color = Color.White,
                style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false,
                modifier = Modifier.padding(start = 2.dp))
        }
    }
}
