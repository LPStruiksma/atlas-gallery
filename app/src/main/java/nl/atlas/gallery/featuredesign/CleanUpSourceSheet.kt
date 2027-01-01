package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.CleanUpSource
import nl.atlas.gallery.CleanUpSources
import nl.atlas.gallery.MediaRecord

/** ONE-7 (#1222): which album or month to go through. Null [sources]: they are still being listed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CleanUpSourceSheet(
    sources: CleanUpSources?, onChoose: (CleanUpSource) -> Unit, onDismiss: () -> Unit,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    // The sheet window provides its own density and direction; keep the caller's (font scale, RTL).
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 600.dp,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface,
        // The list goes on under the gesture bar and ends above it.
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }) {
        CompositionLocalProvider(LocalDensity provides density, LocalLayoutDirection provides direction) {
            CleanUpSourceList(sources, onChoose, onDismiss, Modifier.fillMaxHeight(), preview)
        }
    }
}

/** The sheet without its window, so a JVM picture can show it. */
@Composable
internal fun CleanUpSourceList(
    sources: CleanUpSources?, onChoose: (CleanUpSource) -> Unit, onDismiss: () -> Unit,
    modifier: Modifier = Modifier, preview: @Composable (MediaRecord, Modifier) -> Unit
) = Column(modifier.fillMaxWidth().testTag("atlas-clean-up-sources")) {
    IconButton(onClick = onDismiss, Modifier.padding(start = 4.dp).size(AtlasSpace.MinimumTarget)
        .testTag("atlas-clean-up-sources-close")) { Icon(Icons.Filled.Close, contentDescription = "Close") }
    LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("atlas-clean-up-sources-list"),
        state = rememberLazyListState(), contentPadding = PaddingValues(
            bottom = AtlasSpace.Section + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
        item(key = "headline") {
            Text("Choose a source", Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 8.dp)
                .semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground)
        }
        if (sources == null) item(key = "listing") {
            Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = AtlasSpace.Gutter),
                verticalAlignment = Alignment.CenterVertically) {
                AtlasLoadingArc(progress = null, size = 28.dp, tag = "atlas-clean-up-sources-arc")
                Spacer(Modifier.width(10.dp))
                Text("Listing albums and months", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            group("Albums", sources.albums, onChoose, preview)
            group("Months", sources.months, onChoose, preview = null)
        }
    }
}

private fun LazyListScope.group(
    name: String, sources: List<CleanUpSource>, onChoose: (CleanUpSource) -> Unit,
    preview: (@Composable (MediaRecord, Modifier) -> Unit)?
) {
    if (sources.isEmpty()) return
    item(key = name) { AtlasToolGroup(name, "atlas-clean-up-sources-${name.lowercase()}") }
    items(sources, key = { "$name:${it.key}" }) { source ->
        AtlasToolRow(source.title, source.count, { onChoose(source) },
            Modifier.testTag("atlas-clean-up-source"), leading = if (preview == null) null else ({
                Box(Modifier.size(64.dp, 56.dp).clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh).clearAndSetSemantics { }) {
                    source.cover?.let { preview(it, Modifier.fillMaxSize()) }
                }
            }))
    }
}
