package nl.atlas.gallery.featurealbums

import nl.atlas.gallery.ObserveGridScrollFrames
import nl.atlas.gallery.SearchInside
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.LocalAtlasResultClearance
import nl.atlas.gallery.featuredesign.aboveResultCards
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.zIndex
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasViewSheet
import nl.atlas.gallery.featuredesign.TileDensityControl
import nl.atlas.gallery.featuredesign.rememberTileDensity
import nl.atlas.gallery.featuredesign.rememberTileDensityMotion
import nl.atlas.gallery.featuredesign.tileDensitySection
import androidx.compose.material.icons.outlined.GridView
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featuredesign.AtlasScrollAwayHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasOrderDirection
import nl.atlas.gallery.featuredesign.AtlasOrderKey
import nl.atlas.gallery.featuredesign.AtlasOrderLine
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.SearchHistoryScope
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.scopedNamedMatches
import java.text.NumberFormat
import nl.atlas.gallery.featuredesign.AtlasMotion

/**
 * The populated Collections list has an independent saveable numeric anchor.
 * Loading, failed and permission-off screens contain fewer rows and must not
 * clamp that anchor during a grant refresh or Activity recreation.
 *
 * A full list at its top has no anchor to keep. It then takes over the list on screen, place and
 * all, so nothing jumps when the first count comes in under someone who already scrolled.
 */
internal class CollectionsScrollStates(
    ready: LazyListState, placeholder: LazyListState, placeholderShown: Boolean
) {
    var ready by mutableStateOf(ready)
        private set
    private var placeholder by mutableStateOf(placeholder)
    private var placeholderShown by mutableStateOf(placeholderShown)

    /** Called while composing; the lists' own scrolling must not compose their page again. */
    fun forContent(populated: Boolean): LazyListState = Snapshot.withoutReadObservation {
        if (populated && placeholderShown) {
            if (ready.firstVisibleItemIndex == 0 && ready.firstVisibleItemScrollOffset == 0) ready = placeholder
            placeholder = LazyListState()
        }
        placeholderShown = !populated
        if (populated) ready else placeholder
    }

    companion object {
        val Saver = listSaver<CollectionsScrollStates, Any>(
            save = { with(it) {
                listOf(ready.firstVisibleItemIndex, ready.firstVisibleItemScrollOffset,
                    placeholder.firstVisibleItemIndex, placeholder.firstVisibleItemScrollOffset, placeholderShown)
            } },
            restore = { CollectionsScrollStates(LazyListState(it[0] as Int, it[1] as Int),
                LazyListState(it[2] as Int, it[3] as Int), it[4] as Boolean) })
    }
}

@Composable
internal fun rememberCollectionsScrollStates(): CollectionsScrollStates =
    rememberSaveable(saver = CollectionsScrollStates.Saver) {
        CollectionsScrollStates(LazyListState(), LazyListState(), placeholderShown = false)
    }

/**
 * Collections strips name and may reuse decoded covers, unlike the permissive
 * Pictures display snapshot. Reject the old scope before either building or
 * rendering rows, including a same-bit selected-photo reselection.
 */
internal fun currentCollectionsGrant(
    publication: GalleryPublishedInventory,
    grant: GalleryMediaGrant,
    requiredEpoch: Long
): String? = publication.epoch.toString().takeIf {
    publication.matchesGrantedScope(grant) && publication.satisfies(requiredEpoch)
}


/** The same action-time authorization fence, with only non-identifying state
 * in refusals. Do not log inventories, paths, row names or person keys. */
internal fun collectionsActionCurrent(
    renderedToken: String?,
    renderedGrant: GalleryMediaGrant,
    actual: GalleryMediaGrant,
    renderedPublication: GalleryPublishedInventory,
    currentPublication: GalleryPublishedInventory,
    requiredEpoch: Long,
    hiddenSnapshotMatches: Boolean,
    refuse: (String) -> Unit
): Boolean {
    val grantMatches = actual == renderedGrant
    val publicationIdentical = currentPublication === renderedPublication
    val grantTokenMatches =
        currentCollectionsGrant(currentPublication, actual, requiredEpoch) == renderedToken
    if (renderedToken != null && grantMatches && publicationIdentical &&
        grantTokenMatches && hiddenSnapshotMatches) return true

    fun bits(grant: GalleryMediaGrant?): String = grant?.let {
        "images=${it.images},videos=${it.videos},selected=${it.selected}"
    } ?: "null"
    refuse("renderedTokenPresent=${renderedToken != null} grantMatches=$grantMatches " +
        "publicationIdentical=$publicationIdentical grantTokenMatches=$grantTokenMatches " +
        "hiddenSnapshotMatches=$hiddenSnapshotMatches " +
        "scopeMatches=${currentPublication.matchesGrantedScope(actual)} " +
        "ticketSatisfied=${currentPublication.satisfies(requiredEpoch)} " +
        "renderedEpoch=${renderedPublication.epoch} currentEpoch=${currentPublication.epoch} " +
        "requiredEpoch=$requiredEpoch fromCache=${currentPublication.fromCache} " +
        "renderedGrant=(${bits(renderedGrant)}) actualGrant=(${bits(actual)}) " +
        "observedGrant=(${bits(currentPublication.observedGrant)})")
    return false
}

