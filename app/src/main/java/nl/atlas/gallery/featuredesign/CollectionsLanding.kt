package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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
 * Everything the landing draws that comes from the library. While a finger is on
 * the list the landing keeps drawing the frame it had at touch-down, so a
 * library refresh that adds a named row or ends a loading line cannot push
 * "People and pets" (or any row) away under the finger (#2153: a churning
 * library moved the category 329 px between DOWN and UP). The live frame
 * shows as soon as the last finger lifts.
 */
private data class LandingFrame(
    val favourites: CollectionLandingMember?,
    val favouritesState: CollectionSourceState,
    val favouritesFailure: String?,
    val members: List<CollectionLandingMember>,
    val access: CollectionAccess,
    val load: CollectionLoad,
    val albumsState: CollectionSourceState,
    val peopleState: CollectionSourceState,
    val types: CollectionTypeBand?
)

/**
 * The transitional L5 landing. Category destinations stay separate from named
 * member details. The host owns the scroll state across navigation, the
 * grant-fenced member projection and all action-time authorization checks.
 * Only existing destinations belong here; ONE-5 owns the gear and the other bands.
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
    /** FAV-1 (#1189): the first row, always; null when there are no favourites. */
    favourites: CollectionLandingMember? = null,
    favouritesState: CollectionSourceState = CollectionSourceState.READY,
    /** Why it could not load, as the error itself says it. */
    favouritesFailure: String? = null,
    /** COLLECT-1 (#576): Videos, Screenshots and the other types, under the rows with names. */
    types: CollectionTypeBand? = null,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    val live = LandingFrame(favourites, favouritesState, favouritesFailure, members, access, load,
        albumsState, peopleState, types)
    val latest by rememberUpdatedState(live)
    var held by remember { mutableStateOf<LandingFrame?>(null) }
    val frame = held ?: live
    val shownState by rememberUpdatedState(listState)
    androidx.compose.runtime.SideEffect {
        probe("compose state=${System.identityHashCode(listState)} held=${held != null} members=${frame.members.size} " +
            "access=${frame.access} load=${frame.load} albums=${frame.albumsState} people=${frame.peopleState}")
    }
    androidx.compose.runtime.DisposableEffect(Unit) { probe("landing enters"); onDispose { probe("landing leaves") } }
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
            modifier = Modifier.weight(1f).fillMaxWidth()
                // Observes only (Initial pass, nothing consumed): taps, scrolls
                // and long presses reach the rows unchanged.
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        held = latest
                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                        } finally {
                            held = null
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val a = awaitPointerEvent(PointerEventPass.Initial)
                            probe("list INITIAL ${a.type} at ${a.changes.first().position} consumed=${a.changes.any { it.isConsumed }} " +
                                "state=${System.identityHashCode(shownState)} scrolling=${shownState.isScrollInProgress} " +
                                "items=${shownState.layoutInfo.visibleItemsInfo.joinToString { "${it.index}@${it.offset}+${it.size}" }}")
                            val b = awaitPointerEvent(PointerEventPass.Main)
                            probe("list MAIN ${b.type} consumed=${b.changes.any { it.isConsumed }}")
                            val c = awaitPointerEvent(PointerEventPass.Final)
                            probe("list FINAL ${c.type} consumed=${c.changes.any { it.isConsumed }}")
                        }
                    }
                }
                .testTag("atlas-collections-list"),
            contentPadding = PaddingValues(
                start = AtlasSpace.Gutter, end = AtlasSpace.Gutter,
                bottom = AtlasSpace.Section + LocalAtlasBottomChrome.current
            ).aboveResultCards()
        ) {
            if (frame.access == CollectionAccess.OFF) {
                item {
                    Text("Collections need photo access",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 12.dp))
                    onRequestAccess?.let { request ->
                        TextButton(onClick = request) { Text("Allow access") }
                    }
                }
            } else {
                if (frame.access == CollectionAccess.PARTIAL) {
                    item {
                        Text("Showing collections from your selected photos",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(vertical = 12.dp))
                    }
                }
                favouritesRow(frame.favourites, frame.favouritesState, frame.favouritesFailure, onRetry, preview)
                when (frame.load) {
                    CollectionLoad.LOADING -> {
                        item {
                            Text("Loading collections…",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(vertical = 12.dp))
                        }
                        // A source that already failed says so while another still loads.
                        sourceLines(frame.albumsState, frame.peopleState, failedOnly = true, onRetry)
                    }
                    CollectionLoad.FAILED -> item {
                        Column {
                            Text("Could not load collections",
                                style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = onRetry) { Text("Retry") }
                        }
                    }
                    CollectionLoad.READY -> {
                        val settled = frame.albumsState == CollectionSourceState.READY &&
                            frame.peopleState == CollectionSourceState.READY
                        if (frame.members.isEmpty() && frame.favourites == null && settled) item {
                            Text("No named collections available",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(vertical = 12.dp))
                        }
                        // Default page-local slots only: no saved URI/person/path keys.
                        items(frame.members) { member ->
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
                        sourceLines(frame.albumsState, frame.peopleState, failedOnly = false, onRetry)
                    }
                }
            }
            items(AtlasCollectionsSection.entries) { section ->
                val named by rememberUpdatedState(section)
                Box(
                    Modifier.fillMaxWidth()
                        .heightIn(min = AtlasSpace.MinimumTarget)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val a = awaitPointerEvent(PointerEventPass.Initial)
                                    probe("row $named INITIAL ${a.type} consumed=${a.changes.any { it.isConsumed }}")
                                    val b = awaitPointerEvent(PointerEventPass.Main)
                                    probe("row $named MAIN(after click node) ${b.type} consumed=${b.changes.any { it.isConsumed }}")
                                }
                            }
                        }
                        .clickable(role = Role.Button) { probe("CLICK $section"); onCategory(section) }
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
            if (frame.access != CollectionAccess.OFF) typeRows(frame.types, onRetry, preview)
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
                CollectionsSourceFailed(source, noun, onRetry)
            } else {
                Text("Loading ${noun.lowercase()}…",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 12.dp)
                        .testTag("atlas-collections-source-loading-$source"))
            }
        }
    }
}

@Composable
internal fun CollectionsSourceFailed(source: String, noun: String, onRetry: () -> Unit, reason: String? = null) {
    Row(Modifier.fillMaxWidth().testTag("atlas-collections-source-failed-$source"),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("$noun could not load", style = MaterialTheme.typography.bodyMedium)
            if (reason != null) Text(reason, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onRetry,
            modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)) {
            Text("Retry")
        }
    }
}

internal fun probe(what: String) { android.util.Log.i("ATLAS_TOUCH1", "PROBE " + what) }
