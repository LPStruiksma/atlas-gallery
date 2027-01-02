package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import nl.atlas.gallery.MediaRecord

internal enum class CollectionAccess { OFF, PARTIAL, FULL }
internal enum class CollectionLoad { LOADING, FAILED, READY }

/** In-memory render contract; the host retains and checks the real route identity. */
internal data class CollectionLandingMember(
    val name: String,
    val countLabel: String,
    val latestDateLabel: String?,
    val photos: List<MediaRecord>,
    /** Its photos are still being looked up: quiet tiles stand in their place. */
    val photosPending: Boolean = false,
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
    val types: CollectionTypeBand?,
    val categories: Map<AtlasCollectionsSection, CollectionCategoryFacts>
) {
    /** The first with a photo: the host gives people before albums, each from the newest on. */
    val hero: CollectionLandingMember? get() =
        members.firstOrNull { it.photos.isNotEmpty() }.takeIf { load == CollectionLoad.READY }
    val heroMayCome: Boolean get() = hero == null &&
        (load == CollectionLoad.LOADING || load == CollectionLoad.READY &&
            (albumsState == CollectionSourceState.LOADING || peopleState == CollectionSourceState.LOADING))
}

/**
 * ONE-5 (#1219): the home of everything that is not a date. From top to bottom: who or what was
 * pictured last, the collections, the newest people and albums, photos by type, and what keeps the
 * library in order. The gear is the way to Settings (Lukas, 2026-11-29). The host owns the scroll
 * state across navigation, the grant-fenced member projection and all action-time authorization.
 */
@Composable
internal fun CollectionsLanding(
    members: List<CollectionLandingMember>,
    access: CollectionAccess,
    load: CollectionLoad,
    listState: LazyListState,
    onCategory: (AtlasCollectionsSection) -> Unit,
    onSettings: () -> Unit,
    /** ONE-7 (#1222): Clean up. */
    onCleanUp: () -> Unit,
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
    /** How many albums and people there are, with a few of their photos; a missing one has only its name. */
    categories: Map<AtlasCollectionsSection, CollectionCategoryFacts> = emptyMap(),
    /** The large photo, sharper than a row's. */
    heroPreview: (@Composable (MediaRecord, Modifier) -> Unit)? = null,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    val live = LandingFrame(favourites, favouritesState, favouritesFailure, members, access, load,
        albumsState, peopleState, types, categories)
    val latest by rememberUpdatedState(live)
    var held by remember { mutableStateOf<LandingFrame?>(null) }
    val frame = held ?: live
    Column(modifier.fillMaxSize().testTag("atlas-collections-landing")) {
        AtlasGalleryHeader(
            title = "Collections",
            headline = AtlasHeadline.Page,
            actions = {
                IconButton(onClick = onSettings, modifier = Modifier.size(AtlasSpace.MinimumTarget)
                    .testTag("atlas-collections-settings")) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                }
            }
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
                categoryRows(emptyMap(), onCategory, preview)
                careRow(onCleanUp, preview)
                return@LazyColumn
            }
            if (frame.access == CollectionAccess.PARTIAL) item {
                Text("Showing collections from your selected photos",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 12.dp))
            }
            val hero = frame.hero
            if (hero != null) item(key = "collections-hero") {
                CollectionHero(hero, hero.photos.first(), heroPreview ?: preview)
            } else if (frame.heroMayCome) item(key = "collections-hero") { CollectionHeroPlace() }
            favouritesRow(frame.favourites, frame.favouritesState, frame.favouritesFailure, onRetry, preview)
            categoryRows(frame.categories, onCategory, preview)
            recentRows(frame, hero, onRetry, preview)
            typeRows(frame.types, onRetry, preview)
            careRow(onCleanUp, preview)
            if (onOpenTrash != null) item(key = "collections-trash") {
                CollectionPageRow("Trash", null, emptyList(), onOpenTrash,
                    Modifier.testTag("atlas-collections-trash-row"),
                    onClickLabel = "Open Trash", preview = preview)
            }
            // HIDE-1 (#585): a name and a count, never a picture of what is hidden.
            if (onOpenHidden != null) item(key = "collections-hidden") {
                CollectionPageRow("Hidden",
                    hiddenCount?.let { if (it == 0) "No photos hidden" else NumberFormat.getIntegerInstance().format(it) + " hidden" },
                    emptyList(), onOpenHidden, Modifier.testTag("atlas-albums-hidden-row"), preview = preview)
            }
        }
    }
}

/** What keeps the library in order begins with Clean up, also while Atlas may not see the photos. */
private fun LazyListScope.careRow(
    onCleanUp: () -> Unit, preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    item(key = "collections-care") {
        CollectionGroupTitle("Look after your library", "atlas-collections-care")
    }
    item(key = "collections-clean-up") {
        CollectionPageRow("Clean up", null, emptyList(), onCleanUp,
            Modifier.testTag("atlas-collections-clean-up"), preview = preview)
    }
}

private fun LazyListScope.categoryRows(
    facts: Map<AtlasCollectionsSection, CollectionCategoryFacts>,
    onCategory: (AtlasCollectionsSection) -> Unit,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) = items(AtlasCollectionsSection.entries, key = { "collections-category-" + it.name }) { section ->
    val known = facts[section]
    CollectionPageRow(
        if (section == AtlasCollectionsSection.PEOPLE) "People and pets" else section.title,
        known?.countLabel, known?.photos.orEmpty(), { onCategory(section) },
        Modifier.testTag("atlas-collections-category-" + section.name.lowercase()), preview = preview)
}

/** The newest people and albums, without the one that has the large photo. */
private fun LazyListScope.recentRows(
    frame: LandingFrame, hero: CollectionLandingMember?, onRetry: () -> Unit,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    val rows = if (frame.load == CollectionLoad.READY) frame.members.filter { it !== hero } else emptyList()
    if (rows.isNotEmpty()) item(key = "collections-recent") {
        CollectionGroupTitle("Recent", "atlas-collections-recent")
    }
    // Default page-local slots only: no saved URI/person/path keys.
    items(rows) { member ->
        CollectionPageRow(member.name, member.countLabel, member.photos, member.onOpen,
            placeholders = if (member.photosPending) COLLECTION_ROW_PHOTOS else 0, preview = preview)
    }
    when (frame.load) {
        CollectionLoad.LOADING -> {
            item {
                Text("Loading collections…", style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 12.dp))
            }
            // A source that already failed says so while another still loads.
            sourceLines(frame.albumsState, frame.peopleState, failedOnly = true, onRetry)
        }
        CollectionLoad.FAILED -> item {
            Column {
                Text("Could not load collections", style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onRetry) { Text("Try again") }
            }
        }
        // COLL-LOAD-1 (#1798): a late or failed source speaks for itself only.
        CollectionLoad.READY -> sourceLines(frame.albumsState, frame.peopleState, failedOnly = false, onRetry)
    }
}

/**
 * One quiet line per source that is not ready: "Loading people…" while it
 * loads, "People could not load" with Try again when it failed. Never a page-wide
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
            Text("Try again")
        }
    }
}