/** Preserve short-circuit row checks and report the exact failed predicate. */
internal fun collectionsActionCheck(
    predicate: String,
    allowed: Boolean,
    refuse: (String) -> Unit
): Boolean {
    if (!allowed) refuse("$predicate=false")
    return allowed
}

private fun mediaSummary(album: AlbumSummary): String {
    val parts = buildList {
        if (album.photoCount > 0) add(
            if (album.photoCount == 1) "1 photo" else
                NumberFormat.getIntegerInstance().format(album.photoCount) + " photos")
        if (album.videoCount > 0) add(
            if (album.videoCount == 1) "1 video" else
                NumberFormat.getIntegerInstance().format(album.videoCount) + " videos")
    }
    // #1855: an empty folder says so rather than an empty count ("Trips, ").
    return parts.joinToString(" · ").ifEmpty { "empty" }
}

/**
 * Only safe display categories cross into UI. Never pass raw ContentResolver
 * exception text, private paths, or provider stack traces to a card.
 */
enum class AlbumLoadIssue { ACCESS_NOT_GRANTED, READ_FAILED }

/** A card has one accessible click target; the photograph remains the hero. */
@Composable
fun AtlasAlbumCard(
    album: AlbumSummary,
    onOpen: (AlbumRoute) -> Unit,
    mediaFilter: AlbumMediaFilter,
    modifier: Modifier = Modifier,
    coverIllustration: (@Composable (AlbumSummary) -> Unit)? = null,
    coverRenderer: (@Composable (MediaRecord, Modifier) -> Unit)? = null,
    onChooseCover: ((AlbumRoute) -> Unit)? = null,
    onPinAlbum: ((AlbumSummary) -> Unit)? = null,
    /** Non-null when the grid owns long press (drag to reorder); the card then only opens. */
    externalCoverMenu: Boolean? = null,
    onExternalCoverMenuDismiss: () -> Unit = {},
    accessibilityActions: List<CustomAccessibilityAction> = emptyList()
) {
    val summary = remember(album.photoCount, album.videoCount) { mediaSummary(album) }
    // Distinct folders can share their visible name. Include the disambiguating
    // source location in the single TalkBack target, even if text is ellipsized.
    val spokenLabel = remember(album.title, album.locationLabel, summary) {
        listOfNotNull(album.title, album.locationLabel, summary).joinToString(", ")
    }
    val route = remember(album.relativePath, mediaFilter, album.volumeName) {
        AlbumRoute(album.relativePath, mediaFilter, album.volumeName)
    }
    var ownCoverMenu by remember { mutableStateOf(false) }
    val gridOwnsLongPress = externalCoverMenu != null
    val coverMenuOpen = if (gridOwnsLongPress) externalCoverMenu == true else ownCoverMenu
    val longPressLabel = if (onChooseCover != null || onPinAlbum != null) "Album actions" else null
    val coverCorner = RoundedCornerShape(AtlasSpace.CoverCorner)
    Box(modifier = modifier) {
        // Independent sibling targets: the album's Open action cannot swallow
        // the optional cover editor or present it as a nested click action.
        Column(
            modifier = Modifier.fillMaxWidth()
                .semantics {
                    contentDescription = spokenLabel
                    if (accessibilityActions.isNotEmpty()) customActions = accessibilityActions
                }
                .clip(coverCorner)
                .combinedClickable(
                    onClick = { onOpen(route) },
                    // When the grid owns long press (hold to drag, hold-and-release
                    // for the cover menu) the card must not race it with its own.
                    onLongClick = if (longPressLabel == null || gridOwnsLongPress) null
                        else ({ ownCoverMenu = true }),
                    onClickLabel = "Open album",
                    onLongClickLabel = if (gridOwnsLongPress) null else longPressLabel,
                    role = Role.Button
                )
                .testTag("atlas-album-card")
                .padding(bottom = 8.dp)
        ) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f)
                    .clip(coverCorner)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (coverIllustration != null) {
                    // Fictional showcase hook only. Production always uses real Coil media.
                    coverIllustration(album)
                } else if (album.coverMedia != null && coverRenderer != null) {
                    // Renderer is supplied by I, which owns current grants, publication
                    // epoch and M's per-media cache revision. A bare URI here would
                    // bypass revocation safety and could resurrect stale thumbnails.
                    coverRenderer(album.coverMedia, Modifier.fillMaxSize())
                } else {
                    Icon(
                        Icons.Filled.Collections, contentDescription = null,
                        modifier = Modifier.align(Alignment.Center).size(42.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
                }
                // The photograph fills the rounded tile; labels live underneath.
                if (album.coverIsVideo) {
                    Icon(
                        Icons.Filled.PlayCircle, contentDescription = null,
                        modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)
                            .background(Color.Black.copy(alpha = 0.72f), CircleShape)
                            .padding(5.dp).size(25.dp),
                        tint = Color.White
                    )
                }

            }
            Spacer(Modifier.height(8.dp))
            Text(
                album.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
            )
            if (album.locationLabel != null) {
                Text(
                    album.locationLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 2.dp)
                )
            }
            Text(
                NumberFormat.getIntegerInstance().format(album.mediaCount), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 2.dp)
            )
        }
        if (onChooseCover != null || onPinAlbum != null) {
            // Contextual edit is available through the card long press.
            // The album cover stays unobstructed until the user requests it.
            DropdownMenu(
                expanded = coverMenuOpen,
                onDismissRequest = {
                    ownCoverMenu = false
                    onExternalCoverMenuDismiss()
                }
            ) {
                if (onChooseCover != null) DropdownMenuItem(
                    text = { Text("Choose cover") },
                    onClick = {
                        ownCoverMenu = false
                        onExternalCoverMenuDismiss()
                        onChooseCover(route)
                    },
                    modifier = Modifier.testTag("atlas-cover-picker-open")
                )
                if (onPinAlbum != null) DropdownMenuItem(
                    text = { Text("Add to Home screen") },
                    onClick = {
                        ownCoverMenu = false
                        onExternalCoverMenuDismiss()
                        onPinAlbum(album)
                    },
                    modifier = Modifier.testTag("atlas-album-pin-shortcut")
                )
            }
        }
    }
}

