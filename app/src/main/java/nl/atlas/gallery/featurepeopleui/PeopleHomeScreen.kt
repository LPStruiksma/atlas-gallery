package nl.atlas.gallery.featurepeopleui

import java.text.NumberFormat
import nl.atlas.gallery.LocalPortraitOfGroup
import nl.atlas.gallery.SearchInside
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.CollectionPhotoStrip
import nl.atlas.gallery.featuredesign.AtlasLoadingArc

import androidx.compose.material.icons.outlined.People
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PeopleOutline
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.peopleScanLine
import nl.atlas.gallery.peopleStatusLine
import nl.atlas.gallery.steadyNoMatchText
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasOrderDirection
import nl.atlas.gallery.featuredesign.AtlasOrderKey
import nl.atlas.gallery.featuredesign.AtlasOrderLine
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.SearchHistoryScope
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.atlasBarSaysNoMatch
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.hasScopedChips
import nl.atlas.gallery.featuresearch.scopedNameMatches
import nl.atlas.gallery.featuresearch.PeopleGroupChip
import nl.atlas.gallery.featuresearch.SearchPeople
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleSortChoice
import nl.atlas.gallery.featurepeopleui.PeopleSortKey
import nl.atlas.gallery.featurepeopleui.PeopleSortStats
import nl.atlas.gallery.featurepeopleui.orderPeopleEntries
import nl.atlas.gallery.featurepeopleui.PeopleSortEntry
import java.util.Locale
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.outlined.GridView
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasViewSheet
import nl.atlas.gallery.featuredesign.aboveResultCards
import nl.atlas.gallery.featuredesign.TileDensityControl
import nl.atlas.gallery.featuredesign.rememberTileDensity
import nl.atlas.gallery.featuredesign.tileDensitySection
import nl.atlas.gallery.featuredesign.rememberTileDensityMotion
import nl.atlas.gallery.featuredesign.TileDensitySkip

/**
 * The People page's review queues (ONE-6A #1806, ONE_ATLAS §2.4 and §6), shown
 * together in one "Help Atlas get people right" card instead of as menu items.
 * A null count means the queue has questions but their number is not known
 * yet (Same person? is scored only when it opens); 0 hides the row. A null
 * [newFaces] falls back to the scan's own unknown-face count.
 */
data class PeopleHelpQueues(
    val samePersonCount: Int? = 0,
    val onSamePerson: (() -> Unit)? = null,
    val newFaces: Int? = null,
    val mixedUpGroups: Int = 0,
    val onMixedUpGroups: (() -> Unit)? = null
)

/** One row of the People help card. [count] null: present, number not known yet. */
internal data class PeopleHelpRow(
    val label: String,
    val tag: String,
    val count: Int?,
    val onOpen: () -> Unit
)

/** The help card's rows in their fixed order; rows with nothing to do are left out. */
internal fun peopleHelpRows(
    queues: PeopleHelpQueues,
    unknownFaces: Int,
    onReview: (() -> Unit)?
): List<PeopleHelpRow> = buildList {
    val same = queues.samePersonCount
    if (queues.onSamePerson != null && (same == null || same > 0))
        add(PeopleHelpRow("Same person?", "atlas-people-same-open", same, queues.onSamePerson))
    val faces = queues.newFaces ?: unknownFaces
    if (onReview != null && faces > 0)
        add(PeopleHelpRow("New faces to name", "atlas-people-review", faces, onReview))
    if (queues.onMixedUpGroups != null && queues.mixedUpGroups > 0)
        add(PeopleHelpRow("Mixed-up groups", "atlas-people-needs-splitting-open",
            queues.mixedUpGroups, queues.onMixedUpGroups))
}

/**
 * People home: one short scan line, the "Help Atlas get people right" card and
 * photo-first named rows from host-owned current-grant Collections projections,
 * with neutral fallbacks when unavailable. No invented faces, scans, or import
 * blocks. ⋮ holds actions only (ONE-6A #1806): Hidden and Scan now until their
 * homes land (ONE-5 #1219, ONE-4 #1213); the review queues sit in the card and
 * turning grouping on sits on the scan line. Pause/resume, the Monochrome
 * Studio import, visual index and People numbers live in Settings (#643, #664).
 *
 * The screen never scans, imports or queries media itself. The caller owns
 * async work and all grants. A start/pause/resume/review control is offered
 * ONLY when the backend reports the capability and supplies a real callback.
 */
