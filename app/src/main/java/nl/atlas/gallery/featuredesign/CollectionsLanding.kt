package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaRecord

internal enum class CollectionAccess { OFF, PARTIAL, FULL }
internal enum class CollectionLoad { LOADING, FAILED, READY }

/** In-memory render contract; the host retains and checks the real route identity. */
internal data class CollectionLandingMember(
    val name: String,
    val kindLabel: String,
    val countLabel: String,
    val latestDateLabel: String?,
    val photos: List<MediaRecord>,
    val onOpen: () -> Unit
)

/**
 * The transitional L5 landing. Category destinations stay separate from named
 * member details. The host owns the scroll state across navigation, the
 * grant-fenced member projection and all action-time authorization checks.
 * Only existing destinations belong here; ONE-5 owns the future gear/bands.
 */
@Composable
internal fun CollectionsLanding(
    members: List<CollectionLandingMember>,
    access: CollectionAccess,
    load: CollectionLoad,
    listState: LazyListState,
    onCategory: (AtlasCollectionsSection) -> Unit,
    onSettings: () -> Unit,
    onPhotoDna: () -> Unit,
    onHideAlbums: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    /** HIDE-1 (#585): visible hidden count (null while unknown) and its collection. */
    hiddenCount: Int? = null,
    onOpenHidden: (() -> Unit)? = null,
    /** TRASH-1 (#1188): Android's Trash; null on API 29. */
    onOpenTrash: (() -> Unit)? = null,
    onRequestAccess: (() -> Unit)? = null,
    albumsState: CollectionSourceState = CollectionSourceState.READY,
    peopleState: CollectionSourceState = CollectionSourceState.READY,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    Column(modifier.fillMaxSize().testTag("atlas-collections-landing")) {
        AtlasGalleryHeader(
            title = "Collections",
            headline = AtlasHeadline.Page,
            onOpenLibraryStatus = onSettings,
            menuItems = listOf(
                AtlasHeaderMenuItem("Stories", "atlas-albums-menu-stories",
                    onClick = { onCategory(AtlasCollectionsSection.STORIES) }),
                AtlasHeaderMenuItem("Photo DNA", "atlas-albums-menu-photo-dna",
                    onClick = onPhotoDna),
                AtlasHeaderMenuItem("Hide albums", "atlas-albums-menu-hide",
                    onClick = onHideAlbums)
            )
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("atlas-collections-list"),
            contentPadding = PaddingValues(
                start = AtlasSpace.Gutter, end = AtlasSpace.Gutter,
                bottom = AtlasSpace.Section + LocalAtlasBottomChrome.current
            )
        ) {
            if (access == CollectionAccess.OFF) {
                item {
                    Text("Collections need photo access",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 12.dp))
                    onRequestAccess?.let { request ->
                        TextButton(onClick = request) { Text("Allow access") }
                    }
                }
            } else {
                if (access == CollectionAccess.PARTIAL) {
                    item {
                        Text("Showing collections from your selected photos",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(vertical = 12.dp))
                    }
                }
                when (load) {
                    CollectionLoad.LOADING -> {
                        item {
                            Text("Loading collections…",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(vertical = 12.dp))
                        }
                        // A source that already failed says so while another still loads.
                        sourceLines(albumsState, peopleState, failedOnly = true, onRetry)
                    }
                    CollectionLoad.FAILED -> item {
                        Column {
                            Text("Could not load collections",
                                style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = onRetry) { Text("Retry") }
                        }
                    }
                    CollectionLoad.READY -> {
                        val settled = albumsState == CollectionSourceState.READY &&
                            peopleState == CollectionSourceState.READY
                        if (members.isEmpty() && settled) item {
                            Text("No named collections available",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(vertical = 12.dp))
                        }
                        // Default page-local slots only: no saved URI/person/path keys.
                        items(members) { member ->
                            CollectionMemberRow(
                                name = member.name,
                                countLabel = member.kindLabel + " · " + member.countLabel,
                                latestDateLabel = member.latestDateLabel,
                                photos = member.photos,
                                onOpen = member.onOpen,
                                preview = preview
                            )
                        }
                        // COLL-LOAD-1 (#1798): a late or failed source speaks for itself only.
                        sourceLines(albumsState, peopleState, failedOnly = false, onRetry)
                    }
                }
            }
            items(AtlasCollectionsSection.entries) { section ->
                Box(
                    Modifier.fillMaxWidth()
                        .heightIn(min = AtlasSpace.MinimumTarget)
                        .clickable(role = Role.Button) { onCategory(section) }
                        .padding(vertical = 12.dp)
                        .testTag("atlas-collections-category-" + section.name.lowercase()),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        if (section == AtlasCollectionsSection.PEOPLE) "People and pets"
                        else section.title,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
            // HIDE-1 (#585): a utility row with label and count, never covers.
            if (onOpenHidden != null && access != CollectionAccess.OFF) item {
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = AtlasSpace.MinimumTarget)
                        .clickable(role = Role.Button, onClick = onOpenHidden)
                        .padding(vertical = 12.dp)
                        .testTag("atlas-albums-hidden-row"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Hidden", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f))
                    if (hiddenCount != null) Text(hiddenCount.toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (onOpenTrash != null && access != CollectionAccess.OFF) item {
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = AtlasSpace.MinimumTarget)
                        .clickable(role = Role.Button, onClickLabel = "Open Trash", onClick = onOpenTrash)
                        .padding(vertical = 12.dp)
                        .testTag("atlas-collections-trash-row"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Trash", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * One quiet line per source that is not ready: "Loading people…" while it
 * loads, "People could not load" with Retry when it failed. Never a page-wide
 * message for one source.
 */
private fun LazyListScope.sourceLines(
    albums: CollectionSourceState,
    people: CollectionSourceState,
    failedOnly: Boolean,
    onRetry: () -> Unit
) {
    listOf("albums" to albums, "people" to people).forEach { (source, state) ->
        if (state == CollectionSourceState.READY) return@forEach
        if (failedOnly && state != CollectionSourceState.FAILED) return@forEach
        val noun = if (source == "albums") "Albums" else "People"
        item(key = "collections-source-$source") {
            if (state == CollectionSourceState.FAILED) {
                Row(Modifier.fillMaxWidth().testTag("atlas-collections-source-failed-$source"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("$noun could not load",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = onRetry,
                        modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)) {
                        Text("Retry")
                    }
                }
            } else {
                Text("Loading ${noun.lowercase()}…",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 12.dp)
                        .testTag("atlas-collections-source-loading-$source"))
            }
        }
    }
}