/**
 * SORT-UI #1797: Albums sorts on the shared order line, each key both ways as on
 * the photo grids (#2527). This only chooses an AlbumSort; the caller keeps the
 * catalog projection, user Custom order and persistence contract.
 */
@Composable
internal fun AtlasAlbumOrderLine(
    sort: AlbumSort,
    onSort: (AlbumSort) -> Unit,
    /** False where the user's own order means nothing: the picker another app opens (#800). */
    offersCustom: Boolean = true
) = AtlasOrderLine(
    keys = AlbumSortKey.entries.map {
        AtlasOrderKey(it.name, albumSortLabel(it), albumSortDirection(it),
            "atlas-album-sort-" + it.name.lowercase(),
            labelTag = "atlas-album-sort-label-" + it.name.lowercase())
    }.filter { offersCustom || it.id != AlbumSortKey.CUSTOM.name },
    selectedId = sort.key.name,
    descending = sort.descending,
    // The key already chosen keeps its direction.
    onSelectKey = { id -> AlbumSortKey.entries.firstOrNull { it.name == id }
        ?.let { if (it == sort.key) sort else AlbumSort.startingWith(it) }?.let(onSort) },
    onDirection = { onSort(sort.turned()) },
    keyTag = "atlas-album-sort",
    directionTag = "atlas-album-sort-direction",
    menuTag = "atlas-album-sort-menu"
)

private fun albumSortLabel(key: AlbumSortKey): String = when (key) {
    AlbumSortKey.RECENT -> "Recent"
    AlbumSortKey.NAME -> "Name"
    AlbumSortKey.COUNT -> "Number of items"
    AlbumSortKey.SIZE -> "Size"
    AlbumSortKey.RANDOM -> "Random"
    AlbumSortKey.CUSTOM -> "Custom"
}

private fun albumSortDirection(key: AlbumSortKey): AtlasOrderDirection = when (key) {
    AlbumSortKey.RECENT -> AtlasOrderDirection.TIME
    AlbumSortKey.NAME -> AtlasOrderDirection.NAME
    AlbumSortKey.COUNT -> AtlasOrderDirection.COUNT
    AlbumSortKey.SIZE -> AtlasOrderDirection.SIZE
    AlbumSortKey.RANDOM -> AtlasOrderDirection.SHUFFLE
    AlbumSortKey.CUSTOM -> AtlasOrderDirection.FIXED
}