@Composable
fun PeopleHomeScreen(
    state: PeopleHomeUiState,
    actions: PeopleActionAvailability = PeopleActionAvailability(),
    onOpenProfile: (Long) -> Unit,
    /** Supplied by I alongside its current authorized MediaStore inventory. */
    currentPermissionEpoch: String? = null,
    /** X additive merge must actually be wired before changing this default. */
    @Suppress("UNUSED_PARAMETER")
    v4OneTimeImportMode: ReviewedV4ImportMode = ReviewedV4ImportMode.REPLACES,
    modifier: Modifier = Modifier,
    onStartDiscovery: (() -> Unit)? = null,
    onScanNow: (() -> Unit)? = null,
    manualScanActive: Boolean = false,
    manualScanStopping: Boolean = false,
    manualNotificationDenied: Boolean = false,
    onStopManualScan: (() -> Unit)? = null,
    onPauseDiscovery: (() -> Unit)? = null,
    onResumeDiscovery: (() -> Unit)? = null,
    onOpenReview: (() -> Unit)? = null,
    /** #1646: an "Add name" circle opens this group's own page, not the general review. */
    onOpenUnnamedGroup: ((FaceClusterId) -> Unit)? = null,
    /** #1646: the scroll place, held by the host while a page covers People. */
    gridState: LazyGridState = rememberLazyGridState(),
    /** Native confirmed People, kept separate from imported V4 numeric IDs. */
    nativePeopleReview: PeopleHomeSummary? = null,
    nativePeopleSourceGeneration: String? = null,
    onOpenNativePersonAlbum: ((PersonKey) -> Unit)? = null,
    liveNativePeopleAtAction: (() -> PeopleHomeSummary?)? = null,
    /** Host-owned People ⋮ entries (Hidden). */
    menuItems: List<AtlasHeaderMenuItem> = emptyList(),
    onOpenLibraryStatus: (() -> Unit)? = null,
    onSearchWholeLibrary: (() -> Unit)? = null,
    /** Persisted by the owning Activity; preferences contain only the enum. */
    sortChoice: PeopleSortChoice = PeopleSortChoice(),
    onSortChoice: (PeopleSortChoice) -> Unit = {},
    /**
     * #31: a kept opt-in whose catalogue is still being restored. Shows a
     * quiet page, never "No people" and "Discover faces" for a library that
     * already has people.
     */
    restoring: Boolean = false,
    /** ONE-6A (#1806): the queues of the "Help Atlas get people right" card. */
    helpQueues: PeopleHelpQueues = PeopleHelpQueues(),
    portrait: @Composable (PeopleProfileUi) -> Unit = {
        // NEVER issue an independent Coil request from a URI-only V4 cover.
        // The hosting lane must supply an authorized MediaRecord and M's
        // permission-epoch/provider-revision-aware MediaPreview. Without it,
        // the safe default is a neutral icon, including during regrant.
        DefaultPortrait()
    },
    /**
     * A confirmed face of a native person, drawn by the host from the live
     * grant (round crop). The default is the neutral icon.
     */
    nativePortrait: @Composable (NativeFaceObservationId) -> Unit = { DefaultPortrait() },
    importedPhotoRows: Map<Long, List<MediaRecord>> = emptyMap(),
    nativePhotoRows: Map<PersonKey, List<MediaRecord>> = emptyMap(),
    photoPreview: @Composable (MediaRecord, Modifier) -> Unit = { _, _ -> },
    /**
     * PINCH-ALL (#1643): People's own tile size (Expanded, Compact), changed by
     * pinch or the View sheet. Null: no View icon and no pinch (callers that
     * do not offer it, such as pickers, keep today's rows).
     */
    tileDensity: TileDensityControl? = null,
    /** Compact's square cover (cropped); defaults to [photoPreview]. */
    compactCover: (@Composable (MediaRecord, Modifier) -> Unit)? = null,
    /** #1920: the tab's own search when the host keeps it across Back and rotation. */
    search: ScopedSearchState? = null,
    /** #1920: what album and date chips work on; null offers no chips. */
    albumSearch: PeopleAlbumSearch? = null,
    /** #181: the photos of the people shown now, as a place to search in by face or with a picture. */
    inside: (() -> SearchInside?)? = null,
    /** #2519: the roles and associations of these people; none offers nothing to narrow by. */
    peopleWords: SearchPeople = SearchPeople.None,
    /** #2519: the association shown alone, held by the host like [gridState]. */
    group: PeopleGroupChoice = rememberPeopleGroupChoice()
) {
    val coverPreview = compactCover ?: photoPreview
    val discovery = state.discovery.restrictedToGrant(currentPermissionEpoch)
    val locale = LocalConfiguration.current.locales[0]
    val ownSearch = remember(currentPermissionEpoch) { ScopedSearchState() }
    val tabSearch = search ?: ownSearch
    var searchText by tabSearch.queryState
    val chips = tabSearch.facets
    val chipsActive = albumSearch != null && chips.hasScopedChips()
    val photoIndex = (albumSearch as? PeopleAlbumSearch.Ready)?.index
    val peopleInChips by producePeoplePresent(photoIndex, chips.takeIf { chipsActive })
    val albumPending = chipsActive && peopleInChips == null
    // The native review snapshot is grant-scoped and never mixed with imported
    // V4 numeric IDs. Its confirmed names appear in the same People grid.
    val currentNative = nativePeopleReview?.takeIf {
        it.permissionEpoch == currentPermissionEpoch &&
            it.sourceGeneration == nativePeopleSourceGeneration &&
            !currentPermissionEpoch.isNullOrBlank() &&
            !nativePeopleSourceGeneration.isNullOrBlank()
    }
    // Lean home summary (no full cluster state): name plus one cover face each.
    val nativeTiles = remember(currentNative, currentPermissionEpoch, nativePeopleSourceGeneration) {
        peopleHomeAlbumsForGrant(currentNative, currentPermissionEpoch, nativePeopleSourceGeneration)
            .map { entry ->
                val cover = currentNative?.people?.get(entry.person)?.coverFaceUid
                    ?.let { uid -> runCatching { NativeFaceObservationId(uid) }.getOrNull() }
                NativePersonTile(entry.person, entry.name, cover)
            }
    }
    // #2519: read among the people on this page, so that both always speak of the same ones.
    val named = remember(nativeTiles) { nativeTiles.map { SearchPerson(it.person.value, it.name) } }
    val words = remember(named, peopleWords) { peopleWords.among(named) }
    val shownGroup = remember(words, group.id) { group.id?.let(words::group) }
    val groupPending = group.id?.let { !words.knows(it) } == true
    if (group.id != null && shownGroup == null && !groupPending && named.isNotEmpty())
        LaunchedEffect(words) { group.choose(null, gridState) }
    // #579: unnamed groups of 3+ faces follow the named people, largest
    // first, like Samsung's "Add name" circles. Smaller groups stay in review
    // behind "Show all".
    val unnamedTiles = remember(currentNative) {
        currentNative?.unnamed.orEmpty().mapNotNull { group ->
            runCatching { NativeFaceObservationId(group.anchorFaceUid) }.getOrNull()
                ?.let { PeopleGridTile.Unnamed(it, group.faceCount) }
        }
    }
    // Both sources retain their own click contract and identity type.
    val tiles = remember(state.profiles, nativeTiles, unnamedTiles, currentNative, sortChoice) {
        val all: List<PeopleGridTile> = buildList {
            addAll(state.profiles.map { PeopleGridTile.Imported(it) })
            addAll(nativeTiles.map { PeopleGridTile.Native(it) })
            addAll(unnamedTiles)
        }
        val keyed = all.mapIndexed { index, tile ->
            val stats = when (tile) {
                is PeopleGridTile.Imported -> PeopleSortStats(tile.profile.accessiblePhotos,
                    tile.profile.firstAppearanceMs, tile.profile.mostRecentAppearanceMs)
                is PeopleGridTile.Native -> currentNative?.people?.get(tile.tile.person)?.let {
                    PeopleSortStats(it.mediaCount, it.firstAppearanceMs, it.mostRecentAppearanceMs)
                } ?: PeopleSortStats(0, null, null)
                is PeopleGridTile.Unnamed -> PeopleSortStats(0, null, null)
            }
            PeopleSortEntry(index, when (tile) {
                is PeopleGridTile.Imported -> tile.profile.name
                is PeopleGridTile.Native -> tile.tile.name
                is PeopleGridTile.Unnamed -> ""
            }, stats, randomKey = when (tile) {
                is PeopleGridTile.Imported -> "v4:${tile.profile.personId}"
                is PeopleGridTile.Native -> "native:${tile.tile.person.value}"
                is PeopleGridTile.Unnamed -> "unnamed:${tile.face.localHex}"
            })
        }
        orderPeopleEntries(keyed, sortChoice).map { all[it.id] }
    }
    val inGroup = remember(tiles, shownGroup, groupPending) {
        val members = shownGroup?.members?.mapTo(HashSet()) { it.key }
        if (groupPending) emptyList() else if (members == null) tiles else tiles.filter { it is PeopleGridTile.Native && it.tile.person.value in members }
    }
    // #1920: chips keep the people on the photos they leave. Which photos show
    // an unnamed group is not known here, so chips never claim one is among them.
    val inChips = if (!chipsActive) inGroup else inGroup.filter { tile ->
        when (tile) {
            is PeopleGridTile.Imported -> peopleInChips?.imported?.contains(tile.profile.personId) == true
            is PeopleGridTile.Native -> peopleInChips?.named?.contains(tile.tile.person.value) == true
            is PeopleGridTile.Unnamed -> false
        }
    }
    val labelled = remember(words, searchText) { words.withLabelLike(searchText) }
    val filteredTiles = inChips.filter { tile ->
        if (searchText.isBlank()) true
        else when (tile) {
            is PeopleGridTile.Imported -> tile.profile.name.isNotBlank() &&
                scopedNameMatches(tile.profile.name, searchText)
            is PeopleGridTile.Native -> tile.tile.name.isNotBlank() &&
                (scopedNameMatches(tile.tile.name, searchText) || tile.tile.person.value in labelled)
            is PeopleGridTile.Unnamed -> false
        }
    }
    val chipsPending = albumPending || groupPending
    val scan = peopleScanControls(discovery, actions, onStartDiscovery,
        onPauseDiscovery, onResumeDiscovery, onOpenReview)
    val overflow = buildList {
        addAll(menuItems)
        if (onScanNow != null && !currentPermissionEpoch.isNullOrBlank() &&
            discovery.phase != FaceDiscoveryPhase.UNAVAILABLE &&
            discovery.phase != FaceDiscoveryPhase.PERMISSION_REQUIRED) {
            add(AtlasHeaderMenuItem("Scan now", "atlas-people-scan-now", onClick = onScanNow))
        }
        // ONE-6A (#1806): ⋮ holds actions only. Turning grouping on sits on
        // the scan line ("Grouping is off", Turn on), the empty page keeps
        // "Discover faces", and the review queues are the help card's rows.
        // #664: pause/resume have one home, under Settings > People.
    }
    val helpRows = peopleHelpRows(helpQueues, discovery.unknownObservations, scan.review)
    /** Like a named person: only while the roster on screen is still the live one. */
    fun openGroup(tile: PeopleGridTile.Unnamed): (() -> Unit)? {
        val open = onOpenUnnamedGroup ?: return null
        val live = liveNativePeopleAtAction ?: return null
        return { if (currentNative != null && live() === currentNative) open(FaceClusterId(tile.face)) }
    }
    var viewOpen by rememberSaveable { mutableStateOf(false) }
    val density = rememberTileDensityMotion(tileDensity, gridState, startPadding = 16.dp)
    Column(modifier.fillMaxSize().testTag("atlas-people-screen")) {
        AtlasGalleryHeader(
            title = "People",
            headline = AtlasHeadline.Page,
            menuItems = overflow,
            onOpenLibraryStatus = onOpenLibraryStatus,
            // SORT-UI #1797: the shared order line under the title, not a sheet.
            orderLine = { PeopleOrderLine(sortChoice, onSortChoice) },
            actions = {
                // ONE_ATLAS §3: the one View icon beside Search; More stays last.
                if (tileDensity != null) IconButton(onClick = { viewOpen = true },
                    modifier = Modifier.size(AtlasSpace.MinimumTarget).testTag("atlas-people-view")) {
                    Icon(Icons.Outlined.GridView, contentDescription = "View")
                }
                AtlasSearch(query = searchText, onQueryChange = { searchText = it },
                    historyScope = SearchHistoryScope.PEOPLE,
                    barNoMatchText = steadyNoMatchText(
                        if (filteredTiles.isEmpty() && tiles.isNotEmpty() && !chipsPending)
                            (shownGroup?.let { "Nobody in ${it.label} matches " } ?: "No people match ") + tabSearch.described
                        else null,
                        pending = chipsPending, page = tabSearch),
                    onScopeChange = { scope ->
                        if (scope == AtlasSearchScope.LIBRARY) onSearchWholeLibrary?.invoke()
                    },
                    onClosed = { tabSearch.clear() },
                    kept = search,
                    inside = inside,
                    scopeChip = if (albumSearch != null) PEOPLE_SCOPE_CHIP else null,
                    suggestionsTool = if (albumSearch != null) ({
                        PeopleAlbumPanel(tabSearch, photoIndex, coverPreview)
                    }) else null)
            }
        )
        if (restoring && tiles.isEmpty()) PeopleRestorationProgress()
        PeopleScanLine(discovery, locale,
            onTurnOn = scan.start.takeIf { tiles.isNotEmpty() },
            manualScanActive = manualScanActive,
            manualScanStopping = manualScanStopping,
            manualNotificationDenied = manualNotificationDenied,
            onStopManualScan = onStopManualScan
        )
        if (restoring && tiles.isEmpty()) return@Column
        if (shownGroup != null) Box(Modifier.padding(horizontal = 16.dp)) {
            PeopleGroupChip(shownGroup, shownGroup.label, avatar = null,
                onRemove = { group.choose(null, gridState) }, onOnly = {},
                onOpen = { viewOpen = true })
        }
        if (filteredTiles.isEmpty()) {
            if (chipsPending) {
                PeopleChipsProgress()
            } else if (tiles.isNotEmpty()) {
                if (!atlasBarSaysNoMatch()) AtlasEmptyState(title = "No matching people",
                    titleTag = "atlas-people-no-match")
            } else {
                // A library with faces to name but nobody named yet still gets
                // the card: it is those queues' only entry (ONE_ATLAS §4;
                // review of #1816, shard 1).
                if (helpRows.isNotEmpty()) Box(Modifier.padding(start = 16.dp, end = 16.dp,
                    top = 8.dp)) { PeopleHelpCard(helpRows, locale) }
                PeopleEmptyState(discovery.phase, scan.start)
            }
            return@Column
        }
        val stop = tileDensity?.stop ?: PEOPLE_EXPANDED
        val compact = stop >= PEOPLE_COMPACT
        Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            // Side by side: as many covers as fit (two, three or four on a phone held
            // upright, more in landscape, so the first row's names stay above the
            // fold); Expanded is today's one full-width row per person.
            columns = peopleColumns(stop),
            state = gridState,
            modifier = Modifier.fillMaxSize()
                .then(density.modifier)
                .testTag("atlas-people-home"),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            // #2200: the host pads this page above the bar, so only the result cards are added.
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)
                .aboveResultCards()
        ) {
            // Always the first item, even while it is empty: the queue counts
            // arrive after the rows, and a card inserted above keyed rows
            // would land above the viewport (the list keeps the first row
            // as its scroll anchor). Review of #1816. Gaps are each item's own
            // bottom padding, so the empty head adds no space.
            item(key = TileDensitySkip("people-head"), span = { GridItemSpan(maxLineSpan) }) {
                if (searchText.isBlank() && !chipsActive && shownGroup == null && helpRows.isNotEmpty()) {
                    Box(Modifier.padding(bottom = 20.dp)) { PeopleHelpCard(helpRows, locale) }
                }
            }
            items(filteredTiles, key = { tile -> when (tile) {
                is PeopleGridTile.Imported -> "v4-${tile.profile.personId}"
                is PeopleGridTile.Native -> "native-${tile.tile.person.value}"
                // The group, not its position: the list keeps its place when groups change order.
                is PeopleGridTile.Unnamed -> "unnamed-${tile.face.localHex}"
            } }) { tile ->
                if (compact) Box(Modifier.padding(bottom = 16.dp)) { when (tile) {
                    is PeopleGridTile.Imported -> {
                        val first = importedPhotoRows[tile.profile.personId].orEmpty().firstOrNull()
                        CompactPersonTile(stop, tile.profile.name,
                            if (tile.profile.name.isBlank()) null
                            else compactPersonCount(stop, tile.profile.accessiblePhotos, 0, locale),
                            description = tile.profile.name.takeIf { it.isNotBlank() }?.let {
                                peopleMediaCountContentDescription(it, tile.profile.accessiblePhotos, 0, locale)
                            },
                            tag = "atlas-people-profile-${tile.profile.personId}",
                            onOpen = { onOpenProfile(tile.profile.personId) },
                            onAddName = { onOpenProfile(tile.profile.personId) }) { m ->
                            if (first != null) coverPreview(first, m) else Box(m) { portrait(tile.profile) }
                        }
                    }
                    is PeopleGridTile.Native -> {
                        val counts = currentNative?.people?.get(tile.tile.person)
                        val photos = counts?.photoCount ?: 0
                        val videos = counts?.videoCount ?: 0
                        val canOpen = currentNative != null && onOpenNativePersonAlbum != null &&
                            liveNativePeopleAtAction != null
                        val first = nativePhotoRows[tile.tile.person].orEmpty().firstOrNull()
                        CompactPersonTile(stop, tile.tile.name, compactPersonCount(stop, photos, videos, locale),
                            description = peopleMediaCountContentDescription(tile.tile.name, photos, videos, locale),
                            tag = "atlas-native-person-album",
                            onOpen = if (!canOpen) null else {
                                {
                                    if (liveNativePeopleAtAction?.invoke() === currentNative)
                                        onOpenNativePersonAlbum?.invoke(tile.tile.person)
                                }
                            }, onAddName = null) { m ->
                            when {
                                first != null -> coverPreview(first, m)
                                tile.tile.face != null -> Box(m) { nativePortrait(tile.tile.face) }
                                else -> Box(m, contentAlignment = Alignment.Center) { DefaultPortrait() }
                            }
                        }
                    }
                    is PeopleGridTile.Unnamed -> {
                        val open = openGroup(tile)
                        CompactPersonTile(stop, "", null, description = null, tag = "atlas-people-unnamed",
                            onOpen = open, onAddName = open) { m ->
                            Box(m) { GroupPortrait(tile.face, nativePortrait) }
                        }
                    }
                } } else Box(Modifier.padding(bottom = 20.dp)) { when (tile) {
                    is PeopleGridTile.Imported ->
                        ProfileTile(tile.profile, onOpenProfile, portrait, locale,
                            importedPhotoRows[tile.profile.personId].orEmpty(), photoPreview,
                            Modifier.fillMaxWidth())
                    is PeopleGridTile.Native ->
                        NativeProfileTile(tile.tile, currentNative,
                            onOpenNativePersonAlbum, liveNativePeopleAtAction,
                            nativePortrait, locale,
                            nativePhotoRows[tile.tile.person].orEmpty(), photoPreview,
                            Modifier.fillMaxWidth())
                    is PeopleGridTile.Unnamed ->
                        UnnamedGroupTile(tile, openGroup(tile), nativePortrait,
                            Modifier.fillMaxWidth())
                } }
            }
        }
        density.Announcement()
        }
    }
    if (viewOpen && tileDensity != null) AtlasViewSheet(
        listOf(tileDensitySection(tileDensity, PEOPLE_TILE_HINTS) { density.select(it, null) },
            peopleShownSection(words.associations, shownGroup?.id) {
                viewOpen = false
                group.choose(it, gridState)
            }),
        onDismiss = { viewOpen = false })
}

