package nl.atlas.gallery.featurealbums

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.AlbumNameCheck
import nl.atlas.gallery.featurecollections.NameSheet
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasSpace

/** Three across; two with large text, so a short name stays on one line. */
@Composable
internal fun folderColumns() = GridCells.Fixed(if (LocalDensity.current.fontScale >= 1.5f) 2 else 3)

/**
 * "Copy to folder" and "Move to folder" (#568): the folders, with "New folder" as the first
 * tile. A tap on a folder picks it; New folder asks for a name first, in the one name sheet.
 * Back or the arrow closes without changes.
 */
@Composable
fun AlbumPickerScreen(
    title: String,
    albums: List<AlbumSummary>?,
    onPick: (AlbumSummary) -> Unit,
    onCreate: (String) -> Unit,
    nameProblem: (String) -> String?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    coverRenderer: (@Composable (MediaRecord, Modifier) -> Unit)? = null
) {
    BackHandler(onBack = onClose)
    var creating by remember { mutableStateOf(false) }
    // The picker draws above the Scaffold, so it keeps clear of the system bars itself.
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .systemBarsPadding().testTag("atlas-album-picker")) {
        AtlasGalleryHeader(title = title, onBack = onClose, headline = AtlasHeadline.Sub)
        if (albums == null) {
            AtlasGalleryLoading("Loading folders…", bottomInset = 0.dp)
        } else {
            LazyVerticalGrid(
                columns = folderColumns(),
                contentPadding = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter,
                    top = 8.dp, bottom = AtlasSpace.Section),
                horizontalArrangement = Arrangement.spacedBy(AtlasSpace.TileGap),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.fillMaxSize().testTag("atlas-album-picker-grid")
            ) {
                item(key = "create") {
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(AtlasSpace.CoverCorner))
                            .clickable(role = Role.Button, onClickLabel = "New folder") { creating = true }
                            .semantics { contentDescription = "New folder" }
                            .testTag("atlas-album-picker-create")
                    ) {
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(1f)
                                .clip(RoundedCornerShape(AtlasSpace.CoverCorner))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(28.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("New folder", style = MaterialTheme.typography.titleSmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 2.dp))
                    }
                }
                if (albums.isEmpty()) {
                    item(key = "empty", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Text("No folders yet", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp).testTag("atlas-album-picker-empty"))
                    }
                }
                // Positional keys: folder paths never reach lazy saved state.
                itemsIndexed(albums) { index, album ->
                    AtlasAlbumCard(
                        album = album,
                        onOpen = { onPick(album) },
                        mediaFilter = AlbumMediaFilter.ALL,
                        coverRenderer = coverRenderer,
                        modifier = Modifier.testTag("atlas-album-picker-album-$index")
                    )
                }
            }
        }
    }
    if (creating) {
        NameSheet(
            title = "New folder", initial = "", confirmLabel = "Create", placeholder = "Folder name",
            check = { typed ->
                if (typed.isBlank()) AlbumNameCheck.Blank
                else nameProblem(typed)?.let(AlbumNameCheck::Problem) ?: AlbumNameCheck.Ok
            },
            // Done and Create may land together: the first one creates.
            onConfirm = { name -> if (creating) { creating = false; onCreate(name) } },
            onDismiss = { creating = false }
        )
    }
}