/**
 * Independent Albums destination. The integrator owns async background
 * projection, refresh generation, selected route and Back/filmstrip state.
 * The component never changes MediaStore, sort preferences or permissions.
 */
@Composable
fun AtlasAlbumsScreen(
    albums: List<AlbumSummary>,
    sort: AlbumSort,
    onSort: (AlbumSort) -> Unit,
    onOpenAlbum: (AlbumRoute) -> Unit,
    mediaFilter: AlbumMediaFilter,
    onMediaFilterChange: (AlbumMediaFilter) -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
    onOpenLibraryStatus: (() -> Unit)? = null,
    coverIllustration: (@Composable (AlbumSummary) -> Unit)? = null,
    coverRenderer: (@Composable (MediaRecord, Modifier) -> Unit)? = null,
    loadIssue: AlbumLoadIssue? = null,
    onRetry: (() -> Unit)? = null,
    onChooseCover: ((AlbumRoute) -> Unit)? = null,
    onPinAlbum: ((AlbumSummary) -> Unit)? = null,
    onOpenStories: (() -> Unit)? = null,
    onOpenPhotoDna: (() -> Unit)? = null,
    /** Samsung's "Hide albums" screen (#568, parity research GRID:A7). */
    onOpenHideAlbums: (() -> Unit)? = null,
    /** HIDE-1 (#585): the Hidden utility row (label and count only, no covers). */
    onOpenHidden: (() -> Unit)? = null,
    /** Number of hidden items; null shows the row without a count (also when zero). */
    hiddenCount: Int? = null,
    /** TRASH-1 (#1188): Android's Trash; null on API 29 (no entry there). */
    onOpenTrash: (() -> Unit)? = null,
    /** Explicit whole-library search belongs to the host Search destination. */
    onSearchWholeLibrary: (() -> Unit)? = null,
    /**
     * Receives the whole new display order after a drag (or a TalkBack move).
     * Pinned albums never move; the caller switches the sort to Custom.
     */
    onReorderAlbums: ((List<AlbumSummary>) -> Unit)? = null,
    /**
     * ORG-2 (#1568): grid items drawn before the folder cards (the Albums
     * section and the Folders heading). [leadingCount] must equal the number
     * of items [leadingItems] emits, so drag-to-reorder keeps folder indices.
     */
    leadingCount: Int = 0,
    leadingItems: (LazyGridScope.() -> Unit)? = null,
    /** ORG-2: "New album" as an action in the header More (ONE-3: actions only). */
    onNewAlbum: (() -> Unit)? = null,
    /** #1855: "New folder" (a physical folder, kept while empty) right after New album. */
    onNewFolder: (() -> Unit)? = null,
    columnsMinSize: Dp = 96.dp,
    /**
     * PINCH-ALL (#1643): Albums' own tile size (Large, Medium, Small = two,
     * three, four across on S24+ portrait), by pinch or the View sheet.
     * [columnsMinSize] is Medium; null keeps today's grid and offers neither.
     */
    tileDensity: TileDensityControl? = null,
    /** The list's own search when the host keeps it across Back and rotation (#1920, #181). */
    search: ScopedSearchState? = null,
    /** #181: the albums shown now and the words, as a place to search in by face or with a picture. */
    inside: ((List<AlbumSummary>, String) -> SearchInside?)? = null
) {
    val ownSearch = remember { ScopedSearchState() }
    var searchText by (search ?: ownSearch).queryState
    var viewOpen by remember { mutableStateOf(false) }
    val displayedAlbums = remember(AlbumPresentationListKey(albums), searchText) {
        scopedNamedMatches(albums, searchText) { it.title }
    }
    // One compact header: secondary destinations share its sole overflow.
    val menuOpen = remember { mutableStateOf(false) }
    val header: @Composable () -> Unit = {
        AtlasGalleryHeader(
            title = "Albums",
            headline = AtlasHeadline.Page,
            modifier = Modifier.background(MaterialTheme.colorScheme.background),
            onOpenLibraryStatus = onOpenLibraryStatus,
            menuOpen = menuOpen,
            menuItems = buildList {
                if (onNewAlbum != null) add(AtlasHeaderMenuItem(
                    "New album", "atlas-albums-menu-new-album", onClick = onNewAlbum))
                if (onNewFolder != null) add(AtlasHeaderMenuItem(
                    "New folder", "atlas-albums-menu-new-folder", onClick = onNewFolder))
                if (onOpenStories != null) add(AtlasHeaderMenuItem(
                    "Stories", "atlas-albums-menu-stories", onClick = onOpenStories))
                if (onOpenPhotoDna != null) add(AtlasHeaderMenuItem(
                    "Photo DNA", "atlas-albums-menu-photo-dna", onClick = onOpenPhotoDna))
                if (onOpenHideAlbums != null) add(AtlasHeaderMenuItem(
                    "Hide albums", "atlas-albums-menu-hide", onClick = onOpenHideAlbums))
            },
            actions = {
                // ONE_ATLAS §3: the one View icon beside Search; More stays last.
                if (tileDensity != null) IconButton(onClick = { viewOpen = true },
                    modifier = Modifier.size(AtlasSpace.MinimumTarget).testTag("atlas-albums-view")) {
                    Icon(Icons.Outlined.GridView, contentDescription = "View")
                }
                AtlasSearch(query = searchText, onQueryChange = { searchText = it },
                    historyScope = SearchHistoryScope.ALBUMS,
                    noMatchText = if (displayedAlbums.isEmpty()) "No albums match “${searchText.trim()}”" else null,
                    // Not while albums load: an empty library has nothing to match yet.
                    barNoMatchText = if (displayedAlbums.isEmpty() && albums.isNotEmpty())
                        "No albums match “${searchText.trim()}”" else null,
                    onScopeChange = { scope ->
                        if (scope == AtlasSearchScope.LIBRARY) onSearchWholeLibrary?.invoke()
                    },
                    kept = search,
                    inside = inside?.let { place -> { place(displayedAlbums, searchText) } })
            },
            orderLine = { AtlasAlbumOrderLine(sort, onSort) }
        )
    }
    // One grid state for every size, so the View sheet can anchor on the top album.
    val gridState = rememberLazyGridState()
    ObserveGridScrollFrames(gridState, usage = null)
    var holding by remember { mutableStateOf(false) }
    // Leading albums (lists) anchor like folders; headings and the New album
    // card are keyed TileDensitySkip so they never do.
    val motion = rememberTileDensityMotion(tileDensity, gridState, startPadding = AtlasSpace.Gutter,
        canStart = { !holding })
    if (viewOpen && tileDensity != null) AtlasViewSheet(
        listOf(tileDensitySection(tileDensity) { motion.select(it, null) }),
        onDismiss = { viewOpen = false })
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // The grid draws the header itself so it can scroll away (#506).
        if (isLoading || loadIssue != null || albums.isEmpty()) header()
        // An in-progress permission/source refresh must not expose old covers.
        if (isLoading) {
            AtlasGalleryLoading("Loading albums…")
            return@Column
        }
        if (loadIssue != null) {
            // Do not expose stale covers or claim access while permissions fail.
            // The one action is shown only when it is real (DESIGN-6 #136).
            val accessFailure = loadIssue == AlbumLoadIssue.ACCESS_NOT_GRANTED
            val action = if (accessFailure) onOpenLibraryStatus else onRetry
            AtlasEmptyState(
                title = if (accessFailure) "Albums need photo access"
                    else "Couldn’t load albums",
                icon = Icons.Outlined.PhotoLibrary,
                actionLabel = if (action == null) null else
                    if (accessFailure) "Library status" else "Try again",
                onAction = action,
                modifier = Modifier.testTag("atlas-albums-quiet")
            )
            return@Column
        }
        if (albums.isEmpty()) {
            AtlasEmptyState(
                title = when (mediaFilter) {
                    AlbumMediaFilter.ALL -> "No albums yet"
                    AlbumMediaFilter.PHOTOS -> "No photo albums"
                    AlbumMediaFilter.VIDEOS -> "No video albums"
                },
                icon = Icons.Outlined.PhotoLibrary,
                actionLabel = if (mediaFilter == AlbumMediaFilter.ALL) null else "Show all albums",
                onAction = if (mediaFilter == AlbumMediaFilter.ALL) null else {
                    { onMediaFilterChange(AlbumMediaFilter.ALL) }
                },
                modifier = Modifier.testTag("atlas-albums-quiet")
            )
            // Hiding everything empties Albums; Unhide must stay one tap away.
            if (onOpenHidden != null) HiddenUtilityRow(hiddenCount, onOpenHidden)
            if (onOpenTrash != null) TrashUtilityRow(onOpenTrash)
            return@Column
        }
        AlbumGrid(
            header = header,
            albums = displayedAlbums,
            mediaFilter = mediaFilter,
            onOpenAlbum = onOpenAlbum,
            coverIllustration = coverIllustration,
            coverRenderer = coverRenderer,
            onChooseCover = onChooseCover,
            onPinAlbum = onPinAlbum,
            onReorderAlbums = onReorderAlbums,
            onOpenHidden = onOpenHidden,
            hiddenCount = hiddenCount,
            onOpenTrash = onOpenTrash,
            leadingCount = if (leadingItems == null) 0 else leadingCount,
            leadingItems = leadingItems,
            columnsMinSize = albumColumnsMinSize(columnsMinSize, tileDensity?.stop ?: ALBUMS_MEDIUM),
            gridState = gridState,
            densityModifier = motion.modifier,
            densityAnnouncement = motion.Announcement,
            onHoldChange = { holding = it }
        )
    }
}