/**
 * People's stops, largest first: the rows, then the photo-first roster with two, three or four
 * people across a phone (#2527). Only the index is stored, so 1 stays the former Compact.
 */
val PEOPLE_TILE_LABELS = listOf("Expanded", "Large", "Medium", "Small")
const val PEOPLE_EXPANDED = 0
/** The first stop with people side by side. */
const val PEOPLE_COMPACT = 1
/** The sizes speak for themselves, as in Albums; only the rows need a word. */
internal val PEOPLE_TILE_HINTS = listOf("Name, count and three photos per person")

/** Narrowest cover of each side-by-side stop, for 12 dp gaps on a 360 dp phone and wider. */
private val PEOPLE_COVER_MIN = listOf(120.dp, 100.dp, 72.dp)

internal fun peopleColumns(stop: Int): GridCells = if (stop < PEOPLE_COMPACT) GridCells.Fixed(1)
    else GridCells.Adaptive(PEOPLE_COVER_MIN[(stop - PEOPLE_COMPACT).coerceAtMost(PEOPLE_COVER_MIN.lastIndex)])

/** Two across has room for "1,240 photos"; a smaller tile shows the number, and TalkBack still says it all. */
private fun compactPersonCount(stop: Int, photos: Int, videos: Int, locale: Locale): String =
    if (stop <= PEOPLE_COMPACT) peopleMediaCountLabel(photos, videos, locale)
    else NumberFormat.getInstance(locale).format(photos + videos)