/** Albums' stops, largest first (brief r3b, frames 13-16): A2, A3 (default), A4. */
val ALBUMS_TILE_LABELS = listOf("Large", "Medium", "Small")
const val ALBUMS_MEDIUM = 1

/**
 * The adaptive minimum for [stop], with [medium] (the host's size, 96 dp or
 * 140 dp at large font) as Medium. On S24+ portrait (324 dp between gutters,
 * 12 dp gaps) 150 / 96 / 70 dp give two, three and four across.
 */
fun albumColumnsMinSize(medium: Dp, stop: Int): Dp = when (stop) {
    0 -> medium * (150f / 96f)
    2 -> medium * (70f / 96f)
    else -> medium
}

/** The host's Albums tile size, stored for Albums only (Medium by default). */
@Composable
fun rememberAlbumsTileDensity(): TileDensityControl =
    rememberTileDensity("albums", ALBUMS_TILE_LABELS, ALBUMS_MEDIUM)

/**
 * HIDE-1 (#585): Collections utility row for the Hidden collection. Label and
 * count only: no thumbnail is shown before the user enters it. One tap, no
 * auth sheet; hidden media stay in MediaStore (app-only filter).
 */
@Composable
private fun HiddenUtilityRow(count: Int?, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val label = if (count == null || count <= 0) "Hidden" else
        "Hidden, " + if (count == 1) "1 item" else "$count items"
    Row(
        modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = "Open Hidden", onClick = onOpen)
            .padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp)
            .semantics(mergeDescendants = true) { contentDescription = label }
            .testTag("atlas-albums-hidden-row"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Hidden", style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f))
        if (count != null && count > 0) {
            Text(if (count == 1) "1 item" else "$count items",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** TRASH-1 (#1188): the Trash row; label only, no covers of trashed items. */
@Composable
private fun TrashUtilityRow(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = "Open Trash", onClick = onOpen)
            .padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Trash" }
            .testTag("atlas-albums-trash-row"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Trash", style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f))
    }
}

/**
 * Samsung-style album grid: adaptive rounded covers (three across at S24+ width). With
 * [onReorderAlbums], touch-and-hold lifts an unpinned album so it can be
 * dragged to a new place (Samsung's custom order); releasing without moving
 * opens the cover menu instead. The gesture runs in the Initial pass and
 * consumes events only once the hold is recognised, so taps still open an
 * album and ordinary drags still scroll the grid.
 */
@Composable
private fun AlbumGrid(
    header: @Composable () -> Unit,
    albums: List<AlbumSummary>,
    mediaFilter: AlbumMediaFilter,
    onOpenAlbum: (AlbumRoute) -> Unit,
    coverIllustration: (@Composable (AlbumSummary) -> Unit)?,
    coverRenderer: (@Composable (MediaRecord, Modifier) -> Unit)?,
    onChooseCover: ((AlbumRoute) -> Unit)?,
    onPinAlbum: ((AlbumSummary) -> Unit)?,
    onReorderAlbums: ((List<AlbumSummary>) -> Unit)?,
    onOpenHidden: (() -> Unit)? = null,
    hiddenCount: Int? = null,
    onOpenTrash: (() -> Unit)? = null,
    leadingCount: Int = 0,
    leadingItems: (LazyGridScope.() -> Unit)? = null,
    columnsMinSize: Dp = 96.dp,
    // Scroll position survives a reorder (a new list) but holds no album data.
    gridState: LazyGridState = rememberLazyGridState(),
    densityModifier: Modifier = Modifier,
    densityAnnouncement: @Composable () -> Unit = {},
    onHoldChange: (Boolean) -> Unit = {}
) {
    val currentOnHold by rememberUpdatedState(onHoldChange)
    val listKey = AlbumPresentationListKey(albums)
    // A hold cut short by a new list (the detector restarts) must not leave the pinch off.
    androidx.compose.runtime.DisposableEffect(listKey) { onDispose { currentOnHold(false) } }
    // Live order while dragging; kept after the drop until the caller's new
    // projection arrives, so the album does not flash back to its old slot.
    var dragOrder by remember(listKey) { mutableStateOf<List<AlbumSummary>?>(null) }
    var dragged by remember(listKey) { mutableStateOf<AlbumSummary?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var grab by remember { mutableStateOf(Offset.Zero) }
    var coverMenuFor by remember(listKey) { mutableStateOf<AlbumSummary?>(null) }
    val haptics = LocalHapticFeedback.current
    val shown = dragOrder ?: albums
    // Numeric keys from the caller's list position: unique, stable during a
    // drag (so neighbours animate aside) and never a private folder path.
    val originalIndex = remember(listKey) {
        java.util.IdentityHashMap<AlbumSummary, Int>().apply {
            albums.forEachIndexed { index, album -> put(album, index) }
        }
    }
    val currentAlbums by rememberUpdatedState(albums)
    val currentOnReorder by rememberUpdatedState(onReorderAlbums)

    val reorderGesture = if (onReorderAlbums == null) Modifier else
        Modifier.pointerInput(listKey) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val start = gridState.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.containsPoint(gridState.inItems(down.position)) }
                    ?: return@awaitEachGesture
                val album = currentAlbums.getOrNull(start.index - leadingCount) ?: return@awaitEachGesture
                if (!awaitHold(down)) return@awaitEachGesture
                currentOnHold(true)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                val movable = albumPinRank(album.title) == UNPINNED_RANK
                if (movable) {
                    dragOrder = currentAlbums
                    dragged = album
                    pointer = down.position
                    grab = down.position - start.offset.toOffset()
                }
                var moved = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (!change.pressed) break
                    if (!moved && (change.position - down.position).getDistance() >
                        viewConfiguration.touchSlop) moved = true
                    if (!movable || !moved) continue
                    pointer = change.position
                    val order = dragOrder ?: break
                    val over = gridState.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.containsPoint(gridState.inItems(change.position)) } ?: continue
                    val from = order.indexOfFirst { it === album }
                    val overIndex = over.index - leadingCount
                    if (overIndex < 0) continue
                    val next = moveUnpinnedAlbum(order, from, overIndex)
                    if (next !== order) {
                        dragOrder = next
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    }
                }
                val finalOrder = dragOrder
                dragged = null
                currentOnHold(false)
                // Dragging away and back yields a new list with the same order:
                // that is no reorder and must not switch the sort to Custom.
                if (moved && finalOrder != null && !sameAlbumOrder(finalOrder, currentAlbums)) {
                    currentOnReorder?.invoke(finalOrder)
                } else {
                    dragOrder = null
                    if (!moved && (onChooseCover != null || onPinAlbum != null)) coverMenuFor = album
                }
            }
        }

    // A new published list re-keys the grid content so no slot state from an
    // older list is applied to another folder; scroll position is kept.
    val gridScope = remember(AlbumPresentationListKey(albums)) { Any() }
    // #2200: when a result card goes, the end of the grid glides back onto the bar. Covers animate
    // their own moves (a drag, a pinch); for that glide they do not, or they trail the rows below.
    val resultRoom = LocalAtlasResultClearance.current
    val endGlides by remember(gridState, resultRoom) {
        derivedStateOf {
            resultRoom.closing && gridState.layoutInfo.run {
                visibleItemsInfo.lastOrNull()?.index == totalItemsCount - 1
            }
        }
    }
    // Samsung (#506): the header scrolls away with the covers and returns on
    // any upward scroll. A held album never scrolls the grid, so it stays put.
    AtlasScrollAwayHeader(gridState, Modifier.fillMaxSize(), header = header) { headerHeight ->
    key(gridScope) {
    LazyVerticalGrid(
        // 360dp S24 width minus two 18dp gutters leaves 324dp: three
        // 96dp covers plus two 12dp gaps fit (112dp silently fell to two).
        columns = GridCells.Adaptive(minSize = columnsMinSize),
        state = gridState,
        contentPadding = PaddingValues(
            start = AtlasSpace.Gutter,
            end = AtlasSpace.Gutter,
            top = headerHeight,
            bottom = AtlasSpace.Section + LocalAtlasBottomChrome.current
        ).aboveResultCards(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        // The pinch sits outside the hold so a claimed pinch never reaches it,
        // and it never starts while an album is held (frame 17).
        modifier = Modifier.fillMaxSize().then(densityModifier).then(reorderGesture)
            .testTag("atlas-album-grid")
    ) {
        leadingItems?.invoke(this)
        itemsIndexed(shown, key = { index, album -> originalIndex[album] ?: (-1 - index) }) {
                index, album ->
            val lifted = album === dragged
            val movable = onReorderAlbums != null && albumPinRank(album.title) == UNPINNED_RANK
            val actions = if (!movable) emptyList() else buildList {
                if (index > 0 && albumPinRank(shown[index - 1].title) == UNPINNED_RANK) {
                    add(CustomAccessibilityAction("Move earlier") {
                        onReorderAlbums?.invoke(moveUnpinnedAlbum(shown, index, index - 1)); true
                    })
                }
                if (index < shown.lastIndex) {
                    add(CustomAccessibilityAction("Move later") {
                        onReorderAlbums?.invoke(moveUnpinnedAlbum(shown, index, index + 1)); true
                    })
                }
            } + (if (onChooseCover != null && onReorderAlbums != null) listOf(
                CustomAccessibilityAction("Choose cover") {
                    onChooseCover(AlbumRoute(album.relativePath, mediaFilter, album.volumeName)); true
                }) else emptyList()) + (if (onPinAlbum != null && onReorderAlbums != null) listOf(
                CustomAccessibilityAction("Add to Home screen") {
                    onPinAlbum(album); true
                }) else emptyList())
            AtlasAlbumCard(
                album, onOpen = onOpenAlbum, mediaFilter = mediaFilter,
                coverIllustration = coverIllustration, coverRenderer = coverRenderer,
                onChooseCover = onChooseCover,
                onPinAlbum = onPinAlbum,
                externalCoverMenu = if (onReorderAlbums == null) null else coverMenuFor === album,
                onExternalCoverMenuDismiss = { coverMenuFor = null },
                accessibilityActions = actions,
                modifier = Modifier
                    .then(if (lifted) Modifier.zIndex(1f) else if (endGlides) Modifier else
                        Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null,
                            placementSpec = AtlasMotion.rigid(AtlasMotion.RIGID_LARGE_MS)))
                    .graphicsLayer {
                        if (lifted) {
                            // Read per frame only here (draw phase), never in composition.
                            val slot = gridState.layoutInfo.visibleItemsInfo
                                .firstOrNull { it.index == index + leadingCount }?.offset?.toOffset() ?: Offset.Zero
                            val at = pointer - grab - slot
                            translationX = at.x
                            translationY = at.y
                            scaleX = 1.06f
                            scaleY = 1.06f
                            shadowElevation = 12.dp.toPx()
                            shape = RoundedCornerShape(AtlasSpace.CoverCorner)
                            clip = false
                        }
                    }
            )
        }
        if (onOpenHidden != null) {
            item(key = "atlas-hidden-row", span = { GridItemSpan(maxLineSpan) }) {
                HiddenUtilityRow(hiddenCount, onOpenHidden)
            }
        }
        if (onOpenTrash != null) {
            item(key = "atlas-trash-row", span = { GridItemSpan(maxLineSpan) }) {
                TrashUtilityRow(onOpenTrash)
            }
        }
    }
    }
    densityAnnouncement()
    }
}

private const val UNPINNED_RANK = 3

private fun sameAlbumOrder(a: List<AlbumSummary>, b: List<AlbumSummary>): Boolean =
    a.size == b.size && a.indices.all { a[it] === b[it] }

/**
 * A pointer position in the grid's own coordinates, moved into the space of
 * [LazyGridItemInfo.offset], which starts after the top content padding (the
 * header's height). SORT-UI #1797: the taller header made holds on the lower
 * half of a top-row cover miss their album and open it instead.
 */
private fun LazyGridState.inItems(point: Offset): Offset =
    point - Offset(0f, layoutInfo.beforeContentPadding.toFloat())

private fun LazyGridItemInfo.containsPoint(point: Offset): Boolean =
    point.x >= offset.x && point.x < offset.x + size.width &&
        point.y >= offset.y && point.y < offset.y + size.height

/** True once the pointer is held still for the long-press timeout. */
private suspend fun AwaitPointerEventScope.awaitHold(down: PointerInputChange): Boolean {
    val ended = withTimeoutOrNull<Boolean>(viewConfiguration.longPressTimeoutMillis) {
        var done = false
        while (!done) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id }
            done = change == null || !change.pressed || change.isConsumed ||
                event.changes.size > 1 ||
                (change.position - down.position).getDistance() > viewConfiguration.touchSlop
        }
        true
    }
    return ended == null
}