/** The host's People tile size, stored for People only (Expanded by default). */
@Composable
fun rememberPeopleTileDensity(): TileDensityControl =
    rememberTileDensity("people", PEOPLE_TILE_LABELS, PEOPLE_EXPANDED)

/**
 * PINCH-ALL Compact (frames 04, 06, 10): a rounded-square real photo, then
 * the name and count. Two across the name wraps; with more people in a row it
 * keeps to one line, so the rows stay even. An unnamed person shows a lapis
 * "Add name" as its own 48 dp target.
 */
@Composable
private fun CompactPersonTile(
    stop: Int,
    name: String,
    count: String?,
    description: String?,
    tag: String,
    onOpen: (() -> Unit)?,
    onAddName: (() -> Unit)?,
    cover: @Composable (Modifier) -> Unit
) {
    val several = stop > PEOPLE_COMPACT
    val nameStyle = if (several) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium
    Column(Modifier.fillMaxWidth()
        .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
        .then(if (description != null) Modifier.semantics(mergeDescendants = true) {
            contentDescription = description } else Modifier)
        .testTag(tag)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(AtlasSpace.CoverCorner))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .testTag("atlas-people-compact-cover")) { cover(Modifier.fillMaxSize()) }
        if (name.isBlank()) {
            TextButton(onClick = { onAddName?.invoke() }, enabled = onAddName != null,
                modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget).testTag("atlas-people-add-name"),
                contentPadding = PaddingValues(horizontal = 0.dp)) {
                // An action keeps all its words, also at a large font in the smallest tile.
                Text("Add name", style = nameStyle)
            }
        } else {
            Spacer(Modifier.height(if (several) 4.dp else 8.dp))
            Text(name, Modifier.fillMaxWidth(), style = nameStyle,
                maxLines = if (several) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
            count?.let {
                Text(it, Modifier.fillMaxWidth().testTag("atlas-people-count"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal fun peopleSortLabel(key: PeopleSortKey): String = when (key) {
    PeopleSortKey.MEDIA_COUNT -> "Media count"
    PeopleSortKey.NAME -> "Name"
    PeopleSortKey.MOST_RECENT -> "Most recent"
    PeopleSortKey.FIRST_APPEARANCE -> "First appearance"
    PeopleSortKey.RANDOM -> "Random"
}

internal fun peopleSortDirection(key: PeopleSortKey): AtlasOrderDirection = when (key) {
    PeopleSortKey.MEDIA_COUNT -> AtlasOrderDirection.COUNT
    PeopleSortKey.NAME -> AtlasOrderDirection.NAME
    PeopleSortKey.MOST_RECENT, PeopleSortKey.FIRST_APPEARANCE -> AtlasOrderDirection.TIME
    PeopleSortKey.RANDOM -> AtlasOrderDirection.SHUFFLE
}

/**
 * SORT-UI #1797: People sorts on the shared order line. Picking a key keeps
 * the direction; the direction tap flips it. On Random the tap flips the
 * stable shuffle, which shows a new arrangement ("Shuffled", shuffle again)
 * and keeps both former Random choices reachable.
 */
@Composable
private fun PeopleOrderLine(selected: PeopleSortChoice, onSelect: (PeopleSortChoice) -> Unit) =
    AtlasOrderLine(
        keys = PeopleSortKey.entries.map {
            AtlasOrderKey(it.name, peopleSortLabel(it), peopleSortDirection(it),
                "atlas-people-sort-" + it.name)
        },
        selectedId = selected.key.name,
        descending = selected.descending,
        onSelectKey = { id ->
            PeopleSortKey.entries.firstOrNull { it.name == id }
                ?.let { onSelect(selected.copy(key = it)) }
        },
        onDirection = { onSelect(selected.copy(descending = !selected.descending)) },
        keyTag = "atlas-people-sort-open",
        directionTag = "atlas-people-sort-direction",
        menuTag = "atlas-people-sort-menu"
    )

private data class NativePersonTile(
    val person: PersonKey,
    val name: String,
    val face: NativeFaceObservationId?
)

private sealed interface PeopleGridTile {
    data class Imported(val profile: PeopleProfileUi) : PeopleGridTile
    data class Native(val tile: NativePersonTile) : PeopleGridTile
    data class Unnamed(val face: NativeFaceObservationId, val faceCount: Int) : PeopleGridTile
}

/** #170: the group is filed under one of its faces, which is any of them; the host draws a clear one. */
@Composable
private fun GroupPortrait(
    group: NativeFaceObservationId, nativePortrait: @Composable (NativeFaceObservationId) -> Unit
) = CompositionLocalProvider(LocalPortraitOfGroup provides true) { nativePortrait(group) }

/** #579, #1646: an unnamed group; tapping opens its own page, where it can be named. */
@Composable
private fun UnnamedGroupTile(
    tile: PeopleGridTile.Unnamed,
    onOpen: (() -> Unit)?,
    nativePortrait: @Composable (NativeFaceObservationId) -> Unit,
    modifier: Modifier
) {
    // Full-width list row: a 64 dp face, not a screen-wide circle (#1725 review).
    Row(
        modifier = modifier
            .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
            .testTag("atlas-people-unnamed"),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(64.dp)) { PortraitCircle { GroupPortrait(tile.face, nativePortrait) } }
        Text("Add name", style = MaterialTheme.typography.titleMedium, maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Samsung's plain empty People page, as the DESIGN-6 #136 shared quiet state:
 * one 22 dp icon, one line, and the opt-in only when it is real. While a scan
 * runs, the progress line above carries the count; the centre just waits.
 */
@Composable
private fun PeopleEmptyState(phase: FaceDiscoveryPhase, onStart: (() -> Unit)?) {
    AtlasEmptyState(
        title = peopleEmptyTitle(phase),
        icon = Icons.Outlined.People,
        actionLabel = if (onStart != null) "Discover faces" else null,
        onAction = onStart,
        modifier = Modifier.testTag("atlas-people-home"),
        titleTag = "atlas-people-empty"
    )
}

/** #136 state 3: not started, scanning and no faces found read differently. */
internal fun peopleEmptyTitle(phase: FaceDiscoveryPhase): String = when (phase) {
    FaceDiscoveryPhase.QUEUED, FaceDiscoveryPhase.SCANNING, FaceDiscoveryPhase.GROUPING,
    FaceDiscoveryPhase.PAUSED, FaceDiscoveryPhase.WAITING_FOR_CHARGER,
    FaceDiscoveryPhase.BATTERY_LOW, FaceDiscoveryPhase.STORAGE_LOW -> "No people yet"
    FaceDiscoveryPhase.FINISHED, FaceDiscoveryPhase.REVIEW_AVAILABLE -> "No people found"
    else -> "No people"
}

/** The scan and review callbacks the current phase and backend really allow. */
private class PeopleScanControls(
    val start: (() -> Unit)?,
    val pause: (() -> Unit)?,
    val resume: (() -> Unit)?,
    val review: (() -> Unit)?
)

private fun peopleScanControls(
    state: FaceDiscoveryUiState,
    actions: PeopleActionAvailability,
    onStart: (() -> Unit)?,
    onPause: (() -> Unit)?,
    onResume: (() -> Unit)?,
    onReview: (() -> Unit)?
) = PeopleScanControls(
    start = onStart.takeIf { state.phase == FaceDiscoveryPhase.READY && actions.mayStartScan },
    pause = onPause.takeIf { state.phase == FaceDiscoveryPhase.SCANNING && actions.mayPauseScan },
    resume = onResume.takeIf { state.phase == FaceDiscoveryPhase.PAUSED && actions.mayResumeScan },
    review = onReview.takeIf { state.unknownObservations > 0 && actions.mayOpenReview }
)

/**
 * ONE-6A (#1806, ONE_ATLAS §6): the one short scan line under the title. #46:
 * a readable line, never an animated bar for queued or charger-held work;
 * the held sphere climbs an arc beside it only while faces are really being
 * found (BRAND-L4 #657). It fits one line at 100% font. "Grouping is off"
 * carries its Turn on button only when starting is really allowed; the empty
 * page has its own "Discover faces" button instead.
 */
@Composable
private fun PeopleScanLine(
    state: FaceDiscoveryUiState,
    locale: Locale,
    onTurnOn: (() -> Unit)?,
    manualScanActive: Boolean = false,
    manualScanStopping: Boolean = false,
    manualNotificationDenied: Boolean = false,
    onStopManualScan: (() -> Unit)? = null
) {
    val line = when {
        manualScanStopping -> "Stopping face scan"
        else -> peopleScanLine(state, locale) ?: if (manualScanActive) "Preparing face scan" else return
    }
    val off = !manualScanActive && !manualScanStopping &&
        state.statusNote == null && state.phase == FaceDiscoveryPhase.READY
    if (off && onTurnOn == null) return
    val active = !manualScanStopping && state.statusNote == null &&
        (state.phase == FaceDiscoveryPhase.SCANNING || state.phase == FaceDiscoveryPhase.GROUPING)
    val showStop = manualScanActive && !manualScanStopping && onStopManualScan != null
    val stackStop = showStop && LocalDensity.current.fontScale >= 1.5f
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = if (showStop) 48.dp else 32.dp)
            .semantics { stateDescription = line }
            .padding(horizontal = 16.dp, vertical = 2.dp)
            // "Off" is not scan progress, so it keeps its own tag.
            .testTag(if (off) "atlas-people-scan-off" else "atlas-people-progress-line"),
            verticalAlignment = Alignment.CenterVertically) {
            if (active) {
                val progress = if (state.phase == FaceDiscoveryPhase.GROUPING) null else state.progress
                AtlasLoadingArc(progress, size = 28.dp, tag = "atlas-people-progress")
                Spacer(Modifier.width(10.dp))
            }
            Text(line,
                modifier = Modifier.weight(1f, fill = !off)
                    .semantics { stateDescription = line }.testTag("atlas-people-status"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // One line at 100% font; large text may take a second line
                // rather than cut off the count.
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (off && onTurnOn != null) {
                TextButton(onClick = onTurnOn,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-people-start")) {
                    Text("Turn on", style = MaterialTheme.typography.labelLarge)
                }
            } else if (showStop && !stackStop) {
                TextButton(
                    onClick = onStopManualScan!!,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-people-scan-stop")
                ) {
                    Text("Stop", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (showStop && stackStop) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                TextButton(
                    onClick = onStopManualScan!!,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-people-scan-stop")
                ) {
                    Text("Stop", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (manualScanActive && manualNotificationDenied) {
            Text(
                "Notifications are off. Allow notifications so face scanning can stay active in the background.",
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp)
                    .testTag("atlas-people-notification-denied"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * ONE-6A (#1806, ONE_ATLAS §2.4): the review queues as one quiet block in the
 * Editorial look: a small heading, then one 56 dp row per queue (label left,
 * count and chevron right) between hairline rules. No fill, no card inside a
 * card, no explanation; the whole block is absent when nothing needs help.
 */
@Composable
private fun PeopleHelpCard(rows: List<PeopleHelpRow>, locale: Locale) {
    val numbers = remember(locale) { java.text.NumberFormat.getIntegerInstance(locale) }
    val rule = MaterialTheme.colorScheme.outlineVariant
    Column(Modifier.fillMaxWidth().testTag("atlas-people-help")) {
        Text("Help Atlas get people right",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp).semantics { heading() })
        rows.forEach { row ->
            HorizontalDivider(thickness = 1.dp, color = rule)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .clickable(role = Role.Button, onClick = row.onOpen)
                    .testTag(row.tag),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(row.label, modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                row.count?.let {
                    Text(numbers.format(it), style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp).testTag("${row.tag}-count"))
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp).size(20.dp))
            }
        }
        HorizontalDivider(thickness = 1.dp, color = rule)
    }
}

/** A truthful indeterminate cue: this screen receives no restoration count. */
@Composable
private fun PeopleRestorationProgress() {
    Row(
        Modifier.fillMaxWidth()
            .semantics { stateDescription = "Restoring people" }
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("atlas-people-restoring"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AtlasLoadingArc(null, size = 28.dp, tag = "atlas-people-restoring-arc")
        Spacer(Modifier.width(10.dp))
        Text(
            "Restoring people",
            modifier = Modifier.weight(1f)
                .semantics { stateDescription = "Restoring people" }
                .testTag("atlas-people-restoring-copy"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** The same words shown in Settings and People, with scoped progress counts. */
internal fun peopleProgressLine(state: FaceDiscoveryUiState): String? = peopleStatusLine(state)

@Composable
private fun PortraitCircle(decorative: Boolean = false, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .then(if (decorative) Modifier.clearAndSetSemantics { } else Modifier),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun MediaCountSubtitle(photos: Int, videos: Int, locale: Locale) {
    Text(
        peopleMediaCountLabel(photos, videos, locale),
        modifier = Modifier.fillMaxWidth().testTag("atlas-people-count"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Start
    )
}

@Composable
private fun NativeProfileTile(
    tile: NativePersonTile,
    renderedReview: PeopleHomeSummary?,
    onOpenAlbum: ((PersonKey) -> Unit)?,
    livePeopleAtAction: (() -> PeopleHomeSummary?)?,
    @Suppress("UNUSED_PARAMETER") nativePortrait: @Composable (NativeFaceObservationId) -> Unit,
    locale: Locale,
    photos: List<MediaRecord>,
    photoPreview: @Composable (MediaRecord, Modifier) -> Unit,
    modifier: Modifier
) {
    val canOpen = renderedReview != null && onOpenAlbum != null &&
        livePeopleAtAction != null
    val counts = renderedReview?.people?.get(tile.person)
    val photoCount = counts?.photoCount ?: 0
    val videos = counts?.videoCount ?: 0
    Column(
        modifier = modifier
            .then(if (canOpen) Modifier.clickable {
                if (livePeopleAtAction?.invoke() === renderedReview) {
                    onOpenAlbum?.invoke(tile.person)
                }
            } else Modifier)
            .semantics(mergeDescendants = true) {
                contentDescription = peopleMediaCountContentDescription(tile.name, photoCount, videos, locale)
            }
            .testTag("atlas-native-person-album"),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(tile.name, modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleMedium, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
        MediaCountSubtitle(photos = counts?.photoCount ?: 0,
            videos = counts?.videoCount ?: 0, locale = locale)
        photos.maxOfOrNull { it.takenAtMillis }?.takeIf { it > 0L }?.let { latest ->
            Text(java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                .format(java.util.Date(latest)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        RecentPersonStrip(photos, photoPreview)
    }
}

@Composable
private fun ProfileTile(
    person: PeopleProfileUi,
    onOpen: (Long) -> Unit,
    @Suppress("UNUSED_PARAMETER") portrait: @Composable (PeopleProfileUi) -> Unit,
    locale: Locale,
    photos: List<MediaRecord>,
    photoPreview: @Composable (MediaRecord, Modifier) -> Unit,
    modifier: Modifier
) {
    val semantics = if (person.name.isNotBlank()) {
        Modifier.semantics(mergeDescendants = true) {
            contentDescription = peopleMediaCountContentDescription(
                person.name, person.accessiblePhotos, 0, locale)
        }
    } else Modifier
    Column(
        modifier = modifier.clickable { onOpen(person.personId) }
            .then(semantics)
            .testTag("atlas-people-profile-${person.personId}"),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(person.name.ifBlank { "Add name" }, modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleMedium, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
        if (person.name.isNotBlank()) {
            MediaCountSubtitle(person.accessiblePhotos, 0, locale)
            person.mostRecentAppearanceMs?.takeIf { it > 0L }?.let { latest ->
                Text(java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                    .format(java.util.Date(latest)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        RecentPersonStrip(photos, photoPreview)
    }
}

/** Existing current-grant Collection projection supplies real-shape photos. */
@Composable
private fun RecentPersonStrip(
    photos: List<MediaRecord>,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    CollectionPhotoStrip(photos, preview = preview)
}

@Composable
private fun DefaultPortrait() {
    Icon(Icons.Filled.PersonOutline, "No verified portrait",
        Modifier.fillMaxSize(0.6f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}
